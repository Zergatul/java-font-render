package com.zergatul.font.ttf;

/**
 * Item variation store, as far as {@code CFF2} uses it. It defines regions of the design space, and lists of the
 * regions to which the deltas of a value apply. The deltas themselves are in the dictionaries and charstrings of the
 * font, so the ones that the store can contain for other tables are not read.
 *
 * <p>Only the default instance is supported, where the normalized coordinates of all axes are 0. Almost all regions do
 * not affect it, but some do, such as one whose peak is 0 for all axes.
 *
 * <p>The regions are checked up front. The lists are checked on every access, so a malformed one does not affect
 * others.
 */
final class ItemVariationStore {

    private static final int HEADER_LENGTH = 8;

    private final FontReader store;
    private final int axisCount;
    private final int dataCount;
    private final double[] defaultScalars; // of all regions

    private ItemVariationStore(FontReader store, int axisCount, int dataCount, double[] defaultScalars) {
        this.store = store;
        this.axisCount = axisCount;
        this.dataCount = dataCount;
        this.defaultScalars = defaultScalars;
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
        double[] defaultScalars = new double[regionCount];
        for (int i = 0; i < regionCount; i++) {
            defaultScalars[i] = readDefaultScalar(regions, axisCount);
        }
        return new ItemVariationStore(store, axisCount, dataCount, defaultScalars);
    }

    /**
     * Returns the factor for the deltas of a region. In general, it is the product of a factor for each axis. At the
     * default position, this can only be 0 or 1.
     */
    private static double readDefaultScalar(FontReader regions, int axisCount) throws FontFormatException {
        double scalar = 1;
        for (int i = 0; i < axisCount; i++) {
            int start = regions.readInt16();
            int peak = regions.readInt16();
            int end = regions.readInt16();
            // The specification requires these axes to be ignored, including those with invalid coordinates.
            boolean ignored = peak == 0 || start > peak || peak > end || start < 0 && end > 0;
            if (!ignored) {
                scalar = 0; // The region is on one side of 0, and can only touch it where its effect ends.
            }
        }
        return scalar;
    }

    /** Returns the number of axes for which regions are defined. It has to match {@code fvar}, which is not checked. */
    int axisCount() {
        return axisCount;
    }

    int regionCount() {
        return defaultScalars.length;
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

    /**
     * Returns the factors for consecutive deltas of a value in the default instance.
     *
     * @param index see {@link #regions}
     */
    double[] defaultScalars(int index) throws FontFormatException {
        int[] regions = regions(index);
        double[] scalars = new double[regions.length];
        for (int i = 0; i < scalars.length; i++) {
            scalars[i] = defaultScalars[regions[i]];
        }
        return scalars;
    }
}
