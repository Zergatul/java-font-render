package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ViewportTest {

    private static final double DELTA = 1e-9;

    @Test
    void convertsBothWays() {
        Viewport viewport = new Viewport(4, 10, -20);
        assertEquals(18, viewport.toScreenX(2));
        assertEquals(-32, viewport.toScreenY(-3));
        assertEquals(2, viewport.toCanvasX(18));
        assertEquals(-3, viewport.toCanvasY(-32));
    }

    @ParameterizedTest
    @ValueSource(doubles = { 0.5, 7.3, 300, 1e9, 0 })
    void zoomKeepsThePointUnderTheCursor(double zoom) {
        Viewport before = new Viewport(3, 17.5, -40);
        Viewport after = before.zoomTo(zoom, 123, 45);
        assertEquals(Math.clamp(zoom, Viewport.MIN_ZOOM, Viewport.MAX_ZOOM), after.zoom());
        assertEquals(before.toCanvasX(123), after.toCanvasX(123), DELTA);
        assertEquals(before.toCanvasY(45), after.toCanvasY(45), DELTA);
    }

    @Test
    void panMovesContentWithTheCursor() {
        assertEquals(new Viewport(2, 15, 13), new Viewport(2, 10, 20).pan(5, -7));
    }

    @Test
    void fitCentersTheAreaWithinTheMargins() {
        Viewport viewport = Viewport.fit(new OutlineBounds(-2, -8, 8, 2), 300, 120, 10);
        assertEquals(10, viewport.zoom());
        assertEquals(10, viewport.toScreenY(-8), DELTA);
        assertEquals(110, viewport.toScreenY(2), DELTA);
        assertEquals(150, viewport.toScreenX(3), DELTA);
    }

    @Test
    void fitLimitsTheZoom() {
        assertEquals(Viewport.MAX_ZOOM, Viewport.fit(new OutlineBounds(1, 1, 1, 1), 300, 120, 10).zoom());
        assertEquals(Viewport.MIN_ZOOM, Viewport.fit(new OutlineBounds(0, 0, 1e6, 1), 300, 120, 10).zoom());
        assertEquals(Viewport.MIN_ZOOM, Viewport.fit(new OutlineBounds(0, 0, 100, 100), 5, 5, 10).zoom());
    }
}
