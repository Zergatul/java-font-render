package com.zergatul.font.ttf;

/**
 * How much every region of an {@link ItemVariationStore} contributes at one position in the design space. This is all
 * that {@code blend} needs to know about the position. Instances are immutable.
 */
final class RegionScalars {

    private final ItemVariationStore store;
    private final double[] values; // from 0 to 1 for each region

    RegionScalars(ItemVariationStore store, double[] values) {
        this.store = store;
        this.values = values;
    }

    /**
     * Returns the factors for consecutive deltas of a value.
     *
     * @param index number of the list of regions, see {@link ItemVariationStore#regions}
     * @throws FontFormatException if there is no such list, or if it is malformed
     */
    double[] get(int index) throws FontFormatException {
        int[] regions = store.regions(index);
        double[] scalars = new double[regions.length];
        for (int i = 0; i < scalars.length; i++) {
            scalars[i] = values[regions[i]];
        }
        return scalars;
    }
}
