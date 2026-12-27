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
import java.util.Objects;
import java.util.Set;

/**
 * Shows a rendered glyph and lets the user zoom, pan and inspect pixels.
 *
 * <p>The view fits the glyph until the user moves it. From then on it stays as it is, also for other glyphs.
 */
final class GlyphCanvas extends JPanel {

    /** Receives changes caused by the user or by new content. */
    interface Listener {

        void viewChanged();

        /** Called when another pixel is under the pointer, or the content of that pixel could have changed. */
        void hoverChanged();
    }

    private static final double WHEEL_FACTOR = 1.2;
    private static final int FIT_MARGIN = 36;

    private final Listener listener;
    private Set<Overlay> overlays = EnumSet.noneOf(Overlay.class);
    private GlyphRender render; // null if there is nothing to show
    private String placeholder = "";
    private Viewport viewport = new Viewport(1, 0, 0);
    private boolean fitting = true;
    private Point pointer; // screen position, or null if it is outside
    private Dimension lastSize = new Dimension();

    GlyphCanvas(Listener listener) {
        this.listener = listener;
        setFocusable(true);
        setPreferredSize(new Dimension(820, 640));
        getAccessibleContext().setAccessibleName("Glyph canvas");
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

    void show(GlyphRender render) {
        this.render = render;
        if (fitting) {
            fit();
        } else {
            contentChanged();
        }
    }

    /** Removes the glyph and shows a message instead. */
    void clear(String message) {
        render = null;
        placeholder = message;
        contentChanged();
    }

    void setOverlays(Set<Overlay> overlays) {
        this.overlays = overlays;
        repaint();
    }

    double zoom() {
        return viewport.zoom();
    }

    boolean isFitting() {
        return fitting;
    }

    /** Returns the exact canvas position under the pointer, or null if there is none. */
    Point2D pointerPosition() {
        return pointer == null || render == null ? null : new Point2D.Double(
                viewport.toCanvasX(pointer.x), viewport.toCanvasY(pointer.y));
    }

    /** Shows the whole glyph, and keeps doing so when the glyph or the size of the canvas changes. */
    void fit() {
        fitting = true;
        if (render != null && getWidth() > 0 && getHeight() > 0) {
            viewport = Viewport.fit(render.viewArea(), getWidth(), getHeight(), FIT_MARGIN);
        }
        contentChanged();
    }

    /** Zooms around the center. */
    void zoomTo(double zoom) {
        moveTo(viewport.zoomTo(zoom, getWidth() / 2.0, getHeight() / 2.0));
    }

    /** Shows the glyph at its actual size, one screen unit per pixel, in the center. */
    void showActualSize() {
        if (render != null) {
            OutlineBounds area = render.viewArea();
            moveTo(new Viewport(
                    1,
                    Math.round((getWidth() - area.xMin() - area.xMax()) / 2),
                    Math.round((getHeight() - area.yMin() - area.yMax()) / 2)));
        }
    }

    private void moveTo(Viewport viewport) {
        fitting = false;
        this.viewport = viewport;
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
            if (render == null) {
                paintPlaceholder(graphics);
            } else {
                GlyphPainter.paint(graphics, getWidth(), getHeight(), viewport, render, overlays, hoveredPixel());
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
            if (render != null && (SwingUtilities.isLeftMouseButton(e) || SwingUtilities.isMiddleMouseButton(e))) {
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
            if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 2) {
                fit();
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
            if (render != null && e.getPreciseWheelRotation() != 0) {
                pointer = e.getPoint();
                double factor = Math.pow(WHEEL_FACTOR, -e.getPreciseWheelRotation());
                moveTo(viewport.zoomTo(viewport.zoom() * factor, e.getX(), e.getY()));
            }
        }
    }
}
