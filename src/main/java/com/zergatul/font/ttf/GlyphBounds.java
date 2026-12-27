package com.zergatul.font.ttf;

/**
 * Bounding box in font units, exactly as declared in the glyph header. It is not verified against the points.
 */
record GlyphBounds(int xMin, int yMin, int xMax, int yMax) {}
