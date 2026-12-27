package com.zergatul.font.ttf;

/**
 * Receives closed paths made of straight lines and quadratic curves.
 *
 * <p>Every path is one {@link #moveTo} call, any number of {@link #lineTo} and {@link #quadTo} calls and one
 * {@link #closePath} call. Each segment starts at the current point, which is where the previous call ended.
 *
 * <p>Paths and segments can be degenerate. A path can have no segments, and a segment can end where it starts.
 */
interface PathSink {

    /** Begins a path at the given point. */
    void moveTo(double x, double y);

    /** Adds a straight line to the given point. */
    void lineTo(double x, double y);

    /** Adds a quadratic curve with the given control point to {@code x, y}. */
    void quadTo(double controlX, double controlY, double x, double y);

    /**
     * Ends the path. If the current point differs from the one passed to {@link #moveTo}, a straight line between
     * them completes the path. That line is part of the shape and is not reported in any other way. A curve that
     * completes the path is always reported by {@link #quadTo}, and ends exactly at the starting point.
     */
    void closePath();
}
