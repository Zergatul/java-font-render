package com.zergatul.font.ttf;

/** Receives closed paths made of straight lines and cubic curves, such as those of {@link CharStringOutline}. */
interface CubicPathSink extends LinePathSink {

    /** Adds a cubic curve to {@code x, y}, with one control point for its start and one for its end. */
    void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x, double y);
}
