package com.zergatul.font.ttf;

/**
 * Arithmetic of TrueType instructions with signed 26.6 fixed-point numbers, which are stored as the number of units of
 * 1/64. Results that do not fit keep their lowest 32 bits, because the specification has no protection from overflows.
 */
final class F26Dot6 {

    static final int ONE = 64;

    private F26Dot6() {}

    /** Returns the product rounded to the nearest number, where a tie goes away from zero as in FreeType. */
    static int multiply(int a, int b) {
        long product = (long) a * b;
        return (int) ((product + (product < 0 ? -ONE / 2 : ONE / 2)) / ONE);
    }

    /** Returns the quotient rounded towards zero, as the specification requires. The divisor cannot be 0. */
    static int divide(int a, int b) {
        return (int) ((long) a * ONE / b);
    }

    /**
     * Returns {@code a * b / c}, rounded once to the nearest number, where a tie goes away from zero. As in FreeType,
     * dividing by 0 gives the greatest number, with the sign of the product.
     */
    static int multiplyDivide(int a, int b, int c) {
        if (c == 0) {
            return (a ^ b) < 0 ? -Integer.MAX_VALUE : Integer.MAX_VALUE;
        }
        long divisor = Math.abs((long) c);
        long quotient = (Math.abs((long) a * b) + divisor / 2) / divisor;
        return (int) ((a ^ b ^ c) < 0 ? -quotient : quotient);
    }

    /** Returns the greatest integer that is not above the value. */
    static int floor(int value) {
        return value & -ONE;
    }

    /** Returns the least integer that is not below the value. */
    static int ceiling(int value) {
        return value + ONE - 1 & -ONE;
    }

    /** Returns the nearest integer, where a tie goes to the greater one, unlike the rounding of programs. */
    static int round(int value) {
        return floor(value + ONE / 2);
    }

    /**
     * Converts font units to pixels, rounded to the nearest number, where a tie goes away from zero as in FreeType.
     *
     * @param scale 26.6 units per font unit as a 16.16 fixed-point number
     */
    static int scale(int fontUnits, int scale) {
        long product = (long) fontUnits * scale;
        return (int) (product + Fixed.ONE / 2 + (product >> 63) >> 16);
    }
}
