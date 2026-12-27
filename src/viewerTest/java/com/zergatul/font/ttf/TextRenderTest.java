package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.ArrayList;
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

    /** Every glyph has the given advance in thousandths of an em. The squares are 500 wide. */
    static ViewerFont font(int advance) throws FontFormatException {
        TestFont font = new TestFont().map('p', 'p', 2, 's', 's', 1, 'x', 'x', 3);
        font.tables.put("hmtx", ByteBuffer.allocate(10).putShort(0, (short) advance));
        return font.open();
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
        render.line().draw(new SupersamplingRasterizer(5), (_, placed) -> {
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
        assertTrue(font.supportsText());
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
    void keepsTheSelectionWhileTheCharacterStays() throws FontFormatException {
        ViewerFont font = font(600);
        var selected = font.renderText("sp", SETTINGS).glyphs().get(1).glyph();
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
