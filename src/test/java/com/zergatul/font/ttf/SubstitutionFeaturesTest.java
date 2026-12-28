package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.LayoutTable.Lookup;
import com.zergatul.font.ttf.Substitutions.FigureSpacing;
import com.zergatul.font.ttf.Substitutions.FigureStyle;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static com.zergatul.font.ttf.ContextualSubstitutionTest.action;
import static com.zergatul.font.ttf.ContextualSubstitutionTest.chain;
import static com.zergatul.font.ttf.ContextualSubstitutionTest.context;
import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GsubSubstitutionTest.*;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** Selection of optional features, and the alternates that some of them use. */
class SubstitutionFeaturesTest {

    private static final int SINGLE = 1;
    private static final int ALTERNATE = 3;
    private static final int LIGATURE = 4;
    private static final int CONTEXT = 5;
    private static final int CHAINED = 6;
    private static final int EXTENSION = 7;

    private static final Substitutions TABULAR = Substitutions.NONE.with(FigureSpacing.TABULAR);
    private static final Substitutions DISCRETIONARY = Substitutions.NONE.withDiscretionaryLigatures(true);

    // Configuration

    @Test
    void namesTheSelectedFeatures() {
        assertEquals(List.of(), Substitutions.NONE.features());
        assertEquals(List.of("liga"), Substitutions.STANDARD.features());
        assertEquals(new Substitutions(true, false, FigureSpacing.DEFAULT, FigureStyle.DEFAULT),
                Substitutions.STANDARD);
        assertEquals(List.of("liga", "dlig", "tnum", "onum"), new Substitutions(
                true, true, FigureSpacing.TABULAR, FigureStyle.OLD_STYLE).features());
        assertEquals(List.of("pnum", "lnum"), Substitutions.NONE
                .with(FigureSpacing.PROPORTIONAL).with(FigureStyle.LINING).features());
        assertThrows(NullPointerException.class, () -> new Substitutions(true, true, null, FigureStyle.DEFAULT));
        assertThrows(NullPointerException.class, () -> new Substitutions(true, true, FigureSpacing.DEFAULT, null));
    }

    @Test
    void choicesReplaceOnlyTheirOwnPart() {
        Substitutions all = Substitutions.STANDARD.withDiscretionaryLigatures(true)
                .with(FigureSpacing.TABULAR).with(FigureStyle.LINING);
        assertEquals(List.of("liga", "dlig", "pnum", "lnum"), all.with(FigureSpacing.PROPORTIONAL).features());
        assertEquals(List.of("liga", "dlig", "tnum", "onum"), all.with(FigureStyle.OLD_STYLE).features());
        assertEquals(List.of("dlig", "tnum", "lnum"), all.withStandardLigatures(false).features());
        // Without any choice, it is the same as if there had never been one.
        assertEquals(Substitutions.NONE, all.withStandardLigatures(false).withDiscretionaryLigatures(false)
                .with(FigureSpacing.DEFAULT).with(FigureStyle.DEFAULT));
        assertEquals(Substitutions.STANDARD, TABULAR.withStandardLigatures(true).with(FigureSpacing.DEFAULT));
    }

    @Test
    void smallCapsAreIndependentChoices() {
        assertEquals(List.of("smcp"), Substitutions.NONE.withLowercaseSmallCaps(true).features());
        assertEquals(List.of("c2sc"), Substitutions.NONE.withUppercaseSmallCaps(true).features());
        Substitutions all = new Substitutions(true, true, FigureSpacing.TABULAR, FigureStyle.LINING, true, true);
        assertEquals(List.of("liga", "dlig", "tnum", "lnum", "smcp", "c2sc"), all.features());
        assertEquals(all, new Substitutions(true, true, FigureSpacing.TABULAR, FigureStyle.LINING)
                .withUppercaseSmallCaps(true).withLowercaseSmallCaps(true));
        // The other choices keep them, and the other way around.
        assertEquals(List.of("onum", "smcp", "c2sc"), all.withStandardLigatures(false)
                .withDiscretionaryLigatures(false).with(FigureSpacing.DEFAULT).with(FigureStyle.OLD_STYLE).features());
        assertEquals(List.of("liga", "dlig", "tnum", "lnum", "c2sc"), all.withLowercaseSmallCaps(false).features());
        assertEquals(List.of("liga", "dlig", "tnum", "lnum", "smcp"), all.withUppercaseSmallCaps(false).features());
        // They are not a part of the constants.
        for (Substitutions constant : List.of(Substitutions.NONE, Substitutions.STANDARD)) {
            assertFalse(constant.lowercaseSmallCaps() || constant.uppercaseSmallCaps());
        }
    }

    /** Here 1 and 2 are lowercase letters, 3 and 4 the capital ones, and 11 and 12 their small capitals. */
    @Test
    void smallCapsReplaceTheirOwnLetters() throws FontFormatException {
        byte[] gsub = table(list(script("latn", langSys(NONE, 0, 1, 2))),
                list(tagged("c2sc", feature(2)), tagged("liga", feature(1)), tagged("smcp", feature(0, 3))),
                offsets(lookup(2, 0, MultipleSubstitutionTest.sequences(new int[] { 9, 11, 11 })),
                        lookup(LIGATURE, 0, ligatures(new int[] { 9, 1, 2 }, new int[] { 9, 11, 12 })),
                        lookup(SINGLE, 0, singles(3, 11, 4, 12)), lookup(SINGLE, 0, singles(1, 11, 2, 12))));
        Substitutions lowercase = Substitutions.NONE.withLowercaseSmallCaps(true);
        Substitutions uppercase = Substitutions.NONE.withUppercaseSmallCaps(true);
        int[] text = { 1, 2, 3, 4, 9 };
        assertResult("11[0] 12[1] 3[2] 4[3] 11[4] 11[4]", select(gsub, lowercase), text);
        assertResult("1[0] 2[1] 11[2] 12[3] 9[4]", select(gsub, uppercase), text);
        assertResult("11[0] 12[1] 11[2] 12[3] 11[4] 11[4]",
                select(gsub, lowercase.withUppercaseSmallCaps(true)), text);
        // The order of the font decides what happens first.
        assertResult("9[0 1] 3[2] 4[3] 11[4] 11[4]", select(gsub, lowercase.withStandardLigatures(true)), text);
        assertEquals(List.of("smcp"), select(gsub, lowercase).features());
        assertEffective(List.of(), select(gsub, lowercase), 3, 4);
        assertEffective(List.of("smcp"), select(gsub, lowercase), 3, 9);
    }

    static List<Substitutions> allSubstitutions() {
        List<Substitutions> all = new ArrayList<>();
        for (int ligatures = 0; ligatures < 4; ligatures++) {
            for (FigureSpacing spacing : FigureSpacing.values()) {
                for (FigureStyle style : FigureStyle.values()) {
                    all.add(new Substitutions((ligatures & 1) != 0, (ligatures & 2) != 0, spacing, style));
                }
            }
        }
        return all;
    }

    // Features

    @Test
    void noSelectionsSkipEvenTheLanguageSystem() throws FontFormatException {
        // The required feature index is invalid. Turning the last option off must bypass GSUB entirely.
        byte[] gsub = table(list(script("latn", langSys(1))), list(tagged("liga", feature())), offsets());
        assertThrows(FontFormatException.class, () -> trySelect(gsub, Substitutions.STANDARD));
        assertEquals(Optional.empty(), trySelect(gsub, Substitutions.STANDARD.withStandardLigatures(false)));
    }

    /**
     * The digits are 10 + style + 2 * spacing, where 1 stands for old-style and tabular. As in real fonts, each feature
     * covers the results of the others, so the font works for every combination.
     */
    @Test
    void combinesTheFeaturesIndependently() throws FontFormatException {
        byte[] gsub = table(list(script("latn", langSys(7, 0, 1, 2, 3, 4, 5, 6))),
                list(tagged("dlig", feature(5)), tagged("liga", feature(4)), tagged("lnum", feature(3)),
                        tagged("onum", feature(0)), tagged("pnum", feature(2)), tagged("rlig", feature(6)),
                        tagged("tnum", feature(1)), tagged("ccmp", feature(7))),
                offsets(lookup(SINGLE, 0, singles(10, 11, 12, 13)), lookup(SINGLE, 0, singles(10, 12, 11, 13)),
                        lookup(ALTERNATE, 0, alternates(new int[] { 12, 10 }, new int[] { 13, 11, 12 })),
                        lookup(SINGLE, 0, singles(11, 10, 13, 12)),
                        lookup(LIGATURE, 0, ligatures(new int[] { 20, 1, 2 })),
                        lookup(LIGATURE, 0, ligatures(new int[] { 21, 1, 3 })),
                        lookup(SINGLE, 0, singles(5, 6)), lookup(SINGLE, 0, singles(7, 8))));
        assertEquals(36, allSubstitutions().stream().distinct().count());
        for (Substitutions requested : allSubstitutions()) {
            Optional<GsubSubstitution> substitution = trySelect(gsub, requested);
            if (requested.equals(Substitutions.NONE)) {
                assertEquals(Optional.empty(), substitution);
                continue;
            }
            StringBuilder expected = new StringBuilder();
            for (int digit = 0; digit < 4; digit++) {
                int style = requested.figureStyle() == FigureStyle.DEFAULT
                        ? digit & 1 : requested.figureStyle() == FigureStyle.OLD_STYLE ? 1 : 0;
                int spacing = requested.figureSpacing() == FigureSpacing.DEFAULT
                        ? digit >> 1 : requested.figureSpacing() == FigureSpacing.TABULAR ? 1 : 0;
                expected.append(10 + style + 2 * spacing).append("[").append(digit).append("] ");
            }
            expected.append(requested.standardLigatures() ? "20[4 5] " : "1[4] 2[5] ");
            expected.append(requested.discretionaryLigatures() ? "21[6 7] " : "1[6] 3[7] ");
            expected.append("6[8] 8[9]"); // The features that are always on do not depend on the choices.
            assertResult(expected.toString(), substitution.orElseThrow(), 10, 11, 12, 13, 1, 2, 1, 3, 5, 7);
            assertEquals(requested.features(), substitution.get().features());
        }
    }

    @Test
    void sharedLookupsApplyOnceInTheOrderOfTheFont() throws FontFormatException {
        // Any other order, or the first lookup applied twice, would give another result.
        byte[] gsub = table(list(script("latn", langSys(NONE, 0, 1, 2, 3))),
                list(tagged("tnum", feature(3, 0)), tagged("onum", feature(1, 0)), tagged("liga", feature(2, 0)),
                        tagged("dlig", feature(0))),
                offsets(lookup(SINGLE, 0, singles(1, 2, 2, 3)), lookup(SINGLE, 0, singles(2, 4)),
                        lookup(SINGLE, 0, singles(4, 5)), lookup(SINGLE, 0, singles(4, 7, 5, 6))));
        Substitutions all = new Substitutions(true, true, FigureSpacing.TABULAR, FigureStyle.OLD_STYLE);
        assertResult("6[0]", select(gsub, all), 1);
        assertResult("7[0]", select(gsub, all.withStandardLigatures(false)), 1);
        assertResult("4[0]", select(gsub, Substitutions.NONE.with(FigureStyle.OLD_STYLE)), 1);
        assertResult("2[0]", select(gsub, DISCRETIONARY), 1);
    }

    @Test
    void missingFeaturesDoNotAffectTheOthers() throws FontFormatException {
        byte[] garbage = words(0xFFFF, 0xFFFF);
        byte[] gsub = table(list(script("latn", langSys(NONE, 0, 1, 2, 4))),
                list(tagged("dlig", feature(0)), tagged("liga", feature(1)), tagged("lnum", feature()),
                        tagged("pnum", feature(2)), tagged("tnum", feature(0, 2))),
                offsets(lookup(8, 0, garbage), lookup(SINGLE, 0, singles(1, 2)), lookup(SINGLE, 0, singles(3, 4))));
        GsubSubstitution all = select(gsub, new Substitutions(
                true, true, FigureSpacing.TABULAR, FigureStyle.LINING));
        // dlig has only an unsupported lookup, lnum none at all, and tnum at least one that is supported.
        assertEquals(List.of("liga", "tnum"), all.features());
        assertResult("2[0] 4[1]", all, 1, 3);
        // The language system does not list pnum, and there is no onum.
        assertEquals(List.of("liga"), select(gsub, Substitutions.STANDARD
                .with(FigureSpacing.PROPORTIONAL).with(FigureStyle.OLD_STYLE)).features());
        assertEquals(Optional.empty(), trySelect(gsub, DISCRETIONARY));
        assertEquals(Optional.empty(), trySelect(gsub, Substitutions.NONE.with(FigureStyle.OLD_STYLE)));
    }

    @Test
    void lookupsOfOtherFeaturesAreNotRead() throws FontFormatException {
        byte[] gsub = table(list(script("latn", langSys(NONE, 0, 1))),
                list(tagged("liga", feature(0)), tagged("tnum", feature(1))),
                offsets(lookup(LIGATURE, 0, words(9)), lookup(SINGLE, 0, singles(1, 2))));
        assertResult("2[0]", select(gsub, TABULAR), 1);
        // As before, a malformed part that is needed rejects everything.
        assertThrows(FontFormatException.class, () -> trySelect(gsub, TABULAR.withStandardLigatures(true)));
    }

    @Test
    void reportsWhichFeaturesChangedAnything() throws FontFormatException {
        byte[] gsub = table(list(script("latn", langSys(3, 0, 1, 2))),
                list(tagged("dlig", feature(1, 2)), tagged("liga", feature(1)), tagged("tnum", feature(3)),
                        tagged("ccmp", feature(0))),
                offsets(lookup(SINGLE, 0, singles(9, 10)), lookup(LIGATURE, 0, ligatures(new int[] { 20, 1, 2 })),
                        lookup(CONTEXT, 0, context(new int[][] { { 3 } }, action(0, 4))),
                        lookup(SINGLE, 0, singles(5, 6, 7, 7)), lookup(SINGLE, 0, singles(3, 4))));
        GsubSubstitution substitution = select(
                gsub, TABULAR.withStandardLigatures(true).withDiscretionaryLigatures(true));
        assertEffective(List.of(), substitution);
        assertEffective(List.of(), substitution, 9); // changed, but only by the required feature
        assertEffective(List.of(), substitution, 7); // replaced by itself
        assertEffective(List.of("tnum"), substitution, 7, 5);
        assertEffective(List.of("dlig"), substitution, 3); // by a nested lookup
        assertEffective(List.of("liga", "dlig"), substitution, 1, 2); // shared by both
        assertEffective(List.of("liga", "dlig", "tnum"), substitution, 5, 1, 2);
    }

    private static void assertEffective(List<String> expected, GsubSubstitution substitution, int... glyphIds) {
        List<String> actual = new ArrayList<>();
        assertEquals(substitution.apply(glyphs(glyphIds)), substitution.apply(glyphs(glyphIds), actual::add));
        assertEquals(expected, actual);
    }

    @Test
    void reportsNothingIfTheRunIsGivenUp() throws FontFormatException {
        GsubSubstitution substitution = read(gsub(lookup(SINGLE, 0, singles(1, 2)),
                lookup(CONTEXT, 0, context(new int[][] { { 2 } }, action(0, 1)))));
        assertEquals(Optional.empty(), substitution.apply(glyphs(1), _ -> fail()));
    }

    // Alternates

    @Test
    void usesTheFirstAlternate() throws FontFormatException {
        byte[] alternates = alternates(new int[] { 1, 11, 12, 13 }, new int[] { 3, 13 }, new int[] { 4, 4, 5 });
        for (byte[] lookup : new byte[][] {
                lookup(ALTERNATE, 0, alternates), lookup(EXTENSION, 0, extension(ALTERNATE, alternates)) }) {
            assertResult("11[0] 2[1] 13[2] 4[3] 11[4]", read(gsub(lookup)), 1, 2, 3, 4, 1);
            assertResult("", read(gsub(lookup)));
        }
    }

    @Test
    void emptyAlternatesDoNotMatch() throws FontFormatException {
        byte[] empty = alternates(new int[] { 1 }, new int[] { 2, 12 });
        assertResult("1[0] 12[1]", read(gsub(lookup(ALTERNATE, 0, empty))), 1, 2);
        assertResult("21[0] 12[1]", read(gsub(
                lookup(ALTERNATE, 0, empty, alternates(new int[] { 1, 21 }, new int[] { 2, 22 })))), 1, 2);
    }

    @Test
    void alternatesFollowTheLookupFlags() throws FontFormatException {
        byte[] alternates = alternates(new int[] { 1, 11 }, new int[] { 5, 15 }); // 5 is a mark
        assertResult("11[0] 5[1]", readWithClasses(gsub(lookup(ALTERNATE, Lookup.IGNORE_MARKS, alternates))), 1, 5);
        assertResult("11[0] 15[1]", readWithClasses(gsub(lookup(ALTERNATE, 0, alternates))), 1, 5);
    }

    @Test
    void contextsCanUseAlternates() throws FontFormatException {
        for (byte[] nested : new byte[][] {
                lookup(ALTERNATE, 0, alternates(new int[] { 1, 11, 12 })),
                lookup(EXTENSION, 0, extension(ALTERNATE, alternates(new int[] { 1, 11, 12 }))) }) {
            GsubSubstitution substitution = read(gsubWithNested(1, lookup(CHAINED, 0,
                    chain(new int[0][], new int[][] { { 1 } }, new int[][] { { 2 } }, action(0, 1))), nested));
            assertResult("1[0] 11[1] 2[2] 1[3]", substitution, 1, 1, 2, 1);
        }
    }

    @Test
    void rejectsMalformedAlternates() throws FontFormatException {
        assertInvalidAlternates("unsupported alternate substitution format 2", words(2, 6, 0, 1, 0));
        assertInvalidAlternates("offset 4 of coverage points into the header", words(1, 4, 0, 1, 0));
        assertInvalidAlternates("offset 6 of alternate set 0 points into the header", words(1, 8, 1, 6, 1, 1, 1));
        assertInvalidAlternates("2 glyphs are covered, but there are only 1 alternate sets",
                words(1, 8, 1, 16, 1, 2, 1, 2, 1, 5));
        assertInvalidAlternates("glyph 1000 does not exist, glyph count is 1000",
                alternates(new int[] { 1, NUM_GLYPHS }));
        // Only the first one is used. It does not matter which others there are, as long as the table has them.
        assertResult("5[0]", read(gsub(lookup(ALTERNATE, 0, alternates(new int[] { 1, 5, 0xFFFF })))), 1);

        byte[] data = gsub(lookup(ALTERNATE, 0, alternates(new int[] { 1, 5, 6 }, new int[] { 2, 7, 8, 9 })));
        read(data);
        for (int length = 0; length < data.length; length++) {
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
        }
    }

    private static void assertInvalidAlternates(String message, byte[] subtable) {
        String actual = assertThrows(FontFormatException.class,
                () -> read(gsub(lookup(ALTERNATE, 0, subtable)))).getMessage();
        assertTrue(actual.contains(message), actual);
    }

    @Test
    void limitsSharedAlternates() {
        // All glyphs share the same set, and all subtables the same data.
        int count = 2000;
        byte[] coverage = coverage(IntStream.range(0, count).toArray());
        int[] offsets = new int[count];
        Arrays.fill(offsets, 6 + 2 * count + coverage.length);
        byte[] subtable = new Data().int16(1).int16(6 + 2 * count).int16(count).bytes(words(offsets))
                .bytes(coverage).bytes(words(1, 5)).toArray();
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertResult("5[0]", read(sharedSubtable(ALTERNATE, 100, subtable)), 1);
            assertError("GSUB selection has more than 4194304 bytes",
                    () -> read(sharedSubtable(ALTERNATE, 1000, subtable)));
        });
    }

    // Helpers

    /** Creates a subtable from ascending glyphs, each followed by its alternates. */
    static byte[] alternates(int[]... sets) {
        byte[] coverage = coverage(Arrays.stream(sets).mapToInt(set -> set[0]).toArray());
        int offset = 6 + 2 * sets.length;
        Data table = new Data().int16(1).int16(offset).int16(sets.length);
        Data data = new Data().bytes(coverage);
        offset += coverage.length;
        for (int[] set : sets) {
            table.int16(offset);
            data.int16(set.length - 1).bytes(words(Arrays.copyOfRange(set, 1, set.length)));
            offset += 2 * set.length;
        }
        return table.bytes(data.toArray()).toArray();
    }

    private static GsubSubstitution select(byte[] gsub, Substitutions requested) throws FontFormatException {
        return trySelect(gsub, requested).orElseThrow();
    }

    private static Optional<GsubSubstitution> trySelect(byte[] gsub, Substitutions requested)
            throws FontFormatException {
        return GsubSubstitution.read(LayoutTable.read(new FontReader(gsub)), Optional.empty(), NUM_GLYPHS,
                "latn", "dflt", requested);
    }
}
