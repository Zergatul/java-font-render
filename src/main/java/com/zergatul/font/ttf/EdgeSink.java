package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts paths from the units of an outline to a grid of samples and splits them into edges.
 *
 * <p>An edge crosses a sample row if its upper end is on or above the row and its lower end is below it. Where two
 * edges meet exactly on a row, this counts one crossing if the path continues in the same vertical direction. If it
 * turns back, there are either none or two opposite ones at the same position. Horizontal lines cross nothing.
 *
 * <p>Edges are calculated in a fixed direction, not in that of the path. The same segment passed both ways therefore
 * has identical crossings with opposite windings. This includes curves that end where they start.
 */
final class EdgeSink implements PathSink {

    private final double scale;
    private final double originX;
    private final double originY;
    private final int samplesPerPixel;
    private final int rows;
    private final List<Edge> edges = new ArrayList<>();
    private double startX;
    private double startY;
    private double currentX;
    private double currentY;
    private double unscaledX; // the current point in units of the outline
    private double unscaledY;

    /**
     * @param scale   pixels per unit of the outline
     * @param originX position of the glyph origin in pixels from the left side of the grid
     * @param originY position of the baseline in pixels from the top of the grid, pointing down
     * @param rows    number of sample rows. Edges are cut off above and below them.
     */
    EdgeSink(double scale, double originX, double originY, int samplesPerPixel, int rows) {
        this.scale = scale;
        this.originX = originX;
        this.originY = originY;
        this.samplesPerPixel = samplesPerPixel;
        this.rows = rows;
    }

    /** Returns the edges that cross at least one row, in the order of the paths. */
    List<Edge> edges() {
        return edges;
    }

    @Override
    public void moveTo(double x, double y) {
        startX = currentX = gridX(x);
        startY = currentY = gridY(y);
        setUnscaled(x, y);
    }

    @Override
    public void lineTo(double x, double y) {
        addLine(gridX(x), gridY(y));
        setUnscaled(x, y);
    }

    @Override
    public void quadTo(double controlX, double controlY, double x, double y) {
        double fromX = currentX;
        double fromY = currentY;
        double toX = gridX(x);
        double toY = gridY(y);
        double middleX = gridX(controlX);
        double middleY = gridY(controlY);
        setUnscaled(x, y);
        // A collinear curve has the winding of the line between its ends. Any part beyond an end
        // is retraced. Use the same crossing calculation as a line so coincident edges cancel.
        if ((fromX - middleX) * (toY - middleY) == (toX - middleX) * (fromY - middleY)) {
            addLine(toX, toY);
            return;
        }
        currentX = toX;
        currentY = toY;
        if (toY < fromY || toY == fromY && toX < fromX) {
            addDownward(toX, toY, middleX, middleY, fromX, fromY, -1);
        } else {
            addDownward(fromX, fromY, middleX, middleY, toX, toY, 1);
        }
    }

    @Override
    public void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x, double y) {
        double toX = gridX(x);
        double toY = gridY(y);
        boolean isStraight = isStraight(control1X, control1Y, control2X, control2Y, x, y);
        setUnscaled(x, y);
        if (isStraight) {
            addLine(toX, toY); // for the same reasons as above
            return;
        }
        double fromX = currentX;
        double fromY = currentY;
        currentX = toX;
        currentY = toY;
        double firstX = gridX(control1X);
        double firstY = gridY(control1Y);
        double secondX = gridX(control2X);
        double secondY = gridY(control2Y);
        // If the curve is closed, only its control points tell the directions apart.
        boolean reversed = fromX == toX && fromY == toY
                ? isBefore(secondX, secondY, firstX, firstY) : isBefore(toX, toY, fromX, fromY);
        if (reversed) {
            addCubic(new Edge.CubicCurve(toX, toY, secondX, secondY, firstX, firstY, fromX, fromY), -1);
        } else {
            addCubic(new Edge.CubicCurve(fromX, fromY, firstX, firstY, secondX, secondY, toX, toY), 1);
        }
    }

    @Override
    public void closePath() {
        addLine(startX, startY);
    }

    // The center of the first sample is half a sample away from the corner of the grid.

    private double gridX(double x) {
        return (originX + scale * x) * samplesPerPixel - 0.5;
    }

    private double gridY(double y) {
        return (originY - scale * y) * samplesPerPixel - 0.5;
    }

    private void setUnscaled(double x, double y) {
        unscaledX = x;
        unscaledY = y;
    }

    /** Orders points from top to bottom and then from left to right. */
    private static boolean isBefore(double x, double y, double otherX, double otherY) {
        return y < otherY || y == otherY && x < otherX;
    }

    /**
     * Tells whether all four points of a cubic curve from the current point are on one line. Converting them to the
     * grid can round them off that line, so this uses the original coordinates. The result is the same for the opposite
     * direction.
     */
    private boolean isStraight(double x1, double y1, double x2, double y2, double x3, double y3) {
        double x0 = unscaledX;
        double y0 = unscaledY;
        // Any two points can coincide, so it takes all four combinations.
        return areCollinear(x0, y0, x1, y1, x2, y2) && areCollinear(x1, y1, x2, y2, x3, y3)
                && areCollinear(x0, y0, x1, y1, x3, y3) && areCollinear(x0, y0, x2, y2, x3, y3);
    }

    private boolean areCollinear(double x0, double y0, double x1, double y1, double x2, double y2) {
        // A power of two close to the scale is exact, and prevents products from overflowing or underflowing.
        int exponent = Math.getExponent(scale);
        double middleX = Math.scalb(x1, exponent);
        double middleY = Math.scalb(y1, exponent);
        return (Math.scalb(x0, exponent) - middleX) * (Math.scalb(y2, exponent) - middleY)
                == (Math.scalb(x2, exponent) - middleX) * (Math.scalb(y0, exponent) - middleY);
    }

    private void addLine(double x, double y) {
        boolean down = currentY <= y;
        double topX = down ? currentX : x;
        double topY = down ? currentY : y;
        double bottomX = down ? x : currentX;
        double bottomY = down ? y : currentY;
        currentX = x;
        currentY = y;
        int firstRow = rowFrom(topY);
        int endRow = rowFrom(bottomY);
        if (firstRow < endRow) {
            edges.add(new Edge.Line(firstRow, endRow, down ? 1 : -1, topX, topY, bottomX, bottomY));
        }
    }

    /** Adds a curve that does not end above its start, splitting it where it turns back vertically. */
    private void addDownward(
            double fromX, double fromY, double controlX, double controlY, double toX, double toY, int winding) {
        if (fromY <= controlY && controlY <= toY) {
            addMonotone(fromX, fromY, controlX, controlY, toX, toY, winding);
            return;
        }

        double a = fromY - controlY;
        double b = toY - controlY;
        double t = a / (a + b);
        double turnY = controlY < fromY
                ? CurveExtrema.quadratic(fromY, toY, controlY)
                : CurveExtrema.quadratic(toY, fromY, controlY);
        double firstControlX = Edge.interpolate(fromX, controlX, t);
        double secondControlX = Edge.interpolate(controlX, toX, t);
        double turnX = Edge.interpolate(firstControlX, secondControlX, t);
        // The curve is horizontal where it turns, so both new control points are level with that point.
        addMonotone(fromX, fromY, firstControlX, turnY, turnX, turnY, winding);
        addMonotone(turnX, turnY, secondControlX, turnY, toX, toY, winding);
    }

    /** Adds a curve that never turns back vertically. */
    private void addMonotone(
            double fromX, double fromY, double controlX, double controlY, double toX, double toY, int winding) {
        int firstRow = rowFrom(Math.min(fromY, toY));
        int endRow = rowFrom(Math.max(fromY, toY));
        if (firstRow == endRow) {
            return;
        }

        int direction = fromY < toY ? winding : -winding;
        if (Math.abs(controlY - fromY) <= Math.abs(toY - controlY)) {
            edges.add(new Edge.Quadratic(firstRow, endRow, direction, fromX, fromY, controlX, controlY, toX, toY));
        } else {
            edges.add(new Edge.Quadratic(firstRow, endRow, direction, toX, toY, controlX, controlY, fromX, fromY));
        }
    }

    /** Adds a curve in its fixed direction, splitting it where it turns back vertically. */
    private void addCubic(Edge.CubicCurve curve, int winding) {
        double t = 0;
        double x = curve.fromX();
        double y = curve.fromY();
        for (CurveExtrema.Turn turn : CurveExtrema.cubic(
                curve.fromY(), curve.control1Y(), curve.control2Y(), curve.toY())) {
            double turnX = curve.x(turn.t());
            addMonotone(curve, t, x, y, turn.t(), turnX, turn.value(), winding);
            t = turn.t();
            x = turnX;
            y = turn.value();
        }
        addMonotone(curve, t, x, y, 1, curve.toX(), curve.toY(), winding);
    }

    /** Adds the part of a cubic curve between two positions, where it never turns back vertically. */
    private void addMonotone(
            Edge.CubicCurve curve, double fromT, double fromX, double fromY, double toT, double toX, double toY,
            int winding) {
        boolean down = fromY < toY;
        int firstRow = rowFrom(down ? fromY : toY);
        int endRow = rowFrom(down ? toY : fromY);
        if (firstRow == endRow) {
            return;
        }
        edges.add(down
                ? new Edge.Cubic(firstRow, endRow, winding, curve, fromT, fromX, fromY, toT)
                : new Edge.Cubic(firstRow, endRow, -winding, curve, toT, toX, toY, fromT));
    }

    /** Returns the first row at or below the position. */
    private int rowFrom(double y) {
        return (int) Math.clamp(Math.ceil(y), 0.0, rows);
    }
}
