package com.zergatul.font.ttf;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Paints one frame of the canvas. The glyph itself comes only from the coverage mask.
 *
 * <p>Pixels, grid lines and samples are placed on whole device pixels, so they stay sharp and meet without gaps at
 * any zoom and display scaling. Everything else is antialiased at its exact position.
 */
final class GlyphPainter {

    /** Zoom from which the pixel grid is visible. */
    static final double MIN_GRID_ZOOM = 6;

    /** Smallest distance between visible sample locations on the screen. It also limits their number. */
    static final double MIN_SAMPLE_SPACING = 7;

    private static final int MAX_VISIBLE_POINTS = 4000;
    private static final int MAX_VISIBLE_INDICES = 1000;

    /** Below this number of device pixels, scaling an image is faster than filling rectangles. */
    private static final double MIN_RECTANGLE_ZOOM = 3;

    private static final Color GRID = new Color(135, 147, 163, 110);
    private static final Color HALO = new Color(255, 255, 255, 215);
    private static final Color HINT_BACKGROUND = new Color(0x27, 0x30, 0x3D, 235);
    private static final Color SAMPLE_ON_PAPER = new Color(0x44, 0x50, 0x60);
    private static final Color SAMPLE_ON_INK = new Color(0xF2, 0xF5, 0xF8);
    private static final Font TAG_FONT = Theme.font(Font.PLAIN, 0.95f);
    private static final Color[] SHADES = shades();
    private static final IndexColorModel SHADE_MODEL = shadeModel();

    private final Graphics2D graphics;
    private final int width;
    private final int height;
    private final Viewport viewport;
    private final GlyphRender render;
    private final List<String> hiddenDetails = new ArrayList<>(); // enabled overlays that need a larger zoom

    private final AffineTransform screen; // from screen units to device pixels

    private GlyphPainter(Graphics2D graphics, int width, int height, Viewport viewport, GlyphRender render) {
        this.graphics = graphics;
        this.width = width;
        this.height = height;
        this.viewport = viewport;
        this.render = render;
        screen = graphics.getTransform();
    }

    /**
     * Paints everything on a background that is already filled with {@link Theme#PAPER}.
     *
     * @param hovered pixel to highlight, or null
     */
    static void paint(
            Graphics2D graphics, int width, int height, Viewport viewport, GlyphRender render,
            Set<Overlay> overlays, Point hovered) {
        new GlyphPainter(graphics, width, height, viewport, render).paint(overlays, hovered);
    }

    private void paint(Set<Overlay> overlays, Point hovered) {
        Theme.setHints(graphics);
        graphics.setTransform(new AffineTransform());
        paintMask();
        if (overlays.contains(Overlay.PIXEL_GRID)) {
            paintGrid();
        }
        if (overlays.contains(Overlay.SAMPLES)) {
            paintSamples();
        }
        if (hovered != null && viewport.zoom() >= MIN_RECTANGLE_ZOOM) {
            paintHoveredPixel(hovered);
        }
        graphics.setTransform(screen);

        paintBounds(overlays);
        if (overlays.contains(Overlay.BASELINE)) {
            paintBaseline();
        }
        if (overlays.contains(Overlay.ADVANCE)) {
            render.glyph().metrics().ifPresent(this::paintAdvance);
        }
        if (overlays.contains(Overlay.OUTLINE)) {
            paintOutline();
        }
        paintPoints(overlays);
        paintHint();
    }

    // Pixels

    private void paintMask() {
        CoverageMask mask = render.placed().mask();
        if (mask.width() == 0) {
            return;
        }
        int left = render.placed().left();
        int top = render.placed().top();
        double zoom = viewport.zoom() * screen.getScaleX();
        if (zoom < MIN_RECTANGLE_ZOOM) {
            AffineTransform transform = new AffineTransform(screen);
            transform.translate(viewport.toScreenX(left), viewport.toScreenY(top));
            transform.scale(viewport.zoom(), viewport.zoom());
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, zoom < 1
                    ? RenderingHints.VALUE_INTERPOLATION_BILINEAR
                    : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            graphics.drawImage(image(mask), transform, null);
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
                    graphics.setColor(SHADES[Byte.toUnsignedInt(coverage)]);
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

    private void paintSamples() {
        int samples = render.settings().samplesPerAxis();
        double minZoom = samples * MIN_SAMPLE_SPACING;
        if (viewport.zoom() < minZoom) {
            hiddenDetails.add("samples (" + percent(minZoom) + ")");
            return;
        }
        CoverageMask mask = render.placed().mask();
        int left = render.placed().left();
        int top = render.placed().top();
        int firstColumn = Math.max(firstVisibleColumn(), left);
        int endColumn = Math.min(endVisibleColumn(), left + mask.width());
        int firstRow = Math.max(firstVisibleRow(), top);
        int endRow = Math.min(endVisibleRow(), top + mask.height());
        int size = Math.max(2, (int) Math.round(2 * screen.getScaleX()));
        for (int y = firstRow; y < endRow; y++) {
            for (int x = firstColumn; x < endColumn; x++) {
                int coverage = render.coverageAt(x, y).orElse(0);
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

    private void paintBounds(Set<Overlay> overlays) {
        Optional<Shape> computed = render.glyph().bounds()
                .filter(_ -> overlays.contains(Overlay.COMPUTED_BOUNDS))
                .map(bounds -> rectangle(bounds.xMin(), bounds.yMin(), bounds.xMax(), bounds.yMax()));
        Optional<Shape> declared = render.glyph().declaredBounds()
                .filter(_ -> overlays.contains(Overlay.DECLARED_BOUNDS))
                .map(bounds -> rectangle(bounds.xMin(), bounds.yMin(), bounds.xMax(), bounds.yMax()));
        // Both boxes are often the same. Halos go first, so that the computed one stays visible between the dashes.
        computed.ifPresent(this::paintHalo);
        declared.ifPresent(this::paintHalo);
        computed.ifPresent(shape -> paintStroke(shape, Overlay.COMPUTED_BOUNDS.color, new BasicStroke(1.75f)));
        declared.ifPresent(shape -> paintStroke(shape, Overlay.DECLARED_BOUNDS.color, dashed(1.75f, 7)));
    }

    /** Converts a box from font units to the screen. */
    private Shape rectangle(double xMin, double yMin, double xMax, double yMax) {
        double left = screenX(xMin);
        double top = screenY(yMax);
        return new Rectangle2D.Double(left, top, screenX(xMax) - left, screenY(yMin) - top);
    }

    private void paintBaseline() {
        double x = screenX(0);
        double y = screenY(0);
        Color color = Overlay.BASELINE.color;
        paintLine(new Line2D.Double(0, y, width, y), color, new BasicStroke(1.25f));
        paintLine(new Line2D.Double(x, 0, x, height), color, dashed(1.25f, 3));
        if (y > 0 && y < height) {
            paintTag("baseline", color, 8, y - 6, false);
        }
        if (x > 0 && x < width) {
            paintTag("origin", color, x - 6, 20, true);
        }
    }

    private void paintAdvance(GlyphMetrics metrics) {
        double x = screenX(metrics.advanceWidth());
        paintLine(new Line2D.Double(x, 0, x, height), Overlay.ADVANCE.color, dashed(1.25f, 6));
        if (x > 0 && x < width) {
            String pixels = String.format(Locale.ROOT, "%.2f px", metrics.advanceWidth() * render.scale());
            String text = "advance " + pixels;
            boolean fits = x + 12 + graphics.getFontMetrics(TAG_FONT).stringWidth(text) <= width;
            paintTag(text, Overlay.ADVANCE.color, fits ? x + 6 : x - 6, fits ? 20 : 38, !fits);
        }
    }

    private void paintOutline() {
        AffineTransform transform = new AffineTransform(
                render.scale() * viewport.zoom(), 0, 0, -render.scale() * viewport.zoom(), screenX(0), screenY(0));
        Shape shape = render.path().createTransformedShape(transform);
        paintLine(shape, Overlay.OUTLINE.color, new BasicStroke(1.75f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
    }

    /** Draws a line that stands out from dark and light pixels alike. */
    private void paintLine(Shape shape, Color color, Stroke stroke) {
        paintHalo(shape);
        paintStroke(shape, color, stroke);
    }

    private void paintHalo(Shape shape) {
        paintStroke(shape, HALO, new BasicStroke(3.75f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
    }

    private void paintStroke(Shape shape, Color color, Stroke stroke) {
        graphics.setColor(color);
        graphics.setStroke(stroke);
        graphics.draw(shape);
    }

    private static Stroke dashed(float width, float dash) {
        return new BasicStroke(
                width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[] { dash, dash * 0.75f }, 0);
    }

    // Points

    private void paintPoints(Set<Overlay> overlays) {
        GlyphOutline outline = render.glyph().outline();
        GlyphData.ImpliedPoints implied = render.glyph().impliedPoints();
        boolean showPoints = overlays.contains(Overlay.POINTS);
        boolean showIndices = overlays.contains(Overlay.POINT_INDICES);
        List<Integer> visible = new ArrayList<>();
        if (showPoints || showIndices) {
            for (int i = 0; i < outline.pointCount(); i++) {
                if (isVisible(outline.x(i), outline.y(i))) {
                    visible.add(i);
                }
            }
        }
        List<Integer> visibleImplied = new ArrayList<>();
        if (overlays.contains(Overlay.IMPLIED_POINTS)) {
            for (int i = 0; i < implied.count(); i++) {
                if (isVisible(implied.xs()[i], implied.ys()[i])) {
                    visibleImplied.add(i);
                }
            }
        }

        if (visible.size() + visibleImplied.size() > MAX_VISIBLE_POINTS) {
            hiddenDetails.add("points");
            return;
        }
        for (int i : visibleImplied) {
            paintMarker(Marker.IMPLIED, screenX(implied.xs()[i]), screenY(implied.ys()[i]), graphics);
        }
        if (showPoints) {
            for (int i : visible) {
                Marker marker = outline.onCurve(i) ? Marker.ON_CURVE : Marker.OFF_CURVE;
                paintMarker(marker, screenX(outline.x(i)), screenY(outline.y(i)), graphics);
            }
        }
        if (showIndices) {
            if (visible.size() > MAX_VISIBLE_INDICES) {
                hiddenDetails.add("point indices");
            } else {
                paintIndices(outline, visible);
            }
        }
    }

    /** Puts each index next to its point where it does not cover another one. */
    private void paintIndices(GlyphOutline outline, List<Integer> points) {
        graphics.setFont(Theme.font(Font.PLAIN, 0.9f));
        FontMetrics metrics = graphics.getFontMetrics();
        int labelHeight = metrics.getAscent() + 2;
        List<Rectangle> occupied = new ArrayList<>();
        boolean omitted = false;
        for (int point : points) {
            String text = Integer.toString(point);
            int labelWidth = metrics.stringWidth(text) + 6;
            int x = (int) Math.round(screenX(outline.x(point)));
            int y = (int) Math.round(screenY(outline.y(point)));
            Rectangle[] candidates = {
                    new Rectangle(x + 6, y - 4 - labelHeight, labelWidth, labelHeight),
                    new Rectangle(x + 6, y + 4, labelWidth, labelHeight),
                    new Rectangle(x - 6 - labelWidth, y - 4 - labelHeight, labelWidth, labelHeight),
                    new Rectangle(x - 6 - labelWidth, y + 4, labelWidth, labelHeight),
            };
            Rectangle place = null;
            for (Rectangle candidate : candidates) {
                if (occupied.stream().noneMatch(candidate::intersects)) {
                    place = candidate;
                    break;
                }
            }
            if (place == null) {
                omitted = true;
                continue;
            }
            occupied.add(place);
            graphics.setColor(HALO);
            graphics.fillRoundRect(place.x, place.y, place.width, place.height, 6, 6);
            graphics.setColor(Overlay.POINT_INDICES.color);
            graphics.drawString(text, place.x + 3, place.y + metrics.getAscent());
        }
        if (omitted) {
            hiddenDetails.add("all point indices");
        }
    }

    enum Marker { ON_CURVE, OFF_CURVE, IMPLIED }

    /** Paints a point centered at the given position. The legend uses the same markers. */
    static void paintMarker(Marker marker, double x, double y, Graphics2D graphics) {
        graphics.setStroke(new BasicStroke(1.75f));
        switch (marker) {
            case ON_CURVE -> {
                graphics.setColor(Color.WHITE);
                graphics.fill(circle(x, y, 5));
                graphics.setColor(Overlay.POINTS.color);
                graphics.fill(circle(x, y, 3.75));
            }
            case OFF_CURVE -> {
                graphics.setColor(Color.WHITE);
                graphics.fill(circle(x, y, 5));
                graphics.setColor(Overlay.OFF_CURVE);
                graphics.draw(circle(x, y, 3.25));
            }
            case IMPLIED -> {
                graphics.setColor(Color.WHITE);
                graphics.fill(diamond(x, y, 5.75));
                graphics.setColor(Overlay.IMPLIED_POINTS.color);
                graphics.fill(diamond(x, y, 4));
            }
        }
    }

    private static Shape circle(double x, double y, double radius) {
        return new Ellipse2D.Double(x - radius, y - radius, 2 * radius, 2 * radius);
    }

    private static Shape diamond(double x, double y, double radius) {
        Path2D.Double path = new Path2D.Double();
        path.moveTo(x, y - radius);
        path.lineTo(x + radius, y);
        path.lineTo(x, y + radius);
        path.lineTo(x - radius, y);
        path.closePath();
        return path;
    }

    private boolean isVisible(double x, double y) {
        double screenX = screenX(x);
        double screenY = screenY(y);
        return screenX >= -6 && screenX <= width + 6 && screenY >= -6 && screenY <= height + 6;
    }

    // Text

    /** Paints text to the right of the position, or to the left of it if requested. */
    private void paintTag(String text, Color color, double x, double y, boolean alignRight) {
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

    private void paintHint() {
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
        return String.format(Locale.US, zoom < 0.1 ? "%,.1f%%" : "%,.0f%%", zoom * 100);
    }

    // Coordinates

    /** Converts font units to the screen. */
    private double screenX(double x) {
        return viewport.toScreenX(render.toCanvasX(x));
    }

    /** Converts font units to the screen. */
    private double screenY(double y) {
        return viewport.toScreenY(render.toCanvasY(y));
    }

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
    private int deviceX(int x) {
        return screenToDeviceX(viewport.toScreenX(x));
    }

    /** Returns the device row where a canvas pixel starts. */
    private int deviceY(int y) {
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

    // Shades

    /** Wraps the coverage without copying it. */
    private static BufferedImage image(CoverageMask mask) {
        var buffer = new DataBufferByte(mask.coverage(), mask.coverage().length);
        var raster = Raster.createInterleavedRaster(
                buffer, mask.width(), mask.height(), mask.width(), 1, new int[] { 0 }, null);
        return new BufferedImage(SHADE_MODEL, raster, false, null);
    }

    /** Blends paper and ink in proportion to the coverage, without gamma correction. */
    private static Color[] shades() {
        Color[] shades = new Color[256];
        for (int i = 0; i < shades.length; i++) {
            shades[i] = new Color(
                    blend(Theme.PAPER.getRed(), Theme.INK.getRed(), i),
                    blend(Theme.PAPER.getGreen(), Theme.INK.getGreen(), i),
                    blend(Theme.PAPER.getBlue(), Theme.INK.getBlue(), i));
        }
        return shades;
    }

    private static int blend(int paper, int ink, int coverage) {
        return paper + Math.round((ink - paper) * coverage / 255f);
    }

    private static IndexColorModel shadeModel() {
        int[] colors = new int[SHADES.length];
        for (int i = 0; i < colors.length; i++) {
            colors[i] = SHADES[i].getRGB();
        }
        return new IndexColorModel(8, colors.length, colors, 0, false, -1, DataBuffer.TYPE_BYTE);
    }
}
