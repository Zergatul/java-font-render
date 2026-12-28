package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts paths from font units to a grid of samples and splits them into edges.
 *
 * <p>An edge crosses a sample row if its upper end is on or above the row and its lower end is below it. Where two
 * edges meet exactly on a row, this counts one crossing if the path continues in the same vertical direction. If it
 * turns back, there are either none or two opposite ones at the same position. Horizontal lines cross nothing.
 *
 * <p>Edges are calculated in a fixed direction, not in that of the path. The same segment passed both ways therefore
 * has identical crossings with opposite windings.
 */
final class EdgeSink implements QuadraticPathSink {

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

    /**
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
    }

    @Override
    public void lineTo(double x, double y) {
        addLine(gridX(x), gridY(y));
    }

    @Override
    public void quadTo(double controlX, double controlY, double x, double y) {
        double fromX = currentX;
        double fromY = currentY;
        double toX = gridX(x);
        double toY = gridY(y);
        double middleX = gridX(controlX);
        double middleY = gridY(controlY);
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
            edges.add(new Edge.Curve(firstRow, endRow, direction, fromX, fromY, controlX, controlY, toX, toY));
        } else {
            edges.add(new Edge.Curve(firstRow, endRow, direction, toX, toY, controlX, controlY, fromX, fromY));
        }
    }

    /** Returns the first row at or below the position. */
    private int rowFrom(double y) {
        return (int) Math.clamp(Math.ceil(y), 0.0, rows);
    }
}
