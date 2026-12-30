package com.zergatul.font.ttf;

/**
 * Rendered glyph as unsigned 8-bit coverage, where 0 is outside of the shape and 255 is completely inside.
 *
 * <p>Rows go from top to bottom without padding, so the pixel in a given column and row of the mask is
 * {@code coverage[row * width + column]}. It covers the square between {@code left + column, top + row} and the next
 * whole coordinates, with y pointing down.
 *
 * <p>The offsets are relative to the top left corner of the pixel that contains the glyph origin, not to the canvas.
 * Pixels above the baseline usually have negative y. {@link GlyphPosition#place} puts the mask on the canvas.
 *
 * <p>The array is not copied, and records compare arrays by identity. A mask can be shared by several places, so the
 * array must not be modified.
 */
record CoverageMask(int left, int top, int width, int height, byte[] coverage) {

    /** Mask without pixels. Its offsets have no meaning. */
    static final CoverageMask EMPTY = new CoverageMask(0, 0, 0, 0, new byte[0]);

    /** Tells whether there are no pixels at all. Otherwise, all of them can still be uncovered. */
    boolean isEmpty() {
        return coverage.length == 0;
    }
}
