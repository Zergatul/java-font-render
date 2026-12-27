package com.zergatul.font.ttf;

/**
 * Maps canvas pixels of the rasterizer to the screen. Both y-axes point down.
 *
 * @param zoom    screen units per canvas pixel
 * @param originX screen position of the left side of canvas pixel 0
 * @param originY screen position of the top of canvas pixel 0
 * @param minimumZoom lower zoom limit, reduced when necessary to fit a long line
 */
record Viewport(double zoom, double originX, double originY, double minimumZoom) {

    static final double MIN_ZOOM = 1.0 / 32;
    static final double MAX_ZOOM = 1024;

    Viewport(double zoom, double originX, double originY) {
        this(zoom, originX, originY, Math.min(MIN_ZOOM, zoom));
    }

    double toScreenX(double x) {
        return originX + x * zoom;
    }

    double toScreenY(double y) {
        return originY + y * zoom;
    }

    double toCanvasX(double screenX) {
        return (screenX - originX) / zoom;
    }

    double toCanvasY(double screenY) {
        return (screenY - originY) / zoom;
    }

    Viewport pan(double dx, double dy) {
        return new Viewport(zoom, originX + dx, originY + dy, minimumZoom);
    }

    /** Changes the zoom within its limits. The canvas point at the given screen position does not move. */
    Viewport zoomTo(double newZoom, double screenX, double screenY) {
        double clamped = Math.clamp(newZoom, minimumZoom, MAX_ZOOM);
        double ratio = clamped / zoom;
        return new Viewport(clamped, screenX - (screenX - originX) * ratio, screenY - (screenY - originY) * ratio,
                minimumZoom);
    }

    /** Centers a canvas area on the screen and makes it as large as possible within the margins. */
    static Viewport fit(OutlineBounds area, double width, double height, double margin) {
        double availableWidth = Math.max(width - 2 * margin, 1);
        double availableHeight = Math.max(height - 2 * margin, 1);
        // An area without a size gives infinity, which is limited like any other excessive zoom.
        double zoom = Math.min(MAX_ZOOM,
                Math.min(availableWidth / (area.xMax() - area.xMin()), availableHeight / (area.yMax() - area.yMin())));
        return new Viewport(
                zoom,
                width / 2 - (area.xMin() + area.xMax()) / 2 * zoom,
                height / 2 - (area.yMin() + area.yMax()) / 2 * zoom);
    }
}
