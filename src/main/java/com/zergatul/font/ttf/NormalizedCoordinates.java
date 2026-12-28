package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Position in the design space of a variable font. The coordinates are on the scale that all tables with variations
 * share, where the minimum, default and maximum of every axis are -1, 0 and 1. Any mapping from {@code avar} is already
 * applied. Instances are immutable and only apply to the font that they were calculated for.
 *
 * <p>Coordinates are 2.14 fixed-point numbers, because the specification requires exactly this precision for
 * everything that depends on them.
 */
final class NormalizedCoordinates {

    /** The coordinate 1 as a 2.14 number. */
    static final int ONE = 0x4000;

    private final short[] values;

    /**
     * Copies coordinates in the order of the axes.
     *
     * @param values 2.14 numbers as integers
     * @throws IllegalArgumentException if a coordinate is not from -1 to 1
     */
    NormalizedCoordinates(int... values) {
        this.values = new short[values.length];
        for (int i = 0; i < values.length; i++) {
            if (Math.abs((long) values[i]) > ONE) {
                throw new IllegalArgumentException("Coordinate " + values[i] + " of axis " + i + " is out of range");
            }
            this.values[i] = (short) values[i];
        }
    }

    int axisCount() {
        return values.length;
    }

    /**
     * Returns the coordinate as a 2.14 number, which is from -{@link #ONE} to {@link #ONE}.
     *
     * @throws IndexOutOfBoundsException if there is no such axis
     */
    int fixedValue(int axis) {
        return values[axis];
    }

    /**
     * Returns the coordinate from -1 to 1, without any loss of precision.
     *
     * @throws IndexOutOfBoundsException if there is no such axis
     */
    double value(int axis) {
        return values[axis] / (double) ONE;
    }

    /** Tells whether this is the default instance, where all coordinates are 0. */
    boolean isDefault() {
        for (short value : values) {
            if (value != 0) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof NormalizedCoordinates coordinates && Arrays.equals(values, coordinates.values);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(values);
    }

    @Override
    public String toString() {
        return Arrays.toString(values);
    }
}
