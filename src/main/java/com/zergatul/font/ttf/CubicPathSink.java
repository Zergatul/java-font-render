package com.zergatul.font.ttf;

/**
 * Receives closed paths made of straight lines and cubic curves, in the same way as {@link PathSink} receives those
 * with quadratic ones.
 *
 * <p>Every path is one {@link #moveTo} call, any number of {@link #lineTo} and {@link #cubicTo} calls and one
 * {@link #closePath} call. Each segment starts at the current point, which is where the previous call ended.
 */
interface CubicPathSink {

    /** Begins a path at the given point. */
    void moveTo(double x, double y);

    /** Adds a straight line to the given point. */
    void lineTo(double x, double y);

    /** Adds a cubic curve to {@code x, y}, with one control point for its start and one for its end. */
    void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x, double y);

    /**
     * Ends the path. If the current point differs from the one passed to {@link #moveTo}, a straight line between
     * them completes the path. That line is part of the shape and is not reported in any other way.
     */
    void closePath();
}
