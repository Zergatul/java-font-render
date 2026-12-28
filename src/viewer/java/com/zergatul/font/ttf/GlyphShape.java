package com.zergatul.font.ttf;

import java.awt.geom.Path2D;
import java.util.Optional;

/**
 * Everything that a glyph draws, in font units. For a glyph in color, this is the shape of all layers together, which
 * is unrelated to its own outline.
 *
 * @param bounds     empty if the shape has no area
 * @param complexity effort of reading the outlines, see {@link ColorGlyph#complexity}
 * @param workload   effort of drawing the glyph once, see {@link GlyphRender#workload}
 */
record GlyphShape(Path2D path, int pointCount, Optional<OutlineBounds> bounds, int complexity, double workload) {

    /** Largest number of points that are painted as a line, which happens on the event thread. */
    private static final int MAX_PAINTED_POINTS = 100_000;

    /** Steps for reading one point or component of a layer again, which happens whenever the glyph is drawn. */
    private static final int READING_WORKLOAD = 64;

    /** Steps for blending one pixel of a layer. */
    private static final int BLENDING_WORKLOAD = 8;

    static GlyphShape of(GlyphOutline outline, double scale, int samplesPerAxis) {
        Optional<OutlineBounds> bounds = outline.bounds().filter(OutlineBounds::hasArea);
        return new GlyphShape(
                GlyphRender.path(outline), outline.pointCount(), bounds, ColorGlyph.complexity(outline),
                bounds.map(box -> GlyphRender.workload(outline, box, scale, samplesPerAxis)).orElse(0.0));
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

            private void add(GlyphOutline outline) {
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
        return new GlyphShape(builder.path, builder.pointCount, Optional.ofNullable(builder.bounds),
                builder.complexity, builder.workload);
    }

    /** Tells whether the contours can be painted without blocking the window. */
    boolean isPaintable() {
        return pointCount <= MAX_PAINTED_POINTS;
    }
}
