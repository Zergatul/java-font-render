package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Paints into images, with and without display scaling. */
class TextPainterTest {

    private static final int SIZE = 240;
    private static final Set<Overlay> NONE = EnumSet.noneOf(Overlay.class);

    @ParameterizedTest
    @CsvSource({ "20, 1", "17.3, 1", "11.7, 1.5", "2, 1", "1, 2" })
    void inkCoversTheBackground(double zoom, double displayScale) throws FontFormatException {
        // The logical bounds go from 0 to 3, the ink from 1 to 6.5 and from -3 to 2.
        TextRender render = TextRenderTest.font(150).renderText("pp", new RenderSettings(10, 2, 4, 1, 0, 0));
        Viewport viewport = new Viewport(zoom, 10.4, 180.7);
        for (LineBackground background : LineBackground.values()) {
            BufferedImage image = paint(
                    new TextScene(render, background, OptionalInt.empty()), viewport, displayScale, NONE);
            int end = switch (background) {
                case OFF -> 0;
                case LOGICAL -> 3;
                case UNION -> 8; // 7.5 rounded up
            };
            for (int y = -8; y <= 2; y++) {
                for (int x = -1; x <= 8; x++) {
                    int paper = x >= 0 && x < end && y < 2 ? background.color.getRed() : 255;
                    int coverage = TextRenderTest.coverageAt(render, x, y).orElseThrow();
                    double expected = paper + (Theme.INK.getRed() - paper) * coverage / 255.0;
                    Color actual = new Color(image.getRGB(
                            (int) (viewport.toScreenX(x + 0.5) * displayScale),
                            (int) (viewport.toScreenY(y + 0.5) * displayScale)));
                    assertEquals(expected, actual.getRed(), 1.5, background + " at " + x + ", " + y);
                }
            }
        }
    }

    @Test
    void highlightsTheSelectedAndMissingGlyphs() throws FontFormatException {
        TextRender render = TextRenderTest.font(1000).renderText("s?s", new RenderSettings(10, 1, 1, 1, 0, 0));
        Viewport viewport = new Viewport(7, 10, 100);
        BufferedImage plain = paint(new TextScene(render, LineBackground.OFF, OptionalInt.empty()), viewport, 1, NONE);
        BufferedImage selected = paint(
                new TextScene(render, LineBackground.OFF, OptionalInt.of(0)), viewport, 1, NONE);
        BufferedImage missing = paint(new TextScene(render, LineBackground.OFF, OptionalInt.empty()), viewport, 1,
                EnumSet.of(Overlay.MISSING_GLYPHS));
        for (int glyph = 0; glyph < 3; glyph++) {
            int x = (int) viewport.toScreenX(glyph * 10 + 8.5);
            int y = (int) viewport.toScreenY(-6.5); // above all ink
            assertEquals(glyph == 0, plain.getRGB(x, y) != selected.getRGB(x, y));
            assertEquals(glyph == 1, plain.getRGB(x, y) != missing.getRGB(x, y));
        }
    }

    @Test
    void highlightsAndRulerFollowKerning() throws FontFormatException {
        // The second glyph starts at 7 instead of 10.
        TextRender render = TextRenderTest.kernedFont(1000, -300).renderText(
                "pp", new RenderSettings(10, 1, 1, 1, 0, 0, Kerning.LEGACY));
        Viewport viewport = new Viewport(10, 10, 100);
        TextScene none = new TextScene(render, LineBackground.OFF, OptionalInt.empty());
        BufferedImage plain = paint(none, viewport, 1, NONE);
        BufferedImage selected = paint(new TextScene(render, LineBackground.OFF, OptionalInt.of(0)), viewport, 1, NONE);
        int y = (int) viewport.toScreenY(-6.5); // above all ink
        assertNotEquals(plain.getRGB(78, y), selected.getRGB(78, y));
        assertEquals(plain.getRGB(83, y), selected.getRGB(83, y));

        BufferedImage ruler = paint(none, viewport, 1, EnumSet.of(Overlay.LINE_ADVANCES));
        int bar = 0;
        for (int row = 0; row < SIZE; row++) {
            if (ruler.getRGB(95, row) == TextPainter.KERNING.getRGB()) {
                bar++;
            }
            assertNotEquals(TextPainter.KERNING.getRGB(), ruler.getRGB(75, row));
            assertNotEquals(TextPainter.KERNING.getRGB(), ruler.getRGB(115, row));
        }
        assertTrue(bar >= 3, "the adjustment from 7 to 10 should be marked");
    }

    @Test
    void rulerDistinguishesFeaturesFromKerning() throws FontFormatException {
        // Without kerning, the feature moves the second glyph from 10 to 14. The kerning moves it back to 12.
        TestFont builder = new TestFont().position("smcp", 2, 0, 0, 400).positionPair("kern", 2, 2, 0, 0, -200);
        ViewerFont font = TextRenderTest.font(1000, builder);
        Viewport viewport = new Viewport(10, 10, 100);
        for (Kerning kerning : List.of(Kerning.NONE, Kerning.GPOS)) {
            TextRender render = font.renderText("pp", new RenderSettings(10, 1, 1, 1, 0, 0, kerning,
                    Substitutions.NONE.withLowercaseSmallCaps(true), Coloring.MONOCHROME));
            assertEquals(kerning == Kerning.NONE ? 14 : 12, render.glyphs().get(1).x(), 1e-12);
            BufferedImage ruler = paint(new TextScene(render, LineBackground.OFF, OptionalInt.empty()), viewport, 1,
                    EnumSet.of(Overlay.LINE_ADVANCES));
            boolean isKerned = kerning != Kerning.NONE;
            assertEquals(List.of(true, false), barsAt(ruler, 120)); // only the feature
            assertEquals(List.of(true, isKerned), barsAt(ruler, 142));
            assertEquals(List.of(false, false), barsAt(ruler, 105));
        }
    }

    /** Tells whether a column has any pixels in the colors of features and of the kerning. */
    private static List<Boolean> barsAt(BufferedImage image, int x) {
        boolean hasFeature = false;
        boolean hasKerning = false;
        for (int row = 0; row < SIZE; row++) {
            hasFeature |= image.getRGB(x, row) == TextPainter.POSITIONING.getRGB();
            hasKerning |= image.getRGB(x, row) == TextPainter.KERNING.getRGB();
        }
        return List.of(hasFeature, hasKerning);
    }

    @Test
    void highlightsNegativeAdvancesToTheLeftOfTheOrigin() throws FontFormatException {
        TextRender render = TextRenderTest.kernedFont(600, -1500).renderText(
                "pp", new RenderSettings(10, 1, 1, 1, 0, 0, Kerning.LEGACY));
        Viewport viewport = new Viewport(10, 100, 100);
        BufferedImage plain = paint(new TextScene(render, LineBackground.OFF, OptionalInt.empty()), viewport, 1, NONE);
        BufferedImage selected = paint(new TextScene(render, LineBackground.OFF, OptionalInt.of(0)), viewport, 1, NONE);
        int y = (int) viewport.toScreenY(-6.5);
        assertNotEquals(plain.getRGB(15, y), selected.getRGB(15, y));
        assertEquals(plain.getRGB(105, y), selected.getRGB(105, y));
    }

    @Test
    void showsShiftedOriginEvenWhenTheAdvanceIsOffScreen() throws FontFormatException {
        // The space has no ink. Its pen and advance are to the left of the viewport.
        TextRender render = TextRenderTest.font(600, new TestFont().gpos(1, 2, 1800, 500, 0)).renderText(
                "sp", new RenderSettings(10, 1, 1, 1, 0, 0, Kerning.GPOS));
        BufferedImage image = paint(new TextScene(render, LineBackground.OFF, OptionalInt.empty()),
                new Viewport(10, -80, 120), 1, EnumSet.of(Overlay.LINE_ORIGINS));
        assertEquals(Overlay.LINE_ORIGINS.color.getRGB(), image.getRGB(100, 70));
    }

    @Test
    void originMarkersFollowThePlacement() throws FontFormatException {
        // The second empty glyph starts at 6. Its origin moves by 3 to the right and 5 up.
        TextRender render = TextRenderTest.font(600, new TestFont().gpos(1, 2, 300, 500, 0)).renderText(
                "ssp", new RenderSettings(10, 1, 1, 1, 0, 0, Kerning.GPOS));
        Viewport viewport = new Viewport(10, 40, 120);
        BufferedImage image = paint(new TextScene(render, LineBackground.OFF, OptionalInt.empty()), viewport, 1,
                EnumSet.of(Overlay.LINE_ORIGINS));
        assertEquals(Overlay.LINE_ORIGINS.color.getRGB(), image.getRGB(130, 70));
        assertEquals(Color.WHITE.getRGB(), image.getRGB(100, 120)); // the pen position
    }

    @Test
    void showsWhereTheGlyphWouldBeWithoutThePair() throws FontFormatException {
        // The second square goes from 13 to 18 instead of 17 to 22, and its pen moves from 16 to 12.
        TextRender render = TextRenderTest.kernedFont(1600, -400).renderText(
                "pp", new RenderSettings(10, 1, 1, 1, 0, 0, Kerning.LEGACY));
        Viewport viewport = new Viewport(10, 5, 120);
        KerningPair pair = render.pairs().getFirst();
        TextScene scene = new TextScene(render, LineBackground.OFF, OptionalInt.of(0), Optional.of(pair));
        Set<Overlay> overlay = EnumSet.of(Overlay.KERNING_PAIR);
        BufferedImage hidden = paint(scene, viewport, 1, NONE);
        BufferedImage shown = paint(scene, viewport, 1, overlay);

        assertEquals(Color.WHITE.getRGB(), hidden.getRGB(205, 115)); // only inside of the square without kerning
        assertNotEquals(Color.WHITE.getRGB(), shown.getRGB(205, 115));
        assertEquals(hidden.getRGB(100, 70), shown.getRGB(100, 70)); // away from both glyphs and the marks
        int arrow = 120 - 80 - 7; // the ascender is at -8
        assertEquals(TextPainter.KERNING.getRGB(), shown.getRGB(145, Math.max(arrow, 34)));
        assertEquals(hidden.getRGB(185, 34), shown.getRGB(185, 34));

        // The feature still moves the second square to the right by 2, so it would go from 19 to 24 without the pair.
        TextRender positioned = TextRenderTest.font(1600, new TestFont().position("smcp", 2, 0, 0, 200)
                .positionPair("kern", 2, 2, 0, 0, -400)).renderText("pp", new RenderSettings(10, 1, 1, 1, 0, 0,
                Kerning.GPOS, Substitutions.NONE.withLowercaseSmallCaps(true), Coloring.MONOCHROME));
        TextScene both = new TextScene(positioned, LineBackground.OFF, OptionalInt.of(0),
                Optional.of(positioned.pairs().getFirst()));
        BufferedImage moved = paint(both, viewport, 1, overlay);
        assertNotEquals(moved.getRGB(150, 115), moved.getRGB(235, 115)); // the first one only has the highlight
        assertEquals(shown.getRGB(130, 115), shown.getRGB(235, 115));

        // Without a pair, the overlay has no effect.
        TextScene none = new TextScene(render, LineBackground.OFF, OptionalInt.of(0));
        assertArrayEquals(pixels(paint(none, viewport, 1, EnumSet.of(Overlay.LINE_BASELINE))),
                pixels(paint(none, viewport, 1, EnumSet.of(Overlay.LINE_BASELINE, Overlay.KERNING_PAIR))));
    }

    @Test
    void snapsTheUnkernedOutlineIndependently() throws FontFormatException {
        // The second origin snaps from 14.4 to 14 with kerning and from 15.6 to 16 without it.
        // Undoing the adjustment after snapping would put the dashed square at 16.2..21.2 instead of 17..22.
        TextRender render = TextRenderTest.kernedFont(1560, -120).renderText(
                "pp", new RenderSettings(10, 1, 1, 1, 0, 0, Kerning.LEGACY));
        TextScene scene = new TextScene(
                render, LineBackground.OFF, OptionalInt.of(0), Optional.of(render.pairs().getFirst()));
        BufferedImage image = paint(scene, new Viewport(10, 5, 120), 1, EnumSet.of(Overlay.KERNING_PAIR));
        assertNotEquals(image.getRGB(231, 115), image.getRGB(221, 115)); // same cell, outside and inside the outline
    }

    @Test
    void arrowsShowThePlacementOfBothGlyphs() throws FontFormatException {
        // The origin of the left glyph moves from 0, 0 to 3, 5, and that of the right one from 10, 0 to 14, 2.
        TextRender render = TextRenderTest.font(1000, new TestFont().twoLookups(
                1, 1, new ValueRecord(300, 500, 0), new ValueRecord(400, 200, 0), 0)).renderText(
                "ss", new RenderSettings(10, 1, 1, 1, 0, 0, Kerning.GPOS));
        TextScene scene = new TextScene(
                render, LineBackground.OFF, OptionalInt.empty(), Optional.of(render.pairs().getFirst()));
        BufferedImage image = paint(scene, new Viewport(10, 20, 150), 1, EnumSet.of(Overlay.KERNING_PAIR));
        for (int[] middle : new int[][] { { 35, 125 }, { 140, 140 } }) {
            Color actual = new Color(image.getRGB(middle[0], middle[1])); // antialiased
            assertEquals(TextPainter.KERNING.getRed(), actual.getRed(), 40);
            assertEquals(TextPainter.KERNING.getGreen(), actual.getGreen(), 40);
            assertEquals(TextPainter.KERNING.getBlue(), actual.getBlue(), 40);
        }
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    @ParameterizedTest
    @ValueSource(ints = { -600, -1000, -30000, 30000 })
    void paintsExtremeKerning(int kerning) throws FontFormatException {
        TextRender render = TextRenderTest.kernedFont(600, kerning).renderText(
                "pps", new RenderSettings(16, 4, 4, 1, 0.3, 0.3, Kerning.LEGACY));
        TextScene scene = new TextScene(
                render, LineBackground.UNION, OptionalInt.of(0), Optional.of(render.pairs().getFirst()));
        for (double zoom : new double[] { Viewport.MIN_ZOOM, 1, Viewport.MAX_ZOOM }) {
            assertNotNull(paint(scene, new Viewport(zoom, 100, 100), 1, EnumSet.allOf(Overlay.class)));
        }
        assertNotNull(paint(scene, scene.fit(SIZE, SIZE), 1, EnumSet.allOf(Overlay.class)));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "s", "p", "p?sp" })
    void paintsAnyTextAtExtremeZoom(String text) throws FontFormatException {
        TextRender render = TextRenderTest.font(300).renderText(text, new RenderSettings(16, 4, 4, 1, 0.3, 0.3));
        OptionalInt selected = text.isEmpty() ? OptionalInt.empty() : OptionalInt.of(0);
        TextScene scene = new TextScene(render, LineBackground.UNION, selected);
        for (double zoom : new double[] { Viewport.MIN_ZOOM, 1, Viewport.MAX_ZOOM }) {
            assertNotNull(paint(scene, new Viewport(zoom, 0, 0), 1, EnumSet.allOf(Overlay.class)));
        }
        assertNotNull(paint(scene, scene.fit(SIZE, SIZE), 1, EnumSet.allOf(Overlay.class)));
        assertNotNull(paint(scene, scene.fit(1, 1), 1, EnumSet.allOf(Overlay.class)));
    }

    /** The boxes of this line are 20 million screen units wide. Dashing all of that would take many seconds. */
    @Test
    void paintsOnlyTheVisiblePartOfLongLines() throws FontFormatException {
        TextRender render = TextRenderTest.font(600).renderText(
                "p".repeat(TextRender.MAX_LENGTH), new RenderSettings(16, 1, 1, 1, 0, 0));
        TextScene scene = new TextScene(render, LineBackground.UNION, OptionalInt.of(3));
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            for (double zoom : new double[] { Viewport.MIN_ZOOM, Viewport.MAX_ZOOM }) {
                Viewport middle = new Viewport(zoom, -9600 * zoom, 100);
                assertNotNull(paint(scene, middle, 1, EnumSet.allOf(Overlay.class)));
            }
        });
    }

    @Test
    void theViewKeepsTheWholeLineVisible() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(300);
        RenderSettings settings = new RenderSettings(10, 1, 1, 1, 0, 0);
        TextScene scene = scene(font.renderText("pp", settings));
        // The logical bounds go from 0 to 6 and from -8 to 2. The ink ends at 9.
        assertEquals(new OutlineBounds(-1, -9, 10, 3), scene.viewArea());
        assertEquals(scene.viewArea(), scene(font.renderText(
                "pp", new RenderSettings(10, 1, 1, 1, 1, -1))).viewArea(), "the origin should not move the view");

        Viewport fitted = scene.fit(500, 300);
        assertTrue(fitted.toScreenX(-1) >= CanvasContent.FIT_MARGIN);
        assertTrue(fitted.toScreenX(10) <= 500 - CanvasContent.FIT_MARGIN + 1e-9);
        assertTrue(fitted.toScreenY(3) <= 300 - CanvasContent.FIT_MARGIN + 1e-9);

        // A short line is centered. A longer one is shown from its start.
        assertEquals(250, scene.actualSize(500, 300).toScreenX(4.5), 1);
        Viewport longLine = scene(font.renderText("p".repeat(500), settings)).actualSize(500, 300);
        assertEquals(1, longLine.zoom());
        assertTrue(longLine.toScreenX(0) > 0 && longLine.toScreenX(0) < 100);
    }

    @Test
    void fitIncludesBothEndsOfALineAtTheInputLimit() throws FontFormatException {
        var settings = new RenderSettings(64, 1, 4, 1, 0, 0);
        TextScene scene = scene(TextRenderTest.font(300).renderText("p".repeat(TextRender.MAX_LENGTH), settings));
        Viewport fit = scene.fit(480, 180);
        assertTrue(fit.toScreenX(scene.viewArea().xMin()) >= CanvasContent.FIT_MARGIN - 1e-9);
        assertTrue(fit.toScreenX(scene.viewArea().xMax()) <= 480 - CanvasContent.FIT_MARGIN + 1e-9);
    }

    private static TextScene scene(TextRender render) {
        return new TextScene(render, LineBackground.OFF, OptionalInt.empty());
    }

    private static BufferedImage paint(
            TextScene scene, Viewport viewport, double displayScale, Set<Overlay> overlays) {
        int size = (int) Math.ceil(SIZE * displayScale);
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Theme.PAPER);
        graphics.fillRect(0, 0, size, size);
        graphics.scale(displayScale, displayScale);
        Point hovered = overlays.isEmpty() ? null : new Point(0, 0);
        scene.paint(graphics, SIZE, SIZE, viewport, overlays, hovered);
        graphics.dispose();
        return image;
    }
}
