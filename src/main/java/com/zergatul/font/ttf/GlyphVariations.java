package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Variations of a single glyph from the {@code gvar} table.
 *
 * <p>The numbers of the points depend on the {@linkplain Glyph type of the glyph}. Those of a simple glyph are the
 * points of its contours. A composite glyph has one for each of its components instead, whose deltas move the component
 * as a whole. The points of the components vary with their own glyphs and do not count here. An empty glyph has none.
 * In every case, the {@link #PHANTOM_POINTS} follow, whose x or y coordinates are the metrics of the glyph: left and
 * right for the horizontal ones, and top and bottom for the vertical ones.
 *
 * @param pointCount number of points including the phantom points
 * @param tuples     the variations for different regions of the design space in the order of the font. All of them
 *                   count at the same time, and there are none if the glyph does not vary.
 */
record GlyphVariations(int pointCount, List<TupleVariation> tuples) {

    /** Number of points for the metrics, which are the last ones of every glyph. */
    static final int PHANTOM_POINTS = 4;

    private static final int SHARED_POINT_NUMBERS = 0x8000;
    private static final int COUNT_MASK = 0x0FFF;

    private static final int EMBEDDED_PEAK_TUPLE = 0x8000;
    private static final int INTERMEDIATE_REGION = 0x4000;
    private static final int PRIVATE_POINT_NUMBERS = 0x2000;
    private static final int TUPLE_INDEX_MASK = 0x0FFF;

    GlyphVariations {
        tuples = List.copyOf(tuples);
    }

    /** Returns the number of points that variations of the glyph refer to, including the phantom points. */
    static int pointCount(Glyph glyph) {
        return PHANTOM_POINTS + switch (glyph) {
            case Glyph.Empty _ -> 0;
            case SimpleGlyph simple -> simple.pointCount();
            case CompositeGlyph composite -> composite.components().size();
        };
    }

    /**
     * Reads the headers of all variations and the point numbers that they share. Reserved flags are ignored.
     *
     * @param data         reader with nothing but the variations of the glyph, positioned at its start
     * @param name         description of the data for error messages
     * @param sharedTuples peaks that several glyphs use, with coordinates for all axes
     * @param budget       pays for the headers and the shared point numbers, whether or not a variation applies
     */
    static GlyphVariations read(FontReader data, String name, int pointCount, int axisCount, short[] sharedTuples,
                                VariationBudget budget) throws FontFormatException {
        int packedCount = data.readUInt16();
        int count = packedCount & COUNT_MASK;
        int serializedOffset = data.readUInt16();
        if (count == 0) {
            return new GlyphVariations(pointCount, List.of());
        }
        // Even the smallest tuple header has a size and an index. Keep variable-length coordinates out of the
        // serialized data as well, so a malformed header cannot read or allocate beyond the header block.
        if (serializedOffset < data.position() + 4 * count) {
            throw data.error(2, "offset " + serializedOffset + " of the serialized data is inside the header");
        }
        FontReader headers = data.slice(0, serializedOffset, name);
        headers.seek(data.position());
        budget.use(serializedOffset + (long) count * VariationBudget.STEPS_PER_VARIATION);
        FontReader serialized = data.sliceFrom(serializedOffset, name);
        Optional<PointNumbers> sharedPoints = (packedCount & SHARED_POINT_NUMBERS) == 0
                ? Optional.empty() : Optional.of(PointNumbers.read(serialized, pointCount));
        if (sharedPoints.isPresent()) {
            budget.use(sharedPoints.get().count());
        }
        List<TupleVariation> tuples = new ArrayList<>(); // The count is not reliable yet.
        for (int i = 0; i < count; i++) {
            int position = headers.position();
            int size = headers.readUInt16();
            int index = headers.readUInt16();
            TupleRegion region = readRegion(headers, index, axisCount, sharedTuples);
            boolean hasPrivatePoints = (index & PRIVATE_POINT_NUMBERS) != 0;
            if (!hasPrivatePoints && sharedPoints.isEmpty()) {
                // Some programs use all points then, and others none.
                throw data.error(position, "tuple variation " + i + " uses shared point numbers, but there are none");
            }
            String tupleName = name + ", tuple variation " + i;
            tuples.add(new TupleVariation(region, serialized.readSlice(size, tupleName), tupleName, pointCount,
                    hasPrivatePoints ? Optional.empty() : sharedPoints));
        }
        return new GlyphVariations(pointCount, tuples);
    }

    /** Reads the rest of a tuple variation header from a reader positioned after its index. */
    private static TupleRegion readRegion(FontReader data, int index, int axisCount, short[] sharedTuples)
            throws FontFormatException {
        short[] peaks = sharedTuples;
        int peakOffset = 0;
        if ((index & EMBEDDED_PEAK_TUPLE) != 0) {
            peaks = TupleRegion.readCoordinates(data, axisCount);
        } else {
            peakOffset = (index & TUPLE_INDEX_MASK) * axisCount;
            if (peakOffset >= sharedTuples.length) {
                throw data.error(data.position() - 2, "shared tuple " + (index & TUPLE_INDEX_MASK)
                        + " does not exist, there are " + sharedTuples.length / axisCount);
            }
        }
        return new TupleRegion(axisCount, peaks, peakOffset, (index & INTERMEDIATE_REGION) == 0
                ? Optional.empty() : Optional.of(TupleRegion.readCoordinates(data, 2 * axisCount)));
    }
}
