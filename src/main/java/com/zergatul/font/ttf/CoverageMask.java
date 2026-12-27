package com.zergatul.font.ttf;

/**
 * Rendered glyph as unsigned 8-bit coverage, where 0 is outside of the shape and 255 is completely inside.
 *
 * <p>Rows go from top to bottom without padding, so the pixel in a given column and row of the mask is
 * {@code coverage[row * width + column]}. On the canvas it covers the square between {@code left + column, top + row}
 * and the next whole coordinates, with y pointing down. The offsets already include the position of the baseline.
 *
 * <p>The array is not copied, and records compare arrays by identity.
 */
record CoverageMask(int left, int top, int width, int height, byte[] coverage) {

    /** Mask without pixels. Its offsets have no meaning. */
    static final CoverageMask EMPTY = new CoverageMask(0, 0, 0, 0, new byte[0]);
}
