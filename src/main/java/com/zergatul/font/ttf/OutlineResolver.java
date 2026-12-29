package com.zergatul.font.ttf;

import java.util.Arrays;
import java.util.Optional;

/**
 * Combines the components of a glyph into one outline. An instance resolves a single glyph.
 *
 * <p>In a variable font, the deltas of every glyph apply before anything else. Those of a simple glyph move its points,
 * and those of a composite glyph change the offsets of its components, but never their matrices. A component that is
 * attached to a point has no offset, so its deltas in the composite glyph are ignored, as the specification requires.
 * It still follows the points on both sides, which can vary.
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

    /** Provides how far the points or components of a glyph move from their default positions. */
    @FunctionalInterface
    interface DeltaSource {

        /** Returns empty at the default position, where no delta arrays are needed. */
        Optional<GlyphDeltas> deltas(int glyphId, Glyph glyph) throws FontFormatException;
    }

    private final GlyfTable glyf;
    private final DeltaSource source;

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

    private OutlineResolver(GlyfTable glyf, DeltaSource source) {
        this.glyf = glyf;
        this.source = source;
    }

    /**
     * Reads a glyph and everything it refers to at the default position.
     *
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    static GlyphOutline resolve(GlyfTable glyf, int glyphId) throws FontFormatException {
        return resolve(glyf, glyphId, glyf.glyph(glyphId), (_, _) -> Optional.empty());
    }

    /**
     * Reads everything that a glyph refers to.
     *
     * @param glyph  description of this glyph
     * @param source deltas for this glyph and all others, which are requested again for every reference to them
     */
    static GlyphOutline resolve(GlyfTable glyf, int glyphId, Glyph glyph, DeltaSource source)
            throws FontFormatException {
        OutlineResolver resolver = new OutlineResolver(glyf, source);
        int metricsGlyphId = resolver.append(glyphId, glyph);
        return new GlyphOutline(
                Arrays.copyOf(resolver.contourEnds, resolver.contourCount),
                Arrays.copyOf(resolver.onCurve, resolver.pointCount),
                Arrays.copyOf(resolver.xs, resolver.pointCount),
                Arrays.copyOf(resolver.ys, resolver.pointCount),
                resolver.overlap, metricsGlyphId, resolver.componentCount);
    }

    /** Appends the outline of a glyph and returns the ID of the glyph that provides its metrics. */
    private int append(int glyphId, Glyph glyph) throws FontFormatException {
        return switch (glyph) {
            case Glyph.Empty _ -> glyphId;
            case SimpleGlyph simple -> {
                if (simple.contourCount() > 0) {
                    appendContours(glyphId, simple);
                }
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
        Optional<GlyphDeltas> deltas = source.deltas(glyphId, glyph);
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
            if (deltas.isPresent()) {
                xs[firstPoint + i] += deltas.get().x(i);
                ys[firstPoint + i] += deltas.get().y(i);
            }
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
        Optional<GlyphDeltas> deltas = source.deltas(glyphId, glyph);
        path[depth++] = glyphId;

        int parentStart = pointCount;
        int metricsGlyphId = glyphId;
        for (int i = 0; i < glyph.components().size(); i++) {
            CompositeGlyph.Component component = glyph.components().get(i);
            int childStart = pointCount;
            int childMetricsGlyphId = append(component.glyphId(), glyf.glyph(component.glyphId()));
            place(glyphId, i, component, deltas, parentStart, childStart);
            if (component.useMyMetrics()) {
                metricsGlyphId = childMetricsGlyphId; // The last such component wins.
            }
        }
        overlap |= glyph.overlap();
        depth--;
        return metricsGlyphId;
    }

    /** Transforms and moves the points of a component, which are the last ones appended. */
    private void place(int glyphId, int index, CompositeGlyph.Component component, Optional<GlyphDeltas> deltas,
                       int parentStart, int childStart) throws FontFormatException {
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
                double x = offset.x();
                double y = offset.y();
                if (deltas.isPresent()) {
                    x += deltas.get().x(index);
                    y += deltas.get().y(index);
                }
                dx = offset.scaled() ? component.transformX(x, y) : x;
                dy = offset.scaled() ? component.transformY(x, y) : y;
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
