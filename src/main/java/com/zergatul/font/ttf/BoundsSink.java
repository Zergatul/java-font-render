package com.zergatul.font.ttf;

import java.util.Optional;

/** Calculates the smallest box around all paths passed to it, including those without segments. */
final class BoundsSink implements PathSink {

    private double xMin = Double.POSITIVE_INFINITY;
    private double yMin = Double.POSITIVE_INFINITY;
    private double xMax = Double.NEGATIVE_INFINITY;
    private double yMax = Double.NEGATIVE_INFINITY;
    private double currentX;
    private double currentY;

    /** Returns the bounds, or nothing if there were no paths. */
    Optional<OutlineBounds> bounds() {
        return xMin > xMax ? Optional.empty() : Optional.of(new OutlineBounds(xMin, yMin, xMax, yMax));
    }

    @Override
    public void moveTo(double x, double y) {
        addEnd(x, y);
    }

    @Override
    public void lineTo(double x, double y) {
        addEnd(x, y);
    }

    @Override
    public void quadTo(double controlX, double controlY, double x, double y) {
        double fromX = currentX;
        double fromY = currentY;
        addEnd(x, y);
        // A curve stays between its ends and its control point. Both ends are already inside the bounds, so the curve
        // can only leave them on the side where the control point does, and then it turns back before reaching it.
        if (controlX < xMin) {
            xMin = Math.min(xMin, extremum(Math.min(fromX, x), Math.max(fromX, x), controlX));
        } else if (controlX > xMax) {
            xMax = Math.max(xMax, extremum(Math.max(fromX, x), Math.min(fromX, x), controlX));
        }
        if (controlY < yMin) {
            yMin = Math.min(yMin, extremum(Math.min(fromY, y), Math.max(fromY, y), controlY));
        } else if (controlY > yMax) {
            yMax = Math.max(yMax, extremum(Math.max(fromY, y), Math.min(fromY, y), controlY));
        }
    }

    @Override
    public void closePath() {
        // Both ends of the closing line are already included.
    }

    private void addEnd(double x, double y) {
        xMin = Math.min(xMin, x);
        yMin = Math.min(yMin, y);
        xMax = Math.max(xMax, x);
        yMax = Math.max(yMax, y);
        currentX = x;
        currentY = y;
    }

    /**
     * Returns the coordinate at which a curve turns back, given that its control point is beyond both of its ends.
     *
     * <p>With {@code a} and {@code b} the signed offsets from the control point to the near and far ends, the curve
     * is {@code control + a(1-t)^2 + bt^2}, where t starts at the near end. It turns at {@code t = a / (a + b)}.
     * Measuring from the near end keeps the result accurate and never on the wrong side of that end, even if the
     * curve barely passes it. Since {@code a} and {@code b} have the same sign and are not zero, neither is their sum.
     */
    private static double extremum(double near, double far, double control) {
        double a = near - control;
        double b = far - control;
        return near - a * (a / (a + b)); // a * a could underflow
    }
}
