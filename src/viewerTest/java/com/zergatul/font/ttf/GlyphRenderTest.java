package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static com.zergatul.font.ttf.RenderSettings.UNRESTRICTED;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlyphRenderTest {

    /** Synthetic outlines use one unit per em. */
    static GlyphRender render(GlyphData glyph, RenderSettings settings) {
        return GlyphRender.createAtScale(glyph, settings.pixelsPerEm(), settings);
    }

    /** Creates a square with 1 unit per side from the given corner. */
    static GlyphData square(double x, double y) {
        return glyph(new boolean[] { true, true, true, true },
                new double[] { x, x, x + 1, x + 1 }, new double[] { y, y + 1, y + 1, y });
    }

    private static GlyphData glyph(boolean[] onCurve, double[] xs, double[] ys) {
        GlyphOutline outline = new GlyphOutline(new int[] { xs.length - 1 }, onCurve, xs, ys, false, 0);
        return new GlyphData(Optional.empty(), 5, "simple", outline, outline.bounds(), Optional.empty(),
                Optional.of(InstanceMetrics.ofDefault(new GlyphMetrics(3, 0))), GlyphPoints.of(outline),
                GlyphData.ImpliedPoints.of(outline));
    }

    @Test
    void geometryMatchesTheMask() {
        // 4 pixels per unit, at the resolved origin (0.75, -0.5)
        GlyphRender render = render(square(1, 0), new RenderSettings(4, 8, 4, 2, 0.8, -0.6));
        assertEquals(0.75, render.originX());
        assertEquals(-0.5, render.originY());
        assertEquals(4.75, render.toCanvasX(1));
        assertEquals(-4.5, render.toCanvasY(1));
        assertEquals(new Rectangle2D.Double(1, 0, 1, 1), render.path().getBounds2D());

        assertEquals(4, render.placed().left());
        assertEquals(-5, render.placed().top());
        assertEquals(OptionalInt.of(32), render.coverageAt(4, -5)); // a quarter by a half
        assertEquals(OptionalInt.of(128), render.coverageAt(5, -5));
        assertEquals(OptionalInt.of(64), render.coverageAt(4, -4));
        assertEquals(OptionalInt.of(255), render.coverageAt(5, -4));
        assertEquals(OptionalInt.of(191), render.coverageAt(8, -4));
        for (int[] outside : new int[][] { { 3, -4 }, { 9, -4 }, { 5, -6 }, { 5, 0 }, { Integer.MIN_VALUE, 0 } }) {
            assertEquals(OptionalInt.of(0), render.coverageAt(outside[0], outside[1]));
        }
    }

    @Test
    void refusesExcessiveWork() {
        RenderSettings settings = new RenderSettings(1024, 64, UNRESTRICTED, UNRESTRICTED, 0.25, 0.5);
        GlyphRender render = render(square(0, 0), settings);
        assertTrue(render.problem().isPresent());
        assertEquals(OptionalInt.empty(), render.coverageAt(0, 0));
        assertEquals(0, render.placed().mask().width());
        // The overlays still work.
        assertEquals(1024.25, render.toCanvasX(1));
        assertEquals(new Rectangle2D.Double(0, 0, 1, 1), render.path().getBounds2D());

        assertTrue(render(square(0, 0), new RenderSettings(1024, 8, 1, 1, 0, 0)).problem().isEmpty());
    }

    @Test
    void refusesOutlinesWithTooManyCrossings() {
        int count = 60000;
        double[] xs = new double[count];
        double[] ys = new double[count];
        boolean[] onCurve = new boolean[count];
        for (int i = 0; i < count; i++) {
            xs[i] = (double) i / count;
            ys[i] = i % 2;
            onCurve[i] = true;
        }
        GlyphData glyph = glyph(onCurve, xs, ys);
        assertTrue(render(glyph, new RenderSettings(256, 16, 1, 1, 0, 0)).problem().isPresent());
        assertTrue(render(glyph, new RenderSettings(16, 1, 1, 1, 0, 0)).problem().isEmpty());
    }

    @Test
    void refusesHugeMasks() {
        GlyphData glyph = glyph(new boolean[] { true, true, true },
                new double[] { 0, 30, 0 }, new double[] { 0, 30, 30 });
        assertTrue(render(glyph, new RenderSettings(1000, 1, 1, 1, 0, 0)).problem().isPresent());
        GlyphData wide = glyph(new boolean[] { true, true, true },
                new double[] { 0, 9, 0 }, new double[] { 0, 0.1, 0.1 });
        assertTrue(render(wide, new RenderSettings(1000, 1, 1, 1, 0, 0)).problem().isPresent());
    }

    @Test
    void rendersEmptyGlyphs() {
        GlyphOutline outline = new GlyphOutline(
                new int[0], new boolean[0], new double[0], new double[0], false, 0);
        GlyphData empty = new GlyphData(Optional.empty(), 1, "empty", outline, outline.bounds(),
                Optional.empty(), Optional.empty(), GlyphPoints.of(outline), GlyphData.ImpliedPoints.of(outline));
        GlyphRender render = render(empty, new RenderSettings(16, 8, 4, 1, 0, 0));
        assertEquals(Optional.empty(), render.problem());
        assertEquals(OptionalInt.of(0), render.coverageAt(0, 0));
        assertEquals(new OutlineBounds(-1, -13, 1, 1), render.viewArea());
    }

    @Test
    void viewAreaDoesNotFollowThePosition() {
        OutlineBounds expected = new OutlineBounds(-1, -9, 13, 1); // from the origin to the advance of 3 units
        assertEquals(expected, render(
                square(1, 1), new RenderSettings(4, 1, 4, 4, 0, 0)).viewArea());
        assertEquals(expected, render(
                square(1, 1), new RenderSettings(4, 1, 4, 4, 1, -1)).viewArea());
    }

    @Test
    void impliedPointsAreTheOnesAddedByTracing() {
        // Runs of off-curve points in the middle and across the end of the contour
        GlyphData glyph = glyph(
                new boolean[] { false, true, false, false, false, true, true, false },
                new double[] { 0, 1, 5, 9, 4, 2, -3, -7 }, new double[] { 0, 8, 6, 2, -5, -9, -4, 3 });
        assertArrayEquals(new double[] { -3.5, 7, 6.5 }, glyph.impliedPoints().xs());
        assertArrayEquals(new double[] { 1.5, 4, -1.5 }, glyph.impliedPoints().ys());

        // Tracing visits every on-curve point, original or implied. The first one comes twice, to close the curve.
        List<Double> visited = new ArrayList<>();
        assertInstanceOf(GlyphOutline.class, glyph.outline()).traceTo(new QuadraticPathSink() {
            @Override
            public void moveTo(double x, double y) {}

            @Override
            public void lineTo(double x, double y) {
                visited.add(x);
            }

            @Override
            public void quadTo(double controlX, double controlY, double x, double y) {
                visited.add(x);
            }

            @Override
            public void closePath() {}
        });
        assertEquals(List.of(1.0, 7.0, 6.5, 2.0, -3.0, -3.5), visited);
    }
}
