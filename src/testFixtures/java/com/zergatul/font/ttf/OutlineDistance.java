package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.List;

/**
 * Measures the distance of points to the lines and curves of an outline. Curves are approximated with many short lines,
 * so distances are not exact, but independent of any rasterizer.
 */
final class OutlineDistance implements QuadraticPathSink {

    private static final int STEPS = 256; // for each curve

    private final List<double[]> lines = new ArrayList<>();
    private double startX;
    private double startY;
    private double currentX;
    private double currentY;

    private OutlineDistance() {}

    static OutlineDistance of(HintedGlyph glyph) {
        OutlineDistance distance = new OutlineDistance();
        int count = glyph.pointCount();
        boolean[] onCurve = new boolean[count];
        double[] xs = new double[count];
        double[] ys = new double[count];
        for (int i = 0; i < count; i++) {
            onCurve[i] = glyph.onCurve(i);
            xs[i] = glyph.x(i) / (double) F26Dot6.ONE;
            ys[i] = glyph.y(i) / (double) F26Dot6.ONE;
        }
        int[] ends = new int[glyph.contourCount()];
        for (int i = 0; i < ends.length; i++) {
            ends[i] = glyph.contourEnd(i);
        }
        GlyphOutline.trace(ends, onCurve, xs, ys, distance);
        return distance;
    }

    /** Returns the distance to the closest part of the outline in pixels. Contours of a single point do not count. */
    double from(double x, double y) {
        double smallest = Double.POSITIVE_INFINITY;
        for (double[] line : lines) {
            double dx = line[2] - line[0];
            double dy = line[3] - line[1];
            double t = Math.clamp(((x - line[0]) * dx + (y - line[1]) * dy) / (dx * dx + dy * dy), 0, 1);
            smallest = Math.min(smallest, Math.hypot(line[0] + t * dx - x, line[1] + t * dy - y));
        }
        return smallest;
    }

    @Override
    public void moveTo(double x, double y) {
        startX = currentX = x;
        startY = currentY = y;
    }

    @Override
    public void lineTo(double x, double y) {
        if (x != currentX || y != currentY) {
            lines.add(new double[] { currentX, currentY, x, y });
        }
        currentX = x;
        currentY = y;
    }

    @Override
    public void quadTo(double controlX, double controlY, double x, double y) {
        double fromX = currentX;
        double fromY = currentY;
        for (int i = 1; i <= STEPS; i++) {
            double t = i / (double) STEPS;
            lineTo((1 - t) * ((1 - t) * fromX + t * controlX) + t * ((1 - t) * controlX + t * x),
                    (1 - t) * ((1 - t) * fromY + t * controlY) + t * ((1 - t) * controlY + t * y));
        }
    }

    @Override
    public void closePath() {
        lineTo(startX, startY);
    }
}
