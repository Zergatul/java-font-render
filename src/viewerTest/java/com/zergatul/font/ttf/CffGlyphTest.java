package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.PathIterator;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Glyphs of CFF and CFF2 fonts, whose cubic curves the library reads without AWT. The fonts have no names, so AWT would
 * not even load them.
 */
class CffGlyphTest {

    /** Goes up from the origin to 300, 600 and closes with a line. The control points are far away from the curve. */
    private static final String CURVE = "0 0 rmoveto 0 600 300 0 0 0 rrcurveto";
    private static final String BOX = "100 -200 rmoveto 500 vlineto 500 hlineto -500 vlineto";

    private static final RenderSettings SETTINGS = new RenderSettings(20, 8, 4, 1, 0.3, 0);

    // Geometry

    @ParameterizedTest
    @ValueSource(strings = { "CFF ", "CFF2" })
    void pathsKeepTheirCubicCurves(String tag) throws FontFormatException {
        ViewerFont font = new TestFont().charStrings(tag, CURVE, BOX).open();
        assertEquals("M 0,0 C 0,600 300,600 300,600 Z", describe(font.render(0, SETTINGS)));
        assertEquals("M 100,-200 L 100,300 L 600,300 L 600,-200 Z", describe(font.render(1, SETTINGS)));
        TextRender line = new TestFont().map('a', 'a', 0, 'b', 'b', 1).charStrings(tag, BOX, CURVE).open()
                .renderText("b", SETTINGS);
        assertEquals("M 0,0 C 0,600 300,600 300,600 Z", describe(line.shapes().getFirst().path()));
    }

    @Test
    void theMatrixAppliesToEverythingThatIsShown() throws FontFormatException {
        CffBuilder table = new CffBuilder(CharStrings.encode(CURVE + " endchar"), CharStrings.encode(BOX + " endchar"))
                .top(CffBuilder.FONT_MATRIX, 0.002, 0, 0.001, 0.0005, 0.1, -0.05);
        ViewerFont font = new TestFont().map('b', 'b', 1).cff(table).open();
        GlyphRender render = font.render(0, SETTINGS);
        // x = 2x + y + 100 and y = y / 2 - 50
        assertEquals("M 100,-50 C 700,250 1300,250 1300,250 Z", describe(render));
        assertArrayEquals(new double[] { 100, 700, 1300, 1300 }, render.glyph().points().xs(), 1e-9);
        assertArrayEquals(new double[] { -50, 250, 250, 250 }, render.glyph().points().ys(), 1e-9);

        OutlineBounds box = font.glyph(1).bounds().orElseThrow();
        assertEquals(100, box.xMin(), 1e-9); // 200 - 200 + 100
        assertEquals(1600, box.xMax(), 1e-9);
        assertEquals(-150, box.yMin(), 1e-9);
        assertEquals(100, box.yMax(), 1e-9);
        assertEquals(600, font.glyph(1).metrics().orElseThrow().advanceWidth()); // not scaled
        PixelBounds ink = font.renderText("b", SETTINGS).ink().orElseThrow();
        assertEquals(0.02 * 1500, ink.right() - ink.left(), 1e-9);
    }

    @ParameterizedTest
    @ValueSource(strings = { "CFF ", "CFF2" })
    void masksAgreeWithTheOutline(String tag) throws FontFormatException {
        ViewerFont font = new TestFont().map('a', 'a', 1).charStrings(tag, BOX, CURVE).open();
        GlyphRender render = font.render(1, new RenderSettings(40, 16, 4, 4, 0.25, 0.5));
        TextRender line = font.renderText("a", new RenderSettings(40, 16, 4, 4, 0.25, 0.5));
        int inside = 0;
        for (int y = -26; y < 3; y++) {
            for (int x = -2; x < 16; x++) {
                int samples = 0;
                for (int i = 0; i < 256; i++) {
                    double px = x + (i % 16 + 0.5) / 16;
                    double py = y + (i / 16 + 0.5) / 16;
                    if (render.path().contains((px - 0.25) / 0.04, (0.5 - py) / 0.04)) {
                        samples++;
                    }
                }
                // Samples close to the edge can differ, because AWT flattens the curve.
                assertEquals(samples, render.coverageAt(x, y).orElseThrow() * 256 / 255.0, 8, x + ", " + y);
                assertEquals(render.coverageAt(x, y), TextRenderTest.coverageAt(line, x, y));
                inside += samples == 256 ? 1 : 0;
            }
        }
        assertTrue(inside > 40, inside + " pixels are inside");
    }

    @ParameterizedTest
    @ValueSource(strings = { "CFF ", "CFF2" })
    void cubicCurvesCountTowardsTheWorkload(String tag) throws FontFormatException {
        StringBuilder program = new StringBuilder("0 0 rmoveto");
        for (int i = 0; i < 2000; i++) {
            program.append(i % 2 == 0 ? " 10 400 0 200 -10 400 rrcurveto" : " 10 -400 0 -200 -10 -400 rrcurveto");
        }
        ViewerFont font = new TestFont().charStrings(tag, program.toString()).open();
        assertTrue(font.render(0, new RenderSettings(512, 16, 1, 1, 0, 0)).problem().isPresent());
        assertTrue(font.render(0, new RenderSettings(8, 1, 1, 1, 0, 0)).problem().isEmpty());
    }

    // Points

    @ParameterizedTest
    @ValueSource(strings = { "CFF ", "CFF2" })
    void pointsFollowTheCharstring(String tag) throws FontFormatException {
        ViewerFont font = new TestFont().charStrings(tag,
                "10 20 rmoveto 5 6 rlineto 1 2 3 4 5 6 7 8 9 10 11 12 rrcurveto 100 hmoveto", CURVE).open();
        GlyphData glyph = font.glyph(0);
        GlyphPoints points = glyph.points();
        assertEquals(9, points.count());
        assertEquals(glyph.outline().pointCount(), points.count());
        assertArrayEquals(new double[] { 10, 15, 16, 19, 24, 31, 40, 51, 151 }, points.xs());
        assertArrayEquals(new double[] { 20, 26, 28, 32, 38, 46, 56, 68, 68 }, points.ys());
        assertEquals("[true, true, false, false, true, false, false, true, true]",
                Arrays.toString(points.onCurve()));
        // Each control point belongs to the closer end of its curve.
        assertArrayEquals(new int[] { -1, -1, 1, 4, -1, 4, 7, -1, -1 }, points.anchors());
        assertEquals(0, glyph.impliedPoints().count());
        assertEquals(Optional.empty(), glyph.declaredBounds());
    }

    @Test
    void quadraticControlPointsHaveNoHandles() throws FontFormatException {
        GlyphPoints points = new TestFont().open().glyph(2).points();
        assertArrayEquals(new double[] { 100, 100, 600, 600 }, points.xs());
        assertArrayEquals(new double[] { -200, 300, 300, -200 }, points.ys());
        assertArrayEquals(new int[] { -1, -1, -1, -1 }, points.anchors());
        GlyphData square = GlyphRenderTest.square(1, 2);
        assertArrayEquals(new double[] { 2, 3, 3, 2 }, square.points().ys());
    }

    @ParameterizedTest
    @ValueSource(strings = { "CFF ", "CFF2" })
    void paintsPointsAndHandlesWhereTheyBelong(String tag) throws FontFormatException {
        // The first handle is on the left side of the glyph, and the outline is far away from its middle.
        ViewerFont font = new TestFont().charStrings(tag, "100 100 rmoveto 0 400 400 0 0 -400 rrcurveto").open();
        GlyphRender render = font.render(0, new RenderSettings(10, 1, 1, 1, 0, 0));
        Viewport viewport = new Viewport(40, 20.5, 260.5); // 0.4 screen units for each font unit
        BufferedImage without = paint(render, viewport, EnumSet.noneOf(Overlay.class));
        BufferedImage with = paint(render, viewport, EnumSet.of(Overlay.POINTS));
        assertTrue(isPainted(with, without, 60, 220, Overlay.POINTS.color)); // 100, 100
        assertTrue(isPainted(with, without, 220, 220, Overlay.POINTS.color)); // 500, 100
        assertTrue(isPainted(with, without, 60, 60, Overlay.OFF_CURVE)); // 100, 500
        assertTrue(isPainted(with, without, 60, 100, Overlay.OFF_CURVE)); // 100, 400 on the first handle
        assertTrue(isPainted(with, without, 220, 100, Overlay.OFF_CURVE)); // 500, 400 on the second one
        assertFalse(isPainted(with, without, 140, 60, Overlay.OFF_CURVE)); // between both control points
        // Handles do not disappear when both of their points are outside of the canvas.
        Viewport close = new Viewport(400, -399.5, 1700.5); // 4 screen units for each font unit
        assertTrue(isPainted(paint(render, close, EnumSet.of(Overlay.POINTS)),
                paint(render, close, EnumSet.noneOf(Overlay.class)), 0, 150, Overlay.OFF_CURVE));
        for (double zoom : new double[] { Viewport.MIN_ZOOM, Viewport.MAX_ZOOM }) {
            paint(render, new Viewport(zoom, 0, 0), EnumSet.allOf(Overlay.class));
        }
    }

    // Problems

    @ParameterizedTest
    @ValueSource(strings = { "CFF ", "CFF2" })
    void malformedGlyphsAreReported(String tag) throws FontFormatException {
        ViewerFont font = new TestFont().map('a', 'a', 1, 's', 's', 2, 'x', 'x', 3)
                .charStrings(tag, BOX, "1 rlineto", "0 0 65 66", BOX).open();
        assertTrue(font.render(3, SETTINGS).problem().isEmpty());
        assertEquals(1, font.renderText("x", SETTINGS).glyphs().size());
        for (int glyphId : new int[] { 1, 2 }) {
            String message = assertThrows(FontFormatException.class, () -> font.render(glyphId, SETTINGS)).getMessage();
            assertTrue(message.startsWith("glyph " + glyphId + ": "), message);
        }
        String message = assertThrows(FontFormatException.class, () -> font.renderText("xa", SETTINGS)).getMessage();
        assertTrue(message.contains("U+0061") && message.contains("uses glyph 1: "), message);

        // The same if they come from the fallback font.
        ViewerFont primary = new TestFont().map('p', 'p', 2).open();
        assertEquals(1, primary.renderText("x", SETTINGS, Optional.of(font)).glyphs().size());
        message = assertThrows(FontFormatException.class,
                () -> primary.renderText("ps", SETTINGS, Optional.of(font))).getMessage();
        assertTrue(message.contains("from the fallback font uses glyph 2: "), message);
    }

    @Test
    void unusableMatricesAreReported() throws FontFormatException {
        ViewerFont font = new TestFont().map('b', 'b', 1).cff(new CffBuilder(CharStrings.encode(
                BOX + " endchar"), CharStrings.encode(BOX + " endchar")).cid(new byte[] { 0, 0, 1 },
                new CffBuilder.Font(), new CffBuilder.Font().dict(CffBuilder.FONT_MATRIX, 0, 0, 0, 0, 0, 0))).open();
        assertTrue(font.render(0, SETTINGS).problem().isEmpty());
        assertEquals("glyph 1: font matrix is not invertible", assertThrows(FontFormatException.class,
                () -> font.render(1, SETTINGS)).getMessage());
        assertThrows(FontFormatException.class, () -> font.renderText("b", SETTINGS));
    }

    /** Neither AWT nor another table of the font replaces the outlines, because this would hide the problem. */
    @Test
    void malformedTablesAreNeverReplaced() throws FontFormatException {
        TestFont type1 = new TestFont().map('b', 'b', 0)
                .cff(new CffBuilder(CharStrings.encode(BOX)).top(CffBuilder.CHARSTRING_TYPE, 1));
        assertRejected(type1, "table 'CFF ': unsupported charstring type 1.0");
        TestFont skewed = new TestFont().map('b', 'b', 0)
                .cff2(new Cff2Builder(CharStrings.encode(BOX)).top(CffBuilder.FONT_MATRIX, 1, 0, 1, 1, 0, 0));
        skewed.tables.put("CFF ", ByteBuffer.wrap(new CffBuilder(CharStrings.encode(BOX + " endchar")).build()));
        assertRejected(skewed, "table 'CFF2': FontMatrix must be a positive scale");
    }

    private static void assertRejected(TestFont bad, String expected) throws FontFormatException {
        String message = assertThrows(FontFormatException.class, bad::open).getMessage();
        assertTrue(message.startsWith(expected), message);

        byte[] good = new TestFont().map('b', 'b', 1).charStrings("CFF2", CURVE, BOX).bytes();
        ViewerFile file = ViewerFileTest.collection(bad.bytes(), good);
        assertThrows(FontFormatException.class, () -> file.openFace(0));
        assertEquals(1, file.firstReadableFace().faceIndex());
        assertEquals(1, file.firstFallbackFace().faceIndex());
        ViewerFile onlyBad = ViewerFileTest.collection(bad.bytes(), bad.bytes());
        assertThrows(FontFormatException.class, onlyBad::firstReadableFace);
        message = assertThrows(FontFormatException.class, onlyBad::firstFallbackFace).getMessage();
        assertTrue(message.startsWith(expected), message);
    }

    @Test
    void collectionsCanMixAllKindsOfOutlines() throws FontFormatException {
        TestFont cff = new TestFont().map('b', 'b', 1).charStrings("CFF ", CURVE, BOX);
        TestFont cff2 = new TestFont().map('b', 'b', 2).cff("CFF2");
        ViewerFile both = ViewerFileTest.collection(cff2.bytes(), cff.bytes());
        assertEquals("CFF2 (cubic)", both.openFace(0).glyph(2).kind());
        assertEquals("CFF (cubic)", both.openFace(1).glyph(1).kind());
        assertEquals(both.openFace(0).glyph(2).bounds(), both.openFace(1).glyph(1).bounds());
        ViewerFile mixed = ViewerFileTest.collection(new TestFont().bytes(), cff2.bytes());
        assertEquals("simple", mixed.firstReadableFace().glyph(2).kind());
        assertEquals("CFF2 (cubic)", mixed.openFace(1).glyph(2).kind());
    }

    /** The control points are those of the default instance. */
    @Test
    void variableFontsShowTheirDefaultInstance() throws FontFormatException {
        ViewerFont font = new TestFont().cff2(new Cff2Builder(CharStrings.encode(
                "10 20 700 800 2 blend rmoveto 0 600 300 0 0 100 -900 1 blend rrcurveto"))
                .store(Cff2Builder.store(1, new double[][] { { 0, 1, 1 } }, new int[] { 0 }))
                .top(CffBuilder.FONT_MATRIX, 0.002, 0, 0, 0.002, 0, 0)).open();
        GlyphData glyph = font.glyph(0);
        assertEquals("CFF2 (cubic)", glyph.kind());
        assertArrayEquals(new double[] { 20, 20, 620, 620 }, glyph.points().xs(), 1e-9);
        assertArrayEquals(new double[] { 40, 1240, 1240, 1440 }, glyph.points().ys(), 1e-9);
        assertArrayEquals(new int[] { -1, 0, 3, -1 }, glyph.points().anchors());
        assertEquals("M 20,40 C 20,1240 620,1240 620,1440 Z", describe(font.render(0, SETTINGS)));
    }

    /** The other glyphs of the font can still be selected, drawn and used in a line. */
    @Test
    void malformedFontDictionariesOnlyAffectTheirGlyphs() throws FontFormatException {
        ViewerFont font = new TestFont().map('a', 'b', 0).cff2(
                new Cff2Builder(CharStrings.encode(BOX), CharStrings.encode(BOX)).fonts(new byte[] { 0, 0, 1 },
                        new Cff2Builder.Font(), new Cff2Builder.Font().dict(CffBuilder.PRIVATE, 10, 1_000_000)))
                .open();
        assertEquals(1, font.renderText("a", SETTINGS).glyphs().size());
        assertEquals(4, font.glyph(0).points().count());
        String message = assertThrows(FontFormatException.class, () -> font.render(1, SETTINGS)).getMessage();
        assertTrue(message.startsWith("glyph 1: "), message);
        message = assertThrows(FontFormatException.class, () -> font.renderText("ab", SETTINGS)).getMessage();
        assertTrue(message.contains("U+0062") && message.contains("uses glyph 1: "), message);
    }

    // Selection

    @ParameterizedTest
    @ValueSource(strings = { "CFF ", "CFF2" })
    void glyphsOfALineCanBeSelected(String tag) throws FontFormatException {
        ViewerFont cff = new TestFont().map('a', 'a', 1, 'b', 'b', 2).charStrings(tag, BOX, CURVE, BOX).open();
        ViewerFont trueType = new TestFont().map('p', 'p', 2).open();
        TextRender render = trueType.renderText("pab", new RenderSettings(100, 1, 1, 1, 0, 0), Optional.of(cff));
        assertEquals(OptionalInt.of(0), render.glyphAt(30, 0));
        var curve = render.glyphs().get(1);
        assertEquals(OptionalInt.of(1), render.glyphAt(curve.originX() + 10, -30));
        assertSame(cff, render.fontOf(curve, trueType));
        GlyphSelection selection = cff.select(curve.glyph());
        assertEquals(new GlyphSelection(1, OptionalInt.of('a')), selection);
        assertEquals(tag.trim() + " (cubic)", cff.render(selection, SETTINGS).glyph().kind());
        assertEquals(new GlyphSelection(1, OptionalInt.of('a')), cff.initialSelection()); // the first with contours
    }

    // Helpers

    private static String describe(GlyphRender render) {
        return describe(render.path());
    }

    private static String describe(java.awt.Shape path) {
        List<String> segments = new ArrayList<>();
        double[] c = new double[6];
        for (PathIterator i = path.getPathIterator(null); !i.isDone(); i.next()) {
            int type = i.currentSegment(c);
            StringBuilder segment = new StringBuilder().append("MLQCZ".charAt(type));
            for (int p = 0; p < new int[] { 1, 1, 2, 3, 0 }[type]; p++) {
                segment.append(' ').append(Math.round(c[2 * p])).append(',').append(Math.round(c[2 * p + 1]));
            }
            segments.add(segment.toString());
        }
        return String.join(" ", segments);
    }

    private static BufferedImage paint(GlyphRender render, Viewport viewport, Set<Overlay> overlays) {
        BufferedImage image = new BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Theme.PAPER);
        graphics.fillRect(0, 0, 300, 300);
        GlyphPainter.paint(graphics, 300, 300, viewport, render, overlays, null);
        graphics.dispose();
        return image;
    }

    /** Tells whether an overlay changed any pixel around a position to a color like the given one. */
    private static boolean isPainted(BufferedImage with, BufferedImage without, int x, int y, Color color) {
        for (int j = Math.max(y - 4, 0); j <= y + 4; j++) {
            for (int i = Math.max(x - 4, 0); i <= x + 4; i++) {
                Color actual = new Color(with.getRGB(i, j));
                if (with.getRGB(i, j) != without.getRGB(i, j)
                        && Math.abs(actual.getRed() - color.getRed()) < 90
                        && Math.abs(actual.getGreen() - color.getGreen()) < 90
                        && Math.abs(actual.getBlue() - color.getBlue()) < 90) {
                    return true;
                }
            }
        }
        return false;
    }
}
