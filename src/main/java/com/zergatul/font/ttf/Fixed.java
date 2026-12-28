package com.zergatul.font.ttf;

/**
 * Arithmetic with signed 16.16 fixed-point numbers, which the specification requires for the axes of variable fonts.
 * They are stored as the number of units of 1/65536. Every such number is also an exact {@code double}.
 */
final class Fixed {

    static final int ONE = 0x10000;

    private Fixed() {}

    /**
     * Returns the nearest number, where a tie goes to the greater one. The specification requires this for all input
     * from applications. Values out of range become the least or greatest number.
     *
     * @throws IllegalArgumentException if the value is not finite
     */
    static int of(double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Value must be finite, but it is " + value);
        }
        return Math.clamp(Math.round(value * ONE), Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    static double toDouble(int value) {
        return value / (double) ONE;
    }

    /**
     * Returns {@code a * b / c}, rounded once to the nearest integer, where a tie goes to the greater one. The factors
     * cannot be negative, and their product has to be less than 2<sup>62</sup>.
     */
    static long multiplyDivide(long a, long b, long c) {
        return (a * b + c / 2) / c;
    }
}
