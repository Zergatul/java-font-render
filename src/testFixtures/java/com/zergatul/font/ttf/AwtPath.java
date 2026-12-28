package com.zergatul.font.ttf;

import java.awt.geom.Path2D;

/** Copies outlines to paths of AWT. Lines and curves keep their type. */
final class AwtPath implements PathSink {

    private final Path2D.Double path = new Path2D.Double(Path2D.WIND_NON_ZERO);

    private AwtPath() {}

    /** Returns a path in units of the outline. As usual in AWT, y points down. */
    static Path2D of(Outline outline) {
        AwtPath sink = new AwtPath();
        outline.traceTo(sink);
        return sink.path;
    }

    @Override
    public void moveTo(double x, double y) {
        path.moveTo(x, -y);
    }

    @Override
    public void lineTo(double x, double y) {
        path.lineTo(x, -y);
    }

    @Override
    public void quadTo(double controlX, double controlY, double x, double y) {
        path.quadTo(controlX, -controlY, x, -y);
    }

    @Override
    public void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x, double y) {
        path.curveTo(control1X, -control1Y, control2X, -control2Y, x, -y);
    }

    @Override
    public void closePath() {
        path.closePath();
    }
}
