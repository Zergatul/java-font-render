package com.zergatul.font.ttf;

/**
 * Horizontal metrics of one glyph in font units. The advance width is unsigned, the bearing is signed.
 */
record GlyphMetrics(int advanceWidth, int leftSideBearing) {}
