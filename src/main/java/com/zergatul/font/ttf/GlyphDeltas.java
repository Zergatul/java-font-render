package com.zergatul.font.ttf;

/**
 * Deltas for every point of a glyph in font units. They are either those of a single {@link TupleVariation} before the
 * scalar of its region applies, or the {@linkplain #sum sum} of all variations at a position in the design space.
 * Instances are immutable.
 *
 * <p>Explicit deltas are those of the font. In a simple glyph, the others are inferred from the closest points of the
 * same contour that have explicit deltas, so they can be fractional, and they are not rounded. If a contour has no such
 * point, its deltas are 0. The same applies to components of composite glyphs and to phantom points, because they do
 * not belong to a contour.
 */
final class GlyphDeltas {

    private final double[] xs;
    private final double[] ys;

    /** Creates deltas of 0 for all points. */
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
        GlyphDeltas deltas = zero(glyph);
        deltas.add(glyph, explicit, 1);
        return deltas;
    }

    /** Returns the deltas of a glyph that does not vary. */
    static GlyphDeltas zero(Glyph glyph) {
        return new GlyphDeltas(GlyphVariations.pointCount(glyph));
    }

    static void checkPointCount(Glyph glyph, int expectedPointCount) {
        int count = GlyphVariations.pointCount(glyph);
        if (expectedPointCount != count) {
            throw new IllegalArgumentException("The deltas are for " + expectedPointCount
                    + " points, but the glyph has " + count + " including the phantom points");
        }
    }

    /**
     * Adds up the deltas of all variations that apply at a position in the design space, each multiplied by the scalar
     * of its region. As the specification requires, missing ones are inferred separately for each variation and always
     * from the default outline. Nothing is rounded.
     *
     * <p>Variations whose scalar is 0 stay packed, so they can also be malformed. The others are unpacked one after
     * another and not kept. This takes time in proportion to the number of variations and of the points in the contours
     * that they affect, but memory only for two numbers per point and the explicit deltas of one variation.
     *
     * <p>Like {@link TupleRegion#scalar}, this has no exception for the default position, where regions without any
     * peak would apply. See {@link GvarTable#deltas} for that.
     *
     * @param variations  those of the same glyph
     * @param coordinates coordinates for the axes of the font
     * @throws FontFormatException      if a variation that applies is malformed
     * @throws IllegalArgumentException if the variations are for another number of points or axes
     */
    static GlyphDeltas sum(Glyph glyph, GlyphVariations variations, NormalizedCoordinates coordinates)
            throws FontFormatException {
        return sum(glyph, variations, coordinates, VariationBudget.unlimited());
    }

    /**
     * Adds up the deltas like {@link #sum(Glyph, GlyphVariations, NormalizedCoordinates)}, if there is a budget for all
     * variations.
     */
    static GlyphDeltas sum(Glyph glyph, GlyphVariations variations, NormalizedCoordinates coordinates,
                           VariationBudget budget) throws FontFormatException {
        checkPointCount(glyph, variations.pointCount());
        GlyphDeltas sum = zero(glyph);
        for (TupleVariation tuple : variations.tuples()) {
            budget.use(coordinates.axisCount());
            double scalar = tuple.region().scalar(coordinates);
            if (scalar != 0) {
                budget.use(variations.pointCount());
                sum.add(glyph, tuple.deltas(budget), scalar);
            }
        }
        return sum;
    }

    /** Only called before the instance is returned to anyone. */
    private void add(Glyph glyph, PointDeltas explicit, double scalar) {
        checkPointCount(glyph, explicit.pointCount());
        for (int i = 0; i < explicit.size(); i++) {
            xs[explicit.point(i)] += scalar * explicit.x(i);
            ys[explicit.point(i)] += scalar * explicit.y(i);
        }
        if (glyph instanceof SimpleGlyph simple) {
            addInferred(simple, explicit, scalar);
        }
    }

    private void addInferred(SimpleGlyph glyph, PointDeltas explicit, double scalar) {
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
                addBetween(glyph, start, end, explicit, i, i + 1 < next ? i + 1 : first, scalar);
            }
            start = end + 1;
            first = next;
        }
    }

    /** Infers the deltas after one point with explicit deltas and before the next one, in the order of the contour. */
    private void addBetween(SimpleGlyph glyph, int start, int end, PointDeltas explicit, int before, int after,
                            double scalar) {
        int from = explicit.point(before);
        int to = explicit.point(after);
        for (int i = from == end ? start : from + 1; i != to; i = i == end ? start : i + 1) {
            xs[i] += scalar * infer(glyph.x(i), glyph.x(from), explicit.x(before), glyph.x(to), explicit.x(after));
            ys[i] += scalar * infer(glyph.y(i), glyph.y(from), explicit.y(before), glyph.y(to), explicit.y(after));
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

    /** Returns the horizontal delta of the first phantom point, which is the origin of the glyph. */
    double leftSideX() {
        return xs[xs.length - GlyphVariations.PHANTOM_POINTS];
    }

    /** Returns the horizontal delta of the second phantom point, which is at the end of the advance width. */
    double rightSideX() {
        return xs[xs.length - GlyphVariations.PHANTOM_POINTS + 1];
    }
}
