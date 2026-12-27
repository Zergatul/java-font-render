package com.zergatul.font.ttf;

/**
 * Smallest box around the lines and curves of an outline, in unhinted font units.
 *
 * <p>It is calculated from the shape and is unrelated to the {@link GlyphBounds} declared by the font. Control points
 * count only as far as they bend their curves. The box can have zero width or height.
 */
record OutlineBounds(double xMin, double yMin, double xMax, double yMax) {}
