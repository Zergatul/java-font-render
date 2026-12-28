package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Contours of a glyph with all of its components combined.
 *
 * <p>Coordinates are unhinted and in font units. They can be fractional if a component is transformed.
 * Points keep their order from the font, and on-curve points implied between consecutive off-curve points
 * are not included. A glyph that draws nothing has no contours.
 */
final class GlyphOutline {

    private final int[] contourEnds;
    private final boolean[] onCurve;
    private final double[] xs;
    private final double[] ys;
    private final boolean overlap;
    private final int metricsGlyphId;
    private final int componentCount;

    /** Wraps the arrays without copying them. */
    GlyphOutline(
            int[] contourEnds, boolean[] onCurve, double[] xs, double[] ys, boolean overlap, int metricsGlyphId) {
        this(contourEnds, onCurve, xs, ys, overlap, metricsGlyphId, 0);
    }

    /** Wraps the arrays without copying them. */
    GlyphOutline(
            int[] contourEnds, boolean[] onCurve, double[] xs, double[] ys, boolean overlap, int metricsGlyphId,
            int componentCount) {
        this.contourEnds = contourEnds;
        this.onCurve = onCurve;
        this.xs = xs;
        this.ys = ys;
        this.overlap = overlap;
        this.metricsGlyphId = metricsGlyphId;
        this.componentCount = componentCount;
    }

    int contourCount() {
        return contourEnds.length;
    }

    /** Returns the number of the last point of a contour. The next contour starts at the following point. */
    int contourEnd(int contour) {
        return contourEnds[contour];
    }

    int pointCount() {
        return onCurve.length;
    }

    /** Tells whether the point is on the curve. Otherwise, it is a control point of a quadratic curve. */
    boolean onCurve(int point) {
        return onCurve[point];
    }

    double x(int point) {
        return xs[point];
    }

    double y(int point) {
        return ys[point];
    }

    /**
     * Tells whether the font declares that contours could overlap, either for the glyph or for any glyph it is
     * assembled from. Fonts are not required to declare it.
     */
    boolean overlap() {
        return overlap;
    }

    /**
     * Returns the glyph whose horizontal metrics apply to this outline. It differs from the requested glyph if a
     * component provides the metrics, and is the innermost such component if they are nested. Its metrics apply
     * as they are, regardless of how the component is transformed or moved.
     */
    int metricsGlyphId() {
        return metricsGlyphId;
    }

    /** Returns the number of components that were combined at all levels, including those without any points. */
    int componentCount() {
        return componentCount;
    }

    /**
     * Calculates the smallest box around the paths passed by {@link #traceTo}, without any rounding to pixels.
     * Contours that enclose no area count too, even single points. The result is empty only if there are no contours.
     */
    Optional<OutlineBounds> bounds() {
        BoundsSink sink = new BoundsSink();
        traceTo(sink);
        return sink.bounds();
    }

    /**
     * Passes every contour to the sink as one closed path, in the original order and direction.
     *
     * <p>A path starts at the first point of its contour if that point is on the curve, otherwise at the last point
     * if that one is. If both are off the curve, it starts at the point implied halfway between them, even if other
     * points of the contour are on the curve.
     *
     * <p>Nothing is simplified. Repeated points produce segments of zero length, and contours that enclose no area
     * are passed on as well. A lone on-curve point is a path without segments. A lone off-curve point is a curve
     * that starts and ends at its own control point.
     */
    void traceTo(PathSink sink) {
        int first = 0;
        for (int last : contourEnds) {
            traceContour(first, last, sink);
            first = last + 1;
        }
    }

    private void traceContour(int first, int last, PathSink sink) {
        double startX;
        double startY;
        int from = first; // Points from..to remain after the starting point.
        int to = last;
        if (onCurve[first]) {
            startX = xs[first];
            startY = ys[first];
            from++;
        } else if (onCurve[last]) {
            startX = xs[last];
            startY = ys[last];
            to--;
        } else {
            startX = middle(xs[last], xs[first]);
            startY = middle(ys[last], ys[first]);
        }
        sink.moveTo(startX, startY);

        int control = -1; // off-curve point whose curve has no end yet
        for (int i = from; i <= to; i++) {
            if (onCurve[i]) {
                if (control < 0) {
                    sink.lineTo(xs[i], ys[i]);
                } else {
                    sink.quadTo(xs[control], ys[control], xs[i], ys[i]);
                }
                control = -1;
            } else {
                if (control >= 0) {
                    sink.quadTo(xs[control], ys[control], middle(xs[control], xs[i]), middle(ys[control], ys[i]));
                }
                control = i;
            }
        }
        if (control >= 0) {
            sink.quadTo(xs[control], ys[control], startX, startY);
        }
        sink.closePath();
    }

    private static double middle(double a, double b) {
        return (a + b) / 2;
    }
}
