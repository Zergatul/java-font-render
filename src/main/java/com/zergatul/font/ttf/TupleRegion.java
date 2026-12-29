package com.zergatul.font.ttf;

import java.util.Objects;
import java.util.Optional;

/**
 * Region of the design space to which a {@link TupleVariation} applies. All coordinates are 2.14 numbers as integers,
 * on the same scale as {@link NormalizedCoordinates}. They are those of the font and not checked, so they can be out
 * of range or order. Instances are immutable.
 */
final class TupleRegion {

    private final int axisCount;
    private final short[] peaks;
    private final int peakOffset;
    private final Optional<short[]> bounds;

    /**
     * Uses the arrays without copying them, because many regions share the same peaks.
     *
     * @param peaks      array with a coordinate for each axis
     * @param peakOffset index of the first of them
     * @param bounds     the starts of all axes followed by their ends, or empty for the default ones
     */
    TupleRegion(int axisCount, short[] peaks, int peakOffset, Optional<short[]> bounds) {
        this.axisCount = axisCount;
        this.peaks = peaks;
        this.peakOffset = peakOffset;
        this.bounds = bounds;
    }

    static short[] readCoordinates(FontReader reader, int count) throws FontFormatException {
        FontReader coordinates = reader.readSlice(count * 2L, "coordinates"); // checked before the allocation
        short[] values = new short[count];
        for (int i = 0; i < count; i++) {
            values[i] = (short) coordinates.readInt16();
        }
        return values;
    }

    int axisCount() {
        return axisCount;
    }

    /** Tells whether the font has its own start and end for this region. Otherwise, they follow from the peak. */
    boolean isIntermediate() {
        return bounds.isPresent();
    }

    /** Returns the start on an axis. If the font does not have one, it is the peak or 0, whichever is less. */
    int start(int axis) {
        int peak = peak(axis);
        return bounds.isPresent() ? bounds.get()[axis] : Math.min(peak, 0);
    }

    int peak(int axis) {
        return peaks[peakOffset + Objects.checkIndex(axis, axisCount)];
    }

    /** Returns the end on an axis. If the font does not have one, it is the peak or 0, whichever is greater. */
    int end(int axis) {
        int peak = peak(axis);
        return bounds.isPresent() ? bounds.get()[axisCount + axis] : Math.max(peak, 0);
    }

    /**
     * Returns the factor from 0 to 1 for the deltas of this region at a position in the design space. It is 0 if they
     * do not apply there.
     *
     * <p>Axes whose peak is 0 or whose coordinates are invalid have no influence, as the specification requires. If
     * this is the case for all of them, the result is 1 everywhere.
     *
     * @throws IllegalArgumentException if the coordinates are for another number of axes
     */
    double scalar(NormalizedCoordinates coordinates) {
        if (coordinates.axisCount() != axisCount) {
            throw new IllegalArgumentException("There are coordinates for " + coordinates.axisCount()
                    + " axes, but the region has " + axisCount);
        }
        double scalar = 1;
        for (int axis = 0; axis < axisCount && scalar != 0; axis++) {
            scalar *= ItemVariationStore.axisScalar(
                    start(axis), peak(axis), end(axis), coordinates.fixedValue(axis));
        }
        return scalar;
    }
}
