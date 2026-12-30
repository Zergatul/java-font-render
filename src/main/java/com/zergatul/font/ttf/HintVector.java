// Vector normalization adapted from FreeType 2.14.3, src/base/ftcalc.c (FT_Vector_NormLen).
// Copyright (C) 1996-2026 by David Turner, Robert Wilhelm, and Werner Lemberg.
// Distributed under the FreeType Project License, see META-INF/freetype/FTL.TXT.
package com.zergatul.font.ttf;

/** Unit vector with signed 2.14 fixed-point coordinates, which are stored as the number of units of 1/16384. */
record HintVector(int x, int y) {

    static final int ONE = 0x4000;
    static final HintVector X_AXIS = new HintVector(ONE, 0);
    static final HintVector Y_AXIS = new HintVector(0, ONE);

    /**
     * Returns the unit vector with the direction of another one, which cannot be (0, 0).
     *
     * <p>The coordinates are not always the nearest ones. They are the same as in {@code FT_Vector_NormLen} of FreeType
     * instead, because programs can read them.
     */
    static HintVector normalize(int x, int y) {
        if (x == 0 || y == 0) {
            if (x == y) {
                throw new IllegalArgumentException("The vector has no direction");
            }
            return new HintVector(Integer.signum(x) * ONE, Integer.signum(y) * ONE);
        }
        // Unsigned 32-bit numbers. They are shifted until the estimated length is between 2/3 and 4/3 in 16.16.
        int absX = Math.abs(x);
        int absY = Math.abs(y);
        int length = estimateLength(absX, absY);
        int shift = Integer.numberOfLeadingZeros(length);
        shift -= Integer.compareUnsigned(length, 0xAAAAAAAA >>> shift) >= 0 ? 16 : 15;
        if (shift > 0) {
            absX <<= shift;
            absY <<= shift;
            length = estimateLength(absX, absY);
        } else {
            absX >>>= -shift;
            absY >>>= -shift;
            length >>>= -shift;
        }
        // Newton's method for the reciprocal of the length minus one
        int reciprocal = Fixed.ONE - length;
        int unitX;
        int unitY;
        int change;
        do {
            unitX = absX + (absX * reciprocal >> 16);
            unitY = absY + (absY * reciprocal >> 16);
            // The sum approaches 2^32, so the signed number is the difference.
            change = -(unitX * unitX + unitY * unitY) / 0x200;
            change = change * (Fixed.ONE + reciprocal >> 8) / Fixed.ONE;
            reciprocal += change;
        } while (change > 0);
        return new HintVector(Integer.signum(x) * (unitX / 4), Integer.signum(y) * (unitY / 4));
    }

    /**
     * Returns how far (x, y) reaches in the direction of this vector, rounded to the nearest integer, where a tie goes
     * away from zero.
     */
    int project(int x, int y) {
        // As in FreeType, a vector that only differs from an axis by rounding counts as the axis.
        if (this.x == ONE) {
            return x;
        }
        if (this.y == ONE) {
            return y;
        }
        return round((long) x * this.x + (long) y * this.y);
    }

    /** Returns the x coordinate of this vector with another length, rounded like {@link #project}. */
    int multiplyX(int length) {
        return round((long) length * x);
    }

    /** Returns the y coordinate of this vector with another length, rounded like {@link #project}. */
    int multiplyY(int length) {
        return round((long) length * y);
    }

    private static int round(long product) {
        return (int) (product + ONE / 2 + (product >> 63) >> 14);
    }

    private static int estimateLength(int x, int y) {
        return Integer.compareUnsigned(x, y) > 0 ? x + (y >>> 1) : y + (x >>> 1);
    }
}
