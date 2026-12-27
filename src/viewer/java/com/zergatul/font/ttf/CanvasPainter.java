package com.zergatul.font.ttf;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Paints the parts of the canvas that glyphs and lines of text have in common: pixels, grid, samples and tags.
 *
 * <p>Pixels, grid lines and samples are placed on whole device pixels, so they stay sharp and meet without gaps at
 * any zoom and display scaling. Everything else is antialiased at its exact position.
 */
abstract class CanvasPainter {

    /** Zoom from which the pixel grid is visible. */
    static final double MIN_GRID_ZOOM = 6;

    /** Smallest distance between visible sample locations on the screen. It also limits their number. */
    static final double MIN_SAMPLE_SPACING = 7;

    /** Below this number of device pixels, scaling an image is faster than filling rectangles. */
    private static final double MIN_RECTANGLE_ZOOM = 3;

    protected static final Color HALO = new Color(255, 255, 255, 215);
    protected static final Font TAG_FONT = Theme.font(Font.PLAIN, 0.95f);

    private static final Color GRID = new Color(135, 147, 163, 110);
    private static final Color HINT_BACKGROUND = new Color(0x27, 0x30, 0x3D, 235);
    private static final Color SAMPLE_ON_PAPER = new Color(0x44, 0x50, 0x60);
    private static final Color SAMPLE_ON_INK = new Color(0xF2, 0xF5, 0xF8);

    /** Colors of all coverage levels. */
    protected enum Shades {

        /** Ink blended with paper in advance. */
        ON_PAPER {
            @Override
            Color color(int coverage) {
                return new Color(
                        blend(Theme.PAPER.getRed(), Theme.INK.getRed(), coverage),
                        blend(Theme.PAPER.getGreen(), Theme.INK.getGreen(), coverage),
                        blend(Theme.PAPER.getBlue(), Theme.INK.getBlue(), coverage));
            }
        },

        /** Ink that is blended with whatever is already painted. */
        TRANSLUCENT {
            @Override
            Color color(int coverage) {
                return new Color(Theme.INK.getRed(), Theme.INK.getGreen(), Theme.INK.getBlue(), coverage);
            }
        };

        private final Color[] colors = new Color[256];
        private final IndexColorModel model;

        Shades() {
            int[] argb = new int[colors.length];
            for (int i = 0; i < colors.length; i++) {
                colors[i] = color(i);
                argb[i] = colors[i].getRGB();
            }
            model = new IndexColorModel(8, argb.length, argb, 0, true, -1, DataBuffer.TYPE_BYTE);
        }

        /** Blends in proportion to the coverage, without gamma correction. */
        abstract Color color(int coverage);

        private static int blend(int paper, int ink, int coverage) {
            return paper + Math.round((ink - paper) * coverage / 255f);
        }
    }

    protected final Graphics2D graphics;
    protected final int width;
    protected final int height;
    protected final Viewport viewport;
    protected final AffineTransform screen; // from screen units to device pixels
    protected final List<String> hiddenDetails = new ArrayList<>(); // enabled overlays that need a larger zoom

    protected CanvasPainter(Graphics2D graphics, int width, int height, Viewport viewport) {
        this.graphics = graphics;
        this.width = width;
        this.height = height;
        this.viewport = viewport;
        screen = graphics.getTransform();
    }

    // Pixels

    /**
     * Paints the pixels and everything that is aligned with them. Changes to the transform are undone.
     *
     * @param hovered pixel to highlight, or null
     */
    protected final void paintPixels(
            CanvasContent content, Shades shades, int samplesPerAxis, Set<Overlay> overlays, Point hovered) {
        graphics.setTransform(new AffineTransform());
        paintMask(content.placed(), shades);
        if (overlays.contains(Overlay.PIXEL_GRID)) {
            paintGrid();
        }
        if (overlays.contains(Overlay.SAMPLES)) {
            paintSamples(content, samplesPerAxis);
        }
        if (hovered != null && viewport.zoom() >= MIN_RECTANGLE_ZOOM) {
            paintHoveredPixel(hovered);
        }
        graphics.setTransform(screen);
    }

    private void paintMask(PlacedMask placed, Shades shades) {
        CoverageMask mask = placed.mask();
        if (mask.width() == 0) {
            return;
        }
        int left = placed.left();
        int top = placed.top();
        double zoom = viewport.zoom() * screen.getScaleX();
        if (zoom < MIN_RECTANGLE_ZOOM) {
            AffineTransform transform = new AffineTransform(screen);
            transform.translate(viewport.toScreenX(left), viewport.toScreenY(top));
            transform.scale(viewport.zoom(), viewport.zoom());
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, zoom < 1
                    ? RenderingHints.VALUE_INTERPOLATION_BILINEAR
                    : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            graphics.drawImage(image(mask, shades), transform, null);
            return;
        }

        int firstColumn = Math.max(firstVisibleColumn() - left, 0);
        int endColumn = Math.min(endVisibleColumn() - left, mask.width());
        int firstRow = Math.max(firstVisibleRow() - top, 0);
        int endRow = Math.min(endVisibleRow() - top, mask.height());
        for (int row = firstRow; row < endRow; row++) {
            int y = deviceY(top + row);
            int rowHeight = deviceY(top + row + 1) - y;
            int column = firstColumn;
            while (column < endColumn) {
                byte coverage = mask.coverage()[row * mask.width() + column];
                int start = column++;
                while (column < endColumn && mask.coverage()[row * mask.width() + column] == coverage) {
                    column++;
                }
                if (coverage != 0) {
                    int x = deviceX(left + start);
                    graphics.setColor(shades.colors[Byte.toUnsignedInt(coverage)]);
                    graphics.fillRect(x, y, deviceX(left + column) - x, rowHeight);
                }
            }
        }
    }

    private void paintGrid() {
        if (viewport.zoom() < MIN_GRID_ZOOM) {
            hiddenDetails.add("pixel grid (" + percent(MIN_GRID_ZOOM) + ")");
            return;
        }
        int left = screenToDeviceX(0);
        int top = screenToDeviceY(0);
        int right = screenToDeviceX(width);
        int bottom = screenToDeviceY(height);
        graphics.setColor(GRID);
        for (int x = firstVisibleColumn(); x <= endVisibleColumn(); x++) {
            graphics.fillRect(deviceX(x), top, 1, bottom - top);
        }
        for (int y = firstVisibleRow(); y <= endVisibleRow(); y++) {
            graphics.fillRect(left, deviceY(y), right - left, 1);
        }
    }

    private void paintSamples(CanvasContent content, int samples) {
        double minZoom = samples * MIN_SAMPLE_SPACING;
        if (viewport.zoom() < minZoom) {
            hiddenDetails.add("samples (" + percent(minZoom) + ")");
            return;
        }
        CoverageMask mask = content.placed().mask();
        int left = content.placed().left();
        int top = content.placed().top();
        int firstColumn = Math.max(firstVisibleColumn(), left);
        int endColumn = Math.min(endVisibleColumn(), left + mask.width());
        int firstRow = Math.max(firstVisibleRow(), top);
        int endRow = Math.min(endVisibleRow(), top + mask.height());
        int size = Math.max(2, (int) Math.round(2 * screen.getScaleX()));
        for (int y = firstRow; y < endRow; y++) {
            for (int x = firstColumn; x < endColumn; x++) {
                int coverage = content.coverageAt(x, y).orElse(0);
                graphics.setColor(coverage < 128 ? SAMPLE_ON_PAPER : SAMPLE_ON_INK);
                for (int i = 0; i < samples; i++) {
                    int sampleY = centered(screenToDevice(
                            viewport.toScreenY(y + (i + 0.5) / samples), screen.getScaleY(), screen.getTranslateY()),
                            size);
                    for (int j = 0; j < samples; j++) {
                        int sampleX = centered(screenToDevice(
                                viewport.toScreenX(x + (j + 0.5) / samples),
                                screen.getScaleX(), screen.getTranslateX()), size);
                        graphics.fillRect(sampleX, sampleY, size, size);
                    }
                }
            }
        }
    }

    private void paintHoveredPixel(Point pixel) {
        int x = deviceX(pixel.x);
        int y = deviceY(pixel.y);
        int right = deviceX(pixel.x + 1);
        int bottom = deviceY(pixel.y + 1);
        graphics.setColor(HALO);
        graphics.drawRect(x - 1, y - 1, right - x + 2, bottom - y + 2);
        graphics.setColor(Theme.TEXT);
        graphics.drawRect(x, y, right - x, bottom - y);
    }

    // Lines

    /** Draws a line that stands out from dark and light pixels alike. */
    protected final void paintLine(Shape shape, Color color, Stroke stroke) {
        paintHalo(shape);
        paintStroke(shape, color, stroke);
    }

    protected final void paintHalo(Shape shape) {
        paintStroke(shape, HALO, new BasicStroke(3.75f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
    }

    protected final void paintStroke(Shape shape, Color color, Stroke stroke) {
        graphics.setColor(color);
        graphics.setStroke(stroke);
        graphics.draw(shape);
    }

    protected static Stroke dashed(float width, float dash) {
        return new BasicStroke(
                width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[] { dash, dash * 0.75f }, 0);
    }

    protected static Shape circle(double x, double y, double radius) {
        return new Ellipse2D.Double(x - radius, y - radius, 2 * radius, 2 * radius);
    }

    // Text

    /** Paints text to the right of the position, or to the left of it if requested. */
    protected final void paintTag(String text, Color color, double x, double y, boolean alignRight) {
        graphics.setFont(TAG_FONT);
        FontMetrics metrics = graphics.getFontMetrics();
        int textWidth = metrics.stringWidth(text);
        float left = (float) (alignRight ? x - textWidth : x);
        graphics.setColor(HALO);
        graphics.fill(new Rectangle2D.Double(
                left - 3, y - metrics.getAscent(), textWidth + 6, metrics.getAscent() + metrics.getDescent()));
        graphics.setColor(color);
        graphics.drawString(text, left, (float) y);
    }

    protected final void paintHint() {
        if (hiddenDetails.isEmpty()) {
            return;
        }
        String hint = "Zoom in to see " + String.join(", ", hiddenDetails);
        graphics.setFont(Theme.font(Font.PLAIN, 1));
        FontMetrics metrics = graphics.getFontMetrics();
        int boxWidth = metrics.stringWidth(hint) + 24;
        int boxHeight = metrics.getHeight() + 10;
        int x = (width - boxWidth) / 2;
        int y = height - 10 - boxHeight;
        graphics.setColor(HINT_BACKGROUND);
        graphics.fillRoundRect(x, y, boxWidth, boxHeight, boxHeight, boxHeight);
        graphics.setColor(Color.WHITE);
        graphics.drawString(hint, x + 12, y + 5 + metrics.getAscent());
    }

    static String percent(double zoom) {
        if (zoom < 0.0001) {
            return "<0.01%";
        }
        if (zoom < 0.01) {
            return String.format(Locale.US, "%.2f%%", zoom * 100);
        }
        return String.format(Locale.US, zoom < 0.1 ? "%,.1f%%" : "%,.0f%%", zoom * 100);
    }

    /** Wraps the coverage without copying it. */
    private static BufferedImage image(CoverageMask mask, Shades shades) {
        var buffer = new DataBufferByte(mask.coverage(), mask.coverage().length);
        var raster = Raster.createInterleavedRaster(
                buffer, mask.width(), mask.height(), mask.width(), 1, new int[] { 0 }, null);
        return new BufferedImage(shades.model, raster, false, null);
    }

    // Coordinates

    private int firstVisibleColumn() {
        return (int) Math.floor(viewport.toCanvasX(0));
    }

    private int endVisibleColumn() {
        return (int) Math.ceil(viewport.toCanvasX(width));
    }

    private int firstVisibleRow() {
        return (int) Math.floor(viewport.toCanvasY(0));
    }

    private int endVisibleRow() {
        return (int) Math.ceil(viewport.toCanvasY(height));
    }

    /** Returns the device column where a canvas pixel starts. */
    protected final int deviceX(int x) {
        return screenToDeviceX(viewport.toScreenX(x));
    }

    /** Returns the device row where a canvas pixel starts. */
    protected final int deviceY(int y) {
        return screenToDeviceY(viewport.toScreenY(y));
    }

    private int screenToDeviceX(double x) {
        return (int) Math.round(screenToDevice(x, screen.getScaleX(), screen.getTranslateX()));
    }

    private int screenToDeviceY(double y) {
        return (int) Math.round(screenToDevice(y, screen.getScaleY(), screen.getTranslateY()));
    }

    private static double screenToDevice(double value, double scale, double offset) {
        return value * scale + offset;
    }

    private static int centered(double center, int size) {
        return (int) Math.round(center - size / 2.0);
    }
}
