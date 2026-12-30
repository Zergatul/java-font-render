package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintedRasterizer.Mode;
import com.zergatul.font.ttf.HintedRasterizer.Request;
import com.zergatul.font.ttf.HintedRasterizer.Result;

import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The same glyph as this library renders it without hinting, and as another renderer does with the instructions of the
 * font. All images have the same size in pixels per em and their origin at the corner between four pixels.
 *
 * <p>The glyph is always that of the default instance, at a whole position and without color layers.
 *
 * @param images  first the one of this library, and then hinted monochrome and grayscale
 * @param outline unhinted outline in pixels relative to the origin with y pointing down, or empty if there is none that
 *                can be painted
 * @param area    contains all images, advances and the origin
 * @param note    explains a difference that does not come from the instructions, or empty
 */
record HintComparison(List<Image> images, Optional<Path2D> outline, OutlineBounds area, String note) {

    static final String UNAVAILABLE = "Not available. Start the viewer with -PfreeType to see it.";

    /**
     * One of the images.
     *
     * @param mask    empty mask if there is nothing to draw
     * @param advance advance width in pixels, or empty if it is not known
     * @param detail  describes the image, or tells why there is none
     */
    record Image(String title, CoverageMask mask, Optional<Double> advance, String detail, boolean isProblem) {

        private static Image failed(String title, String problem) {
            return new Image(title, CoverageMask.EMPTY, Optional.empty(), problem, true);
        }
    }

    /**
     * Renders all images. A failure of one does not affect the others.
     *
     * @param settings   only the size and the samples matter
     * @param rasterizer executes the instructions, or empty if there is none
     */
    static HintComparison create(
            ViewerFont font, int glyphId, RenderSettings settings, int interpreterVersion,
            Optional<HintedRasterizer> rasterizer) {
        List<Image> images = new ArrayList<>();
        int samples = settings.samplesPerAxis();
        RenderSettings aligned = new RenderSettings(settings.pixelsPerEm(), samples, 1, 1, 0, 0);
        String title = "This library, unhinted";
        Optional<Path2D> outline = Optional.empty();
        String note = "";
        try {
            GlyphData glyph = font.glyph(glyphId);
            double scale = new ScaledFont(font.face(), settings.pixelsPerEm()).scale();
            GlyphRender render = GlyphRender.createAtScale(glyph, scale, aligned);
            Optional<Double> advance = glyph.metrics().map(metrics -> metrics.advanceWidth() * scale);
            String detail = describe(render.placed().mask(), advance) + "\n" + samples + " × " + samples + " samples";
            images.add(render.problem().isPresent() ? Image.failed(title, render.problem().get())
                    : new Image(title, render.placed().mask(), advance, detail, false));
            if (render.shape().isPaintable()) {
                outline = Optional.of(new Path2D.Double(
                        render.path(), AffineTransform.getScaleInstance(scale, -scale)));
            }
            note = describeDifference(font.face(), glyph);
        } catch (FontFormatException | IllegalArgumentException e) {
            images.add(Image.failed(title, "Cannot read the glyph: " + e.getMessage()));
        }

        Request request = new Request(
                font.file().bytes(), font.faceIndex(), glyphId, settings.pixelsPerEm(), interpreterVersion);
        images.add(renderHinted("FreeType, hinted monochrome", request, Mode.MONOCHROME, rasterizer));
        images.add(renderHinted("FreeType, hinted grayscale", request, Mode.GRAYSCALE, rasterizer));
        return new HintComparison(List.copyOf(images), outline, area(images, settings.pixelsPerEm()), note);
    }

    private static Image renderHinted(
            String title, Request request, Mode mode, Optional<HintedRasterizer> rasterizer) {
        if (rasterizer.isEmpty()) {
            return Image.failed(title, UNAVAILABLE);
        }
        try {
            Result result = rasterizer.get().render(request, mode);
            String detail = describe(result.mask(), Optional.of(result.advance())) + "\n" + result.renderer()
                    + result.problem().map(problem -> "\nFreeType strict check failed: " + problem).orElse("");
            return new Image(title, result.mask(), Optional.of(result.advance()), detail, result.problem().isPresent());
        } catch (IOException e) {
            return Image.failed(title, e.getMessage());
        } catch (LinkageError e) { // The native library is missing, or not suitable for this system.
            return Image.failed(title, "Cannot load the native library: " + e);
        }
    }

    private static String describe(CoverageMask mask, Optional<Double> advance) {
        String size = mask.isEmpty() ? "no pixels" : String.format(Locale.US, "%d × %d px from x %d, y %d",
                mask.width(), mask.height(), mask.left(), mask.top());
        return size + advance.map(width -> String.format(Locale.US, "  ·  advance %.2f px", width)).orElse("");
    }

    /**
     * Explains what else is different in FreeType. It moves a TrueType glyph so that its left side bearing is right,
     * even if that does not match the outline, while the library keeps the coordinates of the font.
     */
    private static String describeDifference(FontFace face, GlyphData glyph) throws FontFormatException {
        if (face.outlineFormat() != FontFace.OutlineFormat.TRUETYPE) {
            return "This font has no TrueType instructions. FreeType uses its CFF hints instead.";
        }
        int metricsGlyphId = glyph.outline().metricsGlyphId();
        Optional<GlyphBounds> bounds = switch (face.glyph(metricsGlyphId)) {
            case Glyph.Empty _ -> Optional.empty();
            case SimpleGlyph simple -> Optional.of(simple.bounds());
            case CompositeGlyph composite -> Optional.of(composite.bounds());
        };
        Optional<GlyphMetrics> metrics = face.ownMetrics(metricsGlyphId);
        if (bounds.isEmpty() || metrics.isEmpty()) {
            return "";
        }
        int shift = metrics.get().leftSideBearing() - bounds.get().xMin();
        return shift == 0 ? "" : String.format(Locale.US, "The left side bearing does not match the outline. "
                + "FreeType therefore moves this glyph by %,d units, regardless of hinting.", shift);
    }

    private static OutlineBounds area(List<Image> images, int pixelsPerEm) {
        double left = 0;
        double top = 0;
        double right = 0;
        double bottom = 0;
        for (Image image : images) {
            CoverageMask mask = image.mask;
            if (!mask.isEmpty()) {
                left = Math.min(left, mask.left());
                top = Math.min(top, mask.top());
                right = Math.max(right, mask.left() + mask.width());
                bottom = Math.max(bottom, mask.top() + mask.height());
            }
            // Advances are 16-bit numbers in font units, so they can be far away from a small glyph.
            right = Math.max(right, Math.min(image.advance.orElse(0.0), 4.0 * pixelsPerEm));
        }
        if (top == bottom) {
            top = -pixelsPerEm * 0.75;
        }
        return new OutlineBounds(left - 1, top - 1, right + 1, bottom + 1);
    }
}
