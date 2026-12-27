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
    record Curve(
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
            return interpolate(interpolate(nearX, controlX, t), interpolate(controlX, farX, t), t);
        }
    }

    static double interpolate(double from, double to, double t) {
        return from + (to - from) * t;
    }
}
