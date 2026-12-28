package com.zergatul.font.ttf;

import java.util.function.IntUnaryOperator;

/**
 * Item variation store, as far as {@code CFF2} uses it. It defines regions of the design space, and lists of the
 * regions to which the deltas of a value apply. The deltas themselves are in the dictionaries and charstrings of the
 * font, so the ones that the store can contain for other tables are not read.
 *
 * <p>At each position in the design space, a region has a scalar, which is the factor for its deltas. Almost all of
 * them are 0 in the default instance, but some are not, such as that of a region whose peak is 0 for all axes.
 *
 * <p>The regions are checked up front. The lists are checked on every access, so a malformed one does not affect
 * others.
 */
final class ItemVariationStore {

    private static final int HEADER_LENGTH = 8;

    private final FontReader store;
    private final FontReader regions;
    private final int axisCount;
    private final int regionCount;
    private final int dataCount;
    private final RegionScalars defaultScalars;

    private ItemVariationStore(FontReader store, FontReader regions, int axisCount, int regionCount, int dataCount)
            throws FontFormatException {
        this.store = store;
        this.regions = regions;
        this.axisCount = axisCount;
        this.regionCount = regionCount;
        this.dataCount = dataCount;
        defaultScalars = calculateScalars(_ -> 0);
    }

    /** Reads the store from a reader positioned at its start, to which its offsets are relative. */
    static ItemVariationStore read(FontReader store) throws FontFormatException {
        int format = store.readUInt16();
        if (format != 1) {
            throw store.error(0, "unsupported format " + format);
        }
        long regionsOffset = store.readUInt32();
        int dataCount = store.readUInt16();
        store.skip(dataCount * 4L);
        if (regionsOffset < store.position()) {
            throw store.error(2, "offset " + regionsOffset + " of the variation regions is inside the header");
        }
        FontReader list = store.sliceFrom(regionsOffset, "variation regions");
        int axisCount = list.readUInt16();
        int regionCount = list.readUInt16();
        if (regionCount > 0x7FFF) {
            throw list.error(2, "invalid number of regions " + regionCount);
        }
        FontReader regions = list.readSlice(regionCount * (axisCount * 6L), "variation regions");
        return new ItemVariationStore(store, regions, axisCount, regionCount, dataCount);
    }

    /** Returns the number of axes for which regions are defined. It should match {@code fvar}, see {@link #scalars}. */
    int axisCount() {
        return axisCount;
    }

    int regionCount() {
        return regionCount;
    }

    /** Returns the number of lists of regions. */
    int dataCount() {
        return dataCount;
    }

    /**
     * Returns the regions to which consecutive deltas of a value apply.
     *
     * @param index number of the list, which is the operand of {@code vsindex}. Any value is accepted.
     * @throws FontFormatException if there is no such list, or if it is malformed
     */
    int[] regions(int index) throws FontFormatException {
        if (index < 0 || index >= dataCount) {
            throw store.error("variation data " + index + " does not exist, there are " + dataCount);
        }
        int position = HEADER_LENGTH + index * 4;
        long offset = store.slice(position, 4, "variation data offset").readUInt32();
        if (offset < HEADER_LENGTH + dataCount * 4L) { // It can be 0, which means that there is nothing to refer to.
            throw store.error(position, "variation data " + index + " has invalid offset " + offset);
        }
        FontReader data = store.sliceFrom(offset, "variation data " + index);
        data.skip(4); // The numbers of deltas have to be 0 in CFF2. If they are not, the deltas have no effect.
        int count = data.readUInt16();
        FontReader indexes = data.readSlice(count * 2L, "region indexes of variation data " + index);
        int[] regions = new int[count];
        for (int i = 0; i < count; i++) {
            regions[i] = indexes.readUInt16();
            if (regions[i] >= regionCount()) {
                throw indexes.error(i * 2, "region " + regions[i] + " does not exist, there are " + regionCount());
            }
        }
        return regions;
    }

    /** Returns the scalars of the default instance, which do not depend on the number of axes. */
    RegionScalars defaultScalars() {
        return defaultScalars;
    }

    /**
     * Returns the scalars at a position in the design space. The cost depends on the number of regions, so keep the
     * result.
     *
     * @throws FontFormatException if the font has another number of axes than the store. The regions have no meaning
     *                             then, except for the default instance.
     */
    RegionScalars scalars(NormalizedCoordinates coordinates) throws FontFormatException {
        if (coordinates.isDefault()) {
            return defaultScalars;
        }
        if (coordinates.axisCount() != axisCount) {
            throw store.error("there are regions for " + axisCount + " axes, but the font has "
                    + coordinates.axisCount());
        }
        return calculateScalars(coordinates::fixedValue);
    }

    /** @param coordinates 2.14 number for the index of an axis */
    private RegionScalars calculateScalars(IntUnaryOperator coordinates) throws FontFormatException {
        FontReader reader = regions.sliceFrom(0, "variation regions");
        double[] scalars = new double[regionCount];
        for (int i = 0; i < regionCount; i++) {
            scalars[i] = 1;
            for (int axis = 0; axis < axisCount; axis++) {
                scalars[i] *= axisScalar(
                        reader.readInt16(), reader.readInt16(), reader.readInt16(), coordinates.applyAsInt(axis));
            }
        }
        return new RegionScalars(this, scalars);
    }

    /**
     * Returns the factor of a single axis, as defined by the algorithm for the interpolation of instance values. All
     * arguments are 2.14 numbers, whose differences are exact. The specification does not ask for rounded quotients.
     */
    private static double axisScalar(int start, int peak, int end, int coordinate) {
        // The specification requires these axes to be ignored, including those with invalid coordinates.
        if (peak == 0 || start > peak || peak > end || start < 0 && end > 0) {
            return 1;
        }
        if (coordinate == peak) { // This can also be the start or the end.
            return 1;
        }
        if (coordinate <= start || coordinate >= end) {
            return 0;
        }
        return coordinate < peak
                ? (coordinate - start) / (double) (peak - start)
                : (end - coordinate) / (double) (end - peak);
    }
}
