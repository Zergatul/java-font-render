package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import com.zergatul.font.ttf.TextLine.LineGlyph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.GsubSubstitutionTest.ligatures;
import static com.zergatul.font.ttf.GsubSubstitutionTest.singles;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.MultipleSubstitutionTest.sequences;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines with letter spacing. The fonts have the glyphs of {@link TextLineTest} at one pixel per unit, where the advance
 * width is 6 for "b", 3 for "j", 4 for a space and for the wide glyph, 0 for U+0301, 12 for the emoji and 5 for missing
 * characters.
 */
class LetterSpacingTest {

    private static final int BOX = 1;
    private static final int HOOK = 2;
    private static final int MARK = 4;
    private static final int WIDE = 6;
    private static final int EMOJI = 9;

    private static final String GRIN = "\uD83D\uDE00";

    private static final Substitutions SMALL_CAPS = Substitutions.NONE.withLowercaseSmallCaps(true);
    private static final LayoutSettings PLAIN =
            new LayoutSettings(Kerning.NONE, Substitutions.NONE, MarkPositioning.NONE);

    // Settings

    @Test
    void isOffByDefault() throws FontFormatException {
        assertEquals(0, PLAIN.letterSpacing());
        assertEquals(PLAIN, PLAIN.withLetterSpacing(-0.0));
        ScaledFont font = font(features("liga", ligature()));
        LayoutSettings settings = new LayoutSettings(Kerning.NONE, Substitutions.STANDARD, MarkPositioning.NONE);
        TextLine expected = TextLine.layOut(font, "bjb b", Kerning.NONE, Substitutions.STANDARD);
        TextLine actual = layOut(font, "bjb b", settings.withLetterSpacing(3).withLetterSpacing(-0.0));
        assertEquals(List.of(WIDE, BOX, 3, BOX), glyphIds(actual));
        assertEquals(expected.runs(), actual.runs());
        assertEquals(expected.advanceWidth(), actual.advanceWidth());
        assertTrue(actual.glyphs().stream().allMatch(glyph -> glyph.spacing() == LetterSpacing.NONE));
    }

    @ParameterizedTest
    @ValueSource(doubles = { Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY })
    void hasToBeFinite(double distance) {
        assertThrows(IllegalArgumentException.class, () -> PLAIN.withLetterSpacing(distance));
    }

    @Test
    void rejectsLinesThatCannotBeMeasured() throws FontFormatException {
        LayoutSettings settings = PLAIN.withLetterSpacing(-Double.MAX_VALUE);
        assertEquals(6, layOut(font(), "b", settings).advanceWidth());
        assertThrows(IllegalArgumentException.class, () -> layOut(font(), "bbb", settings));
        TextLine line = layOut(font(), "bb", settings);
        assertThrows(IllegalArgumentException.class, () -> line.place(0, 0, UNRESTRICTED));
    }

    // Gaps

    @Test
    void appliesOnceBetweenCharactersIncludingSpaces() throws FontFormatException {
        TextLine line = layOut(font(), "b jb", PLAIN.withLetterSpacing(0.25));
        assertEquals(List.of(0.0, 6.25, 10.5, 13.75), pens(line));
        assertEquals(19.75, line.advanceWidth());
        PlacedTextLine placed = line.place(1.5, 20, UNRESTRICTED);
        assertEquals(List.of(6.25, 4.25, 3.25, 6.0), placed.glyphs().stream().map(PlacedGlyph::advance).toList());
        assertEquals(new PixelBounds(1.5, 8, 21.25, 24), placed.logicalBounds());
        assertEquals(new PixelBounds(2.5, 12, 20.25, 23), placed.inkBounds().orElseThrow());
        assertEquals(List.of(0L, 6L, 10L, 13L), line.glyphs().stream().map(LineGlyph::x).toList()); // in font units
        for (String text : new String[] { "", "b", " " }) {
            assertEquals(layOut(font(), text, PLAIN).advanceWidth(),
                    layOut(font(), text, PLAIN.withLetterSpacing(5)).advanceWidth());
        }
    }

    @Test
    void canBeNegative() throws FontFormatException {
        TextLine line = layOut(font(), "bb", PLAIN.withLetterSpacing(-1.5));
        assertEquals(List.of(0.0, 4.5), pens(line));
        assertEquals(10.5, line.advanceWidth());
        TextLine reversed = layOut(font(), "bbb", PLAIN.withLetterSpacing(-10));
        assertEquals(List.of(0.0, -4.0, -8.0), pens(reversed));
        PlacedTextLine placed = reversed.place(0, 0, UNRESTRICTED);
        assertEquals(-2, reversed.advanceWidth());
        assertEquals(List.of(-2.0, 0.0), List.of(placed.logicalBounds().left(), placed.logicalBounds().right()));
        assertEquals(new PixelBounds(-7, -8, 5, 0), placed.inkBounds().orElseThrow());
    }

    /** Every glyph is listed with the number of gaps before it. */
    @Test
    void followsGraphemeClusters() throws FontFormatException {
        assertGaps("b\u0301\u0301b", 0, 0, 0, 1);
        assertGaps("\u0301b", 0, 1);
        assertGaps(GRIN + "b" + GRIN, 0, 1, 2);
        assertGaps(GRIN + "\uD83C\uDFFB\u200D" + GRIN + "b", 0, 0, 0, 0, 1); // skin tone and joiner
        assertGaps("\uD83C\uDDE6\uD83C\uDDE7\uD83C\uDDE8b", 0, 0, 1, 2); // one flag and a half
        assertGaps("\u1100\u1161\u11A8\u1100", 0, 0, 0, 1); // Hangul
        assertGaps("\uD83D\uD83Db\uDE00", 0, 1, 2, 3); // unpaired surrogates
    }

    @Test
    void selectorsDoNotCount() throws FontFormatException {
        assertGaps("b\uFE0Fb", 0, 1);
        assertGaps("\uFE0F\uFE0Fb\uFE0E\uDB40\uDD00\uFE0Fb\uFE0F", 0, 1); // all but one are ignored
        assertGaps("b\uFE0F\uFE0F\u0301b", 0, 0, 1);
        assertGaps("\uD83D\uFE0F\uDE00b", 0, 1, 2); // They do not become a pair without the selector.
    }

    @Test
    void invisibleFormatCharactersDoNotCount() throws FontFormatException {
        assertGaps("b\u200Bb", 0, 0, 1);
        assertGaps("b\u200B\u2060\u200Eb", 0, 0, 0, 0, 1);
        assertGaps("\u200B\uFEFFb\u200C\u200B", 0, 0, 0, 0, 0); // neither at the start nor at the end
        assertGaps("\u200Db", 0, 0);
        assertGaps("b\u200B\u0301b", 0, 0, 0, 1); // The mark still belongs to the letter.
        assertGaps("b\u200B b", 0, 0, 1, 2);
        assertGaps("b\u00ADb", 0, 1, 2); // Fonts have a visible soft hyphen.
        assertGaps("b\u06DDb", 0, 1, 1); // A visible format character that belongs to what follows.
    }

    // Substitutions

    @Test
    void turnsOffOptionalLigaturesOnly() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("GSUB", table(list(script("latn", langSys(4, 0, 1, 2, 3))),
                list(tagged("dlig", feature(1)), tagged("liga", feature(0)), tagged("rlig", feature(2)),
                        tagged("smcp", feature(3)), tagged("test", feature(4))),
                offsets(lookup(4, 0, ligatures(new int[] { WIDE, BOX, HOOK })),
                        lookup(4, 0, ligatures(new int[] { WIDE, HOOK, BOX })),
                        lookup(4, 0, ligatures(new int[] { EMOJI, BOX, BOX })),
                        lookup(1, 0, singles(HOOK, WIDE)),
                        lookup(1, 0, singles(3, 7))))); // required by the script
        ScaledFont font = font(tables);
        Substitutions both = Substitutions.STANDARD.withDiscretionaryLigatures(true);
        for (double distance : new double[] { 1, -0.001, Double.MIN_VALUE }) {
            assertEquals(List.of(BOX, HOOK, 7, HOOK, BOX, 7, EMOJI), ids(font, both, distance));
            assertEquals(List.of(BOX, HOOK, 7, HOOK, BOX, 7, EMOJI), ids(font, Substitutions.STANDARD, distance));
            assertEquals(List.of(BOX, WIDE, 7, WIDE, BOX, 7, EMOJI),
                    ids(font, both.withLowercaseSmallCaps(true), distance));
            assertEquals(List.of(BOX, HOOK, 3, HOOK, BOX, 3, BOX, BOX), ids(font, Substitutions.NONE, distance));
        }
        assertEquals(List.of(WIDE, 7, WIDE, 7, EMOJI), ids(font, both, 0));
        // Each required ligature is one glyph with a gap on both sides.
        TextLine line = layOut(font, "bbbb", new LayoutSettings(Kerning.NONE, both, MarkPositioning.NONE, "latn",
                LayoutTable.DEFAULT_LANGUAGE, 0.5));
        assertEquals(List.of(0.0, 12.5), pens(line));
        assertEquals(24.5, line.advanceWidth());
    }

    private static List<Integer> ids(ScaledFont font, Substitutions substitutions, double distance)
            throws FontFormatException {
        return glyphIds(layOut(font, "bj jb bb", new LayoutSettings(
                Kerning.NONE, substitutions, MarkPositioning.NONE).withLetterSpacing(distance)));
    }

    @Test
    void choicesWithoutOptionalLigaturesAreIndependent() {
        assertEquals(Substitutions.NONE, Substitutions.NONE.withoutOptionalLigatures());
        assertEquals(SMALL_CAPS, SMALL_CAPS.withStandardLigatures(true).withoutOptionalLigatures());
        Substitutions required = Substitutions.STANDARD.withoutOptionalLigatures();
        assertNotEquals(Substitutions.NONE, required);
        assertEquals(List.of(), required.features());
        assertEquals(required, required.withoutOptionalLigatures());
        assertEquals(Substitutions.STANDARD, required.withStandardLigatures(true));
        assertEquals(Substitutions.NONE, Substitutions.STANDARD.withStandardLigatures(false)); // as always
    }

    @Test
    void positionsOfOptionalLigaturesAreOffAsWell() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("GPOS", table(list(script("latn", langSys(NONE, 0, 1, 2))),
                list(tagged("kern", feature(0)), tagged("liga", feature(1)), tagged("smcp", feature(2))),
                offsets(lookup(2, 0, pairs(BOX, HOOK, -2)), lookup(2, 0, pairs(BOX, BOX, 30)),
                        lookup(2, 0, pairs(HOOK, BOX, 4)))));
        LayoutSettings settings = new LayoutSettings(
                Kerning.GPOS, SMALL_CAPS.withStandardLigatures(true), MarkPositioning.NONE);
        assertEquals(List.of(0.0, 36.0, 40.0, 47.0), pens(layOut(font(tables), "bbjb", settings)));
        assertEquals(List.of(0.0, 6.5, 11.0, 18.5), // Kerning and the other feature still apply.
                pens(layOut(font(tables), "bbjb", settings.withLetterSpacing(0.5))));
    }

    @Test
    void doesNotDivideExpandedGlyphs() throws FontFormatException {
        LayoutSettings settings = new LayoutSettings(Kerning.NONE, SMALL_CAPS, MarkPositioning.NONE);
        ScaledFont font = font(features("smcp", lookup(2, 0, sequences(new int[] { BOX, HOOK, HOOK, BOX }))));
        assertGaps(font, "bjb", settings, 0, 0, 0, 1, 2, 2, 2);
        // The last part of the first letter becomes a ligature with the next one.
        font = font(features("smcp", lookup(2, 0, sequences(new int[] { BOX, HOOK, BOX })),
                lookup(4, 0, ligatures(new int[] { WIDE, BOX, HOOK }))));
        assertGaps(font, "bbj", settings, 0, 0, 0);
        // All parts of an expanded ligature stand for both letters.
        font = font(features("smcp", ligature(), lookup(2, 0, sequences(new int[] { WIDE, HOOK, HOOK }))));
        assertGaps(font, "bbjb", settings, 0, 1, 1, 2);
    }

    @Test
    void marksStayWithTheirLigature() throws FontFormatException {
        LayoutSettings settings = new LayoutSettings(Kerning.NONE, Substitutions.STANDARD, MarkPositioning.NONE);
        ScaledFont font = font(features("rlig", ligature()));
        assertGaps(font, "b\u0301j\u0301b", settings, 0, 0, 0, 1);
        assertGaps(font, "bj\u200Bbj", settings, 0, 0, 1);
    }

    // Marks

    @Test
    void attachedGlyphsKeepTheirDistance() throws FontFormatException {
        for (int mark : new int[] { MARK, EMOJI }) { // Unicode does not know that the second one is a mark.
            Map<String, byte[]> tables = tables();
            tables.put("GDEF", CoverageTableTest.words(1, 0, 12, 0, 0, 0, 1, mark, 1, GdefTable.MARK));
            tables.put("GPOS", table(list(script("latn", langSys(NONE, 0))), list(tagged("mark", feature(0))),
                    offsets(lookup(4, 0, MarkAttachmentTest.simple(mark, -2, 9, BOX, 3, 8)))));
            LayoutSettings settings = new LayoutSettings(Kerning.NONE, Substitutions.NONE, MarkPositioning.GPOS);
            String text = mark == MARK ? "bb\u0301b" : "bb" + GRIN + "b";
            TextLine line = layOut(font(tables), text, settings.withLetterSpacing(0.75));
            PlacedTextLine placed = line.place(0, 0, UNRESTRICTED);
            assertEquals(List.of(0.0, 6.75, 12.75, 13.5), pens(line));
            assertEquals(5, placed.glyphs().get(2).originX() - placed.glyphs().get(1).originX());
            assertEquals(List.of(6.75, 6.0, 0.75, 6.0), placed.glyphs().stream().map(PlacedGlyph::advance).toList());
            assertEquals(19.5, line.advanceWidth());
        }
    }

    // Segments and fonts

    @Test
    void continuesAcrossSegments() throws FontFormatException {
        LayoutSettings settings = PLAIN.withLetterSpacing(0.3);
        TextLine joined = layOut(font(), "bb\u0301 j", settings);
        TextLine divided = TextLine.layOut(font(), new SegmentedText(List.of("b", "", "b\u0301", " ", "j")), settings);
        assertEquals(pens(joined), pens(divided));
        assertEquals(joined.advanceWidth(), divided.advanceWidth());
        assertEquals(List.of(0, 2, 2, 3, 4), divided.glyphs().stream().map(LineGlyph::segmentIndex).toList());
    }

    @Test
    void continuesAcrossFonts() throws FontFormatException {
        Map<String, byte[]> primary = tables();
        primary.put("cmap", TextLineTest.cmap(new int[][] { { 'b', BOX } }));
        FontFace other = FontFaceTest.face(tables());
        TextLine line = TextLine.layOut(font(primary), FontFallback.of(other), "bj\u0301jb\u0301b",
                PLAIN.withLetterSpacing(0.5), PairAdjustment.NO_TRACE, new LayoutPlanCache(0), Optional.empty());
        assertEquals(5, line.runs().size());
        assertEquals(List.of(0.0, 6.5, 9.5, 10.0, 13.5, 19.5, 20.0), pens(line)); // The second mark has its own run.
        assertEquals(26, line.advanceWidth());
    }

    // Rounding

    @Test
    void roundsOnlyTheSum() throws FontFormatException {
        String text = "b".repeat(40);
        for (double distance : new double[] { 0.3, -0.3, 0.1, 1.0 / 3 }) {
            TextLine line = layOut(font(), text, PLAIN.withLetterSpacing(distance));
            for (SubpixelPositioning positioning : List.of(
                    new SubpixelPositioning(1, 1), new SubpixelPositioning(4, 1))) {
                PlacedTextLine placed = line.place(0.2, 0, positioning);
                for (int i = 0; i < 40; i++) {
                    assertEquals(positioning.resolve(0.2 + (6 * i + i * distance), 0),
                            placed.glyphs().get(i).position());
                }
            }
            assertEquals(240 + 39 * distance, line.advanceWidth());
        }
    }

    @Test
    void measurementsAgreeForAnyText() throws FontFormatException {
        Map<String, byte[]> tables = features("rlig", ligature());
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, BOX, BOX, -2, HOOK, BOX, 1)));
        ScaledFont font = font(tables);
        String[] parts = { "b", "b", "j", " ", "\u0301", GRIN, "\u200B", "\u200D", "\uFE0F" };
        Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(2);
        Random random = new Random(71);
        for (int i = 0; i < 500; i++) {
            StringBuilder text = new StringBuilder();
            for (int length = random.nextInt(10); length > 0; length--) {
                text.append(parts[random.nextInt(parts.length)]);
            }
            LayoutSettings settings = new LayoutSettings(Kerning.LEGACY, Substitutions.STANDARD, MarkPositioning.NONE)
                    .withLetterSpacing(random.nextInt(-40, 40) / 8.0);
            TextLine line = layOut(font, text.toString(), settings);
            PlacedTextLine placed = line.place(0, 0, new SubpixelPositioning(4, 1));
            double x = 0;
            for (PlacedGlyph glyph : placed.glyphs()) {
                assertEquals(x, glyph.x(), text::toString);
                x += glyph.advance();
            }
            assertEquals(x, line.advanceWidth(), text::toString);
            assertEquals(Math.max(x, 0), placed.logicalBounds().right(), text::toString);
            List<Object> expected = new ArrayList<>();
            List<Object> actual = new ArrayList<>();
            GlyphCache<CoverageMask> cache = new CoverageMaskCache(1 << 20);
            placed.draw(rasterizer, cache, (glyph, mask) -> expected.add(List.of(glyph.glyph(), mask)));
            line.draw(0, 0, new SubpixelPositioning(4, 1), rasterizer, cache,
                    (glyph, mask) -> actual.add(List.of(glyph, mask)));
            assertEquals(expected, actual, text::toString);
        }
    }

    // Caches

    @Test
    void distancesShareCaches() throws FontFormatException {
        ScaledFont font = font(features("liga", ligature()));
        LayoutSettings settings = new LayoutSettings(
                Kerning.AUTO, SMALL_CAPS.withStandardLigatures(true), MarkPositioning.NONE);
        LayoutPlanCache plans = new LayoutPlanCache(8);
        OutlineCache outlines = new OutlineCache(1 << 20);
        CoverageMaskCache masks = new CoverageMaskCache(1 << 20);
        List<GlyphKey> missing = new ArrayList<>();
        GlyphCache<CoverageMask> cache = (key, rasterize) -> masks.getOrCreate(key, () -> {
            missing.add(key);
            return rasterize.get();
        });
        for (double distance : new double[] { 1, 0.5, -2, 0.1 }) {
            TextLine line = TextLine.layOut(
                    font, "bjb", settings.withLetterSpacing(distance), plans, Optional.of(outlines));
            assertEquals(List.of(BOX, HOOK, BOX), glyphIds(line));
            line.draw(0, 0, new SubpixelPositioning(1, 1), new ReferenceSupersamplingRasterizer(2), cache,
                    (_, _) -> {});
        }
        assertEquals(1, plans.size());
        assertEquals(2, missing.size());
        // Without the ligatures, this is the same selection.
        TextLine.layOut(font, "bjb", new LayoutSettings(Kerning.AUTO, SMALL_CAPS, MarkPositioning.NONE), plans,
                Optional.of(outlines));
        assertEquals(1, plans.size());
        TextLine unspaced = TextLine.layOut(font, "bjb", settings, plans, Optional.of(outlines));
        assertEquals(List.of(WIDE, BOX), glyphIds(unspaced));
        assertEquals(2, plans.size());
    }

    // Helpers

    private static byte[] ligature() {
        return lookup(4, LayoutTable.Lookup.IGNORE_MARKS, ligatures(new int[] { WIDE, BOX, HOOK }));
    }

    private static Map<String, byte[]> tables() {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GDEF", CoverageTableTest.words(1, 0, 12, 0, 0, 0, 1, MARK, 1, GdefTable.MARK));
        return tables;
    }

    /** Creates a font with a single feature that uses all of the lookups. */
    private static Map<String, byte[]> features(String tag, byte[]... lookups) {
        int[] indexes = new int[lookups.length];
        Arrays.setAll(indexes, i -> i);
        Map<String, byte[]> tables = tables();
        tables.put("GSUB", table(
                list(script("latn", langSys(NONE, 0))), list(tagged(tag, feature(indexes))), offsets(lookups)));
        return tables;
    }

    private static ScaledFont font() throws FontFormatException {
        return font(tables());
    }

    private static ScaledFont font(Map<String, byte[]> tables) throws FontFormatException {
        return new ScaledFont(FontFaceTest.face(tables), 16); // one pixel per unit
    }

    private static TextLine layOut(ScaledFont font, String text, LayoutSettings settings) throws FontFormatException {
        return TextLine.layOut(font, SegmentedText.of(text), settings);
    }

    private static List<Integer> glyphIds(TextLine line) {
        return line.glyphs().stream().map(LineGlyph::glyphId).toList();
    }

    private static List<Double> pens(TextLine line) {
        return line.glyphs().stream().map(glyph -> glyph.canvasPenX(0)).toList();
    }

    private static void assertGaps(String text, int... expected) throws FontFormatException {
        assertGaps(font(), text, PLAIN, expected);
    }

    private static void assertGaps(ScaledFont font, String text, LayoutSettings settings, int... expected)
            throws FontFormatException {
        TextLine line = layOut(font, text, settings.withLetterSpacing(1));
        assertEquals(Arrays.stream(expected).mapToObj(count -> (double) count).toList(),
                line.glyphs().stream().map(glyph -> glyph.spacing().before()).toList());
        for (int i = 0; i < expected.length; i++) {
            assertEquals(i + 1 < expected.length ? expected[i + 1] - expected[i] : 0,
                    line.glyphs().get(i).spacing().after());
        }
    }
}
