package com.zergatul.font.ttf;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Paints one frame of the canvas with a single glyph. The glyph itself comes only from the coverage mask
 * or the image of its color layers.
 */
final class GlyphPainter extends CanvasPainter {

    private static final int MAX_VISIBLE_POINTS = 4000;
    private static final int MAX_VISIBLE_INDICES = 1000;

    private final GlyphRender render;

    private GlyphPainter(Graphics2D graphics, int width, int height, Viewport viewport, GlyphRender render) {
        super(graphics, width, height, viewport);
        this.render = render;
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
        RenderSettings settings = render.settings();
        Shades shades = Shades.onPaper(new Color(settings.coloring().foreground()));
        paintPixels(render, shades, settings.samplesPerAxis(), overlays, hovered);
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
        if (!render.isColored()) { // Layers have their own points.
            paintPoints(overlays);
        }
        paintHint();
    }

    // Lines

    private void paintBounds(Set<Overlay> overlays) {
        Optional<Shape> computed = render.bounds()
                .filter(_ -> overlays.contains(Overlay.COMPUTED_BOUNDS))
                .map(bounds -> rectangle(bounds.xMin(), bounds.yMin(), bounds.xMax(), bounds.yMax()));
        Optional<Shape> declared = render.glyph().declaredBounds()
                .filter(_ -> overlays.contains(Overlay.DECLARED_BOUNDS) && !render.isColored())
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

    private void paintAdvance(InstanceMetrics metrics) {
        double x = screenX(metrics.advanceWidth());
        paintLine(new Line2D.Double(x, 0, x, height), Overlay.ADVANCE.color, dashed(1.25f, 6));
        if (x > 0 && x < width) {
            String pixels = String.format(Locale.ROOT, "%.2f px", metrics.advanceWidth() * render.scale());
            String text = render.glyph().advanceLabel() + " " + pixels;
            boolean fits = x + 12 + graphics.getFontMetrics(TAG_FONT).stringWidth(text) <= width;
            paintTag(text, Overlay.ADVANCE.color, fits ? x + 6 : x - 6, fits ? 20 : 38, !fits);
        }
    }

    private void paintOutline() {
        if (!render.shape().isPaintable()) {
            return;
        }
        AffineTransform transform = new AffineTransform(
                render.scale() * viewport.zoom(), 0, 0, -render.scale() * viewport.zoom(), screenX(0), screenY(0));
        Shape shape = render.path().createTransformedShape(transform);
        paintLine(shape, Overlay.OUTLINE.color, new BasicStroke(1.75f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
    }

    // Points

    private void paintPoints(Set<Overlay> overlays) {
        GlyphPoints points = render.glyph().points();
        GlyphData.ImpliedPoints implied = render.glyph().impliedPoints();
        boolean showPoints = overlays.contains(Overlay.POINTS);
        boolean showIndices = overlays.contains(Overlay.POINT_INDICES);
        List<Integer> visible = new ArrayList<>();
        if (showPoints || showIndices) {
            for (int i = 0; i < points.count(); i++) {
                if (isVisible(points.xs()[i], points.ys()[i])) {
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
        if (showPoints) {
            paintHandles(points);
        }
        for (int i : visibleImplied) {
            paintMarker(Marker.IMPLIED, screenX(implied.xs()[i]), screenY(implied.ys()[i]), graphics);
        }
        if (showPoints) {
            for (int i : visible) {
                Marker marker = points.onCurve()[i] ? Marker.ON_CURVE : Marker.OFF_CURVE;
                paintMarker(marker, screenX(points.xs()[i]), screenY(points.ys()[i]), graphics);
            }
        }
        if (showIndices) {
            if (visible.size() > MAX_VISIBLE_INDICES) {
                hiddenDetails.add("point indices");
            } else {
                paintIndices(points, visible);
            }
        }
    }

    /**
     * Connects the control points of cubic curves to the ends that they belong to. Handles can cross the canvas even if
     * neither of their points is on it.
     */
    private void paintHandles(GlyphPoints points) {
        List<Line2D> handles = new ArrayList<>();
        for (int i = 0; i < points.count(); i++) {
            int anchor = points.anchors()[i];
            if (anchor < 0) {
                continue;
            }
            Line2D handle = new Line2D.Double(screenX(points.xs()[i]), screenY(points.ys()[i]),
                    screenX(points.xs()[anchor]), screenY(points.ys()[anchor]));
            if (handle.intersects(-1, -1, width + 2, height + 2)) {
                handles.add(handle);
            }
        }
        if (handles.size() > MAX_VISIBLE_POINTS) {
            hiddenDetails.add("curve handles");
            return;
        }
        handles.forEach(this::paintHalo);
        for (Line2D handle : handles) {
            paintStroke(handle, Overlay.OFF_CURVE, new BasicStroke(1));
        }
    }

    /** Puts each index next to its point where it does not cover another one. */
    private void paintIndices(GlyphPoints points, List<Integer> visible) {
        graphics.setFont(Theme.font(Font.PLAIN, 0.9f));
        FontMetrics metrics = graphics.getFontMetrics();
        int labelHeight = metrics.getAscent() + 2;
        List<Rectangle> occupied = new ArrayList<>();
        boolean omitted = false;
        for (int point : visible) {
            String text = Integer.toString(point);
            int labelWidth = metrics.stringWidth(text) + 6;
            int x = (int) Math.round(screenX(points.xs()[point]));
            int y = (int) Math.round(screenY(points.ys()[point]));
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

    // Coordinates

    /** Converts font units to the screen. */
    private double screenX(double x) {
        return viewport.toScreenX(render.toCanvasX(x));
    }

    /** Converts font units to the screen. */
    private double screenY(double y) {
        return viewport.toScreenY(render.toCanvasY(y));
    }
}
