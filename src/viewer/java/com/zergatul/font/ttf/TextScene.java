package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;

import java.awt.Graphics2D;
import java.awt.Point;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Line of text together with what is highlighted in it. Changing the highlights does not require rendering.
 *
 * @param selected index of the selected glyph, or empty if there is none
 * @param pair     selected kerning pair, or empty if there is none
 */
record TextScene(TextRender render, LineBackground background, OptionalInt selected, Optional<KerningPair> pair)
        implements CanvasContent {

    /** Room for the names of the baseline and other lines at the left side of the fitted view. */
    private static final int GUTTER = 44;

    /** Room for the advance widths above the hint at the bottom of the canvas. */
    private static final int FOOTER = 30;

    /** Creates a scene without a kerning pair. */
    TextScene(TextRender render, LineBackground background, OptionalInt selected) {
        this(render, background, selected, Optional.empty());
    }

    @Override
    public PlacedMask placed() {
        return render.placed();
    }

    @Override
    public Optional<ColorImage> image() {
        return render.image();
    }

    @Override
    public Optional<String> problem() {
        return render.problem();
    }

    /**
     * Returns the area with all ink, glyph origins and logical bounds. Like that of a single glyph, it is relative to the
     * requested origin and does not depend on the positioning.
     */
    @Override
    public OutlineBounds viewArea() {
        double originX = render.settings().originX();
        PixelBounds logical = render.logical();
        double xMin = logical.left() - originX; // not 0 if kerning makes the line go backwards
        double xMax = logical.right() - originX;
        double yMin = logical.top() - render.settings().originY();
        double yMax = logical.bottom() - render.settings().originY();
        for (int i = 0; i < render.glyphs().size(); i++) {
            PlacedGlyph glyph = render.glyphs().get(i);
            double scale = TextRender.scaleOf(glyph);
            double pen = glyph.x() - originX;
            double x = glyph.originX() - originX;
            double y = glyph.originY() - render.settings().originY();
            xMin = Math.min(xMin, Math.min(pen, x));
            xMax = Math.max(xMax, Math.max(pen, x));
            yMin = Math.min(yMin, y);
            yMax = Math.max(yMax, y);
            Optional<OutlineBounds> shape = render.shapes().get(i).bounds();
            if (shape.isPresent()) {
                xMin = Math.min(xMin, x + scale * shape.get().xMin());
                xMax = Math.max(xMax, x + scale * shape.get().xMax());
                yMin = Math.min(yMin, y - scale * shape.get().yMax());
                yMax = Math.max(yMax, y - scale * shape.get().yMin());
            }
        }
        // The mask extends to whole pixels.
        return new OutlineBounds(xMin - 1, yMin - 1, xMax + 1, yMax + 1);
    }

    @Override
    public Viewport fit(double width, double height) {
        return Viewport.fit(viewArea(), width - GUTTER, height - FOOTER, FIT_MARGIN).pan(GUTTER, 0);
    }

    /** Shows the start of a line that does not fit, so that it can be read from there. */
    @Override
    public Viewport actualSize(double width, double height) {
        Viewport centered = CanvasContent.super.actualSize(width, height);
        double left = FIT_MARGIN + GUTTER - Math.floor(viewArea().xMin());
        return centered.originX() >= left ? centered : new Viewport(1, left, centered.originY());
    }

    @Override
    public String describe(double x, double y) {
        String position = String.format(Locale.US, "x %.2f px", x - render.settings().originX());
        OptionalInt index = render.glyphAt(x, y);
        if (index.isEmpty()) {
            return position;
        }
        PlacedGlyph glyph = render.glyphs().get(index.getAsInt());
        return GlyphInput.describe(glyph.glyph().codePoint(), glyph.glyph().variation())
                + (render.isFallback(glyph) ? " (fallback)" : "") + "  ·  " + position;
    }

    @Override
    public void paint(
            Graphics2D graphics, int width, int height, Viewport viewport, Set<Overlay> overlays, Point hovered) {
        TextPainter.paint(graphics, width, height, viewport, this, overlays, hovered);
    }
}
