package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Combines the components of a glyph into one outline. An instance resolves a single glyph.
 *
 * <p>Components are appended one after another, each being transformed and moved in place once it is complete.
 * Glyphs are read again for every reference to them, so limits apply to the total number of components and points.
 *
 * <p>Components can only be attached to points of contours. The phantom points numbered after them depend on
 * metrics and are not supported.
 */
final class OutlineResolver {

    /** Maximum number of composite glyphs nested in each other. */
    static final int MAX_DEPTH = 64;

    /** Maximum number of points in an outline, all of which have numbers that fit into 16 bits. */
    static final int MAX_POINTS = 65536;

    private final GlyfTable glyf;

    private final int[] path = new int[MAX_DEPTH]; // composite glyphs being resolved, from the outermost
    private int depth;
    private int componentCount;

    private int[] contourEnds = new int[0];
    private int contourCount;
    private boolean[] onCurve = new boolean[0];
    private double[] xs = new double[0];
    private double[] ys = new double[0];
    private int pointCount;
    private boolean overlap;

    private OutlineResolver(GlyfTable glyf) {
        this.glyf = glyf;
    }

    /**
     * Reads a glyph and everything it refers to.
     *
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    static GlyphOutline resolve(GlyfTable glyf, int glyphId) throws FontFormatException {
        OutlineResolver resolver = new OutlineResolver(glyf);
        int metricsGlyphId = resolver.append(glyphId);
        return new GlyphOutline(
                Arrays.copyOf(resolver.contourEnds, resolver.contourCount),
                Arrays.copyOf(resolver.onCurve, resolver.pointCount),
                Arrays.copyOf(resolver.xs, resolver.pointCount),
                Arrays.copyOf(resolver.ys, resolver.pointCount),
                resolver.overlap, metricsGlyphId, resolver.componentCount);
    }

    /** Appends the outline of a glyph and returns the ID of the glyph that provides its metrics. */
    private int append(int glyphId) throws FontFormatException {
        return switch (glyf.glyph(glyphId)) {
            case Glyph.Empty _ -> glyphId;
            case SimpleGlyph simple -> {
                appendContours(glyphId, simple);
                yield glyphId;
            }
            case CompositeGlyph composite -> appendComponents(glyphId, composite);
        };
    }

    private void appendContours(int glyphId, SimpleGlyph glyph) throws FontFormatException {
        int firstPoint = pointCount;
        int newPointCount = firstPoint + glyph.pointCount();
        if (newPointCount > MAX_POINTS) {
            throw error(glyphId, "outline exceeds " + MAX_POINTS + " points");
        }
        if (newPointCount > onCurve.length) {
            int capacity = Math.max(newPointCount, onCurve.length * 2);
            onCurve = Arrays.copyOf(onCurve, capacity);
            xs = Arrays.copyOf(xs, capacity);
            ys = Arrays.copyOf(ys, capacity);
        }
        for (int i = 0; i < glyph.pointCount(); i++) {
            onCurve[firstPoint + i] = glyph.onCurve(i);
            xs[firstPoint + i] = glyph.x(i);
            ys[firstPoint + i] = glyph.y(i);
        }
        pointCount = newPointCount;

        int newContourCount = contourCount + glyph.contourCount();
        if (newContourCount > contourEnds.length) {
            contourEnds = Arrays.copyOf(contourEnds, Math.max(newContourCount, contourEnds.length * 2));
        }
        for (int i = 0; i < glyph.contourCount(); i++) {
            contourEnds[contourCount + i] = firstPoint + glyph.contourEnd(i);
        }
        contourCount = newContourCount;
        overlap |= glyph.overlap();
    }

    private int appendComponents(int glyphId, CompositeGlyph glyph) throws FontFormatException {
        // Only glyphs on the current path form a cycle. Other glyphs can be used any number of times.
        for (int i = 0; i < depth; i++) {
            if (path[i] == glyphId) {
                throw error(glyphId, "glyph is a component of itself");
            }
        }
        if (depth == MAX_DEPTH) {
            throw error(glyphId, "composite glyphs are nested more than " + MAX_DEPTH + " levels deep");
        }
        // Count the whole list before descending. Otherwise each level can hold thousands of
        // uncounted siblings while we follow its first component.
        componentCount += glyph.components().size();
        if (componentCount > CompositeGlyph.MAX_COMPONENTS) {
            throw error(glyphId, "outline exceeds " + CompositeGlyph.MAX_COMPONENTS + " components in total");
        }
        path[depth++] = glyphId;

        int parentStart = pointCount;
        int metricsGlyphId = glyphId;
        for (int i = 0; i < glyph.components().size(); i++) {
            CompositeGlyph.Component component = glyph.components().get(i);
            int childStart = pointCount;
            int childMetricsGlyphId = append(component.glyphId());
            place(glyphId, i, component, parentStart, childStart);
            if (component.useMyMetrics()) {
                metricsGlyphId = childMetricsGlyphId; // The last such component wins.
            }
        }
        overlap |= glyph.overlap();
        depth--;
        return metricsGlyphId;
    }

    /** Transforms and moves the points of a component, which are the last ones appended. */
    private void place(int glyphId, int index, CompositeGlyph.Component component, int parentStart, int childStart)
            throws FontFormatException {
        for (int i = childStart; i < pointCount; i++) {
            double x = xs[i];
            double y = ys[i];
            xs[i] = component.transformX(x, y);
            ys[i] = component.transformY(x, y);
        }

        double dx;
        double dy;
        switch (component.placement()) {
            case CompositeGlyph.Placement.Offset offset -> {
                dx = offset.scaled() ? component.transformX(offset.x(), offset.y()) : offset.x();
                dy = offset.scaled() ? component.transformY(offset.x(), offset.y()) : offset.y();
            }
            case CompositeGlyph.Placement.PointMatch match -> {
                checkPoint(glyphId, index, "preceding", match.parentPoint(), childStart - parentStart);
                checkPoint(glyphId, index, "its own", match.childPoint(), pointCount - childStart);
                int parentPoint = parentStart + match.parentPoint();
                int childPoint = childStart + match.childPoint();
                dx = xs[parentPoint] - xs[childPoint];
                dy = ys[parentPoint] - ys[childPoint];
            }
        }
        for (int i = childStart; i < pointCount; i++) {
            xs[i] += dx;
            ys[i] += dy;
        }
    }

    private static void checkPoint(int glyphId, int index, String owner, int point, int count)
            throws FontFormatException {
        if (point >= count) {
            throw error(glyphId, "component " + index + " is attached by " + owner + " point " + point
                    + ", but there are only " + count + " such points and phantom points are not supported");
        }
    }

    private static FontFormatException error(int glyphId, String message) {
        return new FontFormatException("glyph " + glyphId + ": " + message);
    }
}
