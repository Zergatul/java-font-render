package com.zergatul.font.ttf;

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

    /** Wraps the arrays without copying them. */
    GlyphOutline(
            int[] contourEnds, boolean[] onCurve, double[] xs, double[] ys, boolean overlap, int metricsGlyphId) {
        this.contourEnds = contourEnds;
        this.onCurve = onCurve;
        this.xs = xs;
        this.ys = ys;
        this.overlap = overlap;
        this.metricsGlyphId = metricsGlyphId;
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
}
