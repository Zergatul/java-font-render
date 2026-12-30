package com.zergatul.font.ttf;

import java.math.BigInteger;

/**
 * Line or curve that only goes up or only goes down, on a grid whose origin is the center of a pixel. {@link
 * GridPathSink} creates them from an outline, and decides in which direction rows and columns are counted.
 */
sealed interface GridPath {

    /** Units per pixel. Points need 64, and those implied halfway between two control points need 128. */
    int PIXEL = 2 * F26Dot6.ONE;

    /**
     * Returns where the path crosses the centers of a row that it reaches, in halves of a column. So the number is
     * even only if the crossing is exactly at the center of a pixel. All positions between two centers are the
     * same odd number.
     */
    int position(int row);

    /** Returns the same place in columns. This is rounded, with an error below 1e-8. */
    double column(int row);

    private static int exactly(long column) {
        return (int) (2 * column);
    }

    private static int before(long column) {
        return (int) (2 * column - 1);
    }

    /** Line through a point with a direction whose y is positive. */
    record Line(long x, long y, long directionX, long directionY) implements GridPath {

        @Override
        public int position(int row) {
            long numerator = x * directionY + ((long) row * PIXEL - y) * directionX;
            long denominator = PIXEL * directionY;
            long column = Math.ceilDiv(numerator, denominator);
            return numerator == column * denominator ? exactly(column) : before(column);
        }

        @Override
        public double column(int row) {
            // The first part is exact, so vertical lines are too.
            return (x + (double) (((long) row * PIXEL - y) * directionX) / directionY) / PIXEL;
        }
    }

    /**
     * Part of a quadratic curve, whose points are {@code a t² + 2 b t + start} for t from 0 to 1.
     *
     * @param slope 1 for the part where y increases with t, or -1 where it decreases
     */
    record Curve(long startX, long startY, long ax, long ay, long bx, long by, int slope) implements GridPath {

        /**
         * Part of a pixel that is much more than the rounding errors of an estimated position. These are below 1e-8,
         * since the size of the mask limits all coordinates.
         */
        private static final double TOLERANCE = 1e-6;

        @Override
        public int position(int row) {
            double estimate = column(row);
            long nearest = Math.round(estimate);
            if (Math.abs(estimate - nearest) > TOLERANCE) {
                return before((long) Math.ceil(estimate));
            }
            int side = side(row, nearest);
            return side == 0 ? exactly(nearest) : before(side < 0 ? nearest : nearest + 1);
        }

        @Override
        public double column(int row) {
            long c = startY - (long) row * PIXEL;
            // Half of the vertical slope at the crossing. Neither formula subtracts similar numbers.
            double root = slope * Math.sqrt(discriminant(c));
            double t = Long.signum(by) == slope ? -c / (by + root) : (root - by) / ay;
            return (startX + t * (2 * bx + t * ax)) / PIXEL;
        }

        private long discriminant(long c) {
            return by * by - ay * c;
        }

        /** Returns the sign of the distance from the center of a column to the crossing, without rounding. */
        private int side(int row, long column) {
            long cx = startX - column * PIXEL;
            long cy = startY - (long) row * PIXEL;
            if (ay == 0) {
                // t is -cy / 2by. The distance is multiplied by 4by².
                return product(ax, cy, cy).subtract(product(4 * bx, by, cy)).add(product(4 * by, by, cx)).signum();
            }
            // Replacing t² with the equation for y and then t with (root - by) / ay, the distance is u + v * |root|,
            // multiplied by ay².
            long cross = bx * ay - by * ax;
            BigInteger u = product(cx * ay - cy * ax, ay).subtract(product(2 * by, cross));
            BigInteger v = product(2 * slope, cross);
            int sign = u.signum();
            if (sign * v.signum() >= 0) {
                return sign != 0 ? sign : discriminant(cy) == 0 ? 0 : v.signum();
            }
            return sign * u.multiply(u).compareTo(v.multiply(v).multiply(BigInteger.valueOf(discriminant(cy))));
        }

        private static BigInteger product(long... factors) {
            BigInteger product = BigInteger.ONE;
            for (long factor : factors) {
                product = product.multiply(BigInteger.valueOf(factor));
            }
            return product;
        }
    }
}
