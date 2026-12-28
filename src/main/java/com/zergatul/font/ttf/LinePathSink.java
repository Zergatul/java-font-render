package com.zergatul.font.ttf;

/**
 * Receives closed paths, as far as they are the same for all types of outlines.
 *
 * <p>Every path is one {@link #moveTo} call, any number of calls for lines and curves and one {@link #closePath} call.
 * Each segment starts at the current point, which is where the previous call ended.
 *
 * <p>Paths and segments can be degenerate. A path can have no segments, and a segment can end where it starts.
 *
 * <p>Curves are added by {@link QuadraticPathSink}, {@link CubicPathSink} and {@link PathSink}, which accepts both. An
 * outline can only be traced to a sink that has a method for each type of curve in it, so none can get lost.
 */
interface LinePathSink {

    /** Begins a path at the given point. */
    void moveTo(double x, double y);

    /** Adds a straight line to the given point. */
    void lineTo(double x, double y);

    /**
     * Ends the path. If the current point differs from the one passed to {@link #moveTo}, a straight line between
     * them completes the path. That line is part of the shape and is not reported in any other way. A curve that
     * completes the path is always reported as such, and ends exactly at the starting point.
     */
    void closePath();
}
