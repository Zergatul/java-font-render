package com.zergatul.font.ttf;

/**
 * Mask at a place on the canvas. The mask is shared, not copied.
 *
 * <p>The offsets are the canvas coordinates of the top left corner of the mask, with y pointing down. They replace
 * those of the mask itself, and have no meaning if the mask is empty.
 */
record PlacedMask(int left, int top, CoverageMask mask) {}
