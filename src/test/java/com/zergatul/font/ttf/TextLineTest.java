package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.zergatul.font.ttf.CompositeGlyphTest.*;
import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.LayoutTableTest.lookup;
import static com.zergatul.font.ttf.Rasterizer.MAX_DISTANCE;
import static org.junit.jupiter.api.Assertions.*;

/** Covers both {@link TextLine} and {@link PlacedTextLine}. */
class TextLineTest {

    private static final int UNITS_PER_EM = 16;
    private static final int ASCENDER = 12;
    private static final int DESCENDER = -4;
    private static final int LINE_GAP = 2;

    // Characters of the test font. Their boxes are in font units, with y pointing up.
    private static final String BOX = "b"; // 1,0 to 5,8, advance 6
    private static final String HOOK = "j"; // -2,-3 to 2,6, advance 3
    private static final String SPACE = " "; // advance 4
    private static final String MARK = "\u0301"; // -4,9 to -1,11, advance 0
    private static final String INHERITED = "c"; // composite of the box shifted by 1, which also provides the advance
    private static final String WIDE = "f"; // 0,0 to 9,8, advance 4
    private static final String DOT = "."; // a point at 50,50 that encloses no area, advance 2
    private static final String MALFORMED = "x";
    private static final String EMOJI = "\uD83D\uDE00"; // 0,0 to 10,10, advance 12
    private static final String MISSING = "?"; // .notdef, 0,0 to 4,8, advance 5

    private static final int[][] ADVANCES_AND_BEARINGS = {
            { 5, 0 }, { 6, 1 }, { 3, -2 }, { 4, 0 }, { 0, -4 }, { 99, 77 }, { 4, 0 }, { 2, 50 }, { 7, 0 }, { 12, 0 } };

    private static final ScaledFont FONT = font(16); // one pixel per unit

    // Layout

    @Test
    void laysOutGlyphsOneAfterAnother() throws FontFormatException {
        TextLine line = layOut(FONT, BOX + SPACE + EMOJI + HOOK + MISSING);
        assertSame(FONT, line.font());
        assertGlyphs(line,
                new int[] { 'b', 0, 1, 0, 6 },
                new int[] { ' ', 1, 3, 6, 4 },
                new int[] { 0x1F600, 2, 9, 10, 12 },
                new int[] { 'j', 4, 2, 22, 3 }, // the index counts UTF-16 code units
                new int[] { '?', 5, 0, 25, 5 });
        assertEquals(30, line.advanceWidth());
        assertEquals(1, line.glyphs().getFirst().outline().contourCount());
        assertThrows(UnsupportedOperationException.class, () -> line.glyphs().clear());
    }

    @Test
    void zeroAdvanceDoesNotMoveThePen() throws FontFormatException {
        assertGlyphs(layOut(FONT, BOX + MARK + MARK + BOX),
                new int[] { 'b', 0, 1, 0, 6 },
                new int[] { 0x301, 1, 4, 6, 0 },
                new int[] { 0x301, 2, 4, 6, 0 },
                new int[] { 'b', 3, 1, 6, 6 });
    }

    @Test
    void componentsCanProvideAdvance() throws FontFormatException {
        assertGlyphs(layOut(FONT, INHERITED + BOX),
                new int[] { 'c', 0, 5, 0, 6 },
                new int[] { 'b', 1, 1, 6, 6 });
    }

    @Test
    void unpairedSurrogatesAreMissingCharacters() throws FontFormatException {
        assertGlyphs(layOut(FONT, "\uDE00" + BOX + "\uD83D"),
                new int[] { 0xDE00, 0, 0, 0, 5 },
                new int[] { 'b', 1, 1, 5, 6 },
                new int[] { 0xD83D, 2, 0, 11, 5 });
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, '\t', '\n', 0x0B, '\f', '\r', 0x7F, 0x85, 0x2028, 0x2029 })
    void rejectsLineBreaksAndControlCharacters(int codePoint) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> layOut(FONT, EMOJI + Character.toString(codePoint)));
        assertEquals(String.format("Text must be a single line without control characters, found U+%04X at index 2",
                codePoint), e.getMessage());
    }

    @Test
    void reportsUnusableFontData() throws FontFormatException {
        assertThrows(FontFormatException.class, () -> layOut(FONT, BOX + MALFORMED));

        Map<String, byte[]> tables = tables();
        tables.remove("hmtx");
        ScaledFont withoutMetrics = new ScaledFont(FontFaceTest.face(tables), 16);
        FontFormatException e = assertThrows(FontFormatException.class, () -> layOut(withoutMetrics, BOX));
        assertEquals("Font has no usable horizontal metrics", e.getMessage());
        assertEquals(0, layOut(withoutMetrics, "").advanceWidth()); // nothing to look up
    }

    @Test
    void fontWithoutCharacterMapShowsNotdef() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.remove("cmap");
        assertGlyphs(layOut(new ScaledFont(FontFaceTest.face(tables), 16), BOX), new int[] { 'b', 0, 0, 0, 5 });
    }

    @Test
    void rejectsWidthThatOverflows() throws FontFormatException {
        ScaledFont huge = font(Double.MAX_VALUE / 0xFFFF * UNITS_PER_EM * 0.99);
        assertTrue(Double.isFinite(layOut(huge, EMOJI).advanceWidth()));
        assertThrows(IllegalArgumentException.class, () -> layOut(huge, EMOJI.repeat(6000)));
    }

    @Test
    void rejectsUnrepresentableInkEvenWhenTheAdvanceFits() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        // Glyph 0 has four points. The accumulated x coordinates can exceed a 16-bit advance.
        byte[] outline = new Data().header(1).int16(3).int16(0).int8(1, 1, 1, 1)
                .int16(0).int16(30000).int16(30000).int16(30000)
                .int16(0).int16(0).int16(1).int16(0).toArray();
        System.arraycopy(outline, 0, tables.get("glyf"), 0, outline.length);
        var huge = new ScaledFont(FontFaceTest.face(tables), Double.MAX_VALUE / 0xFFFF * UNITS_PER_EM * 0.99);
        PlacedTextLine placed = layOut(huge, MISSING).place(0, 0, UNRESTRICTED);
        assertTrue(Double.isFinite(placed.logicalBounds().right()));
        assertThrows(IllegalArgumentException.class, placed::inkBounds);
    }

    // Placement

    @Test
    void resolvesEveryOriginFromTheUnroundedPen() throws FontFormatException {
        // 1.0625 pixels per unit, so the pen moves by 6.375 pixels.
        TextLine line = layOut(font(17), BOX.repeat(5));
        PlacedTextLine placed = line.place(0.25, -0.5, new SubpixelPositioning(1, 1));
        assertSame(line, placed.line());
        double[] ideal = { 0.25, 6.625, 13, 19.375, 25.75 };
        int[] resolved = { 0, 7, 13, 19, 26 };
        for (int i = 0; i < ideal.length; i++) {
            PlacedGlyph glyph = placed.glyphs().get(i);
            assertSame(line.glyphs().get(i), glyph.glyph());
            assertEquals(ideal[i], glyph.x());
            assertEquals(-0.5, glyph.baselineY());
            assertEquals(6.375, glyph.advanceWidth());
            assertEquals(new GlyphPosition.Unrestricted(resolved[i], 0, 0, 0), unrestricted(glyph.position()));
        }
        assertEquals(31.875, line.advanceWidth());
        assertThrows(UnsupportedOperationException.class, () -> placed.glyphs().clear());
    }

    @Test
    void longLineDoesNotDrift() throws FontFormatException {
        // The pen passes Integer.MAX_VALUE in font units. Adding fractional pixel advances would also drift.
        Map<String, byte[]> tables = tables();
        ByteBuffer.wrap(tables.get("hmtx")).putShort(4, (short) 65535); // advance of glyph 1
        ScaledFont font = new ScaledFont(FontFaceTest.face(tables), 0.0112);
        int count = 40_000;
        TextLine line = layOut(font, BOX.repeat(count));
        assertEquals(font.scale() * (65535L * count), line.advanceWidth());
        PlacedGlyph last = line.place(0.1, 0, new SubpixelPositioning(4, 1)).glyphs().getLast();
        assertEquals(0.1 + font.scale() * (65535L * (count - 1)), last.x());
        assertEquals(last.x(), last.position().x() + last.position().fractionX(), 0.125);
    }

    @Test
    void unrestrictedPositioningKeepsFractions() throws FontFormatException {
        PlacedTextLine placed = layOut(font(17), BOX + BOX).place(-7.125, -20.75, UNRESTRICTED);
        assertEquals(new GlyphPosition.Unrestricted(-8, -21, 0.875, 0.25), placed.glyphs().get(0).position());
        assertEquals(new GlyphPosition.Unrestricted(-1, -21, 0.25, 0.25), placed.glyphs().get(1).position());
    }

    @ParameterizedTest
    @ValueSource(doubles = { MAX_DISTANCE + 1.0, -MAX_DISTANCE - 1.0, Double.NaN, Double.POSITIVE_INFINITY })
    void rejectsInvalidPlacement(double value) throws FontFormatException {
        for (String text : new String[] { "", BOX }) {
            TextLine line = layOut(FONT, text);
            assertThrows(IllegalArgumentException.class, () -> line.place(value, 0, UNRESTRICTED));
            assertThrows(IllegalArgumentException.class, () -> line.place(0, value, UNRESTRICTED));
        }
    }

    @Test
    void everyOriginMustBeInRange() throws FontFormatException {
        assertEquals(1, layOut(FONT, BOX).place(MAX_DISTANCE, 0, UNRESTRICTED).glyphs().size());
        TextLine line = layOut(FONT, BOX + BOX);
        assertThrows(IllegalArgumentException.class, () -> line.place(MAX_DISTANCE, 0, UNRESTRICTED));
    }

    // Bounds

    @Test
    void logicalBoundsCoverAdvanceAndLineWithoutGap() throws FontFormatException {
        TextLine line = layOut(font(8), HOOK + WIDE); // half a pixel per unit
        assertEquals(3.5, line.advanceWidth());
        assertEquals(9, line.font().lineMetrics().lineHeight()); // including the gap of one pixel
        for (GlyphPositioning positioning : new GlyphPositioning[] { UNRESTRICTED, new SubpixelPositioning(1, 1) }) {
            assertEquals(new PixelBounds(-0.75, 4.25, 2.75, 12.25),
                    line.place(-0.75, 10.25, positioning).logicalBounds());
        }
    }

    @Test
    void inkBoundsIncludeOverhangsAndDescenders() throws FontFormatException {
        // The hook starts before the line and goes below the baseline, and the last glyph is wider than its advance.
        PlacedTextLine placed = layOut(FONT, HOOK + BOX + WIDE).place(10, 20, UNRESTRICTED);
        assertEquals(new PixelBounds(10, 8, 23, 24), placed.logicalBounds());
        assertEquals(Optional.of(new PixelBounds(8, 12, 28, 23)), placed.inkBounds());
        assertEquals(new PixelBounds(8, 8, 28, 24), placed.logicalBounds().union(placed.inkBounds().orElseThrow()));
    }

    @Test
    void inkBoundsDoNotApplyBearingsAgain() throws FontFormatException {
        assertEquals(Optional.of(new PixelBounds(1, -8, 5, 0)),
                layOut(FONT, BOX).place(0, 0, UNRESTRICTED).inkBounds());
        // The bearing in the font does not match the composite, which the outline alone positions.
        assertEquals(Optional.of(new PixelBounds(2, -8, 6, 0)),
                layOut(FONT, INHERITED).place(0, 0, UNRESTRICTED).inkBounds());
    }

    @Test
    void inkBoundsFollowResolvedPositions() throws FontFormatException {
        TextLine line = layOut(font(8), BOX);
        assertEquals(Optional.of(new PixelBounds(3.875, 2.625, 5.875, 6.625)),
                line.place(3.375, 6.625, UNRESTRICTED).inkBounds());
        assertEquals(Optional.of(new PixelBounds(4, 3, 6, 7)),
                line.place(3.375, 6.625, new SubpixelPositioning(2, 1)).inkBounds());
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
            '', 0
            '   ', 12
            """)
    void blankLineHasLogicalBoundsOnly(String text, double width) throws FontFormatException {
        PlacedTextLine placed = layOut(FONT, text).place(1.5, 2.5, UNRESTRICTED);
        assertEquals(text.length(), placed.glyphs().size());
        assertEquals(new PixelBounds(1.5, -9.5, 1.5 + width, 6.5), placed.logicalBounds());
        assertEquals(Optional.empty(), placed.inkBounds());
        assertEquals(List.of(), draw(placed));
    }

    @Test
    void glyphsWithoutAreaDrawNothing() throws FontFormatException {
        PlacedTextLine placed = layOut(FONT, DOT).place(0, 0, UNRESTRICTED);
        assertEquals(1, placed.glyphs().getFirst().glyph().outline().contourCount());
        assertEquals(Optional.empty(), placed.inkBounds());
        assertEquals(List.of(), draw(placed));
        assertEquals(Optional.of(new PixelBounds(3, -8, 7, 0)),
                layOut(FONT, DOT + BOX).place(0, 0, UNRESTRICTED).inkBounds());
    }

    // Kerning

    @Test
    void kerningIsOptional() throws FontFormatException {
        ScaledFont kerned = kerned(16, 1, 1, -2);
        TextLine plain = TextLine.layOut(FONT, BOX + BOX + HOOK);
        for (TextLine line : new TextLine[] {
                TextLine.layOut(kerned, BOX + BOX + HOOK),
                TextLine.layOut(kerned, BOX + BOX + HOOK, Kerning.NONE),
                TextLine.layOut(FONT, BOX + BOX + HOOK, Kerning.LEGACY) }) { // no kern table
            assertEquals(origins(plain), origins(line));
            assertEquals(List.of(0, 0, 0), kerning(line));
            assertEquals(15, line.advanceWidth());
        }
        assertEquals(0, TextLine.layOut(kerned, "", Kerning.LEGACY).advanceWidth());
        assertThrows(NullPointerException.class, () -> TextLine.layOut(kerned, "", null));
    }

    @Test
    void kerningMovesTheFollowingGlyphs() throws FontFormatException {
        // Glyphs 1, 1, 2, 0, 1
        TextLine line = TextLine.layOut(
                kerned(16, 0, 1, 3, 1, 1, -2, 1, 2, -1), BOX + BOX + HOOK + MISSING + BOX, Kerning.LEGACY);
        assertGlyphs(line,
                new int[] { 'b', 0, 1, 0, 6 },
                new int[] { 'b', 1, 1, 4, 6 },
                new int[] { 'j', 2, 2, 9, 3 },
                new int[] { '?', 3, 0, 12, 5 },
                new int[] { 'b', 4, 1, 20, 6 });
        assertEquals(List.of(-2, -1, 0, 3, 0), kerning(line));
        assertEquals(4, line.glyphs().getFirst().advance());
        assertEquals(26, line.advanceWidth());
        assertThrows(UnsupportedOperationException.class, () -> line.glyphs().clear());
    }

    @Test
    void kerningUsesTheGlyphsThemselves() throws FontFormatException {
        // Glyph 5 takes its metrics from glyph 1, but only pairs with glyph 5 apply to it.
        ScaledFont font = kerned(16, 1, 1, 100, 1, 5, -2, 5, 1, -3);
        TextLine line = TextLine.layOut(font, BOX + INHERITED + BOX, Kerning.LEGACY);
        assertEquals(List.of(-2, -3, 0), kerning(line));
        assertEquals(List.of(0L, 4L, 7L), origins(line));
    }

    @Test
    void glyphsInBetweenSeparateAPair() throws FontFormatException {
        TextLine line = TextLine.layOut(kerned(16, 1, 1, -2), BOX + MARK + BOX + SPACE + BOX, Kerning.LEGACY);
        assertEquals(List.of(0, 0, 0, 0, 0), kerning(line));
    }

    @Test
    void kerningIsAppliedBeforeRounding() throws FontFormatException {
        // 1.0625 pixels per unit, so the pen moves by 5 units or 5.3125 pixels. Rounding each part would give 5.
        TextLine line = TextLine.layOut(kerned(17, 1, 1, -1), BOX.repeat(4), Kerning.LEGACY);
        PlacedTextLine placed = line.place(0.25, 0, new SubpixelPositioning(1, 1));
        double[] ideal = { 0.25, 5.5625, 10.875, 16.1875 };
        int[] resolved = { 0, 6, 11, 16 };
        for (int i = 0; i < ideal.length; i++) {
            PlacedGlyph glyph = placed.glyphs().get(i);
            assertEquals(ideal[i], glyph.x());
            assertEquals(resolved[i], glyph.position().x());
            assertEquals(6.375, glyph.advanceWidth()); // as in the font
            assertEquals(i == 3 ? 0 : -1.0625, glyph.kerning());
            assertEquals(i == 3 ? 6.375 : 5.3125, glyph.advance());
        }
        assertEquals(22.3125, line.advanceWidth());
        assertEquals(new PixelBounds(0.25, -12.75, 22.5625, 4.25), placed.logicalBounds());
    }

    @Test
    void kerningMovesInkAndMasks() throws FontFormatException {
        TextLine line = TextLine.layOut(kerned(16, 1, 1, -3, 1, 2, 4), BOX + BOX + HOOK, Kerning.LEGACY);
        PlacedTextLine placed = line.place(10, 20, UNRESTRICTED);
        assertEquals(new PixelBounds(10, 8, 26, 24), placed.logicalBounds());
        assertEquals(Optional.of(new PixelBounds(11, 12, 25, 23)), placed.inkBounds());
        List<Drawn> drawn = draw(placed);
        assertDrawn(drawn.get(0), placed.glyphs().get(0), 11, 12, 4, 8);
        assertDrawn(drawn.get(1), placed.glyphs().get(1), 14, 12, 4, 8); // overlaps the first one
        assertDrawn(drawn.get(2), placed.glyphs().get(2), 21, 14, 4, 9);
    }

    @Test
    void kerningCanCancelOrReverseTheAdvance() throws FontFormatException {
        TextLine cancelled = TextLine.layOut(kerned(16, 1, 1, -6), BOX + BOX, Kerning.LEGACY);
        assertEquals(0, cancelled.glyphs().getFirst().advance());
        assertEquals(List.of(0L, 0L), origins(cancelled));
        assertEquals(6, cancelled.advanceWidth());

        TextLine reversed = TextLine.layOut(kerned(16, 1, 1, -20), BOX + BOX, Kerning.LEGACY);
        assertEquals(List.of(0L, -14L), origins(reversed));
        assertEquals(-8, reversed.advanceWidth());
        PlacedTextLine placed = reversed.place(10, 20, UNRESTRICTED);
        assertEquals(-14, placed.glyphs().getFirst().advance());
        assertEquals(new PixelBounds(2, 8, 10, 24), placed.logicalBounds()); // still a valid box
        assertEquals(Optional.of(new PixelBounds(-3, 12, 15, 20)), placed.inkBounds());
    }

    @Test
    void extremeKerningDoesNotOverflow() throws FontFormatException {
        int count = 100;
        byte[][] subtables = new byte[count][];
        Arrays.fill(subtables, KernTableTest.pairs(1, 1, 1, -32768));
        Map<String, byte[]> tables = tables();
        tables.put("kern", KernTableTest.table(subtables));
        FontFace face = FontFaceTest.face(tables);
        TextLine line = TextLine.layOut(new ScaledFont(face, 16), BOX.repeat(1001), Kerning.LEGACY);
        assertEquals(6 * 1001 - 32768L * count * 1000, line.advanceWidth()); // less than Integer.MIN_VALUE
        assertThrows(IllegalArgumentException.class, () -> line.place(0, 0, UNRESTRICTED));

        ScaledFont huge = new ScaledFont(face, Double.MAX_VALUE / 0xFFFF * UNITS_PER_EM * 0.99);
        assertThrows(IllegalArgumentException.class, () -> TextLine.layOut(huge, BOX + BOX, Kerning.LEGACY));
    }

    @Test
    void malformedKerningIsIgnored() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        byte[] kern = KernTableTest.table(KernTableTest.pairs(1, 1, 1, -2));
        tables.put("kern", Arrays.copyOf(kern, kern.length - 1));
        TextLine line = TextLine.layOut(new ScaledFont(FontFaceTest.face(tables), 16), BOX + BOX, Kerning.LEGACY);
        assertEquals(12, line.advanceWidth());
    }

    // Kerning in GPOS. Glyph 4 is a mark.

    @Test
    void selectsASingleSourceOfKerning() throws FontFormatException {
        byte[] legacy = KernTableTest.table(KernTableTest.pairs(1, 1, 1, -2, 1, 2, -1));
        byte[] gpos = gpos(pairs(1, 1, -3)); // does not have glyphs 1 and 2
        byte[] malformed = Arrays.copyOf(gpos, gpos.length - 1);
        byte[] unsupported = GposKerningTest.gpos(lookup(8, 0, new byte[2]));
        // The sources that are used when the legacy table, GPOS and either of them are requested
        assertSources(legacy, gpos, Kerning.LEGACY, Kerning.GPOS, Kerning.GPOS);
        assertSources(null, gpos, Kerning.NONE, Kerning.GPOS, Kerning.GPOS);
        assertSources(legacy, null, Kerning.LEGACY, Kerning.NONE, Kerning.LEGACY);
        assertSources(legacy, malformed, Kerning.LEGACY, Kerning.NONE, Kerning.LEGACY);
        assertSources(legacy, unsupported, Kerning.LEGACY, Kerning.NONE, Kerning.LEGACY);
        assertSources(null, null, Kerning.NONE, Kerning.NONE, Kerning.NONE);
    }

    /** Lays out glyphs 1, 1 and 2. The tables can be null. */
    private static void assertSources(
            byte[] kern, byte[] gpos, Kerning fromLegacy, Kerning fromGpos, Kerning fromAuto)
            throws FontFormatException {
        Map<String, byte[]> tables = tables();
        if (kern != null) {
            tables.put("kern", kern);
        }
        if (gpos != null) {
            tables.put("GPOS", gpos);
        }
        ScaledFont font = new ScaledFont(FontFaceTest.face(tables), 16);
        String text = BOX + BOX + HOOK;
        assertEquals(List.of(0, 0, 0), kerning(TextLine.layOut(font, text)));
        for (Kerning requested : Kerning.values()) {
            Kerning source = switch (requested) {
                case NONE -> Kerning.NONE;
                case AUTO -> fromAuto;
                case GPOS -> fromGpos;
                case LEGACY -> fromLegacy;
            };
            List<Integer> expected = switch (source) {
                case GPOS -> List.of(-3, 0, 0); // never the legacy value for the second pair
                case LEGACY -> List.of(-2, -1, 0);
                default -> List.of(0, 0, 0);
            };
            TextLine line = TextLine.layOut(font, text, requested);
            assertEquals(source, line.kerning());
            assertEquals(expected, kerning(line));
            assertEquals(source, TextLine.layOut(font, "", requested).kerning()); // regardless of the text
        }
    }

    @Test
    void gposKerningDependsOnScriptAndLanguage() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("GPOS", LayoutTableTest.table(
                LayoutTableTest.list(
                        LayoutTableTest.script("cyrl", LayoutTableTest.langSys(LayoutTableTest.NONE, 0)),
                        LayoutTableTest.script("latn", LayoutTableTest.langSys(LayoutTableTest.NONE, 1),
                                LayoutTableTest.tagged("DEU ", LayoutTableTest.langSys(LayoutTableTest.NONE, 2)))),
                LayoutTableTest.list(
                        LayoutTableTest.tagged("kern", LayoutTableTest.feature(0)),
                        LayoutTableTest.tagged("kern", LayoutTableTest.feature(1)),
                        LayoutTableTest.tagged("kern", LayoutTableTest.feature(2))),
                LayoutTableTest.offsets(
                        lookup(2, 0, pairs(1, 1, -1)), lookup(2, 0, pairs(1, 1, -2)), lookup(2, 0, pairs(1, 1, -3)))));
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, 1, 1, -4)));
        ScaledFont font = new ScaledFont(FontFaceTest.face(tables), 16);
        assertEquals(10, TextLine.layOut(font, BOX + BOX, Kerning.AUTO).advanceWidth());
        assertEquals(11, TextLine.layOut(font, BOX + BOX, Kerning.AUTO, "cyrl", "dflt").advanceWidth());
        assertEquals(9, TextLine.layOut(font, BOX + BOX, Kerning.GPOS, "latn", "DEU ").advanceWidth());
        assertEquals(8, TextLine.layOut(font, BOX + BOX, Kerning.AUTO, "grek", "dflt").advanceWidth()); // legacy
        assertEquals(12, TextLine.layOut(font, BOX + BOX, Kerning.GPOS, "grek", "dflt").advanceWidth());
        for (Kerning kerning : Kerning.values()) { // also if the tags are not needed
            assertThrows(IllegalArgumentException.class,
                    () -> TextLine.layOut(font, "", kerning, "latin", "dflt"));
            assertThrows(IllegalArgumentException.class,
                    () -> TextLine.layOut(font, "", kerning, "latn", "de"));
        }
    }

    @Test
    void gposKerningSkipsMarks() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("GPOS", GposKerningTest.gpos(
                lookup(2, LayoutTable.Lookup.IGNORE_MARKS, pairs(1, 1, -2))));
        tables.put("GDEF", CoverageTableTest.words(1, 0, 12, 0, 0, 0, 1, 4, 1, GdefTable.MARK));
        TextLine line = TextLine.layOut(
                new ScaledFont(FontFaceTest.face(tables), 16), BOX + MARK + BOX, Kerning.GPOS);
        assertEquals(List.of(-2, 0, 0), kerning(line));
        assertEquals(List.of(0L, 4L, 4L), origins(line)); // the pen does not depend on what a glyph is
        assertEquals(10, line.advanceWidth());
    }

    @Test
    void explainsTheKerningThatIsUsed() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, 1, 1, -2, 1, 2, -1)));
        tables.put("GPOS", gpos(pairs(1, 1, -3)));
        ScaledFont font = new ScaledFont(FontFaceTest.face(tables), 16);
        assertEquals(List.of(), trace(font, Kerning.NONE));

        PairAdjustment.Source gpos = new PairAdjustment.GposSource(0, 0, false, Optional.empty());
        List<PairAdjustment> expected = List.of(
                new PairAdjustment(1, 2, new ValueRecord(0, 0, -3), Optional.empty(), gpos));
        assertEquals(expected, trace(font, Kerning.GPOS));
        assertEquals(expected, trace(font, Kerning.AUTO));

        PairAdjustment.Source legacy = new PairAdjustment.LegacySource(0, false);
        assertEquals(List.of(
                new PairAdjustment(1, 2, new ValueRecord(0, 0, -2), Optional.empty(), legacy),
                new PairAdjustment(2, 3, new ValueRecord(0, 0, -1), Optional.empty(), legacy)),
                trace(font, Kerning.LEGACY));
    }

    /** Indexes refer to glyphs, not to UTF-16 code units. */
    private static List<PairAdjustment> trace(ScaledFont font, Kerning kerning) throws FontFormatException {
        List<PairAdjustment> trace = new ArrayList<>();
        String text = EMOJI + BOX + BOX + HOOK;
        TextLine line = TextLine.layOut(font, text, kerning, "latn", "dflt", trace::add);
        assertEquals(TextLine.layOut(font, text, kerning).advanceWidth(), line.advanceWidth());
        return trace;
    }

    @Test
    void placementMovesOnlyTheInkOfItsGlyph() throws FontFormatException {
        // The left box moves by 2, 3 and the right one by -1, -5. Their advances change by -2 and 4.
        byte[] subtable = GposKerningTest.glyphPairs(7, 7, CoverageTableTest.words(1, 1, 1),
                CoverageTableTest.words(1, 1, 2, 3, -2, -1, -5, 4));
        ScaledFont font = withGpos(8, gpos(subtable)); // half a pixel per unit
        TextLine line = TextLine.layOut(font, BOX + BOX + BOX, Kerning.GPOS);
        assertEquals(List.of(0L, 4L, 14L), origins(line));
        assertEquals(List.of(2L, 3L, 14L), line.glyphs().stream().map(TextLine.LineGlyph::originX).toList());
        assertEquals(List.of(3, -5, 0), line.glyphs().stream().map(TextLine.LineGlyph::yPlacement).toList());
        assertEquals(List.of(-2, 4, 0), kerning(line));
        assertEquals(10, line.advanceWidth());

        PlacedTextLine placed = line.place(10.25, 20, UNRESTRICTED);
        assertEquals(new PixelBounds(10.25, 14, 20.25, 22), placed.logicalBounds());
        double[][] expected = { { 10.25, 11.25, 18.5 }, { 12.25, 11.75, 22.5 }, { 17.25, 17.25, 20 } };
        for (int i = 0; i < expected.length; i++) {
            PlacedGlyph glyph = placed.glyphs().get(i);
            assertEquals(expected[i][0], glyph.x());
            assertEquals(20, glyph.baselineY());
            assertEquals(expected[i][1], glyph.originX());
            assertEquals(expected[i][2], glyph.originY());
            assertEquals(GlyphPosition.unrestricted(expected[i][1], expected[i][2]), glyph.position());
        }
        // The boxes extend from 0.5 to 2.5 pixels after the origin and 4 pixels above it.
        assertEquals(Optional.of(new PixelBounds(11.75, 14.5, 19.75, 22.5)), placed.inkBounds());

        PlacedTextLine snapped = line.place(10.25, 20, new SubpixelPositioning(1, 1));
        assertEquals(List.of(11, 12, 17), snapped.glyphs().stream().map(glyph -> glyph.position().x()).toList());
        assertEquals(List.of(19, 23, 20),
                snapped.glyphs().stream().map(glyph -> glyph.position().baselineY()).toList());
        assertEquals(Optional.of(new PixelBounds(11.5, 15, 19.5, 23)), snapped.inkBounds());
        List<Drawn> drawn = draw(snapped);
        assertEquals(List.of(15, 19, 16), drawn.stream().map(mask -> mask.placed().top()).toList());
    }

    @Test
    void lastGlyphCanHaveItsOwnAdjustment() throws FontFormatException {
        byte[] subtable = GposKerningTest.glyphPairs(4, 4, CoverageTableTest.words(1, 1, 1),
                CoverageTableTest.words(1, 1, -2, -3));
        TextLine line = TextLine.layOut(withGpos(16, gpos(subtable)), BOX + BOX, Kerning.GPOS);
        assertEquals(List.of(-2, -3), kerning(line));
        assertEquals(7, line.advanceWidth());
    }

    private static byte[] gpos(byte[] subtable) {
        return GposKerningTest.gpos(lookup(2, 0, subtable));
    }

    private static ScaledFont withGpos(double pixelsPerEm, byte[] gpos) throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("GPOS", gpos);
        return new ScaledFont(FontFaceTest.face(tables), pixelsPerEm);
    }

    private static List<Long> origins(TextLine line) {
        return line.glyphs().stream().map(TextLine.LineGlyph::x).toList();
    }

    private static List<Integer> kerning(TextLine line) {
        return line.glyphs().stream().map(TextLine.LineGlyph::kerning).toList();
    }

    /** Adds triples of the left glyph, the right glyph and the adjustment to the font. */
    private static ScaledFont kerned(double pixelsPerEm, int... pairs) throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, pairs)));
        return new ScaledFont(FontFaceTest.face(tables), pixelsPerEm);
    }

    // Rendering

    @Test
    void drawsPlacedMasksInTextOrder() throws FontFormatException {
        PlacedTextLine placed = layOut(FONT, HOOK + SPACE + BOX + MARK).place(-10, 20, new SubpixelPositioning(1, 1));
        List<Drawn> drawn = draw(placed);
        assertEquals(3, drawn.size());
        assertDrawn(drawn.get(0), placed.glyphs().get(0), -12, 14, 4, 9);
        assertDrawn(drawn.get(1), placed.glyphs().get(2), -2, 12, 4, 8);
        assertDrawn(drawn.get(2), placed.glyphs().get(3), -1, 9, 3, 2); // moves back over the previous glyph
    }

    @Test
    void positioningSelectsTheFractionsToRender() throws FontFormatException {
        // The box covers one to five pixels after the origin, and the second origin is at 6.25.
        TextLine line = layOut(FONT, BOX + BOX);
        List<Drawn> exact = draw(line.place(0.25, 8, UNRESTRICTED));
        assertArrayEquals(new byte[] { (byte) 191, -1, -1, -1, 64 }, firstRow(exact.get(0)));
        assertArrayEquals(new byte[] { (byte) 191, -1, -1, -1, 64 }, firstRow(exact.get(1)));
        assertEquals(7, exact.get(1).placed().left());
        List<Drawn> whole = draw(line.place(0.25, 8, new SubpixelPositioning(1, 1)));
        assertArrayEquals(new byte[] { -1, -1, -1, -1 }, firstRow(whole.get(0)));
        assertEquals(7, whole.get(1).placed().left());
    }

    @Test
    void masksFillInkBoundsExtendedToWholePixels() throws FontFormatException {
        String text = HOOK + WIDE + MARK + EMOJI + MISSING + INHERITED;
        GlyphPositioning[] positionings = {
                UNRESTRICTED, new SubpixelPositioning(1, 1), new SubpixelPositioning(4, 2) };
        for (double pixelsPerEm : new double[] { 5, 8, 17, 32.5 }) { // exact scales
            for (GlyphPositioning positioning : positionings) {
                PlacedTextLine placed = layOut(font(pixelsPerEm), text).place(-9.3125, -3.6875, positioning);
                int left = Integer.MAX_VALUE;
                int top = Integer.MAX_VALUE;
                int right = Integer.MIN_VALUE;
                int bottom = Integer.MIN_VALUE;
                for (Drawn drawn : draw(placed)) {
                    PlacedMask mask = drawn.placed();
                    left = Math.min(left, mask.left());
                    top = Math.min(top, mask.top());
                    right = Math.max(right, mask.left() + mask.mask().width());
                    bottom = Math.max(bottom, mask.top() + mask.mask().height());
                }
                PixelBounds ink = placed.inkBounds().orElseThrow();
                assertEquals(new PixelBounds(left, top, right, bottom), new PixelBounds(
                        (int) Math.floor(ink.left()), (int) Math.floor(ink.top()),
                        (int) Math.ceil(ink.right()), (int) Math.ceil(ink.bottom())));
            }
        }
    }

    @Test
    void rejectedGlyphStopsDrawing() throws FontFormatException {
        PlacedTextLine placed = layOut(font(16 * 850), BOX + EMOJI).place(0, 0, UNRESTRICTED);
        List<PlacedGlyph> drawn = new ArrayList<>();
        assertThrows(IllegalArgumentException.class,
                () -> placed.draw(new ReferenceSupersamplingRasterizer(1), (glyph, _) -> drawn.add(glyph)));
        assertEquals(placed.glyphs().subList(0, 1), drawn);
    }

    private record Drawn(PlacedGlyph glyph, PlacedMask placed) {}

    private static List<Drawn> draw(PlacedTextLine line) {
        List<Drawn> result = new ArrayList<>();
        line.draw(new ReferenceSupersamplingRasterizer(4), (glyph, placed) -> result.add(new Drawn(glyph, placed)));
        return result;
    }

    /** Expects a completely covered box. */
    private static void assertDrawn(Drawn drawn, PlacedGlyph glyph, int left, int top, int width, int height) {
        assertSame(glyph, drawn.glyph());
        assertEquals(left, drawn.placed().left());
        assertEquals(top, drawn.placed().top());
        assertEquals(width, drawn.placed().mask().width());
        assertEquals(height, drawn.placed().mask().height());
        byte[] expected = new byte[width * height];
        Arrays.fill(expected, (byte) 255);
        assertArrayEquals(expected, drawn.placed().mask().coverage());
    }

    private static byte[] firstRow(Drawn drawn) {
        CoverageMask mask = drawn.placed().mask();
        return Arrays.copyOf(mask.coverage(), mask.width());
    }

    private static TextLine layOut(ScaledFont font, String text) throws FontFormatException {
        return TextLine.layOut(font, text);
    }

    /** Compares code points, text indices, glyph IDs, origins and advance widths. */
    private static void assertGlyphs(TextLine line, int[]... expected) {
        int[][] actual = line.glyphs().stream()
                .map(glyph -> new int[] {
                        glyph.codePoint(), glyph.textIndex(), glyph.glyphId(), (int) glyph.x(), glyph.advanceWidth() })
                .toArray(int[][]::new);
        assertArrayEquals(expected, actual, () -> Arrays.deepToString(actual));
    }

    private static GlyphPosition.Unrestricted unrestricted(GlyphPosition position) {
        return new GlyphPosition.Unrestricted(
                position.x(), position.baselineY(), position.fractionX(), position.fractionY());
    }

    private static ScaledFont font(double pixelsPerEm) {
        try {
            return new ScaledFont(FontFaceTest.face(tables()), pixelsPerEm);
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }

    static Map<String, byte[]> tables() {
        Data[] glyphs = {
                box(0, 0, 4, 8),
                box(1, 0, 5, 8),
                box(-2, -3, 2, 6),
                new Data(),
                box(-4, 9, -1, 11),
                new Data().header(-1).int16(XY | USE_MY_METRICS).int16(1).int8(1, 0),
                box(0, 0, 9, 8),
                new Data().header(1).int16(0).int16(0).int8(1).int16(50).int16(50),
                new Data().int16(1),
                box(0, 0, 10, 10)
        };
        Data glyf = new Data();
        ByteBuffer loca = ByteBuffer.allocate(4 * (glyphs.length + 1)).putInt(0);
        for (Data glyph : glyphs) {
            glyf.bytes(glyph.toArray());
            loca.putInt(glyf.toArray().length);
        }
        Data hmtx = new Data();
        for (int[] metrics : ADVANCES_AND_BEARINGS) {
            hmtx.int16(metrics[0]).int16(metrics[1]);
        }

        Map<String, byte[]> tables = FontFaceTest.trueType();
        tables.put("head", HeadTableTest.validTable().putShort(18, (short) UNITS_PER_EM).array());
        tables.put("maxp", MaxpTableTest.table(0x00010000, glyphs.length, 32));
        tables.put("hhea", HheaTableTest.validTable(glyphs.length)
                .putShort(4, (short) ASCENDER).putShort(6, (short) DESCENDER).putShort(8, (short) LINE_GAP).array());
        tables.put("hmtx", hmtx.toArray());
        tables.put("loca", loca.array());
        tables.put("glyf", glyf.toArray());
        tables.put("cmap", cmap(new int[][] {
                { ' ', 3 }, { '.', 7 }, { 'b', 1 }, { 'c', 5 }, { 'f', 6 }, { 'j', 2 }, { 'x', 8 }, { 0x301, 4 },
                { 0x1F600, 9 } }));
        return tables;
    }

    private static Data box(int xMin, int yMin, int xMax, int yMax) {
        return new Data().header(1)
                .int16(3).int16(0) // last point, no instructions
                .int8(1, 1, 1, 1) // on-curve points with 16-bit coordinates, each relative to the previous one
                .int16(xMin).int16(xMax - xMin).int16(0).int16(xMin - xMax)
                .int16(yMin).int16(0).int16(yMax - yMin).int16(0);
    }

    /** Creates a format 12 table from pairs of ascending code points and glyph IDs. */
    static byte[] cmap(int[][] mappings) {
        ByteBuffer table = ByteBuffer.allocate(28 + 12 * mappings.length)
                .putShort((short) 0).putShort((short) 1).putShort((short) 3).putShort((short) 10).putInt(12)
                .putShort((short) 12).putShort((short) 0).putInt(16 + 12 * mappings.length).putInt(0)
                .putInt(mappings.length);
        for (int[] mapping : mappings) {
            table.putInt(mapping[0]).putInt(mapping[0]).putInt(mapping[1]);
        }
        return table.array();
    }
}
