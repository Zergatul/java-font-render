package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Renders unhinted outlines by testing a regular grid of points in every pixel. It serves as a reference for
 * correctness and is not optimized.
 *
 * <p>Coverage is the share of samples inside the shape, rounded to the nearest of 255 steps. A sample is inside if
 * the winding number of all contours together is not zero. If it is exactly on an edge, it belongs to the area to the
 * right of that edge, or below it if the edge is horizontal. Floating-point rounding can affect the classification
 * of samples on slanted or curved edges.
 *
 * <p>Curves are intersected with sample rows directly, without converting them to lines.
 */
final class SupersamplingRasterizer {

    static final int MAX_SAMPLES_PER_AXIS = 64;

    /** Largest width and height of a mask, which limits it to 64 MiB. */
    static final int MAX_SIZE = 8192;

    /** Largest distance in pixels from the canvas origin to the glyph origin, and from there to any part of the glyph. */
    static final int MAX_DISTANCE = 1 << 30;

    private SupersamplingRasterizer() {}

    /**
     * Renders an outline into a mask just large enough for its bounds, extended to whole pixels. Rows and columns
     * without coverage are not trimmed. The mask is empty if the bounds have no area.
     *
     * @param scale          pixels per font unit
     * @param originX        horizontal position of the glyph origin on the canvas in pixels, can be fractional
     * @param baselineY      vertical position of the baseline on the canvas in pixels, pointing down, can be fractional
     * @param samplesPerAxis number of sample rows and columns in each pixel, evenly spaced and centered
     * @throws IllegalArgumentException if an argument is out of range, or the result would be too large or too far away
     */
    static CoverageMask rasterize(
            GlyphOutline outline, double scale, double originX, double baselineY, int samplesPerAxis) {
        if (!(scale > 0 && scale < Double.POSITIVE_INFINITY)) {
            throw new IllegalArgumentException("Scale must be positive and finite: " + scale);
        }
        if (!(Math.abs(originX) <= MAX_DISTANCE && Math.abs(baselineY) <= MAX_DISTANCE)) {
            throw new IllegalArgumentException("Glyph origin is out of range: " + originX + ", " + baselineY);
        }
        if (samplesPerAxis < 1 || samplesPerAxis > MAX_SAMPLES_PER_AXIS) {
            throw new IllegalArgumentException("Samples per axis must be between 1 and " + MAX_SAMPLES_PER_AXIS
                    + ": " + samplesPerAxis);
        }

        Optional<OutlineBounds> bounds = outline.bounds();
        if (bounds.isEmpty()) {
            return CoverageMask.EMPTY;
        }

        // Whole pixels are set aside so that they do not affect the precision, and thus the coverage.
        int wholeX = (int) Math.floor(originX);
        int wholeY = (int) Math.floor(baselineY);
        double fractionX = originX - wholeX;
        double fractionY = baselineY - wholeY;

        double xMin = fractionX + scale * bounds.get().xMin();
        double xMax = fractionX + scale * bounds.get().xMax();
        double yMin = fractionY - scale * bounds.get().yMax();
        double yMax = fractionY - scale * bounds.get().yMin();
        if (!(xMin >= -MAX_DISTANCE && xMax <= MAX_DISTANCE && yMin >= -MAX_DISTANCE && yMax <= MAX_DISTANCE)) {
            throw new IllegalArgumentException("Scaled glyph is out of range");
        }
        if (xMin == xMax || yMin == yMax) {
            return CoverageMask.EMPTY;
        }

        int left = (int) Math.floor(xMin);
        int top = (int) Math.floor(yMin);
        long width = (long) Math.ceil(xMax) - left;
        long height = (long) Math.ceil(yMax) - top;
        if (width > MAX_SIZE || height > MAX_SIZE) {
            throw new IllegalArgumentException("Mask is too large: " + width + "x" + height);
        }

        EdgeSink sink = new EdgeSink(
                scale, fractionX - left, fractionY - top, samplesPerAxis, (int) height * samplesPerAxis);
        outline.traceTo(sink);
        byte[] coverage = fill(sink.edges(), (int) width, (int) height, samplesPerAxis);
        return new CoverageMask(wholeX + left, wholeY + top, (int) width, (int) height, coverage);
    }

    private static byte[] fill(List<Edge> edges, int width, int height, int samplesPerAxis) {
        List<Edge> pending = new ArrayList<>(edges);
        pending.sort(Comparator.comparingInt(Edge::firstRow));
        List<Edge> active = new ArrayList<>();
        int next = 0;

        int columns = width * samplesPerAxis;
        int[] windingChanges = new int[columns + 1]; // The last one is for edges to the right of all samples.
        int[] samplesInside = new int[width];
        int samplesPerPixel = samplesPerAxis * samplesPerAxis;
        byte[] coverage = new byte[width * height];
        for (int y = 0; y < height; y++) {
            Arrays.fill(samplesInside, 0);
            for (int row = y * samplesPerAxis; row < (y + 1) * samplesPerAxis; row++) {
                int currentRow = row;
                active.removeIf(edge -> edge.endRow() <= currentRow);
                while (next < pending.size() && pending.get(next).firstRow() == row) {
                    active.add(pending.get(next++));
                }

                Arrays.fill(windingChanges, 0);
                for (Edge edge : active) {
                    // A crossing affects the samples exactly at it and to the right.
                    int column = (int) Math.clamp(Math.ceil(edge.crossing(row)), 0.0, columns);
                    windingChanges[column] += edge.winding();
                }

                int winding = 0;
                for (int column = 0; column < columns; column++) {
                    winding += windingChanges[column];
                    if (winding != 0) {
                        samplesInside[column / samplesPerAxis]++;
                    }
                }
            }
            for (int x = 0; x < width; x++) {
                coverage[y * width + x] = (byte) ((samplesInside[x] * 255 + samplesPerPixel / 2) / samplesPerPixel);
            }
        }
        return coverage;
    }
}
