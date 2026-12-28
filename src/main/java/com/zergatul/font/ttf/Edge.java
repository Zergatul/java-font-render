package com.zergatul.font.ttf;

/**
 * Part of a path that only goes up or only goes down, on a grid where samples have whole coordinates.
 *
 * <p>Sample rows are numbered from top to bottom. An edge crosses the rows from {@link #firstRow} up to but not
 * including {@link #endRow}, once each.
 */
sealed interface Edge {

    int firstRow();

    int endRow();

    /** Returns the change of the winding number from left to right of the edge, either 1 or -1. */
    int winding();

    /** Returns the horizontal position at which the edge crosses the row. */
    double crossing(int row);

    /** Straight edge with its upper end first. */
    record Line(int firstRow, int endRow, int winding, double topX, double topY, double bottomX, double bottomY)
            implements Edge {

        @Override
        public double crossing(int row) {
            // Multiplying first avoids rounding in common cases, such as diagonals between whole coordinates.
            return topX + (row - topY) * (bottomX - topX) / (bottomY - topY);
        }
    }

    /**
     * Quadratic curve whose control point is vertically between its ends. The first end is the one vertically
     * closer to the control point, regardless of which one is on top.
     */
    record Quadratic(
            int firstRow, int endRow, int winding,
            double nearX, double nearY, double controlX, double controlY, double farX, double farY) implements Edge {

        @Override
        public double crossing(int row) {
            // Keep shared vertices exact. Solving for t can give just under 1 at the far end.
            if (row == farY) {
                return farX;
            }
            double distance = Math.abs(row - nearY);
            if (distance == 0) {
                return nearX;
            }
            // The vertical distance from the near end is 2at + (b - a)t^2. Starting at that end makes b - a
            // non-negative, so nothing cancels out in this form of the solution, even next to a turning point.
            double a = Math.abs(controlY - nearY);
            double b = Math.abs(farY - controlY);
            double t = Math.min(distance / (a + Math.sqrt(a * a + (b - a) * distance)), 1);
            return interpolate(nearX, controlX, farX, t);
        }
    }

    /**
     * Part of a cubic curve between two of its positions, with the upper end first. In between, it does not turn back
     * vertically. The ends are given separately, because the exact ones cannot always be calculated from the position.
     *
     * <p>All parts keep the control points and positions of the entire curve. Dividing it would round the control
     * points, and hide positions that are simple fractions.
     */
    record Cubic(
            int firstRow, int endRow, int winding, CubicCurve curve,
            double topT, double topX, double topY, double bottomT) implements Edge {

        /** Newton's method usually takes about 6 steps. After this many, only bisection is used. */
        private static final int NEWTON_STEPS = 32;

        /** Enough to bisect the entire curve down to the smallest step after that. */
        private static final int MAX_STEPS = NEWTON_STEPS + 54;

        /** Positions are not more precise than this near the end of a curve. */
        private static final double SMALLEST_STEP = 0x1p-53;

        /** Positions that are multiples of its inverse are preferred. */
        private static final double SIMPLE_FRACTION = 1024;

        @Override
        public double crossing(int row) {
            // Keep shared vertices and turning points exact. The lower end is never on a row of this edge.
            if (row == topY) {
                return topX;
            }
            if (topT == 0 && bottomT == 1 && curve.control1Y > row && curve.control2Y < row) {
                double x = curve.horizontalCrossing(row);
                if (!Double.isNaN(x)) {
                    return x;
                }
            }
            double t = solve(row);
            // Next to a crossing, the vertical distance is rounded to zero at more than one position. If one of these
            // is a simple fraction, choose it, since the result is likely to be exact.
            double simple = Math.rint(t * SIMPLE_FRACTION) / SIMPLE_FRACTION;
            if (simple >= Math.min(topT, bottomT) && simple <= Math.max(topT, bottomT)
                    && curve.distanceBelow(row, simple) == 0) {
                t = simple;
            }
            return curve.x(t);
        }

        /** Uses Newton's method as long as it stays between two positions on different sides of the row. */
        private double solve(int row) {
            double above = topT;
            double below = bottomT;
            // The slope increases on both sides of the inflection point, or it decreases on both sides. Newton's
            // method therefore converges from there, unless the first step leaves the interval.
            double t = curve.verticalInflection();
            if (!isBetween(t, above, below)) {
                t = (above + below) / 2;
            }
            for (int step = 0; step < MAX_STEPS; step++) {
                double distance = curve.distanceBelow(row, t);
                if (distance == 0) {
                    break;
                }
                if (distance < 0) {
                    above = t;
                } else {
                    below = t;
                }
                double next = t - distance / curve.verticalSlope(t); // Not finite if the slope is zero.
                // Check this first. A step that is lost in rounding ends at t, which is one of the limits by now.
                if (Math.abs(next - t) <= SMALLEST_STEP) {
                    break;
                }
                if (step >= NEWTON_STEPS || !isBetween(next, above, below)) {
                    next = (above + below) / 2;
                    if (Math.abs(next - t) <= SMALLEST_STEP) {
                        break;
                    }
                }
                t = next;
            }
            return t;
        }

        private static boolean isBetween(double t, double a, double b) {
            return t > Math.min(a, b) && t < Math.max(a, b);
        }
    }

    /** Control points of a cubic curve, on the same grid as the edges. */
    record CubicCurve(
            double fromX, double fromY, double control1X, double control1Y,
            double control2X, double control2Y, double toX, double toY) {

        double x(double t) {
            return interpolate(fromX, control1X, control2X, toX, t);
        }

        /**
         * Returns x at a horizontal inflection on the row, or NaN if there isn't one. Solving for t here
         * amplifies rounding errors because both the first and second derivatives of y vanish.
         *
         * For a triple root at p/(p+q), the signed distances in Bernstein form are proportional to
         * -p³, p²q, -pq², q³. Their magnitudes form a geometric progression, and in reverse order give
         * the weights for evaluating x directly, without rounding the root first.
         */
        double horizontalCrossing(int row) {
            double a = row - fromY;
            double b = control1Y - row;
            double c = row - control2Y;
            double d = toY - row;
            if (!geometric(a, b, c) || !geometric(b, c, d)) {
                return Double.NaN;
            }
            return (d * fromX + 3 * c * control1X + 3 * b * control2X + a * toX) / (d + 3 * c + 3 * b + a);
        }

        private static boolean geometric(double a, double b, double c) {
            // Compare the discarded parts too. A nearby crossing can have quite a different x.
            double product = b * b;
            return a * c == product && Math.fma(a, c, -product) == Math.fma(b, b, -product);
        }

        /** Returns the signed vertical distance from the row down to the curve. */
        double distanceBelow(int row, double t) {
            // Subtracting the row first keeps the rounding errors independent of the position on the grid.
            return interpolate(fromY - row, control1Y - row, control2Y - row, toY - row, t);
        }

        double verticalSlope(double t) {
            return 3 * interpolate(control1Y - fromY, control2Y - control1Y, toY - control2Y, t);
        }

        /** Returns the position where the vertical slope has its extremum. It can be anywhere, or not finite. */
        double verticalInflection() {
            double start = (control2Y - control1Y) - (control1Y - fromY);
            double end = (toY - control2Y) - (control2Y - control1Y);
            return start / (start - end);
        }
    }

    static double interpolate(double from, double to, double t) {
        return from + (to - from) * t;
    }

    /** Returns the coordinate of a quadratic curve. */
    static double interpolate(double from, double control, double to, double t) {
        return interpolate(interpolate(from, control, t), interpolate(control, to, t), t);
    }

    /** Returns the coordinate of a cubic curve. */
    static double interpolate(double from, double control1, double control2, double to, double t) {
        return interpolate(interpolate(from, control1, control2, t), interpolate(control1, control2, to, t), t);
    }
}
