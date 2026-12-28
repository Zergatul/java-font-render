package com.zergatul.font.ttf;

import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.util.ArrayList;
import java.util.List;

/**
 * Replaces the cubic curves of a path by quadratic ones that are almost the same. The library never does this. The
 * result only serves to compare how the rasterizer draws both kinds of curves.
 */
final class QuadraticApproximation {

    private final List<Point> points = new ArrayList<>();
    private final List<Integer> ends = new ArrayList<>();
    private final double tolerance;
    private int start;

    private QuadraticApproximation(int unitsPerEm) {
        tolerance = unitsPerEm / 65536.0;
    }

    /**
     * Converts a path of AWT, whose y points down.
     *
     * @param unitsPerEm determines the allowed error, which is 1/65536 of it
     */
    static GlyphOutline convert(Shape path, int unitsPerEm, int id) throws FontFormatException {
        QuadraticApproximation builder = new QuadraticApproximation(unitsPerEm);
        try {
            builder.append(path.getPathIterator(AffineTransform.getScaleInstance(1, -1)));
        } catch (FontFormatException e) {
            throw new FontFormatException("glyph " + id + ": " + e.getMessage());
        }
        return builder.build(id);
    }

    private void append(PathIterator path) throws FontFormatException {
        double[] coords = new double[6];
        while (!path.isDone()) {
            switch (path.currentSegment(coords)) {
                case PathIterator.SEG_MOVETO -> {
                    close();
                    add(coords[0], coords[1], true);
                }
                case PathIterator.SEG_LINETO -> add(coords[0], coords[1], true);
                case PathIterator.SEG_QUADTO -> {
                    add(coords[0], coords[1], false);
                    add(coords[2], coords[3], true);
                }
                case PathIterator.SEG_CUBICTO -> {
                    Point p = points.getLast();
                    cubic(p.x, p.y, coords[0], coords[1], coords[2], coords[3], coords[4], coords[5], 0);
                }
                case PathIterator.SEG_CLOSE -> close();
            }
            path.next();
        }
        close();
    }

    private void cubic(double x0, double y0, double x1, double y1, double x2, double y2, double x3, double y3,
                       int depth) throws FontFormatException {
        // Elevating this quadratic back to a cubic displaces the two inner controls by +/- (dx,dy)/6.
        // Their largest displacement bounds the error everywhere, including between sample points.
        double dx = x0 - 3 * x1 + 3 * x2 - x3;
        double dy = y0 - 3 * y1 + 3 * y2 - y3;
        if (Math.hypot(dx, dy) <= 6 * tolerance) {
            add((3 * (x1 + x2) - x0 - x3) / 4, (3 * (y1 + y2) - y0 - y3) / 4, false);
            add(x3, y3, true);
            return;
        }
        if (depth >= 16) {
            throw new FontFormatException("cannot approximate cubic curve");
        }
        // Split at t = 1/2, preserving both endpoints and the original contour direction.
        double ax = (x0 + x1) / 2, ay = (y0 + y1) / 2;
        double bx = (x1 + x2) / 2, by = (y1 + y2) / 2;
        double cx = (x2 + x3) / 2, cy = (y2 + y3) / 2;
        double ux = (ax + bx) / 2, uy = (ay + by) / 2;
        double vx = (bx + cx) / 2, vy = (by + cy) / 2;
        double mx = (ux + vx) / 2, my = (uy + vy) / 2;
        cubic(x0, y0, ax, ay, ux, uy, mx, my, depth + 1);
        cubic(mx, my, vx, vy, cx, cy, x3, y3, depth + 1);
    }

    private void add(double x, double y, boolean onCurve) throws FontFormatException {
        if (!Double.isFinite(x) || !Double.isFinite(y) || points.size() >= 65536) {
            throw new FontFormatException("invalid or excessively complex path");
        }
        points.add(new Point(x, y, onCurve));
    }

    private void close() {
        if (points.size() == start) {
            return;
        }
        if (points.size() > start + 1 && points.getLast().equals(points.get(start))) {
            points.removeLast(); // The quadratic path closes back to the first point implicitly.
        }
        ends.add(points.size() - 1);
        start = points.size();
    }

    private GlyphOutline build(int id) {
        double[] xs = new double[points.size()];
        double[] ys = new double[points.size()];
        boolean[] onCurve = new boolean[points.size()];
        for (int i = 0; i < points.size(); i++) {
            Point point = points.get(i);
            xs[i] = point.x;
            ys[i] = point.y;
            onCurve[i] = point.onCurve;
        }
        return new GlyphOutline(ends.stream().mapToInt(Integer::intValue).toArray(), onCurve, xs, ys, false, id);
    }

    private record Point(double x, double y, boolean onCurve) {}
}
