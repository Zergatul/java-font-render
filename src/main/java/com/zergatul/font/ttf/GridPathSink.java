package com.zergatul.font.ttf;

/** Splits the contours of a hinted glyph into parts that only go up or only go down, without rounding any point. */
abstract class GridPathSink implements PathSink {

    static final int PIXEL = GridPath.PIXEL;

    private long startX;
    private long startY;
    private long currentX;
    private long currentY;

    // All coordinates of the paths are exact, and so is multiplying them by a power of two.

    /** Returns the position on the grid along a row, for a point in pixels with y pointing up. */
    abstract long gridX(double x, double y);

    /** Returns the position on the grid across the rows, for a point in pixels with y pointing up. */
    abstract long gridY(double x, double y);

    /** Called before the first path of a contour, even if it has none. */
    void beginContour() {}

    void endContour() {}

    /**
     * Receives the parts of a contour in their order.
     *
     * <p>A curve that turns back is divided at a height that is not always a whole unit. It is rounded towards the
     * start of the curve, which does not move it to another row.
     *
     * @param direction  1 if y increases from the start to the end, or -1
     * @param turnsAtMax whether this is a part of a curve that turns back at the greater y
     */
    abstract void addPath(GridPath path, int direction, long fromY, long toY, boolean turnsAtMax);

    /** Receives a horizontal line, whose direction does not matter. */
    void addHorizontal(long y, long minX, long maxX) {}

    @Override
    public void moveTo(double x, double y) {
        startX = currentX = gridX(x, y);
        startY = currentY = gridY(x, y);
        beginContour();
    }

    @Override
    public void lineTo(double x, double y) {
        addLine(gridX(x, y), gridY(x, y));
    }

    @Override
    public void closePath() {
        addLine(startX, startY);
        endContour();
    }

    private void addLine(long x, long y) {
        long fromX = currentX;
        long fromY = currentY;
        currentX = x;
        currentY = y;
        if (y > fromY) {
            addPath(new GridPath.Line(fromX, fromY, x - fromX, y - fromY), 1, fromY, y, false);
        } else if (y < fromY) {
            addPath(new GridPath.Line(x, y, fromX - x, fromY - y), -1, fromY, y, false);
        } else {
            addHorizontal(y, Math.min(fromX, x), Math.max(fromX, x));
        }
    }

    @Override
    public void quadTo(double controlX, double controlY, double x, double y) {
        long fromX = currentX;
        long fromY = currentY;
        currentX = gridX(x, y);
        currentY = gridY(x, y);
        long bx = gridX(controlX, controlY) - fromX;
        long by = gridY(controlX, controlY) - fromY;
        long ax = currentX - fromX - 2 * bx;
        long ay = currentY - fromY - 2 * by;
        if (ay == 0 && by == 0) {
            long turnX = turns(ax, bx) ? turn(fromX, ax, bx) : fromX;
            addHorizontal(fromY, Math.min(Math.min(fromX, currentX), turnX),
                    Math.max(Math.max(fromX, currentX), turnX));
            return;
        }
        int slope = Long.signum(by != 0 ? by : ay);
        GridPath start = new GridPath.Curve(fromX, fromY, ax, ay, bx, by, slope);
        if (!turns(ay, by)) {
            addPath(start, slope, fromY, currentY, false);
            return;
        }
        long turnY = turn(fromY, ay, by);
        boolean turnsAtMax = slope > 0;
        addPath(start, slope, fromY, turnY, turnsAtMax);
        addPath(new GridPath.Curve(fromX, fromY, ax, ay, bx, by, -slope), -slope, turnY, currentY, turnsAtMax);
    }

    @Override
    public void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x, double y) {
        throw new UnsupportedOperationException("Hinted glyphs have no cubic curves");
    }

    /** Tells whether a coordinate of a curve turns back between its ends. See {@link GridPath.Curve}. */
    private static boolean turns(long a, long b) {
        return Long.signum(b) * Long.signum(a + b) < 0;
    }

    /** Returns the coordinate where a curve turns back, rounded to a whole unit towards its start. */
    private static long turn(long start, long a, long b) {
        return start + Long.signum(b) * (b * b / Math.abs(a));
    }
}
