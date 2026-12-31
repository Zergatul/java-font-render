package com.zergatul.font.ttf;

/**
 * Box on the canvas in fractional pixels, with y pointing down. The box can have zero width or height.
 *
 * @param left   smallest x-coordinate
 * @param top    smallest y-coordinate
 * @param right  greatest x-coordinate
 * @param bottom greatest y-coordinate
 */
public record PixelBounds(double left, double top, double right, double bottom) {

    /**
     * Creates a box from its edges.
     *
     * @throws IllegalArgumentException if a coordinate is not finite or the edges are reversed on either axis
     */
    public PixelBounds {
        if (!Double.isFinite(left) || !Double.isFinite(top) || !Double.isFinite(right) || !Double.isFinite(bottom)) {
            throw new IllegalArgumentException("Cannot represent the bounds in pixels");
        }
        if (left > right || top > bottom) {
            throw new IllegalArgumentException("Reversed pixel bounds");
        }
    }

    /**
     * {@return the smallest box covering both, including any zero-width or zero-height edges}
     *
     * @param other box on the same canvas
     */
    public PixelBounds union(PixelBounds other) {
        return new PixelBounds(Math.min(left, other.left), Math.min(top, other.top),
                Math.max(right, other.right), Math.max(bottom, other.bottom));
    }
}
