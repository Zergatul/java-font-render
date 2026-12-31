package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Renders hinted glyphs with one bit per pixel, with or without {@linkplain DropOutControl drop-out control}.
 *
 * <p>A pixel is filled if its center is inside the shape or exactly on the outline. A center is inside if the winding
 * number of all contours together is not zero. The outline includes both sides of a stem, the borders of holes, edges
 * between overlapping contours and contours without area. Only contours that consist of a single point draw nothing.
 * This is the rule that FreeType applies to monochrome glyphs, which the TrueType specification only describes for
 * simple cases. Unlike {@link ReferenceSupersamplingRasterizer}, it does not prefer any side of the shape.
 *
 * <p>The points of a hinted glyph are fixed-point numbers, so the position of a pixel center relative to a line or
 * curve is always decided without rounding. Only positions that are clearly between two centers are calculated with
 * floating-point numbers. Without drop-out control the result is independent of contour direction and starting point, and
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

    private MonochromeRasterizer() {}

    /**
     * Renders a glyph whose origin is at the corner between four pixels, without drop-out control.
     *
     * <p>The mask only contains 0 and 255. Its size and offsets follow the same rules as those of
     * {@link ReferenceSupersamplingRasterizer}, so both cover the same pixels of a glyph.
     *
     * @throws IllegalArgumentException if the mask or the number of crossings would be too large
     */
    static CoverageMask rasterize(HintedGlyph glyph) {
        return glyph.bounds().map(bounds -> rasterize(glyph, PixelBox.covering(bounds))).orElse(CoverageMask.EMPTY);
    }

    /**
     * Renders a glyph like {@link #rasterize}, and then adds the pixels that its font requests with
     * {@link HintedGlyph#dropOutControl} for parts that would disappear. It never removes any.
     *
     * <p>The mask covers the same pixels, or one more on some sides. This happens for lines between two rows or columns
     * of pixels, and for curves whose control points are further away.
     *
     * @throws IllegalArgumentException if the mask or the number of crossings would be too large
     */
    static CoverageMask rasterizeWithDropOutControl(HintedGlyph glyph) {
        return renderWithStatistics(glyph).mask();
    }

    /**
     * Returns the area of the mask from {@link #rasterizeWithDropOutControl} without rendering it, or empty if there is
     * none. It has whole pixels with y pointing up. Not all of its sides necessarily have a filled pixel.
     */
    static Optional<OutlineBounds> boundsWithDropOutControl(HintedGlyph glyph) {
        return glyph.bounds().map(bounds -> {
            PixelBox plain = PixelBox.covering(bounds);
            return DropOutFiller.isNeeded(glyph) ? plain.union(PixelBox.allowed(glyph, plain)) : plain;
        }).filter(PixelBox::hasArea).map(box -> new OutlineBounds(box.left, -box.bottom, box.right, -box.top));
    }

    record Result(CoverageMask mask, int addedPixels) {}

    /** Counts the pixels added by drop-out control during rendering, so the viewer needs only one mask. */
    static Result renderWithStatistics(HintedGlyph glyph) {
        Optional<OutlineBounds> bounds = glyph.bounds();
        if (bounds.isEmpty()) {
            return new Result(CoverageMask.EMPTY, 0);
        }
        PixelBox plain = PixelBox.covering(bounds.get());
        if (!DropOutFiller.isNeeded(glyph)) {
            return new Result(rasterize(glyph, plain), 0);
        }
        PixelBox allowed = PixelBox.allowed(glyph, plain);
        PixelBox box = plain.union(allowed);
        CoverageMask mask = rasterize(glyph, box);
        int added = DropOutFiller.fill(glyph, mask, allowed);
        return new Result(mask, added);
    }

    private static CoverageMask rasterize(HintedGlyph glyph, PixelBox box) {
        int width = box.right - box.left;
        int height = box.bottom - box.top;
        if (width == 0 || height == 0) {
            return CoverageMask.EMPTY; // The outline is a line between two rows or columns of pixels, or a point.
        }
        if (width > MAX_SIZE || height > MAX_SIZE) {
            throw new IllegalArgumentException("Mask is too large: " + width + "x" + height);
        }

        byte[] coverage = new byte[width * height];
        CrossingSink sink = new CrossingSink(box.left, box.top, width, coverage);
        glyph.traceTo(sink);
        fill(sink.edges, width, height, coverage);
        return new CoverageMask(box.left, box.top, width, height, coverage);
    }

    /** Checks the number of times that the outline meets the center of a row or column so far. */
    static long checkCrossings(long crossings) {
        if (crossings > MAX_CROSSINGS) {
            throw new IllegalArgumentException("Outline crosses too many rows of pixels");
        }
        return crossings;
    }

    /** Pixels relative to the origin with y pointing down, where the right and bottom ones are not included. */
    record PixelBox(int left, int top, int right, int bottom) {

        /** Returns all pixels that a shape touches. */
        private static PixelBox covering(OutlineBounds bounds) {
            // The coordinates have 32 bits, so these fit as well. An error in the last digits of a calculated extremum
            // does not matter, since the centers of pixels are not close to their sides.
            return new PixelBox((int) Math.floor(bounds.xMin()), (int) Math.floor(-bounds.yMax()),
                    (int) Math.ceil(bounds.xMax()), (int) Math.ceil(-bounds.yMin()));
        }

        /**
         * Returns the pixels that drop-out control can fill. They are at most one away from the outline.
         *
         * @param plain pixels that the outline touches
         */
        private static PixelBox allowed(HintedGlyph glyph, PixelBox plain) {
            return ofCenters(glyph).intersection(plain.extended());
        }

        private boolean hasArea() {
            return left < right && top < bottom;
        }

        /**
         * Returns the pixels whose centers are between the outermost points, including control points. In a direction
         * without any center, this is the pixel at the middle, or the right or upper one if the middle is between two.
         */
        private static PixelBox ofCenters(HintedGlyph glyph) {
            int minX = Integer.MAX_VALUE;
            int minY = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxY = Integer.MIN_VALUE;
            for (int i = 0; i < glyph.pointCount(); i++) {
                minX = Math.min(minX, glyph.x(i));
                minY = Math.min(minY, glyph.y(i));
                maxX = Math.max(maxX, glyph.x(i));
                maxY = Math.max(maxY, glyph.y(i));
            }
            return new PixelBox(first(minX, maxX), -end(minY, maxY), end(minX, maxX), -first(minY, maxY));
        }

        private static int first(int min, int max) {
            int first = firstCenter(min);
            return first < endOfCenters(max) ? first : middle(min, max);
        }

        private static int end(int min, int max) {
            int end = endOfCenters(max);
            return firstCenter(min) < end ? end : middle(min, max) + 1;
        }

        private static int firstCenter(int min) {
            return (int) Math.ceilDiv((long) min - F26Dot6.ONE / 2, F26Dot6.ONE);
        }

        private static int endOfCenters(int max) {
            return (int) Math.floorDiv((long) max + F26Dot6.ONE / 2, F26Dot6.ONE);
        }

        private static int middle(int min, int max) {
            return (int) Math.floorDiv((long) min + max, 2 * F26Dot6.ONE);
        }

        private PixelBox extended() {
            return new PixelBox(left - 1, top - 1, right + 1, bottom + 1);
        }

        private PixelBox intersection(PixelBox other) {
            return new PixelBox(Math.max(left, other.left), Math.max(top, other.top),
                    Math.min(right, other.right), Math.min(bottom, other.bottom));
        }

        private PixelBox union(PixelBox other) {
            return new PixelBox(Math.min(left, other.left), Math.min(top, other.top),
                    Math.max(right, other.right), Math.max(bottom, other.bottom));
        }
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
    private record Edge(int firstRow, int lastRow, int endRow, int winding, GridPath path) {}

    /** Collects the edges of all contours, and draws horizontal lines through the centers of a row directly. */
    private static final class CrossingSink extends GridPathSink {

        private final long originX;
        private final long originY;
        private final int width;
        private final byte[] coverage;
        private final List<Edge> edges = new ArrayList<>();
        private long crossings;

        private CrossingSink(int left, int top, int width, byte[] coverage) {
            originX = (long) left * PIXEL + PIXEL / 2;
            originY = (long) top * PIXEL + PIXEL / 2;
            this.width = width;
            this.coverage = coverage;
        }

        @Override
        long gridX(double x, double y) {
            return (long) (x * PIXEL) - originX;
        }

        @Override
        long gridY(double x, double y) {
            return (long) (-y * PIXEL) - originY;
        }

        /**
         * Where two parts continue in the same direction, only the lower one changes the winding number at their common
         * point. Both parts of a curve that turns back include this point, and cancel out there.
         */
        @Override
        void addPath(GridPath path, int direction, long fromY, long toY, boolean turnsAtMax) {
            long bottomY = Math.max(fromY, toY);
            int firstRow = (int) Math.ceilDiv(Math.min(fromY, toY), PIXEL);
            int lastRow = (int) Math.floorDiv(bottomY, PIXEL);
            if (firstRow > lastRow) {
                return;
            }
            crossings = checkCrossings(crossings + lastRow - firstRow + 1);
            int endRow = turnsAtMax ? lastRow + 1 : (int) Math.ceilDiv(bottomY, PIXEL);
            edges.add(new Edge(firstRow, lastRow, endRow, direction, path));
        }

        /** Fills the pixels whose centers are on the line, including its ends. */
        @Override
        void addHorizontal(long y, long minX, long maxX) {
            if (minX == maxX || Math.floorMod(y, PIXEL) != 0) {
                return; // Points only matter as ends of other lines.
            }
            int rowStart = (int) (y / PIXEL) * width;
            int first = (int) Math.ceilDiv(minX, PIXEL);
            int last = (int) Math.floorDiv(maxX, PIXEL);
            if (first <= last) {
                Arrays.fill(coverage, rowStart + first, rowStart + last + 1, (byte) 255);
            }
        }
    }
}
