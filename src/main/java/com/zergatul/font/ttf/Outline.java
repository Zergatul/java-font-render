package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Contours of a glyph, regardless of the format in which the font describes them. The implementations keep their own
 * points and units. Those that a face returns are in font units, see {@link FaceOutline}.
 */
interface Outline {

    int contourCount();

    /** Returns the number of points on contours and control points, not including any that the font only implies. */
    int pointCount();

    /**
     * Passes every contour to the sink as one closed path, in the original order and direction. Curves keep their type
     * and control points. Contours that enclose no area are passed on as well. All coordinates are finite.
     */
    void traceTo(PathSink sink);

    /**
     * Calculates the smallest box around the paths passed by {@link #traceTo}, without any rounding to pixels. Control
     * points count only as far as they bend their curves. Contours that enclose no area count too, even single points.
     * The result is empty only if there are no contours.
     */
    default Optional<OutlineBounds> bounds() {
        BoundsSink sink = new BoundsSink();
        traceTo(sink);
        return sink.bounds();
    }
}
