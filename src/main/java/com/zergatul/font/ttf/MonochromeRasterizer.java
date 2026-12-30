package com.zergatul.font.ttf;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Renders hinted glyphs with one bit per pixel, without drop-out control.
 *
 * <p>A pixel is filled if its center is inside the shape or exactly on the outline. A center is inside if the winding
 * number of all contours together is not zero. The outline includes both sides of a stem, the borders of holes, edges
 * between overlapping contours and contours without area. Only contours that consist of a single point draw nothing.
 * This is the rule that FreeType applies to monochrome glyphs, which the TrueType specification only describes for
 * simple cases. Unlike {@link ReferenceSupersamplingRasterizer}, it does not prefer any side of the shape.
 *
 * <p>The points of a hinted glyph are fixed-point numbers, so the position of a pixel center relative to a line or
 * curve is always decided without rounding. Only positions that are clearly between two centers are calculated with
 * floating-point numbers. The result therefore does not depend on the direction or the first point of a contour, and
 * mirroring a glyph mirrors its pixels. FreeType rounds intersections instead, so it can fill other pixels if their
 * centers are close to the outline.
 */
final class MonochromeRasterizer {

    /** Largest width and height of a mask, which limits it to 64 MiB. */
    static final int MAX_SIZE = ReferenceSupersamplingRasterizer.MAX_SIZE;

    /**
     * Limit on how many times the outline can meet the center of a row, which limits the time. Real glyphs stay far
     * below it at any size.
     */
    static final int MAX_CROSSINGS = 1 << 24;

    /** Units per pixel. Points need 64, and those implied halfway between two control points need 128. */
    private static final int PIXEL = 2 * F26Dot6.ONE;

    private MonochromeRasterizer() {}

    /**
     * Renders a glyph whose origin is at the corner between four pixels.
     *
     * <p>The mask only contains 0 and 255. Its size and offsets follow the same rules as those of
     * {@link ReferenceSupersamplingRasterizer}, so both cover the same pixels of a glyph.
     *
     * @throws IllegalArgumentException if the mask or the number of crossings would be too large
     */
    static CoverageMask rasterize(HintedGlyph glyph) {
        Optional<OutlineBounds> bounds = glyph.bounds();
        if (bounds.isEmpty()) {
            return CoverageMask.EMPTY;
        }
        // The coordinates have 32 bits, so these fit as well. An error in the last digits of a calculated extremum does
        // not matter, since the centers of pixels are not close to their sides.
        int left = (int) Math.floor(bounds.get().xMin());
        int top = (int) Math.floor(-bounds.get().yMax());
        int width = (int) Math.ceil(bounds.get().xMax()) - left;
        int height = (int) Math.ceil(-bounds.get().yMin()) - top;
        if (width == 0 || height == 0) {
            return CoverageMask.EMPTY; // The outline is a line between two rows or columns of pixels, or a point.
        }
        if (width > MAX_SIZE || height > MAX_SIZE) {
            throw new IllegalArgumentException("Mask is too large: " + width + "x" + height);
        }

        byte[] coverage = new byte[width * height];
        CrossingSink sink = new CrossingSink(left, top, width, coverage);
        glyph.traceTo(sink);
        fill(sink.edges, width, height, coverage);
        return new CoverageMask(left, top, width, height, coverage);
    }

    private static void fill(List<Edge> edges, int width, int height, byte[] coverage) {
        edges.sort(Comparator.comparingInt(Edge::firstRow));
        List<Edge> active = new ArrayList<>();
        int next = 0;
        int[] windingChanges = new int[width + 1]; // The last one is for edges to the right of all centers.
        for (int row = 0; row < height; row++) {
            int currentRow = row;
            active.removeIf(edge -> edge.lastRow < currentRow);
            while (next < edges.size() && edges.get(next).firstRow == row) {
                active.add(edges.get(next++));
            }
            if (active.isEmpty()) {
                continue;
            }

            Arrays.fill(windingChanges, 0);
            int start = row * width;
            for (Edge edge : active) {
                int position = edge.path.position(row);
                int column = position + 1 >> 1; // first center at the crossing or to the right of it
                if ((position & 1) == 0) {
                    coverage[start + column] = (byte) 255;
                }
                if (row < edge.endRow) {
                    windingChanges[column] += edge.winding;
                }
            }
            int winding = 0;
            for (int column = 0; column < width; column++) {
                winding += windingChanges[column];
                if (winding != 0) {
                    coverage[start + column] = (byte) 255;
                }
            }
        }
    }

    /**
     * Part of the outline that only goes up or only goes down.
     *
     * @param firstRow first row whose center it reaches
     * @param lastRow  last row whose center it reaches
     * @param endRow   first row where it does not change the winding number anymore. This is the last row if the edge
     *                 ends exactly there, because the edge below continues from this point if there is one.
     * @param winding  change of the winding number from left to right, either 1 or -1
     */
    private record Edge(int firstRow, int lastRow, int endRow, int winding, Path path) {}

    /** Line or curve on a grid whose origin is the center of the first pixel, with y pointing down. */
    private sealed interface Path {

        /**
         * Returns where the path crosses the centers of a row that it reaches, in halves of a column. So the number is
         * even only if the crossing is exactly at the center of a pixel. All positions between two centers are the
         * same odd number.
         */
        int position(int row);
    }

    private static int exactly(long column) {
        return (int) (2 * column);
    }

    private static int before(long column) {
        return (int) (2 * column - 1);
    }

    /** Line through a point with a direction whose y is positive. */
    private record Line(long x, long y, long directionX, long directionY) implements Path {

        @Override
        public int position(int row) {
            long numerator = x * directionY + ((long) row * PIXEL - y) * directionX;
            long denominator = PIXEL * directionY;
            long column = Math.ceilDiv(numerator, denominator);
            return numerator == column * denominator ? exactly(column) : before(column);
        }
    }

    /**
     * Part of a quadratic curve, whose points are {@code a t² + 2 b t + start} for t from 0 to 1.
     *
     * @param slope 1 for the part where y increases with t, or -1 where it decreases
     */
    private record Curve(long startX, long startY, long ax, long ay, long bx, long by, int slope) implements Path {

        /**
         * Part of a pixel that is much more than the rounding errors of an estimated position. These are below 1e-8,
         * since the size of the mask limits all coordinates.
         */
        private static final double TOLERANCE = 1e-6;

        @Override
        public int position(int row) {
            double estimate = estimate(row) / PIXEL;
            long nearest = Math.round(estimate);
            if (Math.abs(estimate - nearest) > TOLERANCE) {
                return before((long) Math.ceil(estimate));
            }
            int side = side(row, nearest);
            return side == 0 ? exactly(nearest) : before(side < 0 ? nearest : nearest + 1);
        }

        private double estimate(int row) {
            long c = startY - (long) row * PIXEL;
            // Half of the vertical slope at the crossing. Neither formula subtracts similar numbers.
            double root = slope * Math.sqrt(discriminant(c));
            double t = Long.signum(by) == slope ? -c / (by + root) : (root - by) / ay;
            return startX + t * (2 * bx + t * ax);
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

    /** Splits contours into edges, and draws horizontal lines through the centers of a row directly. */
    private static final class CrossingSink implements PathSink {

        private final long originX;
        private final long originY;
        private final int width;
        private final byte[] coverage;
        private final List<Edge> edges = new ArrayList<>();
        private long crossings;
        private long startX;
        private long startY;
        private long currentX;
        private long currentY;

        private CrossingSink(int left, int top, int width, byte[] coverage) {
            originX = (long) left * PIXEL + PIXEL / 2;
            originY = (long) top * PIXEL + PIXEL / 2;
            this.width = width;
            this.coverage = coverage;
        }

        // All coordinates of the paths are exact, and so is multiplying them by a power of two.

        private long gridX(double x) {
            return (long) (x * PIXEL) - originX;
        }

        private long gridY(double y) {
            return (long) (-y * PIXEL) - originY;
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
        public void closePath() {
            addLine(startX, startY);
        }

        private void addLine(long x, long y) {
            long fromX = currentX;
            long fromY = currentY;
            currentX = x;
            currentY = y;
            if (y > fromY) {
                addEdge(new Line(fromX, fromY, x - fromX, y - fromY), fromY, y, false, 1);
            } else if (y < fromY) {
                addEdge(new Line(x, y, fromX - x, fromY - y), y, fromY, false, -1);
            } else {
                drawHorizontal(y, Math.min(fromX, x), Math.max(fromX, x));
            }
        }

        @Override
        public void quadTo(double controlX, double controlY, double x, double y) {
            long fromX = currentX;
            long fromY = currentY;
            currentX = gridX(x);
            currentY = gridY(y);
            long bx = gridX(controlX) - fromX;
            long by = gridY(controlY) - fromY;
            long ax = currentX - fromX - 2 * bx;
            long ay = currentY - fromY - 2 * by;
            if (ay == 0 && by == 0) {
                long turnX = turns(ax, bx) ? turn(fromX, ax, bx) : fromX;
                drawHorizontal(fromY, Math.min(Math.min(fromX, currentX), turnX),
                        Math.max(Math.max(fromX, currentX), turnX));
                return;
            }
            int slope = Long.signum(by != 0 ? by : ay);
            Curve start = new Curve(fromX, fromY, ax, ay, bx, by, slope);
            if (!turns(ay, by)) {
                addEdge(start, Math.min(fromY, currentY), Math.max(fromY, currentY), false, slope);
                return;
            }
            long turnY = turn(fromY, ay, by);
            boolean turnsAtBottom = slope > 0;
            addEdge(start, Math.min(fromY, turnY), Math.max(fromY, turnY), turnsAtBottom, slope);
            addEdge(new Curve(fromX, fromY, ax, ay, bx, by, -slope),
                    Math.min(turnY, currentY), Math.max(turnY, currentY), turnsAtBottom, -slope);
        }

        @Override
        public void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x,
                            double y) {
            throw new UnsupportedOperationException("Hinted glyphs have no cubic curves");
        }

        /** Tells whether a coordinate of a curve turns back between its ends. See {@link Curve} for the parameters. */
        private static boolean turns(long a, long b) {
            return Long.signum(b) * Long.signum(a + b) < 0;
        }

        /** Returns the coordinate where a curve turns back, rounded to a whole unit towards its start. */
        private static long turn(long start, long a, long b) {
            return start + Long.signum(b) * (b * b / Math.abs(a));
        }

        /**
         * Adds a part of the outline between two heights.
         *
         * <p>Where two parts continue in the same direction, only the lower one changes the winding number at their
         * common point. A curve that turns back is divided at a height that is not always a whole unit. Both of its
         * parts include this point, and cancel out there.
         */
        private void addEdge(Path path, long topY, long bottomY, boolean turnsAtBottom, int winding) {
            int firstRow = (int) Math.ceilDiv(topY, PIXEL);
            int lastRow = (int) Math.floorDiv(bottomY, PIXEL);
            if (firstRow > lastRow) {
                return;
            }
            crossings += lastRow - firstRow + 1;
            if (crossings > MAX_CROSSINGS) {
                throw new IllegalArgumentException("Outline crosses too many rows of pixels");
            }
            int endRow = turnsAtBottom ? lastRow + 1 : (int) Math.ceilDiv(bottomY, PIXEL);
            edges.add(new Edge(firstRow, lastRow, endRow, winding, path));
        }

        /** Fills the pixels whose centers are on a horizontal line, including its ends. */
        private void drawHorizontal(long y, long fromX, long toX) {
            if (fromX == toX || Math.floorMod(y, PIXEL) != 0) {
                return; // Points only matter as ends of other lines.
            }
            int rowStart = (int) (y / PIXEL) * width;
            int first = (int) Math.ceilDiv(fromX, PIXEL);
            int last = (int) Math.floorDiv(toX, PIXEL);
            if (first <= last) {
                Arrays.fill(coverage, rowStart + first, rowStart + last + 1, (byte) 255);
            }
        }
    }
}
