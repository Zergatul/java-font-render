package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Points of an outline in font units, as far as the font contains them. Their numbers are those in the font for
 * TrueType outlines. For CFF and CFF2 outlines, they follow the order in which the charstring draws, with the control
 * points of a curve before its end.
 *
 * @param onCurve whether each point is on the curve, or else a control point
 * @param anchors for each control point of a cubic curve, the number of the end that it determines the direction of. It
 *                is -1 for all other points. A control point of a quadratic curve belongs to both ends.
 */
record GlyphPoints(double[] xs, double[] ys, boolean[] onCurve, int[] anchors) {

    static GlyphPoints of(FaceOutline outline) {
        int count = outline.pointCount();
        GlyphPoints points = new GlyphPoints(new double[count], new double[count], new boolean[count], new int[count]);
        Arrays.fill(points.anchors, -1);
        switch (outline) {
            case GlyphOutline trueType -> {
                for (int i = 0; i < count; i++) {
                    points.set(i, trueType.x(i), trueType.y(i), trueType.onCurve(i));
                }
            }
            case CffGlyphOutline cff -> cff.traceTo(points.new Collector());
        }
        return points;
    }

    int count() {
        return xs.length;
    }

    private void set(int point, double x, double y, boolean onCurve) {
        xs[point] = x;
        ys[point] = y;
        this.onCurve[point] = onCurve;
    }

    private final class Collector implements CubicPathSink {

        private int next;

        @Override
        public void moveTo(double x, double y) {
            set(next++, x, y, true);
        }

        @Override
        public void lineTo(double x, double y) {
            set(next++, x, y, true);
        }

        @Override
        public void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x,
                            double y) {
            anchors[next] = next - 1;
            set(next++, control1X, control1Y, false);
            anchors[next] = next + 1;
            set(next++, control2X, control2Y, false);
            set(next++, x, y, true);
        }

        @Override
        public void closePath() {}
    }
}
