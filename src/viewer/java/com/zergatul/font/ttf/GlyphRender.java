package com.zergatul.font.ttf;

import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.geom.Path2D;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Rasterized glyph and the exact geometry it was made from, ready to be painted. It is either a mask of its own
 * outline, or an image of its color layers.
 *
 * <p>All positions are in canvas pixels, the coordinate system of {@link PlacedMask}. The overlays use the same scale
 * and resolved origin as the rasterizer, so they stay aligned with the mask.
 *
 * @param color   color layers of the glyph if the font has any, even if they are not used
 * @param scale   pixels per font unit
 * @param placed  mask of the outline, empty for an image
 * @param image   color layers on a transparent background, only present if they are used
 * @param shape   geometry of what is drawn, which are all layers in case of an image
 * @param problem reason why nothing is drawn although the glyph can be
 */
record GlyphRender(
        GlyphData glyph, Optional<ColorGlyph> color, RenderSettings settings, double scale, GlyphPosition position,
        PlacedMask placed, Optional<ColorImage> image, GlyphShape shape, Optional<String> problem)
        implements CanvasContent {

    /**
     * Limit on {@link #workload}, which keeps rendering well below a second. The rasterizer cannot be interrupted.
     */
    static final double MAX_WORKLOAD = 3e8;

    /** Largest number of pixels in a mask. The rasterizer itself allows more than is useful on a screen. */
    static final int MAX_PIXELS = 1 << 24;

    /** Renders the outline of a glyph that has no color layers. */
    static GlyphRender createAtScale(GlyphData glyph, double scale, RenderSettings settings) {
        return createMonochrome(glyph, Optional.empty(), scale, settings, new CoverageMaskCache(0));
    }

    /**
     * Renders a glyph from its color layers if it has any and the settings ask for them, or else from its outline.
     *
     * @param color the same glyph with its layers, or without any for text presentation
     * @param cache has the masks of the glyph or its layers from earlier renders. The limits do not depend on it.
     * @throws FontFormatException if the layers are needed, but malformed
     */
    static GlyphRender createAtScale(
            GlyphData glyph, ColorGlyph color, double scale, RenderSettings settings, GlyphCache<CoverageMask> cache)
            throws FontFormatException {
        Optional<ColorGlyph> layers = Optional.of(color).filter(ColorGlyph::isColored);
        if (layers.isEmpty() || !settings.coloring().usesLayers()) {
            return createMonochrome(glyph, layers, scale, settings, cache);
        }
        GlyphPosition position = settings.position();
        GlyphShape shape = GlyphShape.ofLayers(color, scale, settings.samplesPerAxis());
        ColorImage image = new ColorImage(0, 0, 0, 0);
        Optional<String> problem = checkWorkload(shape, scale);
        if (shape.bounds().isPresent() && problem.isEmpty()) {
            try {
                ColorImage target = ColorImage.covering(position.place(shape.bounds().get(), scale));
                color.draw(new ReferenceSupersamplingRasterizer(settings.samplesPerAxis()), scale, position,
                        settings.coloring().colors(color.face()), cache,
                        layer -> target.draw(position.place(layer.mask().entry()), layer.color()));
                image = target;
            } catch (IllegalArgumentException e) {
                problem = Optional.of(e.getMessage() + ".");
            }
        }
        return new GlyphRender(glyph, layers, settings, scale, position, position.place(CoverageMask.EMPTY),
                Optional.of(image), shape, problem);
    }

    private static GlyphRender createMonochrome(
            GlyphData glyph, Optional<ColorGlyph> color, double scale, RenderSettings settings,
            GlyphCache<CoverageMask> cache) {
        GlyphPosition position = settings.position();
        PlacedMask placed = position.place(CoverageMask.EMPTY);
        GlyphShape shape = GlyphShape.of(glyph.outline(), scale, settings.samplesPerAxis());
        Optional<String> problem = checkWorkload(shape, scale);
        if (problem.isEmpty()) {
            try {
                Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(settings.samplesPerAxis());
                Supplier<CoverageMask> rasterize = () -> rasterizer.rasterize(
                        glyph.outline(), scale, position.fractionX(), position.fractionY());
                // An outline that does not come from a font has no key.
                CoverageMask mask = glyph.instance().isEmpty() ? rasterize.get() : cache.getOrCreate(GlyphKey.of(
                        glyph.instance().get(), glyph.glyphId(), scale, position, rasterizer), rasterize);
                placed = position.place(mask == null ? CoverageMask.EMPTY : mask);
            } catch (IllegalArgumentException e) {
                problem = Optional.of(e.getMessage() + ".");
            }
        }
        return new GlyphRender(
                glyph, color, settings, scale, position, placed, Optional.empty(), shape, problem);
    }

    /** Tells whether color layers are drawn instead of the outline of the glyph. */
    boolean isColored() {
        return image.isPresent();
    }

    /** Returns the contours of what is drawn in font units with y pointing up. */
    Path2D path() {
        return shape.path();
    }

    /** Returns the smallest box around what is drawn in font units. */
    Optional<OutlineBounds> bounds() {
        return isColored() ? shape.bounds() : glyph.bounds(); // An outline without area has bounds as well.
    }

    /** Converts contours to a path in font units with y pointing up. */
    static Path2D path(Outline outline) {
        PathBuilder path = new PathBuilder();
        outline.traceTo(path);
        return path.path;
    }

    private static Optional<String> checkWorkload(GlyphShape shape, double scale) {
        return shape.bounds().flatMap(bounds -> checkWorkload(bounds, scale, shape.workload()));
    }

    /**
     * Returns the reason why rendering an outline would take too much time or memory, or empty if it can be rendered.
     *
     * @param workload see {@link #workload}
     */
    static Optional<String> checkWorkload(OutlineBounds bounds, double scale, double workload) {
        double width = scale * (bounds.xMax() - bounds.xMin()) + 2;
        double height = scale * (bounds.yMax() - bounds.yMin()) + 2;
        if (width * height > MAX_PIXELS) {
            return Optional.of("The glyph covers too many pixels. Reduce the size.");
        }
        if (workload > MAX_WORKLOAD) {
            return Optional.of("Rendering would take too long. Reduce the size or the samples.");
        }
        return Optional.empty();
    }

    /** Estimates the number of steps for visiting all samples and all intersections of the outline with their rows. */
    static double workload(Outline outline, OutlineBounds bounds, double scale, int samplesPerAxis) {
        double width = scale * (bounds.xMax() - bounds.xMin()) + 2;
        double height = scale * (bounds.yMax() - bounds.yMin()) + 2;
        TravelSink travel = new TravelSink();
        outline.traceTo(travel);
        double samples = width * height * samplesPerAxis * samplesPerAxis;
        double crossings = travel.distance * scale * samplesPerAxis;
        return samples + 8 * crossings; // An intersection is several times slower than a sample.
    }

    /** Horizontal position of the glyph origin after positioning. */
    double originX() {
        return position.x() + position.fractionX();
    }

    /** Position of the baseline after positioning. */
    double originY() {
        return position.baselineY() + position.fractionY();
    }

    /** Converts font units to canvas pixels. */
    double toCanvasX(double x) {
        return originX() + scale * x;
    }

    /** Converts font units to canvas pixels. */
    double toCanvasY(double y) {
        return originY() - scale * y;
    }

    @Override
    public String describe(double x, double y) {
        return String.format(Locale.US, "units %.0f, %.0f", (x - originX()) / scale, (originY() - y) / scale);
    }

    @Override
    public void paint(
            Graphics2D graphics, int width, int height, Viewport viewport, Set<Overlay> overlays, Point hovered) {
        GlyphPainter.paint(graphics, width, height, viewport, this, overlays, hovered);
    }

    /**
     * Returns the canvas area to show when fitting the view, with the outline, the origin and the advance.
     * It does not depend on the position, so that changing it visibly moves the glyph.
     */
    @Override
    public OutlineBounds viewArea() {
        double advance = scale * glyph.metrics().map(InstanceMetrics::advanceWidth).orElse(0);
        double xMin = 0;
        double xMax = advance;
        double yMin = 0;
        double yMax = 0;
        if (bounds().isPresent()) {
            OutlineBounds bounds = bounds().get();
            xMin = Math.min(xMin, scale * bounds.xMin());
            xMax = Math.max(xMax, scale * bounds.xMax());
            yMin = Math.min(yMin, -scale * bounds.yMax());
            yMax = Math.max(yMax, -scale * bounds.yMin());
        } else {
            yMin = -settings.pixelsPerEm() * 0.75;
        }
        // The mask extends to whole pixels.
        return new OutlineBounds(xMin - 1, yMin - 1, xMax + 1, yMax + 1);
    }

    private static final class PathBuilder implements PathSink {

        private final Path2D.Double path = new Path2D.Double(Path2D.WIND_NON_ZERO);

        @Override
        public void moveTo(double x, double y) {
            path.moveTo(x, y);
        }

        @Override
        public void lineTo(double x, double y) {
            path.lineTo(x, y);
        }

        @Override
        public void quadTo(double controlX, double controlY, double x, double y) {
            path.quadTo(controlX, controlY, x, y);
        }

        @Override
        public void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x,
                            double y) {
            path.curveTo(control1X, control1Y, control2X, control2Y, x, y);
        }

        @Override
        public void closePath() {
            path.closePath();
        }
    }

    /**
     * Sums up vertical distances along the control points, which is at least the distance along the curves. Cubic
     * curves count several times, because finding a crossing takes several steps.
     */
    private static final class TravelSink implements PathSink {

        private static final int CUBIC_WORKLOAD = 4;

        private double distance;
        private double startY;
        private double y;

        @Override
        public void moveTo(double x, double y) {
            startY = y;
            this.y = y;
        }

        @Override
        public void lineTo(double x, double y) {
            distance += Math.abs(y - this.y);
            this.y = y;
        }

        @Override
        public void quadTo(double controlX, double controlY, double x, double y) {
            distance += Math.abs(controlY - this.y) + Math.abs(y - controlY);
            this.y = y;
        }

        @Override
        public void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x,
                            double y) {
            distance += CUBIC_WORKLOAD
                    * (Math.abs(control1Y - this.y) + Math.abs(control2Y - control1Y) + Math.abs(y - control2Y));
            this.y = y;
        }

        @Override
        public void closePath() {
            distance += Math.abs(startY - y);
        }
    }
}
