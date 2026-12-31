package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TextLine.LineGlyph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

import static com.zergatul.font.ttf.ContextualSubstitutionTest.action;
import static com.zergatul.font.ttf.ContextualSubstitutionTest.chain;
import static com.zergatul.font.ttf.ContextualSubstitutionTest.context;
import static com.zergatul.font.ttf.GposKerningTest.gpos;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.GsubSubstitutionTest.gsub;
import static com.zergatul.font.ttf.GsubSubstitutionTest.gsubWithNested;
import static com.zergatul.font.ttf.GsubSubstitutionTest.ligatures;
import static com.zergatul.font.ttf.GsubSubstitutionTest.singles;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.MultipleSubstitutionTest.sequences;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines of several segments, which are separated by a vertical bar here. The fonts are those of
 * {@link SubstitutedTextTest}, where "b" is a box, "j" a hook and U+0301 a mark.
 */
class SegmentedLineTest {

    private static final int BOX = 1;
    private static final int HOOK = 2;
    private static final int MARK = 4;
    private static final int WIDE = 6;
    private static final int EMOJI = 9;

    private static final byte[] BOX_AND_HOOK = lookup(
            4, LayoutTable.Lookup.IGNORE_MARKS, ligatures(new int[] { WIDE, BOX, HOOK }));

    private static final int[][] NOTHING = {};

    @Test
    void ligaturesStayWithinASegment() throws FontFormatException {
        ScaledFont font = font(gsub(BOX_AND_HOOK));
        assertGlyphs("0:6[0 1]", font, "bj");
        assertGlyphs("0:1[0] 1:2[1]", font, "b|j");
        assertGlyphs("0:6[0 1] 1:6[2 3] 2:1[4] 3:2[5]", font, "bj|bj|b|j");
        assertGlyphs("1:1[0] 4:2[1]", font, "|b|||j|"); // Empty segments count, but have no glyphs.
        assertEquals(List.of(), layOut(font, "||").glyphs());
    }

    @Test
    void singleSegmentIsTheSameAsAString() throws FontFormatException {
        Map<String, byte[]> tables = tables(gsub(BOX_AND_HOOK));
        tables.put("GPOS", gpos(lookup(2, 0, pairs(WIDE, BOX, -2))));
        ScaledFont font = font(tables);
        LayoutSettings settings = new LayoutSettings(Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.NONE);
        String text = "bjb\u0301jj";
        TextLine expected = TextLine.layOut(font, text, Kerning.AUTO, Substitutions.STANDARD);
        TextLine actual = TextLine.layOut(font, SegmentedText.of(text), settings);
        assertEquals(describe(expected), describe(actual));
        assertEquals(expected.runs(), actual.runs());
        assertEquals(expected.advanceWidth(), actual.advanceWidth());
        assertTrue(expected.glyphs().stream().allMatch(glyph -> glyph.segmentIndex() == 0));
    }

    @Test
    void lookupsDoNotSkipMarksIntoAnotherSegment() throws FontFormatException {
        ScaledFont font = font(gsub(BOX_AND_HOOK));
        assertGlyphs("0:6[0 2] 0:4[1]", font, "b\u0301j");
        assertGlyphs("0:1[0] 0:4[1] 1:2[2]", font, "b\u0301|j");
        assertGlyphs("0:1[0] 0:4[1] 1:6[2 4] 1:4[3]", font, "b\u0301|b\u0301j");
    }

    @Test
    void nestedLigaturesStayWithinASegment() throws FontFormatException {
        byte[] ligature = lookup(4, 0, ligatures(new int[] { WIDE, BOX, HOOK }));
        int[][] input = { { BOX }, { HOOK } };
        for (byte[] outer : new byte[][] {
                lookup(5, LayoutTable.Lookup.IGNORE_MARKS, context(input, action(0, 1))),
                lookup(6, LayoutTable.Lookup.IGNORE_MARKS, chain(NOTHING, input, NOTHING, action(0, 1))),
                // The context itself is a single glyph, so only the nested lookup would reach over the boundary.
                lookup(5, 0, context(new int[][] { { BOX } }, action(0, 1))) }) {
            ScaledFont font = font(gsubWithNested(1, outer, ligature));
            assertGlyphs("0:6[0 1]", font, "bj");
            assertGlyphs("0:1[0] 1:2[1]", font, "b|j");
            assertGlyphs("0:1[0] 0:4[1] 1:2[2]", font, "b\u0301|j");
            assertGlyphs("0:1[0] 1:6[1 2]", font, "b|bj");
        }
    }

    /** Fonts can also make up a ligature by replacing its glyphs one by one, so contexts have to end there as well. */
    @Test
    void contextsStayWithinASegment() throws FontFormatException {
        byte[] single = lookup(1, 0, singles(BOX, EMOJI, HOOK, WIDE));
        ScaledFont before = font(gsubWithNested(1, lookup(
                6, LayoutTable.Lookup.IGNORE_MARKS, chain(new int[][] { { BOX } }, new int[][] { { HOOK } }, NOTHING,
                action(0, 1))), single));
        assertGlyphs("0:1[0] 0:6[1]", before, "bj");
        assertGlyphs("0:1[0] 1:2[1]", before, "b|j");
        assertGlyphs("0:1[0] 0:4[1] 1:2[2]", before, "b\u0301|j");
        ScaledFont after = font(gsubWithNested(1, lookup(
                6, LayoutTable.Lookup.IGNORE_MARKS, chain(NOTHING, new int[][] { { BOX } }, new int[][] { { HOOK } },
                action(0, 1))), single));
        assertGlyphs("0:9[0] 0:2[1]", after, "bj");
        assertGlyphs("0:1[0] 1:2[1]", after, "b|j");
        // Single substitutions without a context do not depend on boundaries.
        assertGlyphs("0:9[0] 1:6[1]", font(gsub(single)), "b|j");
    }

    @Test
    void expandedGlyphsBelongToTheSegment() throws FontFormatException {
        ScaledFont font = font(gsub(
                lookup(2, 0, sequences(new int[] { BOX, BOX, HOOK })),
                lookup(4, 0, ligatures(new int[] { WIDE, HOOK, BOX }))));
        assertGlyphs("0:1[0] 0:6[0 1] 0:2[1]", font, "bb");
        assertGlyphs("0:1[0] 0:2[0] 1:1[1] 1:2[1]", font, "b|b");
    }

    @Test
    void limitsAreThoseOfTheRun() throws FontFormatException {
        byte[][] lookups = new byte[20][];
        Arrays.fill(lookups, lookup(2, 0, sequences(new int[] { BOX, BOX, BOX })));
        lookups[0] = lookup(1, 0, singles(HOOK, WIDE));
        ScaledFont font = font(gsub(lookups));
        assertGlyphs("0:2[0] 1:1[1]", font, "j|b");
        assertTrue(layOut(font, "j|b").runs().getFirst().substitutionLimitReached());
        assertGlyphs("0:6[0] 1:6[1]", font, "j|j");
    }

    @Test
    void substitutesEverySegmentAsIfItWasAlone() throws FontFormatException {
        ScaledFont font = font(gsubWithNested(4,
                lookup(2, 0, sequences(new int[] { EMOJI, BOX, HOOK, MARK })),
                lookup(6, LayoutTable.Lookup.IGNORE_MARKS, chain(new int[][] { { HOOK } },
                        new int[][] { { BOX }, { BOX, HOOK } }, new int[][] { { BOX, HOOK } },
                        action(1, 4), action(0, 5))),
                BOX_AND_HOOK,
                lookup(4, 0, ligatures(new int[] { EMOJI, HOOK, WIDE }, new int[] { BOX, HOOK, HOOK })),
                lookup(1, 0, singles(BOX, WIDE)),
                lookup(4, LayoutTable.Lookup.IGNORE_MARKS, ligatures(new int[] { HOOK, BOX, WIDE }))));
        Random random = new Random(70);
        String[] characters = { "b", "b", "j", "j", "b\u0301", "j\u0301", "\uD83D\uDE00" };
        int differences = 0;
        for (int i = 0; i < 2000; i++) {
            StringBuilder text = new StringBuilder();
            for (int length = 1 + random.nextInt(12); length > 0; length--) {
                text.append(characters[random.nextInt(characters.length)]).append(random.nextInt(3) == 0 ? "|" : "");
            }
            List<String> segments = List.of(text.toString().split("\\|", -1));
            List<Integer> expected = new ArrayList<>();
            for (String segment : segments) {
                expected.addAll(glyphIds(layOut(font, segment)));
            }
            TextLine line = layOut(font, text.toString());
            assertEquals(expected, glyphIds(line), text::toString);
            SegmentedText segmented = new SegmentedText(segments);
            for (LineGlyph glyph : line.glyphs()) {
                for (ResolvedGlyph character : glyph.characters()) {
                    assertEquals(segmented.segmentAt(character.textIndex()), glyph.segmentIndex(), text::toString);
                }
            }
            differences += expected.equals(glyphIds(layOut(font, segmented.text()))) ? 0 : 1;
        }
        assertTrue(differences > 200, "Only " + differences + " texts depend on their boundaries");
    }

    @ParameterizedTest
    @EnumSource(names = { "GPOS", "LEGACY" })
    void kerningCrossesBoundaries(Kerning kerning) throws FontFormatException {
        Map<String, byte[]> tables = tables(gsub(BOX_AND_HOOK));
        tables.put("GPOS", gpos(lookup(2, 0, pairs(BOX, HOOK, -2, HOOK, BOX, -1, WIDE, BOX, -4))));
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(
                1, BOX, HOOK, -2, HOOK, BOX, -1, WIDE, BOX, -4)));
        ScaledFont font = font(tables);
        LayoutSettings settings = new LayoutSettings(kerning, Substitutions.STANDARD, MarkPositioning.NONE);
        TextLine line = TextLine.layOut(font, segments("b|j|bj|b"), settings);
        assertEquals(List.of(BOX, HOOK, WIDE, BOX), glyphIds(line));
        assertEquals(List.of(-2, 0, -4, 0), line.glyphs().stream().map(LineGlyph::kerning).toList());
        assertEquals(List.of(0L, 4L, 7L, 7L), line.glyphs().stream().map(LineGlyph::x).toList());
        assertEquals(1, line.runs().size());
        // Without ligatures, boundaries make no difference at all.
        settings = new LayoutSettings(kerning, Substitutions.NONE, MarkPositioning.NONE);
        TextLine joined = TextLine.layOut(font, SegmentedText.of("bjbjb"), settings);
        TextLine divided = TextLine.layOut(font, segments("b|j|b|j|b"), settings);
        assertEquals(List.of(-2, -1, -2, -1, 0), divided.glyphs().stream().map(LineGlyph::kerning).toList());
        assertEquals(joined.glyphs().stream().map(LineGlyph::x).toList(),
                divided.glyphs().stream().map(LineGlyph::x).toList());
        assertEquals(joined.runs(), divided.runs());
        assertEquals(joined.advanceWidth(), divided.advanceWidth());
    }

    @Test
    void marksAreAttachedWithinEachSegment() throws FontFormatException {
        Map<String, byte[]> tables = tables(gsub(BOX_AND_HOOK));
        tables.put("GPOS", table(list(script("latn", langSys(NONE, 0))), list(tagged("mark", feature(0))),
                offsets(lookup(4, 0, MarkAttachmentTest.simple(MARK, -2, 9, BOX, 3, 8)))));
        ScaledFont font = font(tables);
        LayoutSettings settings = new LayoutSettings(Kerning.NONE, Substitutions.STANDARD, MarkPositioning.GPOS);
        TextLine line = TextLine.layOut(font, segments("b\u0301|jb\u0301"), settings);
        assertEquals(List.of(BOX, MARK, HOOK, BOX, MARK), glyphIds(line));
        assertEquals(List.of(0, 3), line.glyphs().stream().flatMap(glyph -> glyph.attachment().stream())
                .map(MarkAttachment::base).toList());
        assertEquals(List.of(0, 0, 1, 1, 1), line.glyphs().stream().map(LineGlyph::segmentIndex).toList());
    }

    @ParameterizedTest
    @EnumSource
    void fallbackDoesNotDependOnBoundaries(FallbackStrategy strategy) throws FontFormatException {
        Map<String, byte[]> primary = TextLineTest.tables();
        primary.put("cmap", TextLineTest.cmap(new int[][] { { 'b', BOX }, { 'j', HOOK } }));
        FontFace other = FontFaceTest.face(TextLineTest.tables());
        List<Integer> requests = new ArrayList<>();
        FontFallback faces = FontFallback.of(other);
        FontFallback fallback = new FontFallback() {
            @Override
            public Iterable<FontFace> candidates(int codePoint) {
                requests.add(codePoint);
                return faces.candidates(codePoint);
            }
        };
        ScaledFont font = font(primary);
        LayoutSettings settings = new LayoutSettings(Kerning.NONE, Substitutions.NONE, MarkPositioning.NONE);
        List<List<Integer>> allRequests = new ArrayList<>();
        List<TextLine> lines = new ArrayList<>();
        for (String text : new String[] { "bb\u0301jb\u0301\uD83D\uDE00", "b|b\u0301|j|b\u0301|\uD83D\uDE00" }) {
            requests.clear();
            lines.add(TextLine.layOut(font, fallback.with(strategy), segments(text), settings,
                    PairAdjustment.NO_TRACE, new LayoutPlanCache(0), Optional.empty()));
            allRequests.add(List.copyOf(requests));
        }
        assertEquals(lines.getFirst().runs().stream().map(run -> List.of(run.start(), run.end())).toList(),
                lines.getLast().runs().stream().map(run -> List.of(run.start(), run.end())).toList());
        assertEquals(lines.getFirst().glyphs().stream().map(glyph -> glyph.font().face()).toList(),
                lines.getLast().glyphs().stream().map(glyph -> glyph.font().face()).toList());
        assertEquals(glyphIds(lines.getFirst()), glyphIds(lines.getLast()));
        assertEquals(allRequests.getFirst(), allRequests.getLast());
        assertEquals(List.of(0, 1, 1, 2, 3, 3, 4),
                lines.getLast().glyphs().stream().map(LineGlyph::segmentIndex).toList());
    }

    /** The application can choose any color for each segment, while masks and lookups are the same for all of them. */
    @Test
    void segmentsAreNotAPartOfAnyKey() throws FontFormatException {
        ScaledFont font = font(gsub(BOX_AND_HOOK));
        LayoutSettings settings = new LayoutSettings(Kerning.NONE, Substitutions.STANDARD, MarkPositioning.NONE);
        LayoutPlanCache plans = new LayoutPlanCache(4);
        CoverageMaskCache masks = new CoverageMaskCache(1 << 20);
        Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(4);
        int[] colors = { 0xFFFF0000, 0xFF0000FF, 0xFF00FF00 };
        List<GlyphKey> missing = new ArrayList<>();
        GlyphCache<CoverageMask> cache = (key, rasterize) -> masks.getOrCreate(key, () -> {
            missing.add(key);
            return rasterize.get();
        });
        TextLine line = TextLine.layOut(font, FontFallback.NONE, segments("b|j|b"), settings,
                PairAdjustment.NO_TRACE, plans, Optional.empty());
        List<Integer> drawn = new ArrayList<>();
        line.place(0, 0, GlyphPositioning.UNRESTRICTED).draw(rasterizer, new GlyphColors(0), cache,
                (glyph, layer) -> drawn.add(layer.layer().usesForeground()
                        ? colors[glyph.glyph().segmentIndex()] : layer.color()));
        assertEquals(List.of(0xFFFF0000, 0xFF0000FF, 0xFF00FF00), drawn);
        assertEquals(2, missing.size());
        TextLine.layOut(font, FontFallback.NONE, "bbjj", settings, PairAdjustment.NO_TRACE, plans, Optional.empty())
                .place(0, 0, GlyphPositioning.UNRESTRICTED).draw(rasterizer, cache, (_, _) -> {});
        assertEquals(3, missing.size()); // only the ligature
    }

    @Test
    void textMustStillBeALine() {
        String message = assertThrows(IllegalArgumentException.class,
                () -> layOut(font(gsub(BOX_AND_HOOK)), "ab|c\n|d")).getMessage();
        assertTrue(message.endsWith("found U+000A at index 3"), message);
    }

    private static SegmentedText segments(String text) {
        return new SegmentedText(List.of(text.split("\\|", -1)));
    }

    private static TextLine layOut(ScaledFont font, String text) throws FontFormatException {
        return TextLine.layOut(font, segments(text),
                new LayoutSettings(Kerning.NONE, Substitutions.STANDARD, MarkPositioning.NONE));
    }

    private static List<Integer> glyphIds(TextLine line) {
        return line.glyphs().stream().map(LineGlyph::glyphId).toList();
    }

    /** Lists the segment, the glyph and the text indices of the characters of each glyph. */
    private static void assertGlyphs(String expected, ScaledFont font, String text) throws FontFormatException {
        assertEquals(expected, String.join(" ", layOut(font, text).glyphs().stream().map(glyph ->
                glyph.segmentIndex() + ":" + glyph.glyphId() + "[" + String.join(" ", glyph.characters().stream()
                        .map(character -> Integer.toString(character.textIndex())).toList()) + "]").toList()));
    }

    private static List<List<Object>> describe(TextLine line) {
        return line.glyphs().stream().map(glyph -> List.<Object>of(glyph.characters(), glyph.isExpanded(),
                glyph.glyphId(), glyph.x(), glyph.advanceWidth(), glyph.kerning(), glyph.segmentIndex())).toList();
    }

    private static Map<String, byte[]> tables(byte[] gsub) {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GDEF", CoverageTableTest.words(1, 0, 12, 0, 0, 0, 1, MARK, 1, GdefTable.MARK));
        tables.put("GSUB", gsub);
        return tables;
    }

    private static ScaledFont font(byte[] gsub) throws FontFormatException {
        return font(tables(gsub));
    }

    private static ScaledFont font(Map<String, byte[]> tables) throws FontFormatException {
        return new ScaledFont(FontFaceTest.face(tables), 16); // one pixel per unit
    }
}
