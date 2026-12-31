package com.zergatul.font.ttf;

import java.awt.geom.Path2D;
import java.util.Optional;

/**
 * Everything that a glyph draws, in font units, or in pixels if it is hinted. For a glyph in color, this is the shape
 * of all layers together, which is unrelated to its own outline.
 *
 * @param scale      pixels per unit of the path and the bounds
 * @param isHinted   whether this is a hinted outline, which is never the case for color layers
 * @param bounds     empty if the shape has no area. With one bit per pixel, this is the box around the filled pixels.
 * @param pixels     mask relative to the origin if only its pixels matter and not the path, which is the case with one
 *                   bit per pixel
 * @param complexity effort of reading the outlines, see {@link ColorGlyph#complexity}
 * @param workload   effort of drawing the glyph once, see {@link GlyphRender#workload}
 */
record GlyphShape(Path2D path, double scale, boolean isHinted, int pointCount, Optional<OutlineBounds> bounds,
                  Optional<CoverageMask> pixels, int complexity, double workload) {

    /** Largest number of points that are painted as a line, which happens on the event thread. */
    private static final int MAX_PAINTED_POINTS = 100_000;

    /** Steps for reading one point or component of a layer again, which happens whenever the glyph is drawn. */
    private static final int READING_WORKLOAD = 64;

    /** Steps for blending one pixel of a layer. */
    private static final int BLENDING_WORKLOAD = 8;

    static GlyphShape of(FaceOutline outline, double scale, int samplesPerAxis) {
        Optional<OutlineBounds> bounds = outline.bounds().filter(OutlineBounds::hasArea);
        return new GlyphShape(
                GlyphRender.path(outline), scale, false, outline.pointCount(), bounds, Optional.empty(),
                ColorGlyph.complexity(outline),
                bounds.map(box -> GlyphRender.workload(outline, box, scale, samplesPerAxis)).orElse(0.0));
    }

    /** Describes a hinted glyph by its outline, also if it will be drawn with one bit per pixel. */
    static GlyphShape of(HintedGlyph glyph, int samplesPerAxis) {
        Optional<OutlineBounds> bounds = glyph.bounds();
        return new GlyphShape(
                GlyphRender.path(glyph), 1, true, glyph.pointCount(), bounds.filter(OutlineBounds::hasArea),
                Optional.empty(), 1 + glyph.pointCount(),
                bounds.map(box -> GlyphRender.workload(glyph, box, 1, samplesPerAxis)).orElse(0.0));
    }

    /**
     * Returns the same shape with the pixels that it fills. Their box can be larger than that of the outline, because
     * even a line without area can fill pixels, or smaller, because thin parts can miss all of their centers.
     *
     * @param mask of the hinted glyph with one bit per pixel, or null if there is nothing to draw
     */
    GlyphShape withPixels(CoverageMask mask) {
        CoverageMask pixels = mask == null ? CoverageMask.EMPTY : mask;
        int left = Integer.MAX_VALUE;
        int top = Integer.MAX_VALUE;
        int right = Integer.MIN_VALUE;
        int bottom = Integer.MIN_VALUE;
        for (int row = 0; row < pixels.height(); row++) {
            for (int column = 0; column < pixels.width(); column++) {
                if (pixels.coverage()[row * pixels.width() + column] != 0) {
                    left = Math.min(left, pixels.left() + column);
                    top = Math.min(top, pixels.top() + row);
                    right = Math.max(right, pixels.left() + column + 1);
                    bottom = Math.max(bottom, pixels.top() + row + 1);
                }
            }
        }
        Optional<OutlineBounds> box = left > right
                ? Optional.empty() : Optional.of(new OutlineBounds(left, -bottom, right, -top));
        return new GlyphShape(path, scale, isHinted, pointCount, box, Optional.of(pixels), complexity, workload);
    }

    /**
     * Tells whether the shape covers a position.
     *
     * @param x distance from the glyph origin in pixels
     * @param y the same, positive up
     */
    boolean contains(double x, double y) {
        if (pixels.isEmpty()) {
            return path.contains(x / scale, y / scale);
        }
        CoverageMask mask = pixels.get();
        int column = (int) Math.floor(x) - mask.left();
        int row = (int) Math.floor(-y) - mask.top();
        return column >= 0 && column < mask.width() && row >= 0 && row < mask.height()
                && mask.coverage()[row * mask.width() + column] != 0;
    }

    /**
     * Combines the outlines of all layers.
     *
     * @throws FontFormatException if a layer is malformed, or if there are too many of them
     */
    static GlyphShape ofLayers(ColorGlyph glyph, double scale, int samplesPerAxis) throws FontFormatException {
        var builder = new Object() {
            private final Path2D path = new Path2D.Double(Path2D.WIND_NON_ZERO);
            private int pointCount;
            private OutlineBounds bounds;
            private int complexity;
            private double workload;

            private void add(FaceOutline outline) {
                GlyphShape layer = of(outline, scale, samplesPerAxis);
                path.append(layer.path, false);
                pointCount += layer.pointCount;
                complexity += layer.complexity;
                workload += layer.workload + (double) READING_WORKLOAD * layer.complexity;
                if (layer.bounds.isPresent()) {
                    OutlineBounds box = layer.bounds.get();
                    workload += BLENDING_WORKLOAD
                            * (scale * (box.xMax() - box.xMin()) + 2) * (scale * (box.yMax() - box.yMin()) + 2);
                    bounds = bounds == null ? box : new OutlineBounds(
                            Math.min(bounds.xMin(), box.xMin()), Math.min(bounds.yMin(), box.yMin()),
                            Math.max(bounds.xMax(), box.xMax()), Math.max(bounds.yMax(), box.yMax()));
                }
            }
        };
        glyph.readOutlines((_, outline) -> builder.add(outline));
        return new GlyphShape(builder.path, scale, false, builder.pointCount, Optional.ofNullable(builder.bounds),
                Optional.empty(), builder.complexity, builder.workload);
    }

    /** Tells whether the contours can be painted without blocking the window. */
    boolean isPaintable() {
        return pointCount <= MAX_PAINTED_POINTS;
    }
}
