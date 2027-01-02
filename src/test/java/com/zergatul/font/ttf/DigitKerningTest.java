package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TextLine.LineGlyph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.zergatul.font.ttf.GposKerningTest.glyphPairs;
import static com.zergatul.font.ttf.GposKerningTest.gpos;
import static com.zergatul.font.ttf.GposPositioningTest.shared;
import static com.zergatul.font.ttf.GsubSubstitutionTest.coverage;
import static com.zergatul.font.ttf.GsubSubstitutionTest.gsub;
import static com.zergatul.font.ttf.GsubSubstitutionTest.ligatures;
import static com.zergatul.font.ttf.GsubSubstitutionTest.singles;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.MarkAttachmentTest.simple;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines with {@link KerningMode#EXCEPT_DIGITS}. The fonts have the glyphs of {@link TextLineTest} for other characters,
 * see {@link #CHARACTERS}. Unless noted otherwise, every pair of two glyphs that are not marks has the value
 * {@link #value}.
 */
class DigitKerningTest {

    private static final int LETTER = 1;
    private static final int OTHER = 2;
    private static final int MARK = 4;
    private static final int DOT = 6;
    private static final int DIGIT = 9;
    private static final int[] GLYPHS = { LETTER, OTHER, DOT, DIGIT };

    /** "7" has the glyph of a letter, "5" that of the accent, and all others outside of ASCII that of "1". */
    private static final int[][] CHARACTERS = { { '.', DOT }, { '1', DIGIT }, { '5', MARK }, { '7', LETTER },
            { 'a', LETTER }, { 'v', OTHER }, { 0xB2, DIGIT }, { 0xBD, DIGIT }, { 0x301, MARK }, { 0x663, DIGIT },
            { 0x967, DIGIT }, { 0x2167, DIGIT }, { 0xFF11, DIGIT }, { 0x1D7CF, DIGIT } };

    private static final String ACCENT = "\u0301";
    private static final String SQUARED = "\u00B2";

    private static final LayoutSettings AUTO =
            new LayoutSettings(Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.NONE);
    private static final LayoutSettings EXCEPT_DIGITS = AUTO.with(KerningMode.EXCEPT_DIGITS);

    private enum Source { GPOS, LEGACY }

    // Pairs

    @ParameterizedTest
    @EnumSource
    void leavesOutPairsWithADigitOnEitherSide(Source source) throws FontFormatException {
        ScaledFont font = font(kerned(source));
        // Punctuation is before and after digits, and "7" has the glyph of a letter.
        String text = "av.1.a71v.a" + SQUARED + "v1";
        int[] glyphs = { 1, 2, 6, 9, 6, 1, 1, 9, 2, 6, 1, 9, 2, 9 };
        List<Integer> all = new ArrayList<>();
        for (int i = 0; i < glyphs.length - 1; i++) {
            all.add(value(glyphs[i], glyphs[i + 1]));
        }
        all.add(0);
        assertEquals(all, kerning(layOut(font, text, AUTO)));

        List<Integer> expected = new ArrayList<>(all);
        for (int i : new int[] { 2, 3, 5, 6, 7, 12 }) {
            expected.set(i, 0);
        }
        List<PairAdjustment> trace = new ArrayList<>();
        TextLine line = TextLine.layOut(font, FontFallback.NONE, text, EXCEPT_DIGITS, trace::add,
                new LayoutPlanCache(0), Optional.empty());
        assertEquals(expected, kerning(line));
        assertEquals(Kerning.valueOf(source.name()), line.kerning());
        // There is no trace of the others, not even with zero values.
        assertEquals(List.of(0, 1, 4, 8, 9, 10, 11), trace.stream().map(PairAdjustment::left).toList());
        assertEquals(List.of(1, 2, 5, 9, 10, 11, 12), trace.stream().map(PairAdjustment::right).toList());

        TextLine plain = layOut(font, text, AUTO.with(KerningMode.NONE));
        assertEquals(plain.advanceWidth() + expected.stream().mapToInt(Integer::intValue).sum(), line.advanceWidth());
    }

    @ParameterizedTest
    @EnumSource
    void knowsTheDecimalDigitsOfAllScripts(Source source) throws FontFormatException {
        ScaledFont font = font(kerned(source));
        List<Integer> all = List.of(value(LETTER, DIGIT), value(DIGIT, OTHER), 0);
        for (int digit : new int[] { '1', 0x663, 0x967, 0xFF11, 0x1D7CF }) {
            String text = "a" + Character.toString(digit) + "v";
            assertEquals(all, kerning(layOut(font, text, AUTO)));
            assertEquals(List.of(0, 0, 0), kerning(layOut(font, text, EXCEPT_DIGITS)));
        }
        // Superscripts, fractions and Roman numerals are not decimal digits.
        for (int other : new int[] { 0xB2, 0xBD, 0x2167 }) {
            assertEquals(all, kerning(layOut(font, "a" + Character.toString(other) + "v", EXCEPT_DIGITS)));
        }
    }

    /** The lookup skips the glyph of the digit, so that the glyphs around it are a pair. */
    @Test
    void lookupsDoNotKernAcrossDigits() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("GPOS", gpos(lookup(2, LayoutTable.Lookup.IGNORE_LIGATURES, allPairs())));
        tables.put("GDEF", CoverageTableTest.words(1, 0, 12, 0, 0, 0, 1, DIGIT, 1, GdefTable.LIGATURE));
        ScaledFont font = font(tables);
        int across = value(LETTER, OTHER);
        assertEquals(List.of(across, 0, 0), kerning(layOut(font, "a1v", AUTO)));
        assertEquals(List.of(0, 0, 0), kerning(layOut(font, "a1v", EXCEPT_DIGITS)));
        assertEquals(List.of(across, 0, 0), kerning(layOut(font, "a" + SQUARED + "v", EXCEPT_DIGITS)));
        assertEquals(List.of(0, 0, across, 0), kerning(layOut(font, "a1av", EXCEPT_DIGITS)));
    }

    /** Legacy kerning skips marks without a width, even if one of them stands for a digit. */
    @Test
    void legacyPairsDoNotCrossDigits() throws FontFormatException {
        Map<String, byte[]> tables = kerned(Source.LEGACY);
        tables.put("GPOS", GposPositioningTest.features(
                "mark", new int[] { 0 }, lookup(4, 0, simple(MARK, -2, 9, LETTER, 3, 9))));
        tables.put("GDEF", CoverageTableTest.words(1, 0, 12, 0, 0, 0, 1, MARK, 1, GdefTable.MARK));
        ScaledFont font = font(tables);
        LayoutSettings auto = new LayoutSettings(Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.GPOS);
        LayoutSettings exceptDigits = auto.with(KerningMode.EXCEPT_DIGITS);
        int across = value(LETTER, OTHER);
        assertEquals(List.of(across, 0, 0), kerning(layOut(font, "a5v", auto)));
        assertEquals(List.of(0, 0, 0), kerning(layOut(font, "a5v", exceptDigits)));
        assertEquals(List.of(across, 0, 0), kerning(layOut(font, "a" + ACCENT + "v", exceptDigits)));
        assertEquals(List.of(0, 0, across, 0, 0),
                kerning(layOut(font, "a5a" + ACCENT + "v", exceptDigits)));
        // A mark on a digit does not hide the digit, and both stay attached.
        for (String text : List.of("7" + ACCENT + "v", "a5v")) {
            TextLine line = layOut(font, text, exceptDigits);
            assertEquals(List.of(0, 0, 0), kerning(line));
            LineGlyph mark = line.glyphs().get(1);
            assertEquals(0, mark.attachment().orElseThrow().base());
            assertEquals(5, mark.originX()); // 3 - (-2)
        }
    }

    /** A pair with a value for its right glyph keeps this one from starting another pair, unless it is left out. */
    @Test
    void neighborsOfADigitStillStartPairs() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        int xAdvance = 4;
        tables.put("GPOS", gpos(lookup(2, 0, glyphPairs(xAdvance, xAdvance, coverage(LETTER, DIGIT),
                CoverageTableTest.words(1, OTHER, -5, -6), CoverageTableTest.words(1, LETTER, -7, -8)))));
        ScaledFont font = font(tables);
        assertEquals(List.of(-7, -8, 0), kerning(layOut(font, "1av", AUTO)));
        assertEquals(List.of(0, -5, -6), kerning(layOut(font, "1av", EXCEPT_DIGITS)));
    }

    // Other positions

    @Test
    void keepsSingleAdjustments() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("GPOS", gpos(lookup(1, 0, shared(7, coverage(LETTER, DIGIT), 1, 2, 10)), lookup(2, 0, allPairs())));
        TextLine line = layOut(font(tables), "1av", EXCEPT_DIGITS);
        assertEquals(List.of(10, 10 + value(LETTER, OTHER), 0), kerning(line));
        assertEquals(List.of(1, 1, 0), line.glyphs().stream().map(LineGlyph::xPlacement).toList());
        assertEquals(List.of(2, 2, 0), line.glyphs().stream().map(LineGlyph::yPlacement).toList());
    }

    /** Pairs of other features apply to digits, also if the kerning has the same lookup. */
    @Test
    void keepsPairsOfOtherFeatures() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        byte[] scripts = list(script("latn", langSys(0xFFFF, 0, 1)));
        byte[] pairs = GposKerningTest.pairs(DIGIT, DIGIT, -1);
        byte[] lookups = offsets(lookup(2, 0, pairs),
                lookup(2, 0, GposKerningTest.pairs(DIGIT, DIGIT, -20)),
                lookup(2, 0, GposKerningTest.pairs(DIGIT, DIGIT, -300)));
        tables.put("GPOS", table(scripts, list(tagged("kern", feature(1, 2)), tagged("tnum", feature(0, 2))), lookups));
        ScaledFont font = font(tables);
        LayoutSettings tabular = AUTO.with(Substitutions.NONE.with(FigureSpacing.TABULAR));
        int plain = 2 * 12;
        assertEquals(plain - 321, layOut(font, "11", tabular).advanceWidth());
        assertEquals(plain - 301, layOut(font, "11", tabular.with(KerningMode.NONE)).advanceWidth());
        assertEquals(plain - 301, layOut(font, "11", tabular.with(KerningMode.EXCEPT_DIGITS)).advanceWidth());
        // Without the other feature, everything is kerning.
        assertEquals(plain - 320, layOut(font, "11", AUTO).advanceWidth());
        assertEquals(plain, layOut(font, "11", EXCEPT_DIGITS).advanceWidth());
    }

    // Substitutions

    @ParameterizedTest
    @EnumSource
    void substitutedDigitsAreStillDigits(Source source) throws FontFormatException {
        Map<String, byte[]> tables = kerned(source);
        // Exchanges the glyphs of "1" and "v".
        tables.put("GSUB", gsub(lookup(1, 0, singles(OTHER, DIGIT, DIGIT, OTHER))));
        TextLine line = layOut(font(tables), "a1avv", EXCEPT_DIGITS);
        assertEquals(List.of(LETTER, OTHER, LETTER, DIGIT, DIGIT),
                line.glyphs().stream().map(LineGlyph::glyphId).toList());
        assertEquals(List.of(0, 0, value(LETTER, DIGIT), value(DIGIT, DIGIT), 0), kerning(line));
    }

    @ParameterizedTest
    @EnumSource
    void ligaturesWithAnyDigitAreLeftOut(Source source) throws FontFormatException {
        Map<String, byte[]> tables = kerned(source);
        tables.put("GSUB", gsub(lookup(4, 0, ligatures(
                new int[] { DOT, LETTER, DIGIT }, new int[] { DOT, LETTER, LETTER }))));
        ScaledFont font = font(tables);
        List<Integer> all = List.of(value(OTHER, DOT), value(DOT, OTHER), 0);
        assertEquals(all, kerning(layOut(font, "va1v", AUTO)));
        for (String text : List.of("va1v", "v71v", "v7av", "va7v")) {
            assertEquals(List.of(0, 0, 0), kerning(layOut(font, text, EXCEPT_DIGITS)), text);
        }
        assertEquals(all, kerning(layOut(font, "vaav", EXCEPT_DIGITS)));
        assertEquals(all, kerning(layOut(font, "va" + SQUARED + "v", EXCEPT_DIGITS)));
    }

    @ParameterizedTest
    @EnumSource
    void allPartsOfAnExpandedDigitAreLeftOut(Source source) throws FontFormatException {
        Map<String, byte[]> tables = kerned(source);
        tables.put("GSUB", gsub(lookup(2, 0,
                MultipleSubstitutionTest.sequences(new int[] { DIGIT, LETTER, OTHER }))));
        ScaledFont font = font(tables);
        int inside = value(LETTER, OTHER);
        assertEquals(List.of(value(LETTER, LETTER), inside, value(OTHER, OTHER), 0),
                kerning(layOut(font, "a1v", AUTO)));
        assertEquals(List.of(0, 0, 0, inside, 0), kerning(layOut(font, "a1av", EXCEPT_DIGITS)));
        assertEquals(List.of(value(LETTER, LETTER), inside, value(OTHER, OTHER), 0),
                kerning(layOut(font, "a" + SQUARED + "v", EXCEPT_DIGITS)));
    }

    // Lines

    /** The digits of each run are found at their place in the run, while the trace has those of the line. */
    @Test
    void everyFontLeavesOutItsOwnDigits() throws FontFormatException {
        Map<String, byte[]> primary = kerned(Source.GPOS);
        primary.put("cmap", TextLineTest.cmap(new int[][] { { '1', DIGIT }, { 'a', LETTER } }));
        FontFallback fallback = FontFallback.of(FontFaceTest.face(kerned(Source.LEGACY)));
        List<PairAdjustment> trace = new ArrayList<>();
        TextLine line = TextLine.layOut(font(primary), fallback, new SegmentedText(List.of("aa1", "avv.", "v71aa")),
                EXCEPT_DIGITS, trace::add, new LayoutPlanCache(0), Optional.empty());
        // The fallback has "vv.v7", and all others are from the primary font.
        assertEquals(List.of(Kerning.GPOS, Kerning.LEGACY, Kerning.GPOS),
                line.runs().stream().map(TextLine.Run::kerning).toList());
        assertEquals(List.of(value(LETTER, LETTER), 0, 0, 0, value(OTHER, OTHER), value(OTHER, DOT),
                value(DOT, OTHER), 0, 0, 0, value(LETTER, LETTER), 0), kerning(line));
        assertEquals(List.of(0, 4, 5, 6, 10), trace.stream().map(PairAdjustment::left).toList());
    }

    /** Both modes use the same lookups, in either order, while the result only depends on the settings. */
    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void sharesThePlansOfAllCharacters(boolean isReversed) throws FontFormatException {
        for (Source source : Source.values()) {
            ScaledFont font = font(kerned(source));
            LayoutPlanCache plans = new LayoutPlanCache(4);
            List<LayoutSettings> settings = List.of(AUTO, EXCEPT_DIGITS);
            for (LayoutSettings each : isReversed ? settings.reversed() : settings) {
                for (int i = 0; i < 2; i++) {
                    TextLine line = TextLine.layOut(font, "1av", each, plans, Optional.empty());
                    assertEquals(List.of(each == AUTO ? value(DIGIT, LETTER) : 0, value(LETTER, OTHER), 0),
                            kerning(line));
                }
            }
            assertEquals(1, plans.size());
            assertSame(plans.plan(font.face(), AUTO), plans.plan(font.face(), EXCEPT_DIGITS));
            assertSame(plans.plan(font.face(), AUTO.withLetterSpacing(1)),
                    plans.plan(font.face(), EXCEPT_DIGITS.withLetterSpacing(2)));
            assertEquals(2, plans.size());
        }
    }

    @Test
    void settingsKeepTheMode() {
        assertEquals(AUTO, AUTO.with(KerningMode.AUTO));
        assertEquals(AUTO, EXCEPT_DIGITS.with(KerningMode.AUTO));
        assertEquals(AUTO.with(KerningMode.NONE), EXCEPT_DIGITS.with(KerningMode.NONE));
        assertNotEquals(AUTO, EXCEPT_DIGITS);
        assertEquals(AUTO, EXCEPT_DIGITS.forLookups());
        assertSame(AUTO, AUTO.forLookups());
        for (LayoutSettings changed : List.of(EXCEPT_DIGITS.withLetterSpacing(1),
                EXCEPT_DIGITS.withScript("cyrl", "dflt"), EXCEPT_DIGITS.with(Substitutions.REQUIRED))) {
            assertEquals(Kerning.AUTO, changed.kerning());
            assertTrue(changed.excludesDigits());
        }
        TextOptions options = TextOptions.DEFAULT;
        assertEquals(options.settings(), options.withKerning(true).settings());
        assertEquals(options.settings(), options.withKerning(KerningMode.AUTO).settings());
        assertEquals(options.withKerning(false).settings(), options.withKerning(KerningMode.NONE).settings());
        assertEquals(options.settings().with(KerningMode.EXCEPT_DIGITS),
                options.withKerning(KerningMode.EXCEPT_DIGITS).settings());
    }

    // Helpers

    /** Returns another value for each pair. */
    private static int value(int left, int right) {
        return -(10 * left + right);
    }

    private static int[] triples() {
        List<Integer> triples = new ArrayList<>();
        for (int left : GLYPHS) {
            for (int right : GLYPHS) {
                triples.addAll(List.of(left, right, value(left, right)));
            }
        }
        return triples.stream().mapToInt(Integer::intValue).toArray();
    }

    private static byte[] allPairs() {
        return GposKerningTest.pairs(triples());
    }

    private static Map<String, byte[]> tables() {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("cmap", TextLineTest.cmap(CHARACTERS));
        return tables;
    }

    private static Map<String, byte[]> kerned(Source source) {
        Map<String, byte[]> tables = tables();
        switch (source) {
            case GPOS -> tables.put("GPOS", gpos(lookup(2, 0, allPairs())));
            case LEGACY -> tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, triples())));
        }
        return tables;
    }

    private static ScaledFont font(Map<String, byte[]> tables) throws FontFormatException {
        return new ScaledFont(FontFaceTest.face(tables), 16); // one pixel per unit
    }

    private static TextLine layOut(ScaledFont font, String text, LayoutSettings settings) throws FontFormatException {
        return TextLine.layOut(font, text, settings, new LayoutPlanCache(0), Optional.empty());
    }

    private static List<Integer> kerning(TextLine line) {
        return line.glyphs().stream().map(LineGlyph::kerning).toList();
    }
}
