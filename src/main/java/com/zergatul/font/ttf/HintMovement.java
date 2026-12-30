package com.zergatul.font.ttf;

/**
 * Moves points along the freedom vector by distances that are measured along the projection vector.
 *
 * <p>The less the two directions have in common, the further a point has to move for the same distance. As in FreeType,
 * nearly perpendicular vectors do not move or touch points when the absolute value of the cosine is below 1/16.
 *
 * @param x change of the x coordinate per distance as a 16.16 fixed-point number
 * @param y change of the y coordinate per distance as a 16.16 fixed-point number
 */
record HintMovement(HintVector projection, HintVector freedom, int x, int y) {

    private static final int MIN_COSINE = HintVector.ONE / 16;
    private static final int PARALLEL_COSINE = HintVector.ONE - 2; // Anything above is an effect of rounding.

    static HintMovement of(HintVector projection, HintVector freedom) {
        int product = projection.x() * freedom.x() + projection.y() * freedom.y();
        int cosine = product + HintVector.ONE / 2 >> 14;
        if (cosine >= PARALLEL_COSINE) {
            // A vector that only differs from an axis by rounding counts as the axis.
            if (freedom.x() == HintVector.ONE) {
                return new HintMovement(projection, freedom, Fixed.ONE, 0);
            }
            if (freedom.y() == HintVector.ONE) {
                return new HintMovement(projection, freedom, 0, Fixed.ONE);
            }
            return new HintMovement(projection, freedom, freedom.x() * 4, freedom.y() * 4);
        }
        if (Math.abs(cosine) < MIN_COSINE) {
            return new HintMovement(projection, freedom, 0, 0);
        }
        return new HintMovement(projection, freedom,
                freedom.x() * Fixed.ONE / cosine, freedom.y() * Fixed.ONE / cosine);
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
