package com.zergatul.font.ttf;

/**
 * Moves points along the freedom vector by distances that are measured along the projection vector.
 *
 * <p>The less the two directions have in common, the further a point has to move for the same distance. As in FreeType,
 * nearly perpendicular vectors give zero displacement when the absolute value of the cosine is below 1/16.
 * In that case {@link #move} leaves the touch flags alone, but {@code SHP} and {@code SHC} still set them.
 *
 * @param x      change of the x coordinate per distance as a 16.16 fixed-point number
 * @param y      change of the y coordinate per distance as a 16.16 fixed-point number
 * @param shiftX like {@code x}, but for {@code SHP}, {@code SHC} and {@code SHZ}. They also follow a vector that only
 *               differs from an axis by rounding.
 * @param shiftY like {@code y}, but for the same instructions as {@code shiftX}
 */
record HintMovement(HintVector projection, HintVector freedom, int x, int y, int shiftX, int shiftY) {

    private static final int MIN_COSINE = HintVector.ONE / 16;
    private static final int PARALLEL_COSINE = HintVector.ONE - 2; // Anything above is an effect of rounding.

    static HintMovement of(HintVector projection, HintVector freedom) {
        int product = projection.x() * freedom.x() + projection.y() * freedom.y();
        int cosine = product + HintVector.ONE / 2 >> 14;
        if (cosine >= PARALLEL_COSINE) {
            int x = freedom.x() * 4;
            int y = freedom.y() * 4;
            // A vector that only differs from an axis by rounding counts as the axis.
            return new HintMovement(projection, freedom,
                    freedom.y() == HintVector.ONE ? 0 : x, freedom.x() == HintVector.ONE ? 0 : y, x, y);
        }
        if (Math.abs(cosine) < MIN_COSINE) {
            return new HintMovement(projection, freedom, 0, 0, 0, 0);
        }
        int x = freedom.x() * Fixed.ONE / cosine;
        int y = freedom.y() * Fixed.ONE / cosine;
        return new HintMovement(projection, freedom, x, y, x, y);
    }

    /** Moves the current position of a point and touches it in every direction in which it can move. */
    void move(HintZone zone, int point, int distance) {
        if (x != 0) {
            zone.currentX[point] = moveX(zone.currentX[point], distance);
            zone.touched[point] |= HintZone.TOUCHED_X;
        }
        if (y != 0) {
            zone.currentY[point] = moveY(zone.currentY[point], distance);
            zone.touched[point] |= HintZone.TOUCHED_Y;
        }
    }

    int moveX(int coordinate, int distance) {
        return coordinate + F26Dot6.scale(distance, x);
    }

    int moveY(int coordinate, int distance) {
        return coordinate + F26Dot6.scale(distance, y);
    }
}
