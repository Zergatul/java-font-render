package com.zergatul.font.ttf;

import com.zergatul.font.ttf.Substitutions.FigureSpacing;
import com.zergatul.font.ttf.TextLine.LineGlyph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.GposPositioningTest.features;
import static com.zergatul.font.ttf.GposPositioningTest.shared;
import static com.zergatul.font.ttf.GsubSubstitutionTest.coverage;
import static com.zergatul.font.ttf.GsubSubstitutionTest.delta;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** Lines positioned by the selected features. See {@link SubstitutedTextTest} for the glyphs. */
class PositionedTextTest {

    private static final int BOX = 1;
    private static final int HOOK = 2;
    private static final int WIDE = 6;

    private static final Substitutions SMALL_CAPS = Substitutions.NONE.withLowercaseSmallCaps(true);

    /** Moves the hook by 1, 2 and changes its advance by 10. */
    private static final byte[] MOVED_HOOK = lookup(1, 0, shared(7, coverage(HOOK), 1, 2, 10));

    /** The substitution replaces the box by the hook, which only GPOS moves. */
    @Test
    void positionsFollowTheSubstitutions() throws FontFormatException {
        Map<String, byte[]> tables = tables(features("smcp", new int[] { 0 }, MOVED_HOOK));
        tables.put("GSUB", features("smcp", new int[] { 0 }, lookup(1, 0, delta(1, BOX))));
        TextLine line = layOut(tables, "bf", Kerning.NONE, SMALL_CAPS);
        LineGlyph hook = line.glyphs().getFirst();
        assertEquals(HOOK, hook.glyphId());
        assertTrue(hook.isSubstituted());
        assertEquals(new ValueRecord(1, 2, 10), hook.positioning());
        assertEquals(List.of(3, 0, 1, 2), List.of(
                hook.advanceWidth(), hook.kerning(), hook.xPlacement(), hook.yPlacement()));
        assertEquals(13, hook.advance());
        assertEquals(1, hook.originX());
        assertEquals(13, line.glyphs().getLast().x());
        assertEquals(ValueRecord.ZERO, line.glyphs().getLast().positioning());
        assertEquals(17, line.advanceWidth());

        PlacedTextLine placed = line.place(5, 20, UNRESTRICTED);
        PlacedTextLine.PlacedGlyph first = placed.glyphs().getFirst();
        assertEquals(List.of(5.0, 20.0, 3.0, 0.0, 10.0, 6.0, 18.0, 13.0), List.of(first.x(), first.baselineY(),
                first.advanceWidth(), first.kerning(), first.positioning(), first.originX(), first.originY(),
                first.advance()));
        assertEquals(new PixelBounds(5, 8, 22, 24), placed.logicalBounds());
        // The hook goes from -2, -3 to 2, 6 and the wide box from 0, 0 to 9, 8.
        assertEquals(Optional.of(new PixelBounds(4, 12, 27, 21)), placed.inkBounds());
    }

    /** Each part of an expanded glyph is positioned on its own. */
    @Test
    void positionsAllPartsOfAnExpandedGlyph() throws FontFormatException {
        Map<String, byte[]> tables = tables(features("smcp", new int[] { 0, 1 },
                MOVED_HOOK, lookup(2, 0, pairs(HOOK, HOOK, -4))));
        tables.put("GSUB", features("smcp", new int[] { 0 },
                lookup(2, 0, MultipleSubstitutionTest.sequences(new int[] { BOX, HOOK, HOOK }))));
        TextLine line = layOut(tables, "b", Kerning.NONE, SMALL_CAPS);
        assertEquals(List.of(new ValueRecord(1, 2, 6), new ValueRecord(1, 2, 10)), positioning(line));
        assertTrue(line.glyphs().stream().allMatch(LineGlyph::isExpanded));
        assertEquals(22, line.advanceWidth());
    }

    @Test
    void positionsWithoutAnySubstitutions() throws FontFormatException {
        Map<String, byte[]> tables = tables(features("smcp", new int[] { 0 }, MOVED_HOOK));
        List<Map<String, byte[]>> fonts = new ArrayList<>(List.of(tables));
        for (byte[] gsub : new byte[][] {
                new byte[1], // malformed
                features("liga", new int[] { 0 }, lookup(1, 0, delta(1, BOX))), // another feature
                features("smcp", new int[] { 0 }, lookup(8, 0, new byte[2])) }) { // not supported
            Map<String, byte[]> font = tables(tables.get("GPOS"));
            font.put("GSUB", gsub);
            fonts.add(font);
        }
        for (Map<String, byte[]> font : fonts) {
            TextLine line = layOut(font, "bj", Kerning.NONE, SMALL_CAPS);
            assertEquals(List.of(ValueRecord.ZERO, new ValueRecord(1, 2, 10)), positioning(line));
            TextLine.Run run = line.runs().getFirst();
            assertEquals(Substitutions.NONE, run.substitutions());
            assertEquals(Set.of("smcp"), run.positioningFeatures());
            assertEquals(Set.of("smcp"), run.effectivePositioning());
            assertEquals(Set.of(), layOut(font, "b", Kerning.NONE, SMALL_CAPS).runs().getFirst()
                    .effectivePositioning());
        }
        // The feature has to be selected.
        for (Substitutions other : List.of(Substitutions.NONE, Substitutions.STANDARD,
                Substitutions.NONE.withUppercaseSmallCaps(true))) {
            for (Kerning kerning : Kerning.values()) {
                TextLine line = layOut(tables, "bj", kerning, other);
                assertEquals(List.of(ValueRecord.ZERO, ValueRecord.ZERO), positioning(line));
                assertEquals(9, line.advanceWidth());
                assertEquals(Set.of(), line.runs().getFirst().positioningFeatures());
            }
        }
    }

    /** If substitutions take too long, the original glyphs are kept, but still positioned. */
    @Test
    void positionsRunsThatExceedTheSubstitutionLimit() throws FontFormatException {
        Map<String, byte[]> tables = tables(features("smcp", new int[] { 0 }, MOVED_HOOK));
        int[][] ligatures = new int[GsubSubstitution.MAX_STEPS_PER_GLYPH][];
        Arrays.fill(ligatures, new int[] { WIDE, HOOK, WIDE });
        tables.put("GSUB", features("smcp", new int[] { 0 },
                lookup(4, 0, GsubSubstitutionTest.ligatures(ligatures))));
        TextLine line = layOut(tables, "j", Kerning.NONE, SMALL_CAPS);
        assertTrue(line.runs().getFirst().substitutionLimitReached());
        assertEquals(List.of(new ValueRecord(1, 2, 10)), positioning(line));
    }

    @ParameterizedTest
    @EnumSource
    void featuresAreIndependentOfTheKerning(Kerning requested) throws FontFormatException {
        byte[] scripts = list(script("latn", langSys(NONE, 0, 1)));
        byte[] lookups = offsets(MOVED_HOOK, lookup(2, 0, pairs(HOOK, BOX, -2)), lookup(2, 0, pairs(HOOK, BOX, -1)));
        // Lookup 2 belongs to both features.
        Map<String, byte[]> tables = tables(table(scripts,
                list(tagged("kern", feature(1, 2)), tagged("smcp", feature(0, 2))), lookups));
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, HOOK, BOX, -5)));
        List<PairAdjustment> trace = new ArrayList<>();
        TextLine line = TextLine.layOut(font(tables), FontFallback.NONE, "jb", requested, SMALL_CAPS, "latn", "dflt",
                trace::add);
        LineGlyph hook = line.glyphs().getFirst();
        switch (requested) {
            case NONE -> {
                assertEquals(Kerning.NONE, line.kerning());
                assertEquals(0, hook.kerning());
                assertEquals(new ValueRecord(1, 2, 9), hook.positioning());
                assertEquals(List.of(), trace);
            }
            case LEGACY -> {
                assertEquals(Kerning.LEGACY, line.kerning());
                assertEquals(-5, hook.kerning());
                assertEquals(new ValueRecord(1, 2, 9), hook.positioning());
                assertEquals(1, trace.size());
                assertInstanceOf(PairAdjustment.LegacySource.class, trace.getFirst().source());
            }
            case AUTO, GPOS -> {
                assertEquals(Kerning.GPOS, line.kerning());
                assertEquals(-3, hook.kerning());
                assertEquals(new ValueRecord(1, 2, 10), hook.positioning()); // the shared lookup is kerning now
                assertEquals(2, trace.size());
            }
        }
        assertEquals(List.of(1, 2), List.of(hook.xPlacement(), hook.yPlacement()));
        assertEquals(3 + hook.kerning() + hook.positioning().xAdvance(), hook.advance());
        assertEquals(hook.advance(), line.glyphs().getLast().x());
        assertEquals(Set.of("smcp"), line.runs().getFirst().effectivePositioning());
    }

    @Test
    void featuresDoNotReplaceTheKernTable() throws FontFormatException {
        byte[] unusableKerning = table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("kern", feature(1)), tagged("smcp", feature(0))),
                offsets(MOVED_HOOK, lookup(1, 0, CoverageTableTest.words(9))));
        for (byte[] gpos : new byte[][] { features("smcp", new int[] { 0 }, MOVED_HOOK), unusableKerning }) {
            Map<String, byte[]> tables = tables(gpos);
            tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, HOOK, HOOK, -5)));
            for (Kerning kerning : Kerning.values()) {
                TextLine line = layOut(tables, "jj", kerning, SMALL_CAPS);
                boolean isLegacy = kerning == Kerning.AUTO || kerning == Kerning.LEGACY;
                assertEquals(isLegacy ? Kerning.LEGACY : Kerning.NONE, line.kerning());
                assertEquals(isLegacy ? -5 : 0, line.glyphs().getFirst().kerning());
                assertEquals(List.of(new ValueRecord(1, 2, 10), new ValueRecord(1, 2, 10)), positioning(line));
            }
        }
    }

    @Test
    void placementsOfKerningAndFeaturesAddUp() throws FontFormatException {
        Map<String, byte[]> tables = tables(table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("kern", feature(1)), tagged("smcp", feature(0))),
                offsets(MOVED_HOOK, lookup(2, 0, GposKerningTest.glyphPairs(
                        7, 0, coverage(HOOK), CoverageTableTest.words(1, HOOK, 10, 20, 30))))));
        LineGlyph hook = layOut(tables, "jj", Kerning.GPOS, SMALL_CAPS).glyphs().getFirst();
        assertEquals(List.of(11, 22, 30), List.of(hook.xPlacement(), hook.yPlacement(), hook.kerning()));
        assertEquals(new ValueRecord(1, 2, 10), hook.positioning());
        assertEquals(43, hook.advance());
    }

    /** Every font has its own features and scale, and pairs do not cross the border between two runs. */
    @Test
    void positionsEveryRunWithItsOwnFont() throws FontFormatException {
        FontFace primary = FontFaceTest.face(tables(features("smcp", new int[] { 0, 1 }, MOVED_HOOK,
                lookup(2, 0, pairs(HOOK, HOOK, 100)))));
        Map<String, byte[]> tables = tables(features("tnum", new int[] { 0 }, GposPositioningTest.advances(-3)));
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'h', BOX } }));
        FontFace fallback = FontFaceTest.face(tables);
        TextLine line = TextLine.layOut(new ScaledFont(primary, 32), FontFallback.of(fallback), "jhj", Kerning.AUTO,
                SMALL_CAPS.with(FigureSpacing.TABULAR));
        assertEquals(List.of(new ValueRecord(1, 2, 10), new ValueRecord(0, 0, -3), new ValueRecord(1, 2, 10)),
                positioning(line));
        assertEquals(List.of(Set.of("smcp"), Set.of("tnum"), Set.of("smcp")),
                line.runs().stream().map(TextLine.Run::positioningFeatures).toList());
        assertEquals(List.of(0.0, 26.0, 32.0), line.runs().stream().map(TextLine.Run::x).toList());
        assertEquals(58, line.advanceWidth());
    }

    @Test
    void usesTheScriptAndLanguage() throws FontFormatException {
        Map<String, byte[]> tables = tables(table(
                list(script("latn", langSys(NONE), tagged("DEU ", langSys(NONE, 0)))),
                list(tagged("smcp", feature(0))), offsets(MOVED_HOOK)));
        for (String language : List.of("dflt", "DEU ")) {
            TextLine line = TextLine.layOut(font(tables), FontFallback.NONE, "j", Kerning.NONE, SMALL_CAPS, "latn",
                    language, _ -> {});
            assertEquals(language.equals("dflt") ? 3 : 13, line.advanceWidth());
        }
    }

    // Helpers

    private static Map<String, byte[]> tables(byte[] gpos) {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GPOS", gpos);
        return tables;
    }

    private static ScaledFont font(Map<String, byte[]> tables) throws FontFormatException {
        return new ScaledFont(FontFaceTest.face(tables), 16); // one pixel per unit
    }

    private static TextLine layOut(
            Map<String, byte[]> tables, String text, Kerning kerning, Substitutions substitutions)
            throws FontFormatException {
        return TextLine.layOut(font(tables), text, kerning, substitutions);
    }

    private static List<ValueRecord> positioning(TextLine line) {
        return line.glyphs().stream().map(LineGlyph::positioning).toList();
    }
}
