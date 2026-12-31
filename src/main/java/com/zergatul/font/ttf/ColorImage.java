package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Pixels in color at a place on the canvas, onto which lines can be drawn. It is transparent at first.
 *
 * <p>Pixels are {@code 0xAARRGGBB} in sRGB, with components that are not multiplied by alpha. This is the layout
 * of {@code BufferedImage.TYPE_INT_ARGB}. Rows go from top to bottom without padding. Blending is done directly on
 * these values, without converting them to linear light.
 *
 * <p>The canvas has y pointing down, and the image can be anywhere on it, also at negative coordinates. For an image of
 * a line from {@link TextLine#toImage}, the text starts at x = 0 with its baseline at y = 0. To put it somewhere else,
 * copy the first pixel to {@code (x + left(), baselineY + top())}.
 *
 * <p>An image must not be used by several threads at the same time.
 */
public final class ColorImage {

    /** Largest number of pixels, which take 256 MiB. */
    static final int MAX_PIXELS = 1 << 26;

    private final int left;
    private final int top;
    private final int width;
    private final int height;
    private final int[] pixels;

    /**
     * Creates a transparent image.
     *
     * @param left canvas column of the first pixel
     * @param top  canvas row of the first pixel, with y pointing down
     * @throws IllegalArgumentException if the size is negative or too large, or if the image reaches beyond the range
     *                                  of coordinates
     */
    ColorImage(int left, int top, int width, int height) {
        if (width < 0 || height < 0 || (long) width * height > MAX_PIXELS) {
            throw new IllegalArgumentException("Unsupported image size: " + width + "x" + height);
        }
        if ((long) left + width > Integer.MAX_VALUE || (long) top + height > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Image is out of range: " + left + ", " + top);
        }
        this.left = left;
        this.top = top;
        this.width = width;
        this.height = height;
        pixels = new int[width * height];
    }

    /**
     * Creates a transparent image for an area extended to whole pixels, such as {@link PlacedTextLine#bounds()}.
     *
     * @param area canvas region to include
     * @return a new image with edges rounded out to whole pixels
     * @throws IllegalArgumentException if the area has more than 2<sup>26</sup> pixels or is too far away
     */
    public static ColorImage covering(PixelBounds area) {
        double left = Math.floor(area.left());
        double top = Math.floor(area.top());
        double width = Math.ceil(area.right()) - left;
        double height = Math.ceil(area.bottom()) - top;
        if (left != (int) left || top != (int) top || width != (int) width || height != (int) height) {
            throw new IllegalArgumentException("Area is out of range: " + area);
        }
        return new ColorImage((int) left, (int) top, (int) width, (int) height);
    }

    /** {@return the canvas column of the first pixel} */
    public int left() {
        return left;
    }

    /** {@return the canvas row of the first pixel} */
    public int top() {
        return top;
    }

    /** {@return the number of columns, which can be 0} */
    public int width() {
        return width;
    }

    /** {@return the number of rows, which can be 0} */
    public int height() {
        return height;
    }

    /** {@return the pixels without copying them} Changes of the array and of the image affect each other. */
    public int[] pixels() {
        return pixels;
    }

    /** Returns the color of any canvas pixel, which is transparent outside of the image. */
    int colorAt(int x, int y) {
        long column = (long) x - left;
        long row = (long) y - top;
        return column < 0 || row < 0 || column >= width || row >= height
                ? 0
                : pixels[(int) (row * width + column)];
    }

    /**
     * Replaces all pixels, for example by an opaque background before anything is drawn.
     *
     * @param color replacement color in straight-alpha {@code 0xAARRGGBB} format
     */
    public void fill(int color) {
        Arrays.fill(pixels, color);
    }

    /** Draws a layer over the current pixels. Parts outside of the image are ignored. */
    void draw(LayerMask layer) {
        draw(layer.placed(), layer.color());
    }

    /** Fills a mask with a color over the current pixels. Parts outside of the image are ignored. */
    void draw(PlacedMask placed, int color) {
        CoverageMask mask = placed.mask();
        // In long, because the mask can be anywhere.
        int firstColumn = Math.clamp((long) left - placed.left(), 0, mask.width());
        int endColumn = Math.clamp((long) left + width - placed.left(), firstColumn, mask.width());
        int firstRow = Math.clamp((long) top - placed.top(), 0, mask.height());
        int endRow = Math.clamp((long) top + height - placed.top(), firstRow, mask.height());
        if (firstColumn == endColumn) {
            return;
        }
        for (int row = firstRow; row < endRow; row++) {
            int source = row * mask.width() + firstColumn;
            int target = (placed.top() + row - top) * width + (placed.left() + firstColumn - left);
            for (int i = 0; i < endColumn - firstColumn; i++) {
                int coverage = Byte.toUnsignedInt(mask.coverage()[source + i]);
                if (coverage > 0) {
                    pixels[target + i] = over(pixels[target + i], color, coverage);
                }
            }
        }
    }

    /**
     * Puts a partially covered color over another one. Each component is rounded only once.
     *
     * @param below    color of the pixel so far
     * @param color    color to draw, whose alpha is multiplied by the coverage
     * @param coverage covered share of the pixel, from 0 to 255
     * @return the resulting color, or 0 if it is completely transparent
     */
    static int over(int below, int color, int coverage) {
        // Shares of both colors in the result, as multiples of 1 / 255^3
        long share = (long) (color >>> 24) * coverage * 255;
        long shareBelow = (below >>> 24) * (255L * 255 - share / 255);
        long total = share + shareBelow;
        int alpha = divide(total, 255 * 255);
        if (alpha == 0) {
            return 0;
        }
        int red = divide((color >> 16 & 0xFF) * share + (below >> 16 & 0xFF) * shareBelow, total);
        int green = divide((color >> 8 & 0xFF) * share + (below >> 8 & 0xFF) * shareBelow, total);
        int blue = divide((color & 0xFF) * share + (below & 0xFF) * shareBelow, total);
        return alpha << 24 | red << 16 | green << 8 | blue;
    }

    /** Divides and rounds to the nearest integer. */
    private static int divide(long value, long divisor) {
        return (int) ((value + divisor / 2) / divisor);
    }
}
