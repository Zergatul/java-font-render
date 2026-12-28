package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * How much every region of an {@link ItemVariationStore} contributes at one position in the design space. This is all
 * that {@code blend} and the delta sets of the store need to know about the position. Instances are immutable.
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

    /**
     * Returns the sum of a delta set of the store, which is not rounded. It is 0 if the store has no such delta set,
     * because the item does not vary then.
     *
     * @param index number of the list with the delta set
     * @param item  number of the delta set in this list
     * @throws FontFormatException if the list or the delta set is malformed
     */
    double delta(int index, int item) throws FontFormatException {
        return delta(index, item, Integer.MAX_VALUE);
    }

    /** Returns the same as {@link #delta(int, int)}, but fails if the list has more regions than the given number. */
    double delta(int index, int item, int maxRegions) throws FontFormatException {
        Optional<int[]> deltas = store.deltas(index, item, maxRegions);
        if (deltas.isEmpty()) {
            return 0;
        }
        double[] scalars = get(index);
        double sum = 0;
        for (int i = 0; i < scalars.length; i++) {
            sum += deltas.get()[i] * scalars[i];
        }
        return sum;
    }
}
