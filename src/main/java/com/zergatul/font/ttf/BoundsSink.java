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
            xMin = Math.min(xMin, CurveExtrema.quadratic(Math.min(fromX, x), Math.max(fromX, x), controlX));
        } else if (controlX > xMax) {
            xMax = Math.max(xMax, CurveExtrema.quadratic(Math.max(fromX, x), Math.min(fromX, x), controlX));
        }
        if (controlY < yMin) {
            yMin = Math.min(yMin, CurveExtrema.quadratic(Math.min(fromY, y), Math.max(fromY, y), controlY));
        } else if (controlY > yMax) {
            yMax = Math.max(yMax, CurveExtrema.quadratic(Math.max(fromY, y), Math.min(fromY, y), controlY));
        }
    }

    @Override
    public void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x, double y) {
        double fromX = currentX;
        double fromY = currentY;
        addEnd(x, y);
        // In the same way, the curve can only leave the bounds if one of its control points does.
        if (!(Math.min(control1X, control2X) >= xMin && Math.max(control1X, control2X) <= xMax)) {
            for (CurveExtrema.Turn turn : CurveExtrema.cubic(fromX, control1X, control2X, x)) {
                xMin = Math.min(xMin, turn.value());
                xMax = Math.max(xMax, turn.value());
            }
        }
        if (!(Math.min(control1Y, control2Y) >= yMin && Math.max(control1Y, control2Y) <= yMax)) {
            for (CurveExtrema.Turn turn : CurveExtrema.cubic(fromY, control1Y, control2Y, y)) {
                yMin = Math.min(yMin, turn.value());
                yMax = Math.max(yMax, turn.value());
            }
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
}
