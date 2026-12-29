package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Deltas for the points of a glyph and the region of the design space to which they apply. The deltas stay packed until
 * they are requested, because only some regions matter at a position. Instances are immutable.
 */
final class TupleVariation {

    private final TupleRegion region;
    private final FontReader data;
    private final String name;
    private final int pointCount;
    private final Optional<PointNumbers> sharedPoints;

    /**
     * @param data         the serialized data of this variation
     * @param name         description of the data for error messages
     * @param sharedPoints points of the deltas, or empty if the data begins with their numbers
     */
    TupleVariation(TupleRegion region, FontReader data, String name, int pointCount,
                   Optional<PointNumbers> sharedPoints) {
        this.region = region;
        this.data = data;
        this.name = name;
        this.pointCount = pointCount;
        this.sharedPoints = sharedPoints;
    }

    TupleRegion region() {
        return region;
    }

    /**
     * Unpacks the explicit deltas, which takes as much memory as there are points with deltas. This happens again on
     * every call. {@link GlyphDeltas#infer} adds the deltas of the other points, and {@link GlyphDeltas#sum} combines
     * several variations.
     *
     * @throws FontFormatException if the point numbers of this variation or its deltas are malformed. Other variations
     *                             of the glyph can still be valid.
     */
    PointDeltas deltas() throws FontFormatException {
        return deltas(VariationBudget.unlimited());
    }

    /** Unpacks the explicit deltas like {@link #deltas()}, if there is a budget for all of them. */
    PointDeltas deltas(VariationBudget budget) throws FontFormatException {
        FontReader reader = data.sliceFrom(0, name);
        PointNumbers points = sharedPoints.isPresent() ? sharedPoints.get() : PointNumbers.read(reader, pointCount);
        budget.use(points.count()); // Repeated points count each time.
        return PointDeltas.read(reader, points); // Data after the deltas is ignored as padding.
    }
}
