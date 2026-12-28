package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.awt.geom.Path2D;

import static org.junit.jupiter.api.Assertions.*;

class QuadraticApproximationTest {

    @Test
    void emptyPathsHaveNoBounds() throws FontFormatException {
        GlyphOutline outline = QuadraticApproximation.convert(new Path2D.Double(), 1000, 7);
        assertEquals(7, outline.metricsGlyphId());
        assertTrue(outline.bounds().isEmpty());
    }

    @Test
    void namesTheGlyphOfAnInvalidPath() {
        var path = new Path2D.Double();
        path.moveTo(0, 0);
        path.lineTo(Double.NaN, 0);
        FontFormatException e = assertThrows(
                FontFormatException.class, () -> QuadraticApproximation.convert(path, 1000, 7));
        assertEquals("glyph 7: invalid or excessively complex path", e.getMessage());
    }

    @Test
    void keepsHolesAndFlipsTheVerticalAxis() throws FontFormatException {
        var path = new Path2D.Double();
        path.moveTo(0, 0);
        path.lineTo(0, -100);
        path.lineTo(100, -100);
        path.lineTo(100, 0);
        path.lineTo(0, 0);
        path.closePath();
        path.moveTo(25, -25);
        path.lineTo(75, -25);
        path.lineTo(75, -75);
        path.lineTo(25, -75);
        path.closePath();
        GlyphOutline outline = QuadraticApproximation.convert(path, 1000, 1);
        assertEquals(2, outline.contourCount());
        assertEquals(8, outline.pointCount());
        assertEquals(100, outline.y(1));
        CoverageMask mask = new ReferenceSupersamplingRasterizer(4).rasterize(outline, 0.1, 0, 0);
        assertEquals(255, Byte.toUnsignedInt(mask.coverage()[0]));
        assertEquals(0, mask.coverage()[5 * mask.width() + 5]);
    }

    @Test
    void exactQuadraticNeedsOneSegmentEvenWhenItClosesTheContour() throws FontFormatException {
        var path = new Path2D.Double();
        path.moveTo(0, 0);
        path.lineTo(600, 0);
        path.curveTo(400, -200, 200, -200, 0, 0);
        path.closePath();
        GlyphOutline outline = QuadraticApproximation.convert(path, 1000, 1);
        assertEquals(3, outline.pointCount());
        assertFalse(outline.onCurve(2));
        assertEquals(300, outline.x(2));
        assertEquals(300, outline.y(2));
        assertEquals(150, outline.bounds().orElseThrow().yMax());
    }

    @Test
    void subdividesCubicsUntilTheErrorIsSmallEnough() throws FontFormatException {
        var path = new Path2D.Double();
        path.moveTo(0, 0);
        path.curveTo(0, -1000, 1000, -1000, 1000, 0);
        GlyphOutline outline = QuadraticApproximation.convert(path, 1000, 1);
        int segments = (outline.pointCount() - 1) / 2;
        assertTrue(segments > 1);
        for (int i = 0; i < segments; i++) {
            int p = i * 2;
            assertTrue(outline.onCurve(p));
            assertFalse(outline.onCurve(p + 1));
            assertTrue(outline.onCurve(p + 2));
            for (double u : new double[] { 0, 0.25, 0.5, 0.75, 1 }) {
                double t = (i + u) / segments;
                double x = 1000 * t * t * (3 - 2 * t);
                double y = 3000 * t * (1 - t);
                double a = (1 - u) * (1 - u), b = 2 * u * (1 - u), c = u * u;
                double qx = a * outline.x(p) + b * outline.x(p + 1) + c * outline.x(p + 2);
                double qy = a * outline.y(p) + b * outline.y(p + 1) + c * outline.y(p + 2);
                assertTrue(Math.hypot(x - qx, y - qy) <= 1000 / 65536.0);
            }
        }
    }
}
