package com.zergatul.font.ttf;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Point2D;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Shows a rendered glyph or line of text and lets the user zoom, pan and inspect pixels.
 *
 * <p>The view fits the content until the user moves it. From then on it stays as it is, also for other content. While
 * it fits, changing the instance of the same glyph leaves the view in place. So does changing those of a line, as long
 * as all of it stays visible.
 */
final class GlyphCanvas extends JPanel {

    /** Receives changes caused by the user or by new content. */
    interface Listener {

        void viewChanged();

        /** Called when another pixel is under the pointer, or the content of that pixel could have changed. */
        void hoverChanged();

        /** Called when the user clicks an exact canvas position without dragging. */
        void clicked(double x, double y);
    }

    private static final double WHEEL_FACTOR = 1.2;

    private final Listener listener;
    private Set<Overlay> overlays = EnumSet.noneOf(Overlay.class);
    private CanvasContent content; // null if there is nothing to show
    private String placeholder = "";
    private Viewport viewport = new Viewport(1, 0, 0);
    private boolean fitting = true;
    private FittedContent fitted; // survives an invalid instance without retaining any rendered images
    private Point pointer; // screen position, or null if it is outside
    private Dimension lastSize = new Dimension();

    GlyphCanvas(String name, Listener listener) {
        this.listener = listener;
        setFocusable(true);
        setPreferredSize(new Dimension(820, 640));
        getAccessibleContext().setAccessibleName(name);
        MouseAdapter mouse = new MouseHandler();
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
        addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                resized();
            }
        });
    }

    /** Identifies what the view fits, apart from the selected values of the axes. */
    private sealed interface FittedContent {}

    private record FittedGlyph(FontFace face, int glyphId, double scale, boolean colored) implements FittedContent {
        static FittedGlyph of(CanvasContent content) {
            if (content instanceof GlyphRender render && render.glyph().instance().isPresent()) {
                GlyphData glyph = render.glyph();
                return new FittedGlyph(glyph.instance().get().face(), glyph.glyphId(), render.scale(), render.isColored());
            }
            return null;
        }
    }

    /** Does not include the instances, which affect neither the characters nor their glyphs. */
    private record FittedLine(FontFace primary, RenderSettings settings, List<ResolvedGlyph> characters)
            implements FittedContent {
        static FittedLine of(TextRender render) {
            return new FittedLine(render.line().line().font().face(), render.settings(), render.glyphs().stream()
                    .flatMap(glyph -> glyph.glyph().characters().stream()).toList());
        }
    }

    private static FittedContent withoutInstance(CanvasContent content) {
        return content instanceof TextScene scene ? FittedLine.of(scene.render()) : FittedGlyph.of(content);
    }

    void show(CanvasContent content) {
        this.content = content;
        // The content before this one does not matter, because an instance in between can be malformed.
        if (fitting && (fitted == null || !fitted.equals(withoutInstance(content))
                || content instanceof TextScene && !isVisible(content.viewArea()))) {
            fit();
        } else {
            contentChanged();
        }
    }

    private boolean isVisible(OutlineBounds area) {
        return viewport.toScreenX(area.xMin()) >= 0 && viewport.toScreenX(area.xMax()) <= getWidth()
                && viewport.toScreenY(area.yMin()) >= 0 && viewport.toScreenY(area.yMax()) <= getHeight();
    }

    /** Removes the content and shows a message instead. */
    void clear(String message) {
        content = null;
        placeholder = message;
        contentChanged();
    }

    void setOverlays(Set<Overlay> overlays) {
        this.overlays = overlays;
        repaint();
    }

    /** Returns what is shown, or null if there is nothing. */
    CanvasContent content() {
        return content;
    }

    Viewport viewport() {
        return viewport;
    }

    double zoom() {
        return viewport.zoom();
    }

    boolean isFitting() {
        return fitting;
    }

    /** Returns the exact canvas position under the pointer, or null if there is none. */
    Point2D pointerPosition() {
        return pointer == null || content == null ? null : new Point2D.Double(
                viewport.toCanvasX(pointer.x), viewport.toCanvasY(pointer.y));
    }

    /** Shows everything, and keeps doing so when the content or the size of the canvas changes. */
    void fit() {
        fitting = true;
        fitted = null; // Without any content, the next one has to be fitted.
        if (content != null && getWidth() > 0 && getHeight() > 0) {
            viewport = content.fit(getWidth(), getHeight());
            fitted = withoutInstance(content);
        }
        contentChanged();
    }

    /** Zooms around the center. */
    void zoomTo(double zoom) {
        moveTo(viewport.zoomTo(zoom, getWidth() / 2.0, getHeight() / 2.0));
    }

    /** Shows a part of the canvas as large as possible. */
    void showArea(PixelBounds area) {
        moveTo(Viewport.fit(new OutlineBounds(area.left(), area.top(), area.right(), area.bottom()),
                getWidth(), getHeight(), CanvasContent.FIT_MARGIN));
    }

    /** Shows the content at its actual size, one screen unit per pixel. */
    void showActualSize() {
        if (content != null) {
            moveTo(content.actualSize(getWidth(), getHeight()));
        }
    }

    private void moveTo(Viewport viewport) {
        fitting = false;
        fitted = null;
        this.viewport = viewport;
        // A resize event may still be queued for the dimensions already used by this move.
        lastSize = getSize();
        contentChanged();
    }

    private void contentChanged() {
        repaint();
        listener.viewChanged();
        listener.hoverChanged();
    }

    private void resized() {
        if (fitting) {
            fit();
        } else {
            viewport = viewport.pan((getWidth() - lastSize.width) / 2.0, (getHeight() - lastSize.height) / 2.0);
            contentChanged();
        }
        lastSize = getSize();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D graphics = (Graphics2D) g.create();
        try {
            graphics.setColor(Theme.PAPER);
            graphics.fillRect(0, 0, getWidth(), getHeight());
            if (content == null) {
                paintPlaceholder(graphics);
            } else {
                content.paint(graphics, getWidth(), getHeight(), viewport, overlays, hoveredPixel());
            }
        } finally {
            graphics.dispose();
        }
    }

    private void paintPlaceholder(Graphics2D graphics) {
        Theme.setHints(graphics);
        graphics.setFont(Theme.font(Font.PLAIN, 1.25f));
        graphics.setColor(Theme.MUTED);
        FontMetrics metrics = graphics.getFontMetrics();
        graphics.drawString(placeholder, (getWidth() - metrics.stringWidth(placeholder)) / 2, getHeight() / 2);
    }

    /** Returns the canvas pixel under the pointer, or null if there is none. */
    private Point hoveredPixel() {
        var position = pointerPosition();
        return position == null ? null
                : new Point((int) Math.floor(position.getX()), (int) Math.floor(position.getY()));
    }

    private void movePointer(Point position) {
        Point before = hoveredPixel();
        pointer = position;
        if (!Objects.equals(before, hoveredPixel())) {
            repaint();
        }
        listener.hoverChanged();
    }

    private final class MouseHandler extends MouseAdapter {

        private Point dragStart; // last position while dragging, or null

        @Override
        public void mousePressed(MouseEvent e) {
            requestFocusInWindow();
            if (content != null && (SwingUtilities.isLeftMouseButton(e) || SwingUtilities.isMiddleMouseButton(e))) {
                dragStart = e.getPoint();
            }
        }

        @Override
        public void mouseDragged(MouseEvent e) {
            if (dragStart != null) {
                int dx = e.getX() - dragStart.x;
                int dy = e.getY() - dragStart.y;
                dragStart = e.getPoint();
                pointer = e.getPoint();
                setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
                moveTo(viewport.pan(dx, dy));
            }
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            dragStart = null;
            setCursor(null);
        }

        @Override
        public void mouseClicked(MouseEvent e) {
            if (!SwingUtilities.isLeftMouseButton(e)) {
                return;
            }
            if (e.getClickCount() == 2) {
                fit();
            } else if (content != null && e.getClickCount() == 1) {
                listener.clicked(viewport.toCanvasX(e.getX()), viewport.toCanvasY(e.getY()));
            }
        }

        @Override
        public void mouseMoved(MouseEvent e) {
            movePointer(e.getPoint());
        }

        @Override
        public void mouseEntered(MouseEvent e) {
            movePointer(e.getPoint());
        }

        @Override
        public void mouseExited(MouseEvent e) {
            movePointer(null);
        }

        @Override
        public void mouseWheelMoved(MouseWheelEvent e) {
            if (content != null && e.getPreciseWheelRotation() != 0) {
                pointer = e.getPoint();
                double factor = Math.pow(WHEEL_FACTOR, -e.getPreciseWheelRotation());
                moveTo(viewport.zoomTo(viewport.zoom() * factor, e.getX(), e.getY()));
            }
        }
    }
}
