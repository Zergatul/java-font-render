package com.zergatul.font.ttf;

/**
 * Deltas of a {@link TupleVariation} for every point of a glyph, in font units and before the scalar of the region
 * applies. Instances are immutable.
 *
 * <p>Explicit deltas are those of the font. In a simple glyph, the others are inferred from the closest points of the
 * same contour that have explicit deltas, so they can be fractional, and they are not rounded. If a contour has no such
 * point, its deltas are 0. The same applies to components of composite glyphs and to phantom points, because they do
 * not belong to a contour.
 */
final class GlyphDeltas {

    private final double[] xs;
    private final double[] ys;

    private GlyphDeltas(int pointCount) {
        xs = new double[pointCount];
        ys = new double[pointCount];
    }

    /**
     * Infers the missing deltas from the default outline. This takes time and memory in proportion to the number of
     * points, no matter how few of them have explicit deltas, and nothing is cached.
     *
     * @param explicit deltas for the same glyph, which stay as they are
     * @throws IllegalArgumentException if the deltas are for another number of points
     */
    static GlyphDeltas infer(Glyph glyph, PointDeltas explicit) {
        int pointCount = GlyphVariations.pointCount(glyph);
        if (explicit.pointCount() != pointCount) {
            throw new IllegalArgumentException("The deltas are for " + explicit.pointCount()
                    + " points, but the glyph has " + pointCount + " including the phantom points");
        }
        GlyphDeltas deltas = new GlyphDeltas(pointCount);
        for (int i = 0; i < explicit.size(); i++) {
            deltas.xs[explicit.point(i)] = explicit.x(i);
            deltas.ys[explicit.point(i)] = explicit.y(i);
        }
        if (glyph instanceof SimpleGlyph simple) {
            deltas.inferContours(simple, explicit);
        }
        return deltas;
    }

    private void inferContours(SimpleGlyph glyph, PointDeltas explicit) {
        int start = 0;
        int first = 0; // index of the first explicit deltas that are not before the contour
        for (int contour = 0; contour < glyph.contourCount(); contour++) {
            int end = glyph.contourEnd(contour);
            int next = first;
            while (next < explicit.size() && explicit.point(next) <= end) {
                next++;
            }
            for (int i = first; i < next; i++) {
                // The last one is followed by the first one, which can be the same.
                inferBetween(glyph, start, end, explicit, i, i + 1 < next ? i + 1 : first);
            }
            start = end + 1;
            first = next;
        }
    }

    /** Infers the deltas after one point with explicit deltas and before the next one, in the order of the contour. */
    private void inferBetween(SimpleGlyph glyph, int start, int end, PointDeltas explicit, int before, int after) {
        int from = explicit.point(before);
        int to = explicit.point(after);
        for (int i = from == end ? start : from + 1; i != to; i = i == end ? start : i + 1) {
            xs[i] = infer(glyph.x(i), glyph.x(from), explicit.x(before), glyph.x(to), explicit.x(after));
            ys[i] = infer(glyph.y(i), glyph.y(from), explicit.y(before), glyph.y(to), explicit.y(after));
        }
    }

    /**
     * Infers the delta at a coordinate from those at two others. The order of the two does not matter.
     *
     * <p>The arithmetic is exact up to the conversion of the numerator. Coordinates are sums of at most 2^16 numbers of
     * 16 bits, so they differ by less than 2^31. Deltas are sums of less than 2^15 such numbers, which is less than
     * 2^30. The numerator is a weighted sum of the deltas whose weights add up to the denominator, so it is less than
     * 2^61. Up to 2^53, which is far more than usual outlines need, only the division rounds.
     */
    private static double infer(long coordinate, long coordinate1, long delta1, long coordinate2, long delta2) {
        if (delta1 == delta2) {
            return delta1;
        }
        if (coordinate1 == coordinate2) {
            return 0; // It is unclear which one applies, so the specification uses neither.
        }
        if (coordinate1 > coordinate2) {
            return infer(coordinate, coordinate2, delta2, coordinate1, delta1);
        }
        if (coordinate <= coordinate1) {
            return delta1;
        }
        if (coordinate >= coordinate2) {
            return delta2;
        }
        long numerator = delta1 * (coordinate2 - coordinate) + delta2 * (coordinate - coordinate1);
        return (double) numerator / (coordinate2 - coordinate1);
    }

    /** Returns the number of points including the phantom points. */
    int pointCount() {
        return xs.length;
    }

    /** Returns the horizontal delta of a point. */
    double x(int point) {
        return xs[point];
    }

    /** Returns the vertical delta of a point. */
    double y(int point) {
        return ys[point];
    }
}
