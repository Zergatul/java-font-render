package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TestFont.Instance;
import org.junit.jupiter.api.Test;

import javax.swing.JComboBox;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;

import static com.zergatul.font.ttf.VariationPanelTest.all;
import static com.zergatul.font.ttf.VariationPanelTest.button;
import static com.zergatul.font.ttf.VariationPanelTest.slider;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Both modes with variable TrueType outlines, see {@link TestFont#variableTrueType}. Covers implied points,
 * components, color layers, declared bounds and variations that move the origin of a glyph.
 */
class VariableTrueTypeTest {

    private static final RenderSettings SETTINGS = new RenderSettings(100, 4, 1, 1, 0, 0); // 10 units per pixel
    private static final List<Double> DEFAULT = List.of(400.0, 100.0);
    private static final List<Double> BOLD = List.of(900.0, 100.0);
    private static final List<Double> MEDIUM = List.of(650.0, 100.0);
    private static final List<Double> LIGHT = List.of(100.0, 100.0);
    private static final List<Double> NARROW = List.of(400.0, 50.0);

    private static final int RED = 0xFFFF0000;
    private static final int GREEN = 0xFF00FF00;

    // Single glyphs

    @Test
    void everythingComesFromTheSelectedInstance() throws FontFormatException {
        ViewerFont font = TestFont.variableTrueType().open();
        assertBox(font, DEFAULT, 0, 100, 600);
        assertBox(font, BOLD, -20, 180, 750);
        assertBox(font, MEDIUM, -10, 140, 675);
        assertBox(font, LIGHT, 0, 60, 600);
        assertBox(font, NARROW, 0, 50, 499);
        assertBox(font, DEFAULT, 0, 100, 600);
    }

    private static void assertBox(ViewerFont font, List<Double> values, int left, int right, int advance)
            throws FontFormatException {
        GlyphRender render = render(font, 'a', values, SETTINGS);
        assertEquals(Optional.of(new OutlineBounds(left, 0, right, 200)), render.bounds());
        assertEquals(left, render.path().getBounds2D().getMinX());
        assertEquals(right, render.path().getBounds2D().getMaxX());
        assertArrayEquals(new double[] { left, left, right, right }, render.glyph().points().xs());
        for (int x = -5; x < 25; x++) {
            double coverage = Math.max(0, Math.min(x + 1, right / 10.0) - Math.max(x, left / 10.0));
            assertEquals(255 * coverage, render.coverageAt(x, -10).orElse(0), 1, "pixel " + x);
        }
        assertEquals("advance", render.glyph().advanceLabel());
        assertEquals(String.format(Locale.ROOT,
                        "advance %d units (%.2f px)  ·  left side bearing %d units", advance, advance / 10.0, left),
                render.glyph().describeMetrics(render.scale()));
        assertEquals(advance / 10.0 + 1, render.viewArea().xMax(), 1e-9); // with a margin of 1
    }

    @Test
    void controlPointsAndImpliedPointsMove() throws FontFormatException {
        ViewerFont font = TestFont.variableTrueType().open();
        for (List<Double> values : List.of(DEFAULT, BOLD, MEDIUM)) {
            double end = values.equals(BOLD) ? 500 : values.equals(MEDIUM) ? 400 : 300;
            GlyphData glyph = render(font, 'b', values, SETTINGS).glyph();
            assertArrayEquals(new double[] { 0, 0, end, end }, glyph.points().xs());
            assertArrayEquals(new double[] { 0, 600, 600, 0 }, glyph.points().ys());
            assertArrayEquals(new boolean[] { true, false, false, true }, glyph.points().onCurve());
            assertArrayEquals(new double[] { end / 2 }, glyph.impliedPoints().xs());
            assertArrayEquals(new double[] { 600 }, glyph.impliedPoints().ys());
        }
    }

    @Test
    void componentsMove() throws FontFormatException {
        ViewerFont font = TestFont.variableTrueType().open();
        GlyphRender render = render(font, 'd', BOLD, SETTINGS);
        assertEquals("composite of 1", render.glyph().kind());
        assertEquals(Optional.of(new OutlineBounds(80, 0, 280, 200)), render.bounds());
        assertEquals(640, render.glyph().metrics().orElseThrow().advanceWidth());
        assertEquals(Optional.of(new OutlineBounds(50, 0, 150, 200)), font.glyph(4).bounds());
    }

    /** The glyph header only describes the default outline. */
    @Test
    void declaredBoundsBelongToTheDefaultInstance() throws FontFormatException {
        TestFont builder = TestFont.variableTrueType();
        ViewerFont font = builder.open();
        for (char character : new char[] { 'a', 'd' }) {
            for (List<Double> values : List.of(DEFAULT, BOLD, DEFAULT)) {
                GlyphRender render = render(font, character, values, SETTINGS);
                assertEquals(values.equals(DEFAULT), render.glyph().declaredBounds().isPresent());
                assertEquals(values.equals(DEFAULT), isPainted(render, Overlay.DECLARED_BOUNDS));
                assertTrue(isPainted(render, Overlay.COMPUTED_BOUNDS));
            }
        }
        // If only the metrics vary, they still apply.
        builder.tables.remove("gvar");
        GlyphRender render = render(builder.hvar(false).open(), 'a', BOLD, SETTINGS);
        assertEquals(750, render.glyph().metrics().orElseThrow().advanceWidth());
        assertEquals(new GlyphBounds(0, 0, 100, 200), render.glyph().declaredBounds().orElseThrow());
    }

    private static boolean isPainted(GlyphRender render, Overlay overlay) {
        BufferedImage[] images = new BufferedImage[2];
        for (int i = 0; i < 2; i++) {
            images[i] = new BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = images[i].createGraphics();
            GlyphPainter.paint(graphics, 200, 200, new Viewport(2, 50, 150), render,
                    i == 0 ? EnumSet.noneOf(Overlay.class) : EnumSet.of(overlay), null);
            graphics.dispose();
        }
        for (int y = 0; y < 200; y++) {
            for (int x = 0; x < 200; x++) {
                if (images[0].getRGB(x, y) != images[1].getRGB(x, y)) {
                    return true;
                }
            }
        }
        return false;
    }

    // Colors

    /** The empty "e" consists of the red box in front of the green "b", and "a" is a red "d". */
    private static ViewerFont colored() throws FontFormatException {
        return TestFont.variableTrueType().colors(new int[][] { { 1, 2, 1 }, { 5, 0, 2 } },
                new int[][] { { 2, 1 }, { 1, 0 }, { 4, 0 } }, RED, GREEN).open();
    }

    @Test
    void colorLayersFollowTheInstance() throws FontFormatException {
        ViewerFont font = colored();
        RenderSettings color = SETTINGS.withColoring(new Coloring(true, 0xFF000000, 0, 0));
        GlyphRender regular = render(font, 'e', DEFAULT, color);
        GlyphRender bold = render(font, 'e', BOLD, color);
        assertEquals(Optional.of(new OutlineBounds(0, 0, 300, 600)), regular.bounds());
        assertEquals(Optional.of(new OutlineBounds(-20, 0, 500, 600)), bold.bounds());
        assertEquals(500, bold.path().getBounds2D().getMaxX());
        ColorImage regularImage = regular.image().orElseThrow();
        ColorImage boldImage = bold.image().orElseThrow();
        assertEquals(GREEN, regularImage.colorAt(15, -10));
        assertEquals(RED, boldImage.colorAt(15, -10));
        assertEquals(RED, boldImage.colorAt(-2, -10)); // Each layer is relative to its own origin.
        assertEquals(GREEN, boldImage.colorAt(45, -10));
        assertEquals(regular.bounds(), font.render(5, color).bounds());

        // The metrics are still those of the glyph itself, while all geometry comes from the layer.
        GlyphRender replaced = render(font, 'a', BOLD, color);
        assertEquals(Optional.of(new OutlineBounds(80, 0, 280, 200)), replaced.bounds());
        assertEquals(750, replaced.glyph().metrics().orElseThrow().advanceWidth());
        assertFalse(isPainted(replaced, Overlay.POINTS));
        // Text presentation and Monochrome use the outline of the same instance.
        GlyphSelection text = new GlyphSelection(1, OptionalInt.of('a'), Optional.empty(), true);
        for (GlyphRender plain : List.of(font.render(text, BOLD, color), render(font, 'a', BOLD, SETTINGS))) {
            assertFalse(plain.isColored());
            assertEquals(Optional.of(new OutlineBounds(-20, 0, 180, 200)), plain.bounds());
        }
    }

    @Test
    void colorLayersOfALineFollowTheInstance() throws FontFormatException {
        ViewerFont font = colored();
        RenderSettings color = SETTINGS.withColoring(new Coloring(true, 0xFF000000, 0, 0));
        for (List<Double> values : List.of(DEFAULT, BOLD, MEDIUM)) {
            GlyphRender glyph = render(font, 'e', values, color);
            TextRender line = TextRender.create(new FontDesign(font, values), Optional.empty(), "e", color);
            assertEquals(glyph.bounds(), line.shapes().getFirst().bounds());
            for (int y = -61; y < 2; y++) {
                for (int x = -4; x < 52; x++) {
                    assertEquals(glyph.image().orElseThrow().colorAt(x, y),
                            line.image().orElseThrow().colorAt(x, y), x + ", " + y);
                }
            }
        }
    }

    /** The glyph itself is fine, but one of its layers is not. */
    @Test
    void malformedLayersDoNotAffectOtherInstances() throws FontFormatException {
        ViewerFont font = TestFont.variableTrueType()
                .colors(new int[][] { { 1, 0, 1 } }, new int[][] { { 3, 0 } }, RED, RED).open();
        RenderSettings color = SETTINGS.withColoring(new Coloring(true, 0xFF000000, 0, 0));
        for (int i = 0; i < 2; i++) {
            assertTrue(render(font, 'a', DEFAULT, color).isColored());
            String message = assertThrows(
                    FontFormatException.class, () -> render(font, 'a', BOLD, color)).getMessage();
            assertTrue(message.contains("variations of glyph 3"), message);
            assertTrue(message.endsWith("Choose Monochrome to show the glyph without them"), message);
            assertBox(font, BOLD, -20, 180, 750);
        }
    }

    // Malformed variations

    @Test
    void malformedGlyphsDoNotAffectOthers() throws FontFormatException {
        ViewerFont font = TestFont.variableTrueType().open();
        ViewerFont fallback = fallback();
        for (int i = 0; i < 2; i++) {
            for (List<Double> values : List.of(DEFAULT, LIGHT)) {
                assertEquals(4, render(font, 'c', values, SETTINGS).glyph().points().count());
            }
            String message = assertThrows(
                    FontFormatException.class, () -> render(font, 'c', BOLD, SETTINGS)).getMessage();
            assertTrue(message.contains("variations of glyph 3"), message);
            assertBox(font, BOLD, -20, 180, 750);

            assertEquals(3, line(font, DEFAULT, fallback, DEFAULT, "acz").glyphs().size());
            message = assertThrows(
                    FontFormatException.class, () -> line(font, BOLD, fallback, DEFAULT, "acx")).getMessage();
            assertTrue(message.startsWith("c U+0063 uses variations of glyph 3"), message);
            message = assertThrows(
                    FontFormatException.class, () -> line(font, DEFAULT, fallback, BOLD, "az")).getMessage();
            assertTrue(message.startsWith("z U+007A from the fallback font uses variations of glyph 3"), message);
            assertEquals(2, line(font, BOLD, fallback, BOLD, "ax").glyphs().size());
        }
    }

    /** Everything else still works, and the panel has the reason. */
    @Test
    void fontsWithAnUnusableTableOnlyHaveTheDefaultInstance() throws FontFormatException {
        TestFont builder = TestFont.variableTrueType(new Instance("Bold", 900, 100));
        builder.tables.put("gvar", ByteBuffer.allocate(20).putShort(0, (short) 2));
        ViewerFont font = builder.open();
        assertFalse(font.axes().isAdjustable());
        assertTrue(font.axes().explanation().startsWith("Only the default instance is available: "),
                font.axes().explanation());
        assertTrue(font.axes().explanation().contains("unsupported version 2.0"), font.axes().explanation());
        assertBox(font, DEFAULT, 0, 100, 600);
        assertTrue(render(font, 'a', DEFAULT, SETTINGS).glyph().declaredBounds().isPresent());
        assertEquals(120, font.renderText("aa", SETTINGS).line().line().advanceWidth(), 1e-9);
        // As a fallback, it does not limit the primary font.
        TextRender render = line(TestFont.variableTrueType().map('p', 'p', 1).open(), BOLD, font, DEFAULT, "pa");
        assertEquals(new PixelBounds(-2, -20, 18, 0), render.inkOf(0).orElseThrow());
        assertEquals(new PixelBounds(75, -20, 85, 0), render.inkOf(1).orElseThrow());
    }

    // Lines

    /** Has "x", "y" and "z" for the same glyphs as "a", "b" and "c". */
    private static ViewerFont fallback() throws FontFormatException {
        return TestFont.variableTrueType(new Instance("Light", 100, 100)).map('x', 'z', 1).open();
    }

    @Test
    void everyRunUsesTheInstanceOfItsFont() throws FontFormatException {
        ViewerFont font = TestFont.variableTrueType().open();
        ViewerFont fallback = fallback();
        for (List<Double> values : List.of(DEFAULT, BOLD, NARROW)) {
            for (List<Double> other : List.of(DEFAULT, BOLD, LIGHT)) {
                TextRender render = line(font, values, fallback, other, "axax");
                double advance = advance(values);
                double pair = advance + advance(other);
                double[] origins = { 0, advance, pair, pair + advance };
                for (int i = 0; i < 4; i++) {
                    List<Double> own = i % 2 == 0 ? values : other;
                    // The origins snap to whole pixels, where the glyph is then drawn.
                    double origin = render.glyphs().get(i).position().x();
                    assertEquals(origins[i], origin, 0.5);
                    double left = own.equals(BOLD) ? -2 : 0;
                    double right = own.equals(BOLD) ? 18 : own.equals(LIGHT) ? 6 : own.equals(NARROW) ? 5 : 10;
                    PixelBounds ink = render.inkOf(i).orElseThrow();
                    assertEquals(origin + left, ink.left(), 1e-9);
                    assertEquals(origin + right, ink.right(), 1e-9);
                    assertEquals(OptionalInt.of(255), coverageAt(render, origin + left));
                    assertEquals(OptionalInt.of(255), coverageAt(render, origin + right - 1));
                    assertNotEquals(OptionalInt.of(255), coverageAt(render, origin + left - 1));
                    assertNotEquals(OptionalInt.of(255), coverageAt(render, origin + right));
                    assertEquals(i % 2 != 0, render.isFallback(render.glyphs().get(i)));
                }
                assertEquals(2 * pair, render.logical().right(), 1e-9);
                assertEquals(render.line().inkBounds(), render.ink());
            }
        }
    }

    private static double advance(List<Double> values) {
        return values.equals(BOLD) ? 75 : values.equals(NARROW) ? 49.9 : 60;
    }

    private static OptionalInt coverageAt(TextRender render, double x) {
        return TextRenderTest.coverageAt(render, (int) x, -10);
    }

    /** Each font keeps its own kind of outlines and its own axes. */
    @Test
    void canBeMixedWithCff2() throws FontFormatException {
        ViewerFont trueType = TestFont.variableTrueType().open();
        ViewerFont cff2 = TestFont.variable().map('x', 'z', 1).hvar(false).open();
        TextRender render = line(trueType, BOLD, cff2, LIGHT, "ax");
        assertEquals(new PixelBounds(-2, -20, 18, 0), render.inkOf(0).orElseThrow());
        assertEquals(new PixelBounds(75, -20, 81, 0), render.inkOf(1).orElseThrow());
        render = line(cff2, BOLD, trueType, LIGHT, "xa");
        assertEquals(new PixelBounds(0, -20, 20, 0), render.inkOf(0).orElseThrow());
        assertEquals(new PixelBounds(75, -20, 81, 0), render.inkOf(1).orElseThrow());
    }

    /** The greatest weight adds 30 to a kerning of -50, and 40 to the horizontal anchor of the base glyph. */
    @Test
    void kerningAndMarksFollowTheInstance() throws FontFormatException {
        for (boolean isMark : new boolean[] { false, true }) {
            ViewerFont font = TestFont.variableTrueType().varyingPosition(isMark, 1, 2).open();
            RenderSettings settings = new RenderSettings(100, 4, 1, 1, 0, 0, Kerning.GPOS, Substitutions.NONE,
                    MarkPositioning.GPOS, Coloring.MONOCHROME);
            for (List<Double> values : List.of(DEFAULT, BOLD, MEDIUM, DEFAULT)) {
                TextRender render = TextRender.create(
                        new FontDesign(font, values), Optional.empty(), "ab", settings);
                double weight = values.equals(BOLD) ? 1 : values.equals(MEDIUM) ? 0.5 : 0;
                double expected = isMark ? 7 + 4 * weight : 60 + 15 * weight - 5 + 3 * weight;
                assertEquals(expected, render.glyphs().get(1).originX(), 1e-9);
                assertEquals(isMark, render.glyphs().get(1).glyph().attachment().isPresent());
                assertEquals(isMark ? 0 : 1, render.adjustedPairs().size());
            }
        }
    }

    @Test
    void lineGlyphsOpenInTheSameInstance() throws FontFormatException {
        ViewerFont font = TestFont.variableTrueType().open();
        ViewerFont fallback = fallback();
        TextRender render = line(font, BOLD, fallback, LIGHT, "dx");
        for (int i = 0; i < 2; i++) {
            ViewerFont source = render.fontOf(render.glyphs().get(i), font);
            assertSame(i == 0 ? font : fallback, source);
            TextLine.LineGlyph glyph = render.glyphs().get(i).glyph();
            GlyphRender single = source.render(source.select(glyph), i == 0 ? BOLD : LIGHT, SETTINGS);
            assertEquals(single.bounds(), render.shapes().get(i).bounds());
            assertEquals(single.glyph().metrics().orElseThrow().advanceWidth(), glyph.advanceWidth());
        }
    }

    // Controls

    @Test
    void controlsAreTheSameAsForCff2() throws FontFormatException {
        ControlPanel panel = new ControlPanel(new ControlPanelTest().new Listener());
        ViewerFont font = TestFont.variableTrueType(new Instance("Bold", 900, 100)).open();
        ViewerFont fallback = fallback();
        panel.setMode(ViewMode.TEXT);
        panel.showSelection(font, font.selectCodePoint('a'));
        panel.showFallback(Optional.of(fallback));
        List<VariationPanel> panels = all(panel, VariationPanel.class);
        all(panels.getFirst(), JComboBox.class).getFirst().setSelectedIndex(1);
        slider(panel, "Fallback: Weight (wght)").setValue(100);
        assertInk(panel, font, fallback, 20, 6);
        slider(panel, "Weight (wght)").setValue(650); // a custom value
        assertNull(all(panels.getFirst(), JComboBox.class).getFirst().getSelectedItem());
        assertInk(panel, font, fallback, 15, 6);
        button(panel, "Reset Weight (wght)").doClick();
        slider(panel, "Fallback: Width (wdth)").setValue(500);
        assertInk(panel, font, fallback, 10, 1);
        button(panel, "Fallback: Reset all axes").doClick();
        assertInk(panel, font, fallback, 10, 10);
        slider(panel, "Weight (wght)").setValue(900);

        // Single glyphs share the values.
        assertEquals(BOLD, panel.axisValues(font));
        panel.setMode(ViewMode.GLYPH);
        assertEquals(20, width(render(font, 'a', panel.axisValues(font), SETTINGS).bounds().orElseThrow()) / 10);
        panel.reset();
        assertInk(panel, font, fallback, 10, 10);
    }

    private static void assertInk(ControlPanel panel, ViewerFont font, ViewerFont fallback, double first, double second)
            throws FontFormatException {
        TextRender render = line(font, panel.axisValues(font), fallback, panel.axisValues(fallback), "ax");
        assertEquals(first, width(render.shapes().get(0).bounds().orElseThrow()) / 10, 1e-9);
        assertEquals(second, width(render.shapes().get(1).bounds().orElseThrow()) / 10, 1e-9);
    }

    private static double width(OutlineBounds bounds) {
        return bounds.xMax() - bounds.xMin();
    }

    private static GlyphRender render(ViewerFont font, char character, List<Double> values, RenderSettings settings)
            throws FontFormatException {
        return font.render(font.selectCodePoint(character), values, settings);
    }

    private static TextRender line(
            ViewerFont font, List<Double> values, ViewerFont fallback, List<Double> fallbackValues, String text)
            throws FontFormatException {
        return TextRender.create(new FontDesign(font, values), Optional.of(new FontDesign(fallback, fallbackValues)),
                text, SETTINGS);
    }
}
