package com.zergatul.font.ttf;

/** Receives closed paths made of straight lines and quadratic curves, such as those of {@link GlyphOutline}. */
interface QuadraticPathSink extends LinePathSink {

    /** Adds a quadratic curve with the given control point to {@code x, y}. */
    void quadTo(double controlX, double controlY, double x, double y);
}
