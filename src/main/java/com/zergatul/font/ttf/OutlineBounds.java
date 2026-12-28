package com.zergatul.font.ttf;

/**
 * Smallest box around the lines and curves of an outline, in the units of that outline and without hinting.
 *
 * <p>It is calculated from the shape and is unrelated to the {@link GlyphBounds} declared by the font. Control points
 * count only as far as they bend their curves. The box can have zero width or height.
 */
record OutlineBounds(double xMin, double yMin, double xMax, double yMax) {

    /** Tells whether the box is neither empty nor just a line or point, which would draw nothing. */
    boolean hasArea() {
        return xMin < xMax && yMin < yMax;
    }
}
