package com.zergatul.font.ttf;

import com.zergatul.font.ttf.Substitutions.FigureSpacing;
import com.zergatul.font.ttf.Substitutions.FigureStyle;
import com.zergatul.font.ttf.TextLine.LineGlyph;
import com.zergatul.font.ttf.Variation.Support;
import com.zergatul.font.ttf.VariationSequencesTest.Selector;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.zergatul.font.ttf.ContextualSubstitutionTest.action;
import static com.zergatul.font.ttf.ContextualSubstitutionTest.chain;
import static com.zergatul.font.ttf.ContextualSubstitutionTest.context;
import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static com.zergatul.font.ttf.GposKerningTest.gpos;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.GsubSubstitutionTest.*;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines with substitutions. The fonts have the glyphs of {@link TextLineTest} at one pixel per unit: 1 is a box from
 * 1, 0 to 5, 8 with an advance of 6, 2 a hook from -2, -3 to 2, 6 with an advance of 3, 4 a mark without an advance, 6
 * a box from 0, 0 to 9, 8 with an advance of 4, 8 is malformed, and 9 a box from 0, 0 to 10, 10 with an advance of 12.
 */
class SubstitutedTextTest {

    private static final int BOX = 1;
    private static final int HOOK = 2;
    private static final int MARK = 4;
    private static final int WIDE = 6;
    private static final int MALFORMED = 8;
    private static final int EMOJI = 9;

    private static final String MARK_TEXT = "\u0301";
    private static final String GRIN = "\uD83D\uDE00"; // glyph 9
    private static final String TEXT_SELECTOR = "\uFE0E";
    private static final String SUPPLEMENTARY_SELECTOR = "\uDB40\uDD00"; // U+E0100

    private static final byte[] BOX_AND_HOOK = lookup(
            4, LayoutTable.Lookup.IGNORE_MARKS, ligatures(new int[] { WIDE, BOX, HOOK }));

    @Test
    void substitutionsAreOptional() throws FontFormatException {
        ScaledFont font = font(tables(gsub(BOX_AND_HOOK)));
        for (TextLine line : new TextLine[] {
                TextLine.layOut(font, "bj"), TextLine.layOut(font, "bj", Kerning.AUTO),
                TextLine.layOut(font, "bj", Kerning.NONE, "latn", "dflt"),
                TextLine.layOut(font, FontFallback.NONE, "bj", Kerning.NONE),
                TextLine.layOut(font, FontFallback.NONE, "bj", Kerning.NONE, "latn", "dflt", _ -> {}),
                TextLine.layOut(font, "bj", Kerning.NONE, Substitutions.NONE) }) {
            assertGlyphs(line, new Expected("0-1", BOX, 0), new Expected("1-2", HOOK, 6));
            assertEquals(Substitutions.NONE, line.runs().getFirst().substitutions());
            assertTrue(line.glyphs().stream().noneMatch(LineGlyph::isSubstituted));
        }
        assertEquals(List.of(), layOut(font, "").glyphs());
        assertThrows(NullPointerException.class, () -> TextLine.layOut(font, "", Kerning.NONE, null));
    }

    @Test
    void ligaturesHaveTheirOwnMetricsAndOutline() throws FontFormatException {
        ScaledFont font = font(tables(gsub(BOX_AND_HOOK)));
        TextLine line = layOut(font, "bbjj");
        assertGlyphs(line,
                new Expected("0-1", BOX, 0), new Expected("1-2 2-3", WIDE, 6), new Expected("3-4", HOOK, 10));
        LineGlyph ligature = line.glyphs().get(1);
        assertTrue(ligature.isLigature() && ligature.isSubstituted());
        assertEquals('b', ligature.codePoint());
        assertEquals(1, ligature.textIndex());
        assertEquals(List.of(BOX, HOOK), ligature.characters().stream().map(ResolvedGlyph::glyphId).toList());
        assertEquals(font.face().outline(WIDE).bounds(), ligature.outline().bounds());
        assertEquals(13, line.advanceWidth());
        assertEquals(new TextLine.Run(font, Substitutions.STANDARD, Kerning.NONE, 0, 3, 0, false, Set.of(), Set.of(),
                        MarkPositioning.NONE),
                line.runs().getFirst());
        PlacedTextLine placed = line.place(0, 0, UNRESTRICTED);
        assertEquals(Optional.of(new PixelBounds(1, -8, 15, 3)), placed.inkBounds());
        List<Integer> widths = new ArrayList<>();
        placed.draw(new ReferenceSupersamplingRasterizer(1), (_, mask) -> widths.add(mask.mask().width()));
        assertEquals(List.of(4, 9, 4), widths);
    }

    @Test
    void mapsGlyphsToAllCodeUnits() throws FontFormatException {
        Map<String, byte[]> tables = tables(gsub(
                lookup(4, LayoutTable.Lookup.IGNORE_MARKS, ligatures(new int[] { WIDE, EMOJI, HOOK, EMOJI }))));
        tables.put("cmap", VariationSequencesTest.cmap(
                TextLineTest.cmap(new int[][] { { 'b', BOX }, { 0x301, MARK }, { 0x1F600, EMOJI } }),
                VariationSequencesTest.subtable(new Selector(0xE0100, null, new int[][] { { 'b', HOOK } }))));
        // The selector changes the box to the hook that the ligature needs. The second selector is ignored.
        String text = "b" + GRIN + MARK_TEXT + "b" + SUPPLEMENTARY_SELECTOR + TEXT_SELECTOR
                + GRIN + TEXT_SELECTOR + "b";
        TextLine line = layOut(font(tables), text);
        assertGlyphs(line, new Expected("0-1", BOX, 0), new Expected("1-3 4-7 8-11", WIDE, 6),
                new Expected("3-4", MARK, 10), new Expected("11-12", BOX, 10));
        assertEquals(List.of(Optional.empty(), Optional.of(new Variation(0xE0100, Support.ALTERNATE)),
                Optional.of(new Variation(0xFE0E, Support.UNSUPPORTED))),
                line.glyphs().get(1).characters().stream().map(ResolvedGlyph::variation).toList());
        assertEquals("b" + SUPPLEMENTARY_SELECTOR, text.substring(4, 7));
        // Without the selector, there is no ligature.
        assertEquals(3, layOut(font(tables), GRIN + "b" + GRIN).glyphs().size());
    }

    @Test
    void kerningUsesTheResult() throws FontFormatException {
        // The mark is skipped, and the pairs refer to the ligature.
        Map<String, byte[]> tables = tables(gsub(BOX_AND_HOOK));
        tables.put("GPOS", gpos(lookup(2, LayoutTable.Lookup.IGNORE_MARKS, pairs(
                BOX, WIDE, -1, WIDE, BOX, -2, BOX, HOOK, 100, HOOK, BOX, 100))));
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(
                1, BOX, WIDE, -3, BOX, HOOK, 100, WIDE, MARK, -4)));
        List<PairAdjustment> trace = new ArrayList<>();
        TextLine line = TextLine.layOut(font(tables), FontFallback.NONE, "bb" + MARK_TEXT + "jb", Kerning.GPOS,
                Substitutions.STANDARD, "latn", "dflt", trace::add);
        assertGlyphs(line, new Expected("0-1", BOX, 0), new Expected("1-2 3-4", WIDE, 5),
                new Expected("2-3", MARK, 7), new Expected("4-5", BOX, 7));
        assertEquals(List.of(List.of(0, 1), List.of(1, 3)), // indices of the resulting glyphs
                trace.stream().map(pair -> List.of(pair.left(), pair.right())).toList());
        TextLine legacy = TextLine.layOut(
                font(tables), "bb" + MARK_TEXT + "jb", Kerning.LEGACY, Substitutions.STANDARD);
        assertEquals(List.of(-3, -4, 0, 0), legacy.glyphs().stream().map(LineGlyph::kerning).toList());
    }

    @Test
    void runsAreSubstitutedSeparately() throws FontFormatException {
        byte[] gsub = gsub(lookup(4, 0, ligatures(new int[] { WIDE, BOX, HOOK }, new int[] { EMOJI, BOX, BOX })));
        Map<String, byte[]> primary = tables(gsub);
        primary.put("cmap", TextLineTest.cmap(new int[][] { { 'b', BOX }, { 'j', HOOK } }));
        Map<String, byte[]> other = tables(gsub);
        other.put("cmap", TextLineTest.cmap(new int[][] { { 'B', BOX }, { 'J', HOOK } }));
        other.put("GPOS", gpos(lookup(2, 0, pairs(EMOJI, WIDE, -2))));
        FontFace second = FontFaceTest.face(other);
        Map<String, byte[]> without = TextLineTest.tables();
        without.put("cmap", TextLineTest.cmap(new int[][] { { 'x', BOX }, { 'y', HOOK } }));
        FontFace third = FontFaceTest.face(without);

        List<PairAdjustment> trace = new ArrayList<>();
        // The same glyphs of different fonts are next to each other, but only those of the same run are combined.
        TextLine line = TextLine.layOut(font(primary), FontFallback.of(second, third),
                "bjbJBBBJbxyj", Kerning.GPOS, Substitutions.STANDARD, "latn", "dflt", trace::add);
        assertEquals(List.of("6[0-1 1-2]", "1[2-3]", "2[3-4]", "9[4-5 5-6]", "6[6-7 7-8]", "1[8-9]", "1[9-10]",
                "2[10-11]", "2[11-12]"), line.glyphs().stream()
                .map(glyph -> glyph.glyphId() + "[" + characters(glyph) + "]").toList());
        assertEquals(List.of(List.of(0, 2), List.of(2, 5), List.of(5, 6), List.of(6, 8), List.of(8, 9)),
                line.runs().stream().map(run -> List.of(run.start(), run.end())).toList());
        assertEquals(List.of(Substitutions.STANDARD, Substitutions.STANDARD, Substitutions.STANDARD,
                Substitutions.NONE, Substitutions.STANDARD),
                line.runs().stream().map(TextLine.Run::substitutions).toList());
        for (TextLine.Run run : line.runs()) {
            line.glyphs().subList(run.start(), run.end()).forEach(glyph -> assertSame(run, glyph.run()));
        }
        assertEquals(List.of(List.of(3, 4)),
                trace.stream().map(pair -> List.of(pair.left(), pair.right())).toList());
    }

    /** The box becomes the wide glyph before a hook, and nothing else changes. */
    @Test
    void contextsReplaceGlyphsWithinARun() throws FontFormatException {
        byte[] gsub = gsubWithNested(1,
                lookup(6, LayoutTable.Lookup.IGNORE_MARKS, chain(new int[0][], new int[][] { { BOX } },
                        new int[][] { { HOOK } }, action(0, 1))),
                lookup(1, 0, singles(BOX, WIDE)));
        Map<String, byte[]> primary = tables(gsub);
        primary.put("cmap", TextLineTest.cmap(new int[][] { { 'b', BOX }, { 'j', HOOK }, { 0x301, MARK } }));
        primary.put("GPOS", gpos(lookup(2, 0, pairs(BOX, WIDE, -1, BOX, BOX, 100))));
        Map<String, byte[]> other = tables(gsub);
        other.put("cmap", TextLineTest.cmap(new int[][] { { 'J', HOOK } }));
        TextLine line = TextLine.layOut(font(primary), FontFallback.of(FontFaceTest.face(other)),
                "bb" + TEXT_SELECTOR + MARK_TEXT + "jbJ", Kerning.GPOS, Substitutions.STANDARD);
        // The last box is next to a hook of another font, which is not a part of its context.
        assertGlyphs(line, new Expected("0-1", BOX, 0), new Expected("1-3", WIDE, 5), new Expected("3-4", MARK, 9),
                new Expected("4-5", HOOK, 9), new Expected("5-6", BOX, 12), new Expected("6-7", HOOK, 0));
        LineGlyph replaced = line.glyphs().get(1);
        assertTrue(replaced.isSubstituted() && !replaced.isLigature() && replaced.isText());
        assertEquals(BOX, replaced.characters().getFirst().glyphId());
    }

    @Test
    void endlessContextsLeaveTheRunUnchanged() throws FontFormatException {
        ScaledFont font = font(tables(gsub(lookup(1, 0, singles(HOOK, WIDE)),
                lookup(5, 0, context(new int[][] { { BOX } }, action(0, 1))))));
        TextLine line = layOut(font, "jb");
        assertGlyphs(line, new Expected("0-1", HOOK, 0), new Expected("1-2", BOX, 3));
        assertTrue(line.runs().getFirst().substitutionLimitReached());
        assertGlyphs(layOut(font, "j"), new Expected("0-1", WIDE, 0));
    }

    @Test
    void scriptAndLanguageSelectTheSubstitutions() throws FontFormatException {
        ScaledFont font = font(tables(gsub(BOX_AND_HOOK)));
        TextLine line = TextLine.layOut(font, FontFallback.NONE, "bj", Kerning.NONE, Substitutions.STANDARD,
                "grek", "dflt", _ -> {});
        assertEquals(2, line.glyphs().size());
        assertEquals(Substitutions.NONE, line.runs().getFirst().substitutions());
        assertThrows(IllegalArgumentException.class, () -> TextLine.layOut(font, FontFallback.NONE, "", Kerning.NONE,
                Substitutions.STANDARD, "latin", "dflt", _ -> {}));
        assertThrows(IllegalArgumentException.class, () -> font.face().gsubSubstitution("latn", "de"));
    }

    @Test
    void malformedSubstitutionsAreIgnored() throws FontFormatException {
        byte[] good = lookup(1, 0, singles(BOX, HOOK));
        for (byte[] gsub : new byte[][] {
                null, new byte[3], gsub(good, lookup(4, 0, new byte[] { 0, 9 })),
                gsub(good, lookup(1, 0, singles(HOOK, 10))), // this glyph does not exist
                Arrays.copyOf(gsub(good), gsub(good).length - 1) }) {
            TextLine line = layOut(font(tables(gsub)), "bj");
            assertGlyphs(line, new Expected("0-1", BOX, 0), new Expected("1-2", HOOK, 6));
            assertEquals(Substitutions.NONE, line.runs().getFirst().substitutions());
        }
    }

    /** Neither lookup may have an effect if they cannot be completed. */
    @Test
    void excessiveSubstitutionsLeaveTheRunUnchanged() throws FontFormatException {
        int[][] similar = new int[400][];
        for (int i = 0; i < similar.length; i++) {
            similar[i] = new int[60];
            Arrays.fill(similar[i], BOX);
            similar[i][59] = HOOK;
        }
        ScaledFont font = font(tables(gsub(lookup(1, 0, singles(HOOK, WIDE)), lookup(4, 0, ligatures(similar)))));
        TextLine line = layOut(font, "j" + "b".repeat(5000));
        assertEquals(5001, line.glyphs().size());
        assertEquals(HOOK, line.glyphs().getFirst().glyphId());
        assertEquals(Substitutions.NONE, line.runs().getFirst().substitutions());
        assertTrue(line.runs().getFirst().substitutionLimitReached());
        assertEquals(WIDE, layOut(font, "jbb").glyphs().getFirst().glyphId());
    }

    @Test
    void onlyTheResultingGlyphsAreRead() throws FontFormatException {
        ScaledFont repaired = font(tables(gsub(lookup(1, 0, singles(MALFORMED, BOX)))));
        assertThrows(FontFormatException.class, () -> TextLine.layOut(repaired, "x"));
        TextLine line = layOut(repaired, "x");
        assertGlyphs(line, new Expected("0-1", BOX, 0));
        assertFalse(line.glyphs().getFirst().isLigature());
        assertTrue(line.glyphs().getFirst().isSubstituted());
        ScaledFont broken = font(tables(gsub(lookup(1, 0, singles(BOX, MALFORMED)))));
        assertThrows(FontFormatException.class, () -> layOut(broken, "b"));
    }

    /** Here the box and the hook are digits, and the wide glyph and the emoji their alternatives. */
    @Test
    void figuresChangeTheMetricsWithoutLigatures() throws FontFormatException {
        Map<String, byte[]> tables = tables(table(
                list(script("latn", langSys(NONE, 0, 1, 2, 3))),
                list(tagged("dlig", feature(2)), tagged("liga", feature(1)), tagged("onum", feature(3)),
                        tagged("tnum", feature(0))),
                offsets(lookup(1, 0, singles(BOX, WIDE, HOOK, WIDE)),
                        lookup(4, 0, ligatures(new int[] { EMOJI, BOX, HOOK }, new int[] { EMOJI, WIDE, WIDE })),
                        lookup(4, 0, ligatures(new int[] { HOOK, WIDE, MARK })),
                        lookup(3, 0, SubstitutionFeaturesTest.alternates(new int[] { WIDE, EMOJI, BOX })))));
        tables.put("GPOS", gpos(lookup(2, 0, pairs(WIDE, WIDE, -1, BOX, HOOK, 100))));
        ScaledFont font = font(tables);
        Substitutions tabular = Substitutions.NONE.with(FigureSpacing.TABULAR);

        TextLine line = TextLine.layOut(font, "bj", Kerning.NONE, tabular);
        assertGlyphs(line, new Expected("0-1", WIDE, 0), new Expected("1-2", WIDE, 4)); // instead of 6 and 3
        assertEquals(8, line.advanceWidth());
        assertTrue(line.glyphs().stream().allMatch(glyph -> glyph.isSubstituted() && !glyph.isLigature()));
        assertEquals(tabular, line.runs().getFirst().substitutions());
        // Kerning uses the new glyphs, and can still move them.
        assertEquals(7, TextLine.layOut(font, "bj", Kerning.GPOS, tabular).advanceWidth());
        assertGlyphs(TextLine.layOut(font, "bj", Kerning.NONE, tabular.with(FigureStyle.OLD_STYLE)),
                new Expected("0-1", EMOJI, 0), new Expected("1-2", EMOJI, 12));
        // Ligatures see the result of the digits, because their lookups follow.
        assertGlyphs(TextLine.layOut(font, "bj", Kerning.NONE, tabular.withStandardLigatures(true)),
                new Expected("0-1 1-2", EMOJI, 0));
        assertGlyphs(TextLine.layOut(font, "bj" + MARK_TEXT, Kerning.NONE, tabular.withDiscretionaryLigatures(true)),
                new Expected("0-1", WIDE, 0), new Expected("1-2 2-3", HOOK, 4));
        // The font has neither pnum nor lnum.
        TextLine missing = TextLine.layOut(font, "bj", Kerning.NONE,
                Substitutions.NONE.with(FigureSpacing.PROPORTIONAL).with(FigureStyle.LINING));
        assertGlyphs(missing, new Expected("0-1", BOX, 0), new Expected("1-2", HOOK, 6));
        assertEquals(Substitutions.NONE, missing.runs().getFirst().substitutions());
        assertEquals(List.of("liga"), font.face().gsubSubstitution("latn", "dflt",
                Substitutions.STANDARD.with(FigureStyle.LINING)).orElseThrow().features());
        assertEquals(Optional.empty(), font.face().gsubSubstitution("latn", "dflt", Substitutions.NONE));
    }

    @Test
    void everyFontUsesTheFeaturesThatItHas() throws FontFormatException {
        Map<String, byte[]> primary = tables(gsubWithFeature("onum", lookup(1, 0, singles(BOX, WIDE))));
        primary.put("cmap", TextLineTest.cmap(new int[][] { { 'b', BOX } }));
        Map<String, byte[]> second = tables(gsubWithFeature("tnum", lookup(1, 0, singles(BOX, EMOJI))));
        second.put("cmap", TextLineTest.cmap(new int[][] { { 'B', BOX } }));
        Map<String, byte[]> third = tables(null);
        third.put("cmap", TextLineTest.cmap(new int[][] { { 'x', BOX } }));
        List<ResolvedRun> runs = ResolvedRun.resolve(FontFaceTest.face(primary).defaultInstance(),
                FontFallback.of(FontFaceTest.face(second), FontFaceTest.face(third)), "bBxb",
                Substitutions.STANDARD.with(FigureSpacing.TABULAR).with(FigureStyle.OLD_STYLE), "latn", "dflt");
        assertEquals(List.of(WIDE, EMOJI, BOX, WIDE),
                runs.stream().map(run -> run.glyphs().getFirst().glyphId()).toList());
        assertEquals(List.of(Set.of("onum"), Set.of("tnum"), Set.of(), Set.of("onum")),
                runs.stream().map(ResolvedRun::usableFeatures).toList());
        assertEquals(runs.stream().map(ResolvedRun::usableFeatures).toList(),
                runs.stream().map(ResolvedRun::effectiveFeatures).toList());
        assertEquals(List.of(false, false, true, false),
                runs.stream().map(run -> run.substitutions().equals(Substitutions.NONE)).toList());
    }

    private static byte[] gsubWithFeature(String tag, byte[] lookup) {
        return table(list(script("latn", langSys(NONE, 0))), list(tagged(tag, feature(0))), offsets(lookup));
    }

    @Test
    void ligaturesUseTheirOwnColorLayers() throws FontFormatException {
        int red = 0xFFFF0000;
        int text = 0xFF102030;
        Map<String, byte[]> tables = tables(gsub(BOX_AND_HOOK));
        tables.put("COLR", ColrTableTest.table(0, new int[][] { { BOX, 0, 1 }, { WIDE, 1, 1 } },
                new int[][] { { EMOJI, 0 }, { BOX, 0 } }));
        tables.put("CPAL", CpalTableTest.table(0, 1, new int[] { 0 }, red));
        // One character in text presentation is enough for the ligature to have no colors.
        String[] texts = { "bj", "b" + TEXT_SELECTOR + "j", "bj" + TEXT_SELECTOR };
        for (int i = 0; i < texts.length; i++) {
            TextLine line = layOut(font(tables), texts[i]);
            assertEquals(1, line.glyphs().size());
            assertEquals(i != 0, line.glyphs().getFirst().isText());
            List<LayerMask> masks = new ArrayList<>();
            PlacedTextLine placed = line.place(0, 0, UNRESTRICTED);
            placed.draw(new ReferenceSupersamplingRasterizer(1), new GlyphColors(text), (_, mask) -> masks.add(mask));
            assertEquals(List.of(i == 0 ? red : text), masks.stream().map(LayerMask::color).toList());
            assertEquals(List.of(i == 0 ? BOX : WIDE), masks.stream().map(mask -> mask.layer().glyphId()).toList());
            assertEquals(Optional.of(i == 0 ? new PixelBounds(1, -8, 5, 0) : new PixelBounds(0, -8, 9, 0)),
                    placed.colorInkBounds());
        }
    }

    // Expansions

    /** Here "b" becomes a box and a wide glyph, while the hook only changes together with it. */
    private static byte[] expansions() {
        return table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("liga", feature(1)), tagged("smcp", feature(0))),
                offsets(lookup(2, 0, MultipleSubstitutionTest.sequences(new int[] { BOX, BOX, WIDE })),
                        lookup(4, 0, ligatures(new int[] { EMOJI, WIDE, HOOK }))));
    }

    @Test
    void expandedGlyphsHaveTheirOwnMetricsAndOutline() throws FontFormatException {
        ScaledFont font = font(tables(expansions()));
        Substitutions smallCaps = Substitutions.NONE.withLowercaseSmallCaps(true);
        TextLine line = TextLine.layOut(font, "jbj", Kerning.NONE, smallCaps);
        assertGlyphs(line, new Expected("0-1", HOOK, 0), new Expected("1-2", BOX, 3), new Expected("1-2", WIDE, 9),
                new Expected("2-3", HOOK, 13));
        assertEquals(16, line.advanceWidth());
        assertEquals(4, line.runs().getFirst().end());
        // The first new glyph is the same as before, but it is only a part of the result.
        assertEquals(List.of(false, true, true, false),
                line.glyphs().stream().map(LineGlyph::isSubstituted).toList());
        assertEquals(List.of(false, true, true, false), line.glyphs().stream().map(LineGlyph::isExpanded).toList());
        assertTrue(line.glyphs().stream().noneMatch(LineGlyph::isLigature));
        assertEquals(BOX, line.glyphs().get(2).characters().getFirst().glyphId());
        List<Integer> widths = new ArrayList<>();
        line.place(0, 0, UNRESTRICTED).draw(
                new ReferenceSupersamplingRasterizer(1), (_, mask) -> widths.add(mask.mask().width()));
        assertEquals(List.of(4, 4, 9, 4), widths);

        // One part of it becomes a part of a ligature.
        TextLine combined = TextLine.layOut(font, "bj", Kerning.NONE, smallCaps.withStandardLigatures(true));
        assertGlyphs(combined, new Expected("0-1", BOX, 0), new Expected("0-1 1-2", EMOJI, 6));
        assertTrue(combined.glyphs().stream().allMatch(glyph -> glyph.isSubstituted() && glyph.isExpanded()));
        assertEquals(List.of(false, true), combined.glyphs().stream().map(LineGlyph::isLigature).toList());
        assertGlyphs(TextLine.layOut(font, "bj", Kerning.NONE, Substitutions.STANDARD),
                new Expected("0-1", BOX, 0), new Expected("1-2", HOOK, 6));
    }

    @Test
    void kerningUsesExpandedGlyphs() throws FontFormatException {
        Map<String, byte[]> tables = tables(expansions());
        tables.put("GPOS", gpos(lookup(2, 0, pairs(BOX, HOOK, 100, BOX, WIDE, -1, WIDE, HOOK, -2))));
        List<PairAdjustment> trace = new ArrayList<>();
        TextLine line = TextLine.layOut(font(tables), FontFallback.NONE, "bj", Kerning.GPOS,
                Substitutions.NONE.withLowercaseSmallCaps(true), "latn", "dflt", trace::add);
        assertGlyphs(line, new Expected("0-1", BOX, 0), new Expected("0-1", WIDE, 5), new Expected("1-2", HOOK, 7));
        assertEquals(List.of(List.of(0, 1), List.of(1, 2)),
                trace.stream().map(pair -> List.of(pair.left(), pair.right())).toList());
    }

    /** The parts belong to the same run, code units and variation as the glyph that they come from. */
    @Test
    void expansionsWorkWithFallbackAndVariations() throws FontFormatException {
        Map<String, byte[]> primary = tables(expansions());
        primary.put("cmap", TextLineTest.cmap(new int[][] { { 'j', HOOK } }));
        Map<String, byte[]> other = tables(expansions());
        other.put("cmap", VariationSequencesTest.cmap(TextLineTest.cmap(new int[][] { { 0x1F600, EMOJI } }),
                VariationSequencesTest.subtable(new Selector(0xE0100, null, new int[][] { { 0x1F600, BOX } }))));
        other.put("COLR", ColrTableTest.table(0, new int[][] { { WIDE, 0, 1 } }, new int[][] { { BOX, 0 } }));
        other.put("CPAL", CpalTableTest.table(0, 1, new int[] { 0 }, 0xFFFF0000));
        ScaledFont font = font(primary);
        FontFallback fallback = FontFallback.of(FontFaceTest.face(other));
        Substitutions all = Substitutions.STANDARD.withLowercaseSmallCaps(true);
        TextLine line = TextLine.layOut(
                font, fallback, "j" + GRIN + SUPPLEMENTARY_SELECTOR + "j" + GRIN, Kerning.NONE, all);
        // The hook after it is in another font, so there is no ligature.
        assertGlyphs(line, new Expected("0-1", HOOK, 0), new Expected("1-5", BOX, 0), new Expected("1-5", WIDE, 6),
                new Expected("5-6", HOOK, 0), new Expected("6-8", EMOJI, 0));
        assertEquals(List.of(List.of(0, 1), List.of(1, 3), List.of(3, 4), List.of(4, 5)),
                line.runs().stream().map(run -> List.of(run.start(), run.end())).toList());
        assertEquals(Optional.of(new Variation(0xE0100, Support.ALTERNATE)), line.glyphs().get(2).variation());
        assertFalse(line.glyphs().get(1).colorGlyph().isColored());
        assertTrue(line.glyphs().get(2).colorGlyph().isColored());
    }

    @Test
    void textPresentationAppliesToAllParts() throws FontFormatException {
        Map<String, byte[]> tables = tables(expansions());
        tables.put("COLR", ColrTableTest.table(0, new int[][] { { BOX, 0, 1 }, { WIDE, 0, 1 } },
                new int[][] { { BOX, 0 } }));
        tables.put("CPAL", CpalTableTest.table(0, 1, new int[] { 0 }, 0xFFFF0000));
        for (String text : new String[] { "b", "b" + TEXT_SELECTOR }) {
            List<LineGlyph> glyphs = TextLine.layOut(font(tables), text, Kerning.NONE,
                    Substitutions.NONE.withLowercaseSmallCaps(true)).glyphs();
            assertEquals(2, glyphs.size());
            for (LineGlyph glyph : glyphs) {
                assertEquals(text.length() == 2, glyph.isText());
                assertEquals(text.length() == 1, glyph.colorGlyph().isColored());
            }
        }
    }

    @Test
    void fallbackRunsShareTheExtraSpaceForExpansions() throws FontFormatException {
        // Alternating fonts can create as many runs as there are characters. A fresh allowance for every
        // run would let even a short line grow by a factor of thousands.
        int[] many = new int[3001];
        Arrays.fill(many, WIDE);
        many[0] = BOX;
        byte[] expand = gsub(lookup(2, 0, MultipleSubstitutionTest.sequences(many, new int[] { HOOK, BOX, WIDE })));
        Map<String, byte[]> primary = tables(expand);
        primary.put("cmap", TextLineTest.cmap(new int[][] { { 'b', BOX }, { 'j', HOOK } }));
        Map<String, byte[]> fallback = tables(expand);
        fallback.put("cmap", TextLineTest.cmap(new int[][] { { 'B', BOX } }));
        List<ResolvedRun> runs = ResolvedRun.resolve(FontFaceTest.face(primary).defaultInstance(),
                FontFallback.of(FontFaceTest.face(fallback)), "bBj", Substitutions.STANDARD, "latn", "dflt");
        assertEquals(List.of(3000, 1, 2), runs.stream().map(run -> run.glyphs().size()).toList());
        assertEquals(List.of(false, true, false), runs.stream().map(ResolvedRun::substitutionLimitReached).toList());
        assertTrue(runs.get(1).effectiveFeatures().isEmpty());
        assertEquals(BOX, runs.get(1).glyphs().getFirst().glyphId());
    }

    @Test
    void excessiveExpansionsLeaveTheRunUnchanged() throws FontFormatException {
        byte[] twice = lookup(2, 0, MultipleSubstitutionTest.sequences(new int[] { BOX, BOX, BOX }));
        byte[][] lookups = new byte[20][];
        Arrays.fill(lookups, twice);
        lookups[0] = lookup(1, 0, singles(HOOK, WIDE));
        TextLine line = layOut(font(tables(gsub(lookups))), "jb");
        assertGlyphs(line, new Expected("0-1", HOOK, 0), new Expected("1-2", BOX, 3));
        assertTrue(line.runs().getFirst().substitutionLimitReached());
        assertEquals(Substitutions.NONE, line.runs().getFirst().substitutions());
        assertTrue(line.glyphs().stream().noneMatch(LineGlyph::isSubstituted));
    }

    /**
     * One glyph of a line.
     *
     * @param characters start and end of the characters in the text
     */
    private record Expected(String characters, int glyphId, long x) {}

    private static void assertGlyphs(TextLine line, Expected... expected) {
        assertEquals(Arrays.asList(expected), line.glyphs().stream()
                .map(glyph -> new Expected(characters(glyph), glyph.glyphId(), glyph.x())).toList());
    }

    private static String characters(LineGlyph glyph) {
        return String.join(" ", glyph.characters().stream()
                .map(character -> character.textIndex() + "-" + character.textEnd()).toList());
    }

    private static TextLine layOut(ScaledFont font, String text) throws FontFormatException {
        return TextLine.layOut(font, text, Kerning.NONE, Substitutions.STANDARD);
    }

    /** Returns the tables of the test font, where glyph 4 is a mark. The substitutions can be null. */
    private static Map<String, byte[]> tables(byte[] gsub) {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GDEF", CoverageTableTest.words(1, 0, 12, 0, 0, 0, 1, MARK, 1, GdefTable.MARK));
        if (gsub != null) {
            tables.put("GSUB", gsub);
        }
        return tables;
    }

    private static ScaledFont font(Map<String, byte[]> tables) throws FontFormatException {
        return new ScaledFont(FontFaceTest.face(tables), 16);
    }
}
