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
 * <p>Quadratic and cubic curves are intersected with sample rows directly, without converting them to lines or to each
 * other.
 *
 * @param samplesPerAxis number of sample rows and columns in each pixel, evenly spaced and centered
 */
record ReferenceSupersamplingRasterizer(int samplesPerAxis) implements Rasterizer {

    static final int MAX_SAMPLES_PER_AXIS = 64;

    /** Largest width and height of a mask, which limits it to 64 MiB. */
    static final int MAX_SIZE = 8192;

    ReferenceSupersamplingRasterizer {
        if (samplesPerAxis < 1 || samplesPerAxis > MAX_SAMPLES_PER_AXIS) {
            throw new IllegalArgumentException("Samples per axis must be between 1 and " + MAX_SAMPLES_PER_AXIS
                    + ": " + samplesPerAxis);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>The mask is just large enough for the bounds of the outline, extended to whole pixels. Rows and columns
     * without coverage are not trimmed. The mask is empty if the bounds have no area.
     */
    @Override
    public CoverageMask rasterize(Outline outline, double scale, double fractionX, double fractionY) {
        if (!(scale > 0 && scale < Double.POSITIVE_INFINITY)) {
            throw new IllegalArgumentException("Scale must be positive and finite: " + scale);
        }
        if (!(fractionX >= 0 && fractionX < 1 && fractionY >= 0 && fractionY < 1)) {
            throw new IllegalArgumentException("Fractions must be at least 0 and less than 1: "
                    + fractionX + ", " + fractionY);
        }

        Optional<OutlineBounds> bounds = outline.bounds();
        if (bounds.isEmpty()) {
            return CoverageMask.EMPTY;
        }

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
        byte[] coverage = fill(sink.edges(), (int) width, (int) height);
        return new CoverageMask(left, top, (int) width, (int) height, coverage);
    }

    private byte[] fill(List<Edge> edges, int width, int height) {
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
