package com.zergatul.font.ttf;

/**
 * Rendered glyph or color layer as unsigned 8-bit coverage, where 0 is outside of the shape and 255 is completely
 * inside.
 *
 * <p>Rows go from top to bottom without padding, so the pixel in a given column and row of the mask is
 * {@code coverage[row * width + column]}. It covers the square between {@code left + column, top + row} and the next
 * whole coordinates, with y pointing down.
 *
 * <p>The offsets are relative to the top left corner of the pixel that contains the glyph origin, not to the canvas.
 * Pixels above the baseline usually have negative y. Add {@link DeferredLayer#x()} and {@link DeferredLayer#y()} to get
 * the place on the canvas.
 *
 * <p><strong>Treat the array as read-only.</strong> It is not copied, so that it can be uploaded without any overhead,
 * and everyone who has the mask shares it. As long as nobody changes it, several threads can use a mask. Records compare
 * arrays by identity, so two masks with the same pixels are usually not equal. Compare {@link GlyphKey keys} instead.
 *
 * @param left     column of the first pixel relative to the glyph origin, without meaning if the mask is empty
 * @param top      row of the first pixel relative to the baseline, without meaning if the mask is empty
 * @param width    number of columns
 * @param height   number of rows
 * @param coverage one byte for each pixel, not a copy
 */
public record CoverageMask(int left, int top, int width, int height, byte[] coverage) {

    /** Mask without pixels. */
    static final CoverageMask EMPTY = new CoverageMask(0, 0, 0, 0, new byte[0]);

    /**
     * Creates a mask without copying the array.
     *
     * @throws IllegalArgumentException if the size is negative or does not match the array
     */
    public CoverageMask {
        if (width < 0 || height < 0 || (long) width * height != coverage.length) {
            throw new IllegalArgumentException(
                    "Mask of " + width + "x" + height + " pixels has " + coverage.length + " bytes of coverage");
        }
    }

    /**
     * {@return whether there are no pixels at all, as for a space} Remember such a mask like any other, so that it is
     * not requested again. If this is false, all pixels can still be uncovered.
     */
    public boolean isEmpty() {
        return coverage.length == 0;
    }
}
