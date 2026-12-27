package com.zergatul.font.ttf;

import java.awt.Font;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.geom.AffineTransform;
import java.awt.geom.PathIterator;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Viewer-only bridge from AWT's CFF paths to the quadratic outlines used by the renderer. */
final class CffOutline {

    private static final FontRenderContext CONTEXT = new FontRenderContext(null, true, true);

    private final List<Point> points = new ArrayList<>();
    private final List<Integer> ends = new ArrayList<>();
    private final double tolerance;
    private int start;

    private CffOutline(int unitsPerEm) {
        tolerance = unitsPerEm / 65536.0;
    }

    /** The font is sized to one pixel per font unit. Select by ID to avoid shaping or fallback. */
    static GlyphData read(Font font, int id, String format, Optional<HmtxTable> hmtx) throws FontFormatException {
        Shape path = font.createGlyphVector(CONTEXT, new int[] { id }).getGlyphOutline(0);
        GlyphOutline outline = convert(path, font.getSize(), id);
        return new GlyphData(id, format + " (AWT → quadratic)", outline, outline.bounds(), Optional.empty(),
                hmtx.map(table -> table.metrics(id)), GlyphData.ImpliedPoints.of(outline));
    }

    static GlyphOutline convert(Shape path, int unitsPerEm, int id) throws FontFormatException {
        CffOutline builder = new CffOutline(unitsPerEm);
        builder.append(path.getPathIterator(AffineTransform.getScaleInstance(1, -1)));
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
            throw new FontFormatException("Cannot approximate CFF curve");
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
            throw new FontFormatException("Invalid or excessively complex CFF outline");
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
