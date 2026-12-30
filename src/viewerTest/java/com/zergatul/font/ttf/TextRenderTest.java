package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static com.zergatul.font.ttf.RenderSettings.UNRESTRICTED;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The test font has "p" for a square from 100, -200 to 600, 300, "s" for a space, and "x" for a malformed glyph. All
 * other characters are missing.
 */
class TextRenderTest {

    private static final RenderSettings SETTINGS = new RenderSettings(10, 4, 4, 1, 0, 0);
    private static final RenderSettings KERNED = new RenderSettings(10, 4, 4, 1, 0, 0, Kerning.LEGACY);

    /** Every glyph has the given advance in thousandths of an em. The squares are 500 wide. */
    static ViewerFont font(int advance) throws FontFormatException {
        return font(advance, new TestFont());
    }

    static ViewerFont font(int advance, TestFont font) throws FontFormatException {
        font.map('p', 'p', 2, 's', 's', 1, 'x', 'x', 3);
        font.tables.put("hmtx", ByteBuffer.allocate(10).putShort(0, (short) advance));
        return font.open();
    }

    /** Has the given adjustment between two squares. */
    static ViewerFont kernedFont(int advance, int kerning) throws FontFormatException {
        return font(advance, new TestFont().kern(2, 2, kerning));
    }

    static OptionalInt coverageAt(TextRender render, int x, int y) {
        return new TextScene(render, LineBackground.OFF, OptionalInt.empty()).coverageAt(x, y);
    }

    @Test
    void usesTheLayoutAndMasksOfTheLibrary() throws FontFormatException {
        RenderSettings settings = new RenderSettings(13, 5, 4, 2, 0.3, -0.2);
        TextRender render = font(537).renderText("ppsp", settings);
        assertEquals(List.of(0.3, 0.3 + 0.013 * 537, 0.3 + 0.013 * 1074, 0.3 + 0.013 * 1611),
                render.glyphs().stream().map(PlacedGlyph::x).toList());
        assertEquals(render.line().inkBounds(), render.ink());

        int[] checked = { 0 };
        render.line().draw(new ReferenceSupersamplingRasterizer(5), (_, placed) -> {
            CoverageMask mask = placed.mask();
            for (int y = 0; y < mask.height(); y++) {
                for (int x = 0; x < mask.width(); x++) {
                    int expected = Byte.toUnsignedInt(mask.coverage()[y * mask.width() + x]);
                    int actual = coverageAt(render, placed.left() + x, placed.top() + y).orElseThrow();
                    assertTrue(actual >= expected, "coverage was lost");
                }
            }
            checked[0]++;
        });
        assertEquals(3, checked[0]);
        assertEquals(OptionalInt.of(0), coverageAt(render, -100, 0));
        assertEquals(OptionalInt.of(0), coverageAt(render, Integer.MAX_VALUE, 0));
    }

    @Test
    void combinesOverlappingMasks() throws FontFormatException {
        // Squares from 1 to 6 and from 3.5 to 8.5. The second one covers half of column 3.
        TextRender overlapping = font(250).renderText("pp", SETTINGS);
        int[] expected = { 0, 255, 255, 255, 255, 255, 255, 255, 128, 0 };
        for (int x = 0; x < expected.length; x++) {
            assertEquals(OptionalInt.of(expected[x]), coverageAt(overlapping, x, 0), "column " + x);
        }
        // Two halves of the same pixel leave a quarter uncovered.
        TextRender adjacent = font(500).renderText("pp", new RenderSettings(10, 4, 4, 1, 0.5, 0));
        assertEquals(OptionalInt.of(192), coverageAt(adjacent, 6, 0));
    }

    @ParameterizedTest
    @CsvSource({ "0, 0, 0", "0, 77, 77", "77, 0, 77", "255, 0, 255", "255, 200, 255", "128, 128, 192" })
    void layersCoverEachOther(int first, int second, int expected) {
        assertEquals(expected, Byte.toUnsignedInt(TextRender.over((byte) first, (byte) second)));
    }

    @ParameterizedTest
    @CsvSource({ "4, 1", "0, 0", "0, 1", "4, 0" })
    void positionsEveryGlyphWithTheSelectedSteps(int stepsX, int stepsY) throws FontFormatException {
        TextRender render = font(537).renderText("ppp", new RenderSettings(10, 1, stepsX, stepsY, 0.1, 0.3));
        for (PlacedGlyph glyph : render.glyphs()) {
            double x = glyph.position().x() + glyph.position().fractionX();
            double y = glyph.position().baselineY() + glyph.position().fractionY();
            assertEquals(stepsX == UNRESTRICTED ? glyph.x() : Math.floor(glyph.x() * 4 + 0.5) / 4, x, 1e-12);
            assertEquals(stepsY == UNRESTRICTED ? 0.3 : 0, y, 1e-12);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "s", "sss" })
    void measuresBlankText(String text) throws FontFormatException {
        TextRender render = font(600).renderText(text, SETTINGS);
        assertEquals(Optional.empty(), render.problem());
        assertEquals(Optional.empty(), render.ink());
        assertEquals(new PixelBounds(0, -8, 6 * text.length(), 2), render.logical());
        assertEquals(OptionalInt.of(0), coverageAt(render, 0, 0));
        assertEquals(text.isEmpty(), render.background(LineBackground.LOGICAL).isEmpty());
        assertTrue(render.background(LineBackground.OFF).isEmpty());
    }

    @Test
    void backgroundsCoverWholePixels() throws FontFormatException {
        TextRender render = font(320).renderText("p", new RenderSettings(10, 4, 1, 1, 0.25, 0));
        // The logical bounds go from 0.25 to 3.45, the ink from 1 to 6.
        assertEquals(new PixelBounds(0, -8, 4, 2), render.background(LineBackground.LOGICAL).orElseThrow());
        assertEquals(new PixelBounds(0, -8, 6, 2), render.background(LineBackground.UNION).orElseThrow());
    }

    @Test
    void listsMissingCharactersOnce() throws FontFormatException {
        TextRender render = font(600).renderText("pA\uD83D\uDE00Ap\uD83D", SETTINGS);
        assertEquals(List.of((int) 'A', 0x1F600, 0xD83D), render.missingCodePoints());
        assertEquals(6, render.glyphs().size());
    }

    @Test
    void explainsUnusableTextAndFonts() throws FontFormatException {
        ViewerFont font = font(600);
        assertThrows(IllegalArgumentException.class, () -> font.renderText("p\tp", SETTINGS));
        assertThrows(IllegalArgumentException.class,
                () -> font.renderText("p".repeat(TextRender.MAX_LENGTH + 1), SETTINGS));
        FontFormatException malformed = assertThrows(FontFormatException.class,
                () -> font.renderText("px", SETTINGS));
        assertTrue(malformed.getMessage().startsWith("x U+0078 uses "), malformed.getMessage());

        TestFont withoutMetrics = new TestFont();
        withoutMetrics.tables.remove("hmtx");
        assertThrows(FontFormatException.class, () -> withoutMetrics.open().renderText("p", SETTINGS));
    }

    @Test
    void keepsMeasurementsWhenRenderingIsRefused() throws FontFormatException {
        ViewerFont font = font(600);
        String longText = "p".repeat(TextRender.MAX_LENGTH);
        assertEquals(Optional.empty(), font.renderText(longText, new RenderSettings(32, 8, 4, 1, 0, 0)).problem());

        for (RenderSettings excessive : List.of(
                new RenderSettings(1024, 1, 1, 1, 0, 0), new RenderSettings(32, 64, 1, 1, 0, 0))) {
            TextRender render = font.renderText(longText, excessive);
            assertTrue(render.problem().isPresent());
            assertEquals(0, render.placed().mask().width());
            assertEquals(OptionalInt.empty(), coverageAt(render, 0, 0));
            assertEquals(0.6 * excessive.pixelsPerEm() * longText.length(),
                    render.line().line().advanceWidth(), 1e-6);
            assertTrue(render.ink().isPresent());
        }
    }

    @Test
    void refusesTooManyPointsBeforeTheLayout() throws FontFormatException {
        // One contour with 1000 points at the same place, repeated for every character
        int points = 1000;
        ByteBuffer glyph = ByteBuffer.allocate(14 + points * 5);
        glyph.putShort((short) 1).position(10);
        glyph.putShort((short) (points - 1)).putShort((short) 0);
        glyph.put(new byte[points]); // all off the curve, with 16-bit coordinates
        TestFont builder = new TestFont();
        builder.tables.put("glyf", glyph);
        builder.tables.put("loca", ByteBuffer.allocate(10)
                .putShort(2, (short) (glyph.capacity() / 2)).putShort(4, (short) (glyph.capacity() / 2))
                .putShort(6, (short) (glyph.capacity() / 2)).putShort(8, (short) (glyph.capacity() / 2)));
        ViewerFont font = builder.open();
        assertEquals(1000, font.renderText("a".repeat(1000), SETTINGS).glyphs().size());
        assertThrows(IllegalArgumentException.class, () -> font.renderText("a".repeat(1100), SETTINGS));
    }

    /** Checking the outlines in advance does not make the layout or the overlays read them again. */
    @Test
    void readsEveryGlyphOnce() throws FontFormatException {
        List<Integer> primary = new ArrayList<>();
        List<Integer> other = new ArrayList<>();
        ViewerFont font = countingFont(primary, 4, 'p', 'p', 2, 's', 's', 1);
        ViewerFont fallback = countingFont(other, 4, 'q', 'q', 2, 'x', 'x', 3);
        primary.clear(); // The viewer looks for a glyph to show first.
        other.clear();
        TextRender render = font.renderText("pqspqps?q", SETTINGS, Optional.of(fallback));
        assertEquals(List.of(2, 1, 0), primary);
        assertEquals(List.of(2), other);
        assertEquals(Optional.empty(), render.problem());
        assertTrue(render.placed().mask().width() > 0);
        assertSame(render.glyphs().get(0).glyph().outline(), render.glyphs().get(3).glyph().outline());
        assertSame(render.glyphs().get(1).glyph().outline(), render.glyphs().get(8).glyph().outline());
        assertNotSame(render.glyphs().get(0).glyph().outline(), render.glyphs().get(1).glyph().outline());

        // The next line starts from scratch.
        font.renderText("pp", SETTINGS);
        assertEquals(List.of(2, 1, 0, 2), primary);

        // The first character that uses a malformed glyph is reported, and nothing after it is read.
        primary.clear();
        other.clear();
        String message = assertThrows(FontFormatException.class,
                () -> font.renderText("pqxxs", SETTINGS, Optional.of(fallback))).getMessage();
        assertEquals("x U+0078 from the fallback font uses glyph 3: malformed", message);
        assertEquals(List.of(2), primary);
        assertEquals(List.of(2, 3), other);
    }

    /** Neither masks nor sizes matter for the outlines. The limits and problems are the same as without the cache. */
    @Test
    void outlinesAreReusedForOtherRenders() throws FontFormatException {
        List<Integer> primary = new ArrayList<>();
        List<Integer> other = new ArrayList<>();
        int points = 1 << 12;
        ViewerFont font = countingFont(primary, points, 'p', 'p', 2, 's', 's', 1);
        ViewerFont fallback = countingFont(other, points, 'q', 'q', 2, 'x', 'x', 3);
        primary.clear(); // The viewer looks for a glyph to show first.
        other.clear();
        FontDesign design = FontDesign.ofDefault(font);
        Optional<FontDesign> fallbackDesign = Optional.of(FontDesign.ofDefault(fallback));
        CoverageMaskCache masks = new CoverageMaskCache(0);
        OutlineCache outlines = new OutlineCache(RenderCache.MAX_OUTLINE_BYTES);
        LayoutPlanCache plans = new LayoutPlanCache(RenderCache.MAX_PLANS);
        TextRender first = TextRender.create(design, fallbackDesign, "pqsp", SETTINGS, masks, outlines, plans);
        TextRender second = TextRender.create(design, fallbackDesign, "spq",
                new RenderSettings(33, 4, 4, 1, 0, 0), masks, outlines, plans);
        GlyphRender glyph = font.render(
                font.selectCodePoint('p'), font.axes().defaults(), SETTINGS, masks, outlines);
        assertSame(first.glyphs().get(0).glyph().outline(), second.glyphs().get(1).glyph().outline());
        assertSame(first.glyphs().get(0).glyph().outline(), glyph.glyph().outline());
        assertEquals(List.of(2, 1), primary);
        assertEquals(List.of(2), other);

        for (int i = 0; i < 2; i++) {
            assertEquals("The outlines of this text are too complex. Shorten the text",
                    assertThrows(IllegalArgumentException.class, () -> TextRender.create(design, Optional.empty(),
                            "p".repeat(TextRender.MAX_POINTS / points + 1), SETTINGS, masks, outlines, plans))
                            .getMessage());
            assertEquals("x U+0078 from the fallback font uses glyph 3: malformed",
                    assertThrows(FontFormatException.class, () -> TextRender.create(
                            design, fallbackDesign, "pqxxs", SETTINGS, masks, outlines, plans)).getMessage());
        }
        assertEquals(List.of(2, 1), primary);
        assertEquals(List.of(2, 3, 3), other); // Only the malformed one is read again.
    }

    @Test
    void pointLimitCountsEveryOccurrence() throws FontFormatException {
        List<Integer> requests = new ArrayList<>();
        int points = 1 << 12;
        ViewerFont font = countingFont(requests, points, 'p', 'p', 2);
        requests.clear();
        int count = TextRender.MAX_POINTS / points;
        assertEquals(count, font.renderText("p".repeat(count), SETTINGS).glyphs().size()); // exactly the limit
        assertEquals("The outlines of this text are too complex. Shorten the text",
                assertThrows(IllegalArgumentException.class,
                        () -> font.renderText("p".repeat(count + 1), SETTINGS)).getMessage());
        assertEquals(List.of(2, 2), requests); // once for each line
    }

    /** The outlines are checked first, so a missing table does not hide a malformed glyph. */
    @Test
    void malformedGlyphsAreReportedBeforeMissingMetrics() throws FontFormatException {
        TestFont builder = new TestFont().map('p', 'p', 2, 'x', 'x', 3);
        builder.tables.remove("hmtx");
        ViewerFont font = builder.open();
        assertEquals("Font has no usable horizontal metrics", assertThrows(
                FontFormatException.class, () -> font.renderText("p", SETTINGS)).getMessage());
        String message = assertThrows(FontFormatException.class, () -> font.renderText("px", SETTINGS)).getMessage();
        assertTrue(message.startsWith("x U+0078 uses "), message);
    }

    /**
     * Creates a font that records the ID of every outline that is read. Glyph 3 is malformed, and the others are
     * squares with additional points at the same place.
     */
    private static ViewerFont countingFont(List<Integer> requests, int points, int... characters)
            throws FontFormatException {
        ViewerFont font = new TestFont().map(characters).cff("CFF ").open();
        return new ViewerFont(font.file(), 0, font.face().withOutlines(id -> {
            requests.add(id);
            if (id == 3) {
                throw new FontFormatException("glyph 3: malformed");
            }
            boolean[] onCurve = new boolean[points];
            Arrays.fill(onCurve, true);
            double[] xs = new double[points];
            double[] ys = new double[points];
            xs[1] = xs[2] = ys[2] = ys[3] = 500;
            return new GlyphOutline(new int[] { points - 1 }, onCurve, xs, ys, false, id);
        }));
    }

    @Test
    void findsGlyphsByPosition() throws FontFormatException {
        // The advances are 0 to 3, 3 to 6 and so on, and the ink reaches from 1 to 6 pixels after the origin.
        TextRender render = font(300).renderText("ppsp", SETTINGS);
        assertEquals(OptionalInt.of(0), render.glyphAt(1.5, 0));
        assertEquals(OptionalInt.of(0), render.glyphAt(3.5, 0)); // only the first one has ink here
        assertEquals(OptionalInt.of(1), render.glyphAt(4.5, 0)); // both have, but this is the advance of the second
        assertEquals(OptionalInt.of(1), render.glyphAt(4.5, -7)); // no ink
        assertEquals(OptionalInt.of(2), render.glyphAt(7, -7));
        assertEquals(OptionalInt.of(3), render.glyphAt(14.5, 0)); // ink after the end of the line
        for (double[] outside : new double[][] { { -1, 0 }, { 16, 0 }, { 5, -9 }, { 5, 3 } }) {
            assertEquals(OptionalInt.empty(), render.glyphAt(outside[0], outside[1]));
        }
        assertEquals(OptionalInt.empty(), font(300).renderText("", SETTINGS).glyphAt(0, 0));
    }

    @Test
    void kerningChangesTheLine() throws FontFormatException {
        ViewerFont font = kernedFont(600, -200);
        TextRender plain = font.renderText("ppsp", SETTINGS);
        assertEquals(24, plain.logical().right(), 1e-12);
        assertEquals(0, plain.adjustedGlyphs());
        assertEquals(0, plain.kerning());

        TextRender kerned = font.renderText("ppsp", KERNED);
        assertEquals(22, kerned.logical().right(), 1e-12);
        assertEquals(1, kerned.adjustedGlyphs());
        assertEquals(-2, kerned.kerning(), 1e-12);
        assertEquals(4, kerned.glyphs().get(1).x(), 1e-12);
        // The second square goes from 7 to 12 without kerning, and from 5 to 10 with it. The first one ends at 6.
        assertEquals(OptionalInt.of(0), coverageAt(plain, 6, 0));
        assertEquals(OptionalInt.of(255), coverageAt(kerned, 6, 0));
        assertEquals(OptionalInt.of(255), coverageAt(plain, 11, 0));
        assertEquals(OptionalInt.of(0), coverageAt(kerned, 11, 0));
    }

    @Test
    void findsGlyphsByTheirKernedPosition() throws FontFormatException {
        ViewerFont font = kernedFont(600, -200);
        // Above the ink only the advances count. The second glyph starts at 6 or 4.
        assertEquals(OptionalInt.of(0), font.renderText("pp", SETTINGS).glyphAt(5, -7));
        assertEquals(OptionalInt.of(1), font.renderText("pp", KERNED).glyphAt(5, -7));
        assertEquals(OptionalInt.of(0), font.renderText("pp", KERNED).glyphAt(3.9, -7));

        // The second glyph starts 4 pixels before the first one, with ink from -3 to 2.
        TextRender reversed = kernedFont(600, -1000).renderText("pp", KERNED);
        assertEquals(new PixelBounds(0, -8, 2, 2), reversed.logical());
        assertEquals(OptionalInt.of(1), reversed.glyphAt(-2, 0));
        assertEquals(OptionalInt.of(0), reversed.glyphAt(5, 0));
        assertEquals(new OutlineBounds(-5, -9, 7, 3),
                new TextScene(reversed, LineBackground.OFF, OptionalInt.empty()).viewArea());
        // The line ends 3 pixels before its start.
        TextRender backwards = kernedFont(600, -1500).renderText("pp", KERNED);
        assertEquals(new PixelBounds(-3, -8, 0, 2), backwards.logical());
        assertEquals(new PixelBounds(-3, -8, 0, 2), backwards.background(LineBackground.LOGICAL).orElseThrow());
        assertEquals(OptionalInt.of(0), backwards.glyphAt(-1, -7));
        assertEquals(OptionalInt.of(1), backwards.glyphAt(-8.5, -7));
        assertEquals(new OutlineBounds(-10, -9, 7, 3),
                new TextScene(backwards, LineBackground.OFF, OptionalInt.empty()).viewArea());
    }

    @Test
    void explainsKerning() throws FontFormatException {
        ViewerFont font = kernedFont(600, -200);
        assertEquals("Off. Glyphs follow each other at their advance widths.",
                ControlPanel.describeKerning(font.renderText("pp", SETTINGS)));
        assertEquals("1 glyph adjusted, -2.00 px in total (kern table).",
                ControlPanel.describeKerning(font.renderText("pp", KERNED)));
        assertEquals("2 glyphs adjusted, -4.00 px in total (kern table).",
                ControlPanel.describeKerning(font.renderText("ppp", KERNED)));
        assertEquals("No pairs adjusted (kern table).",
                ControlPanel.describeKerning(font.renderText("ps", KERNED)));
        assertEquals("This font has no usable kern table.",
                ControlPanel.describeKerning(font(600).renderText("pp", KERNED)));

        RenderSettings auto = withKerning(Kerning.AUTO);
        RenderSettings gpos = withKerning(Kerning.GPOS);
        assertEquals("1 glyph adjusted, -2.00 px in total (kern table).",
                ControlPanel.describeKerning(font.renderText("pp", auto)));
        assertEquals("This font has no supported GPOS kerning for Latin.",
                ControlPanel.describeKerning(font.renderText("pp", gpos)));
        assertEquals("This font has neither supported GPOS kerning for Latin nor a usable kern table.",
                ControlPanel.describeKerning(font(600).renderText("pp", auto)));
        ViewerFont both = font(600, new TestFont().kern(2, 2, -200).gpos(2, 2, 0, 0, -100));
        for (RenderSettings settings : List.of(auto, gpos)) {
            assertEquals("1 glyph adjusted, -1.00 px in total (GPOS).",
                    ControlPanel.describeKerning(both.renderText("pp", settings)));
            assertEquals("No pairs adjusted (GPOS).",
                    ControlPanel.describeKerning(both.renderText("ps", settings)));
        }
    }

    @Test
    void placementMovesTheInkButNotTheAdvances() throws FontFormatException {
        // The first square moves by 3 pixels to the left and 10 up, from 1, -3 to -2, -13.
        ViewerFont font = font(600, new TestFont().gpos(2, 2, -300, 1000, 0));
        TextRender plain = font.renderText("pp", SETTINGS);
        TextRender render = font.renderText("pp", withKerning(Kerning.GPOS));
        assertEquals(plain.logical(), render.logical());
        assertEquals(1, render.adjustedGlyphs());
        assertEquals(Optional.of(new PixelBounds(-2, -13, 12, 2)), render.ink());
        assertEquals(OptionalInt.of(255), coverageAt(render, -2, -13));
        assertEquals(OptionalInt.of(0), coverageAt(render, 1, 0));
        assertEquals(OptionalInt.of(0), render.glyphAt(-1, -10));
        assertEquals(new OutlineBounds(-4, -14, 13, 3),
                new TextScene(render, LineBackground.OFF, OptionalInt.empty()).viewArea());
    }

    private static RenderSettings withKerning(Kerning kerning) {
        return new RenderSettings(10, 4, 4, 1, 0, 0, kerning);
    }

    @Test
    void keepsTheSelectionWhileTheCharacterStays() throws FontFormatException {
        ViewerFont font = font(600);
        var selected = font.renderText("sp", SETTINGS).selectionAt(1);
        assertEquals(OptionalInt.of(1), font(300).renderText("ppp", SETTINGS).find(selected));
        assertEquals(OptionalInt.empty(), font.renderText("ss", SETTINGS).find(selected));
        assertEquals(OptionalInt.empty(), font.renderText("s", SETTINGS).find(selected));
        assertEquals(OptionalInt.empty(), font.renderText("\uD83D\uDE00p", SETTINGS).find(selected));
    }

    @Test
    void describesOverhangs() {
        PixelBounds logical = new PixelBounds(0, -8, 10, 2);
        assertEquals("none", MeasurementBar.overhang(logical, Optional.empty()));
        assertEquals("none", MeasurementBar.overhang(logical, Optional.of(new PixelBounds(-0.001, -7, 10, 2))));
        List<String> parts = new ArrayList<>(List.of(MeasurementBar.overhang(
                logical, Optional.of(new PixelBounds(-1.25, -9, 9, 2.5))).split(", ")));
        assertEquals(List.of("left 1.25", "top 1.00", "bottom 0.50"), parts);
    }
}
