package com.zergatul.font.ttf;

import java.awt.geom.Path2D;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Rasterized glyph and the exact geometry it was made from, ready to be painted.
 *
 * <p>All positions are in canvas pixels, the coordinate system of {@link PlacedMask}. The overlays use the same scale
 * and resolved origin as the rasterizer, so they stay aligned with the mask.
 *
 * @param scale   pixels per font unit
 * @param path    contours in font units with y pointing up
 * @param problem reason why there is no mask although the glyph can have one
 */
record GlyphRender(
        GlyphData glyph, RenderSettings settings, double scale, GlyphPosition position, PlacedMask placed,
        Path2D path, Optional<String> problem) {

    /**
     * Limit on {@link #workload}, which keeps rendering well below a second. The rasterizer cannot be interrupted.
     */
    static final double MAX_WORKLOAD = 3e8;

    /** Largest number of pixels in a mask. The rasterizer itself allows more than is useful on a screen. */
    static final int MAX_PIXELS = 1 << 24;

    static GlyphRender create(GlyphData glyph, int unitsPerEm, RenderSettings settings) {
        double scale = (double) settings.pixelsPerEm() / unitsPerEm;
        GlyphPosition position = settings.position();
        PlacedMask placed = position.place(CoverageMask.EMPTY);
        Optional<String> problem = checkWorkload(glyph, scale, settings.samplesPerAxis());
        if (problem.isEmpty()) {
            try {
                Rasterizer rasterizer = new SupersamplingRasterizer(settings.samplesPerAxis());
                placed = rasterizer.rasterizeAt(glyph.outline(), scale, position);
            } catch (IllegalArgumentException e) {
                problem = Optional.of(e.getMessage() + ".");
            }
        }
        PathBuilder path = new PathBuilder();
        glyph.outline().traceTo(path);
        return new GlyphRender(glyph, settings, scale, position, placed, path.path, problem);
    }

    private static Optional<String> checkWorkload(GlyphData glyph, double scale, int samplesPerAxis) {
        if (glyph.bounds().isEmpty()) {
            return Optional.empty();
        }
        OutlineBounds bounds = glyph.bounds().get();
        double width = scale * (bounds.xMax() - bounds.xMin()) + 2;
        double height = scale * (bounds.yMax() - bounds.yMin()) + 2;
        if (width * height > MAX_PIXELS) {
            return Optional.of("The glyph covers too many pixels. Reduce the size.");
        }
        if (workload(glyph.outline(), width, height, scale, samplesPerAxis) > MAX_WORKLOAD) {
            return Optional.of("Rendering would take too long. Reduce the size or the samples.");
        }
        return Optional.empty();
    }

    /** Estimates the number of steps for visiting all samples and all intersections of the outline with their rows. */
    private static double workload(
            GlyphOutline outline, double width, double height, double scale, int samplesPerAxis) {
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

    /** Returns the coverage of any canvas pixel, or empty if the glyph was not rendered. */
    OptionalInt coverageAt(int x, int y) {
        if (problem.isPresent()) {
            return OptionalInt.empty();
        }
        CoverageMask mask = placed.mask();
        long column = (long) x - placed.left();
        long row = (long) y - placed.top();
        if (column < 0 || row < 0 || column >= mask.width() || row >= mask.height()) {
            return OptionalInt.of(0);
        }
        return OptionalInt.of(Byte.toUnsignedInt(mask.coverage()[(int) (row * mask.width() + column)]));
    }

    /**
     * Returns the canvas area to show when fitting the view, with the outline, the origin and the advance.
     * It does not depend on the position, so that changing it visibly moves the glyph.
     */
    OutlineBounds viewArea() {
        double advance = scale * glyph.metrics().map(GlyphMetrics::advanceWidth).orElse(0);
        double xMin = 0;
        double xMax = advance;
        double yMin = 0;
        double yMax = 0;
        if (glyph.bounds().isPresent()) {
            OutlineBounds bounds = glyph.bounds().get();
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
        public void closePath() {
            path.closePath();
        }
    }

    /** Sums up vertical distances along the control points, which is at least the distance along the curves. */
    private static final class TravelSink implements PathSink {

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
        public void closePath() {
            distance += Math.abs(startY - y);
        }
    }
}
