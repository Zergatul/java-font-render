package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TextLine.LineGlyph;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.zergatul.font.ttf.GsubSubstitutionTest.glyphs;
import static com.zergatul.font.ttf.GsubSubstitutionTest.gsub;
import static com.zergatul.font.ttf.GsubSubstitutionTest.ligatures;
import static com.zergatul.font.ttf.GsubSubstitutionTest.read;
import static com.zergatul.font.ttf.GsubSubstitutionTest.singles;
import static com.zergatul.font.ttf.LayoutTableTest.lookup;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Shortcuts for the most common lines, which have a single font and whose glyphs hardly change. They must not make any
 * difference, also next to text that needs more.
 */
class CommonTextTest {

    private static final LayoutSettings EVERYTHING =
            new LayoutSettings(Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.GPOS_STACKED);

    // Substitutions

    @Test
    void unchangedRunsKeepTheirGlyphs() throws FontFormatException {
        GsubSubstitution substitution = read(gsub(
                lookup(1, 0, singles(5, 5, 7, 8)), lookup(4, 0, ligatures(new int[] { 9, 1, 2 }))));
        List<SubstitutedGlyph> text = List.copyOf(glyphs(1, 1, 5, 3, 2));
        GsubSubstitution.ExpansionBudget budget = new GsubSubstitution.ExpansionBudget();
        // Replacing a glyph by itself is not a change either.
        assertSame(text, substitution.apply(text, _ -> fail(), budget).orElseThrow());
        assertEquals(GsubSubstitution.MIN_ADDITIONS, budget.additions);
        assertEquals(GsubSubstitution.MIN_SOURCES, budget.sources);

        List<SubstitutedGlyph> modifiable = new ArrayList<>(text);
        List<SubstitutedGlyph> result = substitution.apply(modifiable).orElseThrow();
        modifiable.clear();
        assertEquals(text, result);
        assertThrows(UnsupportedOperationException.class, result::clear);
        assertEquals(List.of(), substitution.apply(List.of()).orElseThrow());
    }

    @Test
    void unchangedGlyphsKeepTheirOwnCharacters() throws FontFormatException {
        GsubSubstitution substitution = read(gsub(lookup(1, 0, singles(7, 8))));
        List<SubstitutedGlyph> text = glyphs(1);
        List<ResolvedGlyph> characters = new ArrayList<>(text.getFirst().characters());
        var result = substitution.apply(List.of(new SubstitutedGlyph(1, characters))).orElseThrow();
        characters.clear();
        assertEquals(text, result);
        assertThrows(UnsupportedOperationException.class, () -> result.getFirst().characters().clear());
    }

    /** The relations only belong to the lookups that made them. */
    @Test
    void earlierRelationsAreDroppedWithoutAnyChange() throws FontFormatException {
        GsubSubstitution substitution = read(gsub(lookup(1, 0, singles(7, 8))));
        List<ResolvedGlyph> characters = List.of(glyphs(1).getFirst().characters().getFirst());
        List<SubstitutedGlyph> text = List.of(
                new SubstitutedGlyph(3, characters, true, new LigaturePart(1, 0)),
                new SubstitutedGlyph(4, characters, true, new LigaturePart(1, 0)));
        assertEquals(text.stream().map(glyph -> new SubstitutedGlyph(glyph.glyphId(), characters)).toList(),
                substitution.apply(text).orElseThrow());
    }

    /** Every ligature keeps the marks that it skipped, also after many others. */
    @Test
    void manyLigaturesKeepTheirMarks() throws FontFormatException {
        GsubSubstitution substitution = GsubSubstitutionTest.readWithClasses(
                gsub(lookup(4, LayoutTable.Lookup.IGNORE_MARKS, ligatures(new int[] { 9, 1, 2 }))));
        int mark = 5; // see GposKerningTest.gdef()
        int[] text = new int[3 * 50];
        for (int i = 0; i < text.length; i += 3) {
            text[i] = 1;
            text[i + 1] = mark;
            text[i + 2] = 2;
        }
        List<SubstitutedGlyph> result = substitution.apply(glyphs(text)).orElseThrow();
        assertEquals(2 * 50, result.size());
        for (int i = 0; i < 50; i++) {
            assertEquals(new LigaturePart(i + 1, 0), result.get(2 * i).ligaturePart());
            assertEquals(2, result.get(2 * i).characters().size());
            assertEquals(new LigaturePart(i + 1, 1), result.get(2 * i + 1).ligaturePart());
        }
    }

    // Fonts

    @Test
    void customSelectionIsRememberedEvenForCharactersInThePrimaryFont() throws FontFormatException {
        FontFace primary = FontFaceTest.face(TextLineTest.tables());
        FontFace other = FontFaceTest.face(TextLineTest.tables());
        List<Integer> requests = new ArrayList<>();
        FontFallback fallback = new FontFallback() {
            @Override
            public Iterable<FontFace> candidates(int codePoint) {
                return List.of(other);
            }

            @Override
            public FontFace select(FontFace face, int codePoint) {
                requests.add(codePoint);
                return codePoint == 'b' && requests.size() == 1 ? other : face;
            }
        };
        List<ResolvedGlyph> glyphs = ResolvedGlyph.resolve(primary, fallback, "bjjb");
        assertEquals(List.of((int) 'b', (int) 'j'), requests);
        assertEquals(List.of(other, primary, primary, other), glyphs.stream().map(ResolvedGlyph::face).toList());
    }

    /** "b", "j" and U+1F600 are in the primary font, but none of its sequences. */
    @Test
    void charactersOfThePrimaryFontNextToOthers() throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'h', 1 } }));
        FontFace other = FontFaceTest.face(tables);
        FontFace primary = FontFaceTest.face(TextLineTest.tables());
        String text = "b\uFE0Fbh\uD83D\uDE00hb\uFE0F\uFE0Fj?\uD83D?";
        for (FallbackStrategy strategy : FallbackStrategy.values()) {
            List<String> requests = new ArrayList<>();
            FontFallback fallback = codePoint -> {
                requests.add(Character.toString(codePoint));
                return List.of(other);
            };
            TextLine line = TextLine.layOut(new ScaledFont(primary, 16), fallback.with(strategy), text, EVERYTHING,
                    PairAdjustment.NO_TRACE, new LayoutPlanCache(2), Optional.empty());
            assertEquals(List.of("b", "h", "?"), requests); // "b" only because of its selector
            assertEquals(List.of(0, 2, 3, 4, 6, 7, 10, 11, 12, 13),
                    line.glyphs().stream().map(LineGlyph::textIndex).toList());
            assertEquals(List.of(1, 1, 1, 9, 1, 1, 2, 0, 0, 0),
                    line.glyphs().stream().map(LineGlyph::glyphId).toList());
            assertEquals(List.of(0, 5), line.glyphs().stream().filter(glyph -> glyph.variation().isPresent())
                    .map(line.glyphs()::indexOf).toList());
            assertEquals(List.of(2, 4), line.glyphs().stream().filter(glyph -> glyph.font().face() == other)
                    .map(line.glyphs()::indexOf).toList());
            assertEquals(5, line.runs().size());
        }
    }

    // Kerning

    /** The first subtable has values for both glyphs, the second one only for the left one. */
    @Test
    void explanationsDoNotAffectTheLine() throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        byte[] both = GposKerningTest.glyphPairs(
                4, 4, GsubSubstitutionTest.coverage(1), CoverageTableTest.words(1, 2, -3, 2));
        tables.put("GPOS", GposKerningTest.gpos(
                lookup(2, 0, both, GposKerningTest.pairs(1, 1, 0, 2, 1, -1)),
                lookup(2, 0, GposKerningTest.pairs(1, 1, -2))));
        FontFace primary = FontFaceTest.face(tables);
        tables.put("cmap", TextLineTest.cmap(new int[][] { { 'h', 1 }, { 'i', 2 } }));
        FontFallback fallback = FontFallback.of(FontFaceTest.face(tables));
        ScaledFont font = new ScaledFont(primary, 16);

        List<PairAdjustment> trace = new ArrayList<>();
        LayoutPlanCache plans = new LayoutPlanCache(2);
        String text = "bjbbhihh";
        TextLine traced = TextLine.layOut(font, fallback, text, EVERYTHING, trace::add, plans, Optional.empty());
        TextLine plain = TextLine.layOut(
                font, fallback, text, EVERYTHING, PairAdjustment.NO_TRACE, plans, Optional.empty());
        assertEquals(List.of(-3, 2, -2, 0, -3, 2, -2, 0), traced.glyphs().stream().map(LineGlyph::kerning).toList());
        assertEquals(traced.glyphs().stream().map(LineGlyph::kerning).toList(),
                plain.glyphs().stream().map(LineGlyph::kerning).toList());
        assertEquals(traced.glyphs().stream().map(LineGlyph::x).toList(),
                plain.glyphs().stream().map(LineGlyph::x).toList());
        assertEquals(traced.advanceWidth(), plain.advanceWidth());
        // Indices are those of the line, and pairs without an effect are listed as well.
        assertEquals(List.of("0-1 -3 2", "2-3 0 none", "2-3 -2 none", "4-5 -3 2", "6-7 0 none", "6-7 -2 none"),
                trace.stream().map(pair -> pair.left() + "-" + pair.right() + " " + pair.leftValue().xAdvance() + " "
                        + pair.rightValue().map(value -> "" + value.xAdvance()).orElse("none")).toList());
    }

    @Test
    void legacyPairsWithZeroValuesAreExplained() throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, 1, 1, 0, 1, 2, -1)));
        List<PairAdjustment> trace = new ArrayList<>();
        TextLine line = TextLine.layOut(new ScaledFont(FontFaceTest.face(tables), 16), "bbj", Kerning.LEGACY,
                "latn", "dflt", trace::add);
        assertEquals(List.of(0, -1, 0), line.glyphs().stream().map(LineGlyph::kerning).toList());
        PairAdjustment.Source source = new PairAdjustment.LegacySource(0, false);
        assertEquals(List.of(
                new PairAdjustment(0, 1, ValueRecord.ZERO, Optional.empty(), source),
                new PairAdjustment(1, 2, new ValueRecord(0, 0, -1), Optional.empty(), source)), trace);
    }

    // Results

    @Test
    void resultsAreUnmodifiable() throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GSUB", gsub(lookup(4, 0, ligatures(new int[] { 6, 1, 2 }))));
        ScaledFont font = new ScaledFont(FontFaceTest.face(tables), 16);
        LayoutPlanCache plans = new LayoutPlanCache(1);
        for (String text : List.of("b", "bb", "bbb", "bjb")) {
            TextLine line = TextLine.layOut(font, text, EVERYTHING, plans, Optional.empty());
            assertThrows(UnsupportedOperationException.class, () -> line.runs().set(0, null));
            assertThrows(UnsupportedOperationException.class, () -> line.glyphs().set(0, null));
            assertThrows(UnsupportedOperationException.class,
                    () -> line.glyphs().getFirst().characters().set(0, null));
            assertThrows(UnsupportedOperationException.class,
                    () -> line.runs().getFirst().positioningFeatures().add("liga"));
            ResolvedRun run = ResolvedRun.resolve(
                    font.instance(), FontFallback.NONE, text, EVERYTHING, plans).getFirst();
            assertThrows(UnsupportedOperationException.class, () -> run.glyphs().set(0, null));
            assertThrows(UnsupportedOperationException.class, () -> run.usableFeatures().clear());
        }
    }
}
