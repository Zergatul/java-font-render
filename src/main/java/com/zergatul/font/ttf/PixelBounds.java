package com.zergatul.font.ttf;

/**
 * Box on the canvas in fractional pixels, with y pointing down. The box can have zero width or height.
 */
record PixelBounds(double left, double top, double right, double bottom) {

    PixelBounds {
        if (!Double.isFinite(left) || !Double.isFinite(top) || !Double.isFinite(right) || !Double.isFinite(bottom)) {
            throw new IllegalArgumentException("Cannot represent the bounds in pixels");
        }
    }

    /** Returns the smallest box covering both, including any zero-width or zero-height edges. */
    PixelBounds union(PixelBounds other) {
        return new PixelBounds(Math.min(left, other.left), Math.min(top, other.top),
                Math.max(right, other.right), Math.max(bottom, other.bottom));
    }
}
