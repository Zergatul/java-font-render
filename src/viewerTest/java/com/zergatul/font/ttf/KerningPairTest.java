package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Every glyph of the test font is 600 units wide, and a pixel has 100 units. See {@link TextRenderTest}. */
class KerningPairTest {

    private static final RenderSettings GPOS = new RenderSettings(10, 1, 1, 1, 0, 0, Kerning.GPOS);
    private static final RenderSettings LEGACY = new RenderSettings(10, 1, 1, 1, 0, 0, Kerning.LEGACY);

    @Test
    void explainsAListedLegacyPair() throws FontFormatException {
        TextRender render = TextRenderTest.kernedFont(600, -200).renderText("ppp", LEGACY);
        KerningPair second = render.pairs().get(1);
        assertEquals("p + p:  -200 units (-2.00 px)", KerningText.summary(render, second));
        assertEquals("""
                kern table, subtable 0
                Listed glyph pair
                p:  advance -200
                p:  no values

                All kerning before p:  -400 units (-4.00 px)""", KerningText.details(render, second));
    }

    @Test
    void addsUpTheLookupsOfAPair() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, new TestFont().twoLookups(
                1, 2, new ValueRecord(10, 0, -50), new ValueRecord(0, -5, 1200), -30));
        TextRender render = font.renderText("sp", GPOS);
        assertEquals(1, render.pairs().size());
        KerningPair pair = render.pairs().getFirst();
        assertEquals(new ValueRecord(10, 0, -80), pair.leftValue());
        assertEquals(new ValueRecord(0, -5, 1200), pair.rightValue());
        // The totals are what the layout uses.
        assertEquals(List.of(-80, 1200), render.glyphs().stream().map(glyph -> glyph.glyph().kerning()).toList());
        assertEquals("s + p:  s advance -80, x +10  ·  p advance +1,200, y -5", KerningText.summary(render, pair));
        assertEquals("""
                1. GPOS lookup 0, subtable 0
                Listed glyph pair
                s:  advance -50, x +10
                p:  advance +1,200, y -5
                Sum so far:  s advance -50, x +10,  p advance +1,200, y -5

                2. GPOS lookup 1, subtable 0 (extension)
                Class pair:  left 0, right 1
                s:  advance -30
                p:  no values
                Sum so far:  s advance -80, x +10,  p advance +1,200, y -5

                All kerning before p:  -80 units (-0.80 px)""", KerningText.details(render, pair));
    }

    @Test
    void overridesReplaceEarlierValues() {
        KerningPair pair = KerningPair.group(List.of(
                legacy(0, false, -50), legacy(1, true, -7), legacy(2, false, 3))).getFirst();
        assertEquals(-50, pair.leftValue(1).xAdvance());
        assertEquals(-7, pair.leftValue(2).xAdvance());
        assertEquals(-4, pair.leftValue().xAdvance());
        assertFalse(KerningPair.group(List.of(legacy(0, false, -50), legacy(1, false, 50))).getFirst().isAdjusted());
    }

    private static PairAdjustment legacy(int subtable, boolean isOverride, int value) {
        return new PairAdjustment(0, 1, new ValueRecord(0, 0, value), Optional.empty(),
                new PairAdjustment.LegacySource(subtable, isOverride));
    }

    @Test
    void stepsOnlyThroughAdjustedPairs() throws FontFormatException {
        // The pair of a square and a space is listed with zero.
        ViewerFont font = TextRenderTest.font(600, new TestFont().kern(1, 2, -100, 2, 1, 0, 2, 2, -200));
        TextRender render = font.renderText("ppspp", LEGACY);
        assertEquals(4, render.pairs().size());
        KerningPair first = render.pair(0, 1).orElseThrow();
        KerningPair zero = render.pair(1, 2).orElseThrow();
        KerningPair second = render.pair(2, 3).orElseThrow();
        KerningPair last = render.pair(3, 4).orElseThrow();
        assertEquals(List.of(first, second, last), render.adjustedPairs());
        assertEquals("p + s:  not adjusted", KerningText.summary(render, zero));

        assertEquals(Optional.of(first), render.nextAdjustedPair(Optional.empty(), 1));
        assertEquals(Optional.of(last), render.nextAdjustedPair(Optional.empty(), -1));
        assertEquals(Optional.of(second), render.nextAdjustedPair(Optional.of(first), 1));
        assertEquals(Optional.of(second), render.nextAdjustedPair(Optional.of(zero), 1));
        assertEquals(Optional.of(first), render.nextAdjustedPair(Optional.of(zero), -1));
        assertEquals(Optional.empty(), render.nextAdjustedPair(Optional.of(last), 1));
        assertEquals(Optional.empty(), render.nextAdjustedPair(Optional.of(first), -1));

        // A glyph prefers an adjusted pair, and then the one that it starts.
        assertEquals(Optional.of(first), render.pairOf(0));
        assertEquals(Optional.of(first), render.pairOf(1));
        assertEquals(Optional.of(second), render.pairOf(2));
        assertEquals(Optional.of(last), render.pairOf(3));
        assertEquals(Optional.of(last), render.pairOf(4));
        assertEquals(Optional.empty(), font.renderText("pp?", LEGACY).pairOf(2));
        assertEquals(List.of(), font.renderText("pp", new RenderSettings(10, 1, 1, 1, 0, 0)).pairs());
    }

    @Test
    void theAreaContainsBothGlyphs() throws FontFormatException {
        TextRender render = TextRenderTest.kernedFont(600, -200).renderText("ppp", LEGACY);
        // The pens are at 0, 4 and 8, and the ink of each glyph ends 6 pixels after it.
        assertEquals(new PixelBounds(4, -8, 14, 2), render.areaOf(render.pair(1, 2).orElseThrow()));
    }

    /** A list that is cut off would explain a wrong sum. */
    @Test
    void doesNotListAPartOfTooManySteps() throws FontFormatException {
        int subtables = TextRender.MAX_KERNING_STEPS / (TextRender.MAX_LENGTH - 1) + 1;
        ByteBuffer kern = ByteBuffer.allocate(4 + 20 * subtables).putShort((short) 0).putShort((short) subtables);
        for (int i = 0; i < subtables; i++) {
            for (int value : new int[] { 0, 20, 1, 1, 0, 0, 0, 2, 2, -1 }) {
                kern.putShort((short) value);
            }
        }
        TestFont builder = new TestFont();
        builder.tables.put("kern", kern);
        ViewerFont font = TextRenderTest.font(600, builder);
        TextRender few = font.renderText("pp", LEGACY);
        assertEquals(subtables, few.pairs().getFirst().steps().size());
        assertTrue(KerningText.details(few, few.pairs().getFirst()).contains(
                "… " + (subtables - KerningText.MAX_STEPS) + " more, p advance -" + subtables));

        TextRender many = font.renderText("p".repeat(TextRender.MAX_LENGTH), LEGACY);
        assertEquals(List.of(), many.pairs());
        assertEquals(TextRender.MAX_LENGTH - 1, many.adjustedGlyphs());
        assertTrue(ControlPanel.describeKerning(many).endsWith(" There are too many pairs to list them."));
    }
}
