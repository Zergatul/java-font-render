package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.LayoutTable.Lookup;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GsubSubstitutionTest.*;
import static com.zergatul.font.ttf.LayoutTableTest.lookup;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lookups that apply others in a context. Results are written as in {@link GsubSubstitutionTest}. Its classes apply
 * where they are used: 3 is a base, 4 a ligature, 5 and 6 are marks, and other glyphs have no class.
 */
class ContextualSubstitutionTest {

    private static final int SINGLE = 1;
    private static final int LIGATURE = 4;
    private static final int CONTEXT = 5;
    private static final int CHAINED = 6;
    private static final int EXTENSION = 7;
    private static final int REVERSE_CHAINED_CONTEXT = 8;

    private static final int[][] NOTHING = {};

    // Matching

    @Test
    void appliesNestedLookupsToTheInput() throws FontFormatException {
        for (byte[] context : new byte[][] {
                lookup(CONTEXT, 0, context(glyphs(1, 2), action(1, 1))),
                lookup(CHAINED, 0, chain(NOTHING, glyphs(1, 2), NOTHING, action(1, 1))),
                lookup(EXTENSION, 0, extension(CONTEXT, context(glyphs(1, 2), action(1, 1)))),
                lookup(EXTENSION, 0, extension(CHAINED, chain(NOTHING, glyphs(1, 2), NOTHING, action(1, 1)))) }) {
            GsubSubstitution substitution = read(gsubWithNested(1, context, lookup(SINGLE, 0, singles(1, 11, 2, 12))));
            assertResult("1[0] 12[1]", substitution, 1, 2);
            // The nested lookup has no effect of its own anywhere else.
            assertResult("2[0] 1[1] 1[2] 12[3] 2[4] 1[5]", substitution, 2, 1, 1, 2, 2, 1);
            assertResult("1[0]", substitution, 1);
            assertResult("", substitution);
        }
    }

    @Test
    void checksTheGlyphsOnBothSides() throws FontFormatException {
        // 7 8 before and 9 10 after the input, where the font lists the nearest one first in both directions
        GsubSubstitution substitution = read(gsubWithNested(1,
                lookup(CHAINED, 0, chain(glyphs(8, 7), new int[][] { { 1, 2 } }, glyphs(9, 10), action(0, 1))),
                lookup(SINGLE, 0, singles(1, 11, 2, 12))));
        assertResult("7[0] 8[1] 11[2] 9[3] 10[4]", substitution, 7, 8, 1, 9, 10);
        assertResult("7[0] 8[1] 12[2] 9[3] 10[4]", substitution, 7, 8, 2, 9, 10);
        assertResult("8[0] 7[1] 1[2] 9[3] 10[4]", substitution, 8, 7, 1, 9, 10);
        assertResult("7[0] 8[1] 1[2] 10[3] 9[4]", substitution, 7, 8, 1, 10, 9);
        assertResult("8[0] 1[1] 9[2] 10[3]", substitution, 8, 1, 9, 10);
        assertResult("7[0] 8[1] 1[2] 9[3]", substitution, 7, 8, 1, 9);
    }

    /** Cambria replaces the second f in "ffi" like this, through extensions on both levels. */
    @Test
    void lookaheadIsNotAPartOfTheMatch() throws FontFormatException {
        GsubSubstitution substitution = read(gsubWithNested(1,
                lookup(EXTENSION, 0, extension(CHAINED, chain(NOTHING, glyphs(1), new int[][] { { 1, 2 } },
                        action(0, 1)))),
                lookup(EXTENSION, 0, extension(SINGLE, singles(1, 11)))));
        assertResult("11[0] 11[1] 2[2] 1[3]", substitution, 1, 1, 2, 1);
    }

    @Test
    void contextBeforeIncludesEarlierResults() throws FontFormatException {
        // The first glyph changes at the start only. Every other one depends on the result to the left of it.
        GsubSubstitution substitution = read(gsubWithNested(1,
                lookup(CHAINED, 0, chain(glyphs(11), glyphs(1), NOTHING, action(0, 1)),
                        chain(NOTHING, glyphs(2), NOTHING, action(0, 1))),
                lookup(SINGLE, 0, singles(1, 11, 2, 11))));
        assertResult("1[0] 11[1] 11[2] 11[3] 3[4] 1[5]", substitution, 1, 2, 1, 1, 3, 1);
    }

    @Test
    void inputIsNotMatchedAgain() throws FontFormatException {
        GsubSubstitution substitution = read(gsubWithNested(1,
                lookup(CONTEXT, 0, context(glyphs(1, 1), action(0, 1))), lookup(SINGLE, 0, singles(1, 11))));
        assertResult("11[0] 1[1] 11[2] 1[3] 1[4]", substitution, 1, 1, 1, 1, 1);
    }

    @Test
    void contextWithoutActionsProtectsItsInput() throws FontFormatException {
        byte[] ignore = chain(NOTHING, glyphs(1, 2), glyphs(3));
        byte[] replace = chain(NOTHING, glyphs(1), NOTHING, action(0, 1));
        byte[] nested = lookup(SINGLE, 0, singles(1, 11));
        assertResult("1[0] 2[1] 3[2] 11[3] 2[4]",
                read(gsubWithNested(1, lookup(CHAINED, 0, ignore, replace), nested)), 1, 2, 3, 1, 2);
        assertResult("11[0] 2[1] 3[2]",
                read(gsubWithNested(1, lookup(CHAINED, 0, replace, ignore), nested)), 1, 2, 3);
        // A nested lookup without a match does not make the context fail either.
        byte[] ineffective = chain(NOTHING, glyphs(1), glyphs(2), action(0, 2));
        assertResult("1[0] 2[1] 11[2]", read(gsubWithNested(1, lookup(CHAINED, 0, ineffective, replace), nested,
                lookup(SINGLE, 0, singles(9, 10)))), 1, 2, 1);
        // Other lookups are not affected.
        assertResult("5[0] 2[1] 3[2]", read(gsub(
                lookup(CHAINED, 0, ignore), lookup(SINGLE, 0, singles(1, 5)))), 1, 2, 3);
    }

    @Test
    void lookupsCanBeUsedByAFeatureAndByAContext() throws FontFormatException {
        GsubSubstitution substitution = read(gsub(
                lookup(CONTEXT, 0, context(glyphs(1, 2), action(0, 1))),
                lookup(SINGLE, 0, singles(1, 2, 2, 3))));
        assertResult("3[0] 3[1] 2[2]", substitution, 1, 2, 1);
    }

    // Skipped glyphs

    @Test
    void skipsGlyphsInAllPartsOfTheContext() throws FontFormatException {
        byte[] nested = lookup(SINGLE, 0, singles(1, 11, 2, 12));
        byte[] chain = chain(glyphs(7), glyphs(1, 2), glyphs(8), action(0, 1), action(1, 1));
        int[] text = { 7, 5, 1, 5, 5, 2, 5, 8 };
        assertResult("7[0] 5[1] 11[2] 5[3] 5[4] 12[5] 5[6] 8[7]",
                readWithClasses(gsubWithNested(1, lookup(CHAINED, Lookup.IGNORE_MARKS, chain), nested)), text);
        String unchanged = "7[0] 5[1] 1[2] 5[3] 5[4] 2[5] 5[6] 8[7]";
        assertResult(unchanged, readWithClasses(gsubWithNested(1, lookup(CHAINED, 0, chain), nested)), text);
        assertResult(unchanged,
                read(gsubWithNested(1, lookup(CHAINED, Lookup.IGNORE_MARKS, chain), nested)), text); // no classes
        // The filtering set contains only mark 6.
        byte[] filtered = lookup(CHAINED, Lookup.USE_MARK_FILTERING_SET, 1, chain);
        assertResult("7[0] 5[1] 11[2] 5[3] 5[4] 12[5] 5[6] 8[7]",
                readWithClasses(gsubWithNested(1, filtered, nested)), text);
        assertResult("7[0] 1[1] 6[2] 2[3] 8[4]",
                readWithClasses(gsubWithNested(1, filtered, nested)), 7, 1, 6, 2, 8);
    }

    @Test
    void nestedLookupsUseTheirOwnFilter() throws FontFormatException {
        byte[] context = context(glyphs(1), action(0, 1));
        byte[] ligatures = ligatures(new int[] { 20, 1, 2 }, new int[] { 21, 1, 5 });
        assertResult("20[0 2] 5[1]", readWithClasses(gsubWithNested(1,
                lookup(CONTEXT, 0, context), lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures))), 1, 5, 2);
        assertResult("21[0 1] 2[2]", readWithClasses(gsubWithNested(1,
                lookup(CONTEXT, Lookup.IGNORE_MARKS, context), lookup(LIGATURE, 0, ligatures))), 1, 5, 2);
        // The context has chosen the glyph, even though the nested lookup would skip it. HarfBuzz does the same.
        assertResult("15[0]", readWithClasses(gsubWithNested(1, lookup(CONTEXT, 0, context(glyphs(5), action(0, 1))),
                lookup(SINGLE, Lookup.IGNORE_MARKS, singles(5, 15)))), 5);
    }

    /** The same rule as for ligatures, see {@link GsubSubstitutionTest#marksOfDifferentComponentsAreNotCombined}. */
    @Test
    void marksOfDifferentComponentsAreNotOneInput() throws FontFormatException {
        GsubSubstitution substitution = readWithClasses(gsubWithNested(2,
                lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2 })),
                lookup(CONTEXT, 0, context(glyphs(5, 5), action(1, 2))), lookup(SINGLE, 0, singles(5, 15))));
        assertResult("20[0 2] 5[1] 5[3]", substitution, 1, 5, 2, 5);
        assertResult("20[0 3] 5[1] 15[2]", substitution, 1, 5, 5, 2);
        // They can still be the context of each other.
        assertResult("20[0 2] 5[1] 15[3]", readWithClasses(gsubWithNested(2,
                lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2 })),
                lookup(CHAINED, 0, chain(glyphs(5), glyphs(5), NOTHING, action(0, 2))),
                lookup(SINGLE, 0, singles(5, 15)))), 1, 5, 2, 5);
    }

    // Several actions

    @Test
    void actionsApplyInTheOrderOfTheFont() throws FontFormatException {
        byte[] first = lookup(SINGLE, 0, singles(1, 11, 2, 12));
        byte[] second = lookup(SINGLE, 0, singles(1, 21, 11, 31));
        assertResult("31[0] 12[1]", read(gsubWithNested(1, lookup(CONTEXT, 0, context(glyphs(1, 2),
                action(1, 1), action(0, 1), action(0, 2))), first, second)), 1, 2);
        assertResult("21[0] 2[1]", read(gsubWithNested(1, lookup(CONTEXT, 0, context(glyphs(1, 2),
                action(0, 2), action(0, 1))), first, second)), 1, 2);
    }

    @Test
    void ligaturesShortenTheInputForLaterActions() throws FontFormatException {
        byte[] ligature = lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2 }));
        byte[] single = lookup(SINGLE, 0, singles(2, 12, 3, 13, 5, 15, 7, 17, 20, 30));
        GsubSubstitution substitution = readWithClasses(gsubWithNested(1,
                lookup(CONTEXT, Lookup.IGNORE_MARKS,
                        context(glyphs(1, 2, 3, 7), action(0, 1), action(1, 2), action(3, 2), action(2, 2))),
                ligature, single));
        // The index 1 stands for the glyph after the ligature, and 3 for nothing. The marks do not count.
        assertResult("20[0 1] 13[2] 17[3]", substitution, 1, 2, 3, 7);
        assertResult("20[0 2] 5[1] 5[3] 13[4] 5[5] 17[6] 5[7]", substitution, 1, 5, 2, 5, 3, 5, 7, 5);
        // An earlier action still sees the original glyphs.
        assertResult("1[0] 12[1]", read(gsubWithNested(1,
                lookup(CONTEXT, 0, context(glyphs(1, 2), action(1, 2), action(0, 1))), ligature, single)), 1, 2);
    }

    @Test
    void inputKeepsTheGlyphsThatRemain() throws FontFormatException {
        byte[] single = lookup(SINGLE, 0, singles(2, 12, 5, 15, 7, 17));
        // The ligature takes a mark that the context has skipped, so the input is as long as before.
        assertResult("20[0 1] 12[2] 7[3]", readWithClasses(gsubWithNested(1,
                lookup(CONTEXT, Lookup.IGNORE_MARKS, context(glyphs(1, 2), action(0, 1), action(1, 2))),
                lookup(LIGATURE, 0, ligatures(new int[] { 20, 1, 5 })), single)), 1, 5, 2, 7);
        // It skips a mark that is a part of the input. This remains, while the glyph after it does not.
        assertResult("20[0 2] 15[1] 17[3]", readWithClasses(gsubWithNested(1,
                lookup(CONTEXT, 0, context(glyphs(1, 5, 2, 7), action(0, 1), action(1, 2), action(2, 2))),
                lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2 })), single)), 1, 5, 2, 7);
    }

    /** Nested lookups are not restricted to the input. The next match starts after everything that they consumed. */
    @Test
    void ligaturesCanExtendBeyondTheInput() throws FontFormatException {
        byte[] single = lookup(SINGLE, 0, singles(2, 12, 20, 30));
        GsubSubstitution substitution = readWithClasses(gsubWithNested(1,
                lookup(CONTEXT, 0, context(glyphs(1), action(0, 1)), context(new int[][] { { 2, 20 } }, action(0, 2))),
                lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2, 2 })), single));
        assertResult("20[0 1 2] 12[3]", substitution, 1, 2, 2, 2);
        assertResult("20[0 2 4] 5[1] 5[3] 12[5]", substitution, 1, 5, 2, 5, 2, 2);
        assertResult("20[0 1 2]", substitution, 1, 2, 2);
        assertResult("1[0] 12[1]", substitution, 1, 2);
    }

    @Test
    void ligaturesOfNestedLookupsAreCombinedAgain() throws FontFormatException {
        byte[] pairs = lookup(LIGATURE, 0, ligatures(new int[] { 20, 1, 1 }, new int[] { 21, 20, 20 }));
        assertResult("21[0 1 2 3] 1[4]", read(gsubWithNested(1,
                lookup(CONTEXT, 0, context(glyphs(1, 1, 1, 1), action(2, 1), action(0, 1), action(0, 1))),
                pairs)), 1, 1, 1, 1, 1);
    }

    // Contexts in contexts

    @Test
    void contextsCanBeNested() throws FontFormatException {
        // The inner context looks at glyphs outside of the outer one, and at the results of earlier actions.
        GsubSubstitution substitution = read(gsubWithNested(1,
                lookup(CONTEXT, 0, context(glyphs(1, 2), action(0, 2), action(1, 1))),
                lookup(EXTENSION, 0, extension(CHAINED, chain(glyphs(11, 7), glyphs(2, 3), glyphs(8),
                        action(1, 2), action(0, 3)))),
                lookup(SINGLE, 0, singles(1, 11, 3, 13)),
                lookup(LIGATURE, 0, ligatures(new int[] { 20, 2, 13 }))));
        assertResult("7[0] 11[1] 20[2 3] 8[4]", substitution, 7, 1, 2, 3, 8);
        assertResult("11[0] 2[1] 3[2] 8[3]", substitution, 1, 2, 3, 8);
    }

    @Test
    void cyclesEndWhereTheContextEnds() throws FontFormatException {
        // Replaces a sequence of any length from its end, and only if it has the right end.
        GsubSubstitution substitution = read(gsubWithNested(1,
                lookup(CONTEXT, 0, context(glyphs(1, 1), action(1, 0), action(0, 1)),
                        context(glyphs(1, 2), action(0, 1))),
                lookup(CHAINED, 0, chain(NOTHING, glyphs(1), new int[][] { { 2, 11 } }, action(0, 2))),
                lookup(SINGLE, 0, singles(1, 11))));
        assertResult("11[0] 11[1] 11[2] 2[3]", substitution, 1, 1, 1, 2);
        assertResult("1[0] 1[1] 1[2] 3[3]", substitution, 1, 1, 1, 3);
    }

    // Unsupported lookups

    @Test
    void contextsWithUnsupportedActionsChangeNothing() throws FontFormatException {
        byte[] garbage = words(0xFFFF, 0xFFFF);
        byte[] single = lookup(SINGLE, 0, singles(1, 11));
        for (byte[] unsupported : new byte[][] {
                lookup(REVERSE_CHAINED_CONTEXT, 0, garbage),
                lookup(EXTENSION, 0, words(1, REVERSE_CHAINED_CONTEXT, 0xFFFF, 0xFFFF)),
                lookup(CONTEXT, 0, words(1, 0xFFFF)), lookup(CHAINED, 0, words(2, 0xFFFF)) }) {
            // The first context still hides the second one.
            GsubSubstitution substitution = read(gsubWithNested(1,
                    lookup(CONTEXT, 0, context(glyphs(1, 2), action(0, 1), action(1, 2)),
                            context(glyphs(1), action(0, 1))),
                    single, unsupported));
            assertResult("1[0] 2[1] 11[2]", substitution, 1, 2, 1);
        }
        // A lookup that cannot match anything is supported.
        assertResult("11[0]", read(gsubWithNested(1,
                lookup(CONTEXT, 0, context(glyphs(1), action(0, 2), action(0, 1))), single, lookup(SINGLE, 0))), 1);
    }

    @Test
    void leavesOutLookupsWithOtherFormats() throws FontFormatException {
        byte[] context = context(glyphs(1), action(0, 1));
        byte[] single = lookup(SINGLE, 0, singles(1, 11, 2, 12));
        for (int format = 1; format <= 2; format++) {
            byte[] other = words(format, 0xFFFF, 0xFFFF);
            for (byte[] lookup : new byte[][] {
                    lookup(CONTEXT, 0, other), lookup(CHAINED, 0, other), lookup(CONTEXT, 0, context, other),
                    lookup(CONTEXT, 0, other, context),
                    lookup(EXTENSION, 0, extension(CONTEXT, context), extension(CONTEXT, other)) }) {
                assertEquals(Optional.empty(), tryRead(gsubWithNested(1, lookup, single)));
                assertResult("1[0] 12[1]", read(gsub(lookup, lookup(SINGLE, 0, singles(2, 12)))), 1, 2);
            }
        }
    }

    // Malformed data

    @Test
    void rejectsInvalidContexts() {
        assertInvalid("unsupported contextual substitution format 0", CONTEXT, words(0, 1, 0, 8, 1, 1, 1));
        assertInvalid("unsupported contextual substitution format 4", CHAINED, words(4, 0, 0, 0, 0));
        assertInvalid("context without input glyphs", CONTEXT, context(NOTHING));
        assertInvalid("context without input glyphs", CHAINED, chain(glyphs(1), NOTHING, glyphs(1)));
        assertInvalid("offset 6 of input coverage 0 points into the header", CONTEXT, words(3, 1, 0, 6, 1, 1, 1));
        assertInvalid("offset 0 of backtrack coverage 0 points into the header",
                CHAINED, words(3, 1, 0, 1, 14, 0, 0, 1, 1, 1));
        assertInvalid("offset 13 of lookahead coverage 0 points into the header",
                CHAINED, words(3, 0, 1, 14, 1, 13, 0, 1, 1, 1));
        assertInvalid("sequence index 1 is out of range, input glyph count is 1",
                CONTEXT, context(glyphs(1), action(1, 0)));
        assertInvalid("lookup index 1 is out of range, lookup count is 1",
                CHAINED, chain(NOTHING, glyphs(1), NOTHING, action(0, 1)));
        assertInvalid("glyph 1 at index 1 is not greater than the previous glyph 1",
                CHAINED, chain(NOTHING, glyphs(1), new int[][] { { 1, 1 } }));
    }

    private static void assertInvalid(String message, int type, byte[] subtable) {
        String actual = assertThrows(FontFormatException.class,
                () -> read(gsub(lookup(type, 0, subtable)))).getMessage();
        assertTrue(actual.contains(message), actual);
    }

    @Test
    void malformedNestedLookupRejectsAllOfTheSubstitutions() throws FontFormatException {
        byte[] single = lookup(SINGLE, 0, singles(1, 11));
        byte[] context = lookup(CONTEXT, 0, context(glyphs(2), action(0, 2)));
        byte[] missingGlyph = lookup(SINGLE, 0, singles(2, NUM_GLYPHS));
        assertError("substitute glyphs: glyph 1000 does not exist",
                () -> read(gsubWithNested(2, single, context, missingGlyph)));
        assertThrows(FontFormatException.class, () -> readWithClasses(gsubWithNested(2, single, context,
                lookup(SINGLE, Lookup.USE_MARK_FILTERING_SET, 9, singles(2, 12)))));
        // It does not matter as long as nothing refers to it.
        assertResult("11[0]", read(gsubWithNested(1, single, context, missingGlyph)), 1);
    }

    @Test
    void rejectsEveryTruncatedLength() throws FontFormatException {
        byte[] nested = lookup(SINGLE, 0, singles(1, 11));
        for (byte[] context : new byte[][] {
                lookup(CONTEXT, 0, context(glyphs(1, 2), action(0, 0))),
                lookup(EXTENSION, 0, extension(CHAINED, chain(glyphs(3), glyphs(1, 2), glyphs(4), action(0, 0)))) }) {
            byte[] data = gsub(nested, context);
            read(data);
            for (int length = 0; length < data.length; length++) {
                byte[] truncated = Arrays.copyOf(data, length);
                assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
            }
        }
    }

    // Limits

    @Test
    void limitsSharedData() {
        // Every glyph of the context uses the same coverage table.
        int count = 30_000;
        Data table = new Data().int16(3).int16(count).int16(0);
        for (int i = 0; i < count; i++) {
            table.int16(6 + 2 * count);
        }
        int[] covered = new int[1000];
        Arrays.setAll(covered, i -> i);
        byte[] data = gsub(lookup(CONTEXT, 0, table.bytes(coverage(covered)).toArray()));
        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertError("GSUB selection has more than 4194304 bytes", () -> read(data)));
    }

    /** Nested lookups count as well, but only once if they are used several times. */
    @Test
    void limitsTheNumberOfSubtables() throws FontFormatException {
        int half = GsubSubstitution.MAX_SUBTABLES / 2;
        byte[][] subtables = new byte[half - 1][];
        Arrays.fill(subtables, singles(1, 11));
        byte[] context = lookup(CONTEXT, 0, context(glyphs(1), action(0, 2)));
        assertResult("11[0]", read(gsubWithNested(2, context, context, lookup(SINGLE, 0, subtables))), 1);
        byte[] both = lookup(CONTEXT, 0, context(glyphs(1), action(0, 1), action(0, 2)));
        byte[][] more = Arrays.copyOf(subtables, half + 1);
        Arrays.fill(more, singles(1, 11));
        assertError("GSUB selection has more than 4096 subtables", () -> read(
                gsubWithNested(1, both, lookup(SINGLE, 0, subtables), lookup(SINGLE, 0, more))));
    }

    @Test
    void limitsTheLevelsOfNesting() throws FontFormatException {
        assertResult("5[0] 11[1]", read(nested(GsubSubstitution.MAX_NESTING)), 4, 1);
        GsubSubstitution tooDeep = read(nested(GsubSubstitution.MAX_NESTING + 1));
        assertEquals(Optional.empty(), tooDeep.apply(glyphIds(4, 1))); // not even the first lookup
        assertResult("5[0] 2[1]", tooDeep, 4, 2); // depends on the text
    }

    /** Creates a table that replaces glyph 4, and then glyph 1 on the given level of nesting. */
    private static byte[] nested(int levels) {
        byte[][] lookups = new byte[levels + 2][];
        lookups[0] = lookup(SINGLE, 0, singles(4, 5));
        for (int i = 1; i <= levels; i++) {
            lookups[i] = lookup(CONTEXT, 0, context(glyphs(1), action(0, i + 1)));
        }
        lookups[levels + 1] = lookup(SINGLE, 0, singles(1, 11));
        return gsubWithNested(2, lookups);
    }

    @Test
    void givesUpOnEndlessCycles() throws FontFormatException {
        byte[] single = lookup(SINGLE, 0, singles(2, 12));
        for (byte[][] lookups : new byte[][][] {
                { single, lookup(CONTEXT, 0, context(glyphs(1), action(0, 1))) },
                { single, lookup(CONTEXT, 0, context(glyphs(1), action(0, 2))),
                        lookup(CONTEXT, 0, context(glyphs(1), action(0, 1), action(0, 1))) } }) {
            GsubSubstitution substitution = read(gsubWithNested(2, lookups));
            assertEquals(Optional.empty(), substitution.apply(glyphIds(2, 1)));
            assertResult("12[0] 3[1]", substitution, 2, 3);
        }
    }

    /** Every level doubles the work, without exceeding the limit for nesting. */
    @Test
    void givesUpIfNestedLookupsTakeTooLong() throws FontFormatException {
        byte[][] lookups = new byte[GsubSubstitution.MAX_NESTING + 1][];
        for (int i = 0; i < lookups.length - 1; i++) {
            lookups[i] = lookup(CONTEXT, 0, context(glyphs(1), action(0, i + 1), action(0, i + 1)));
        }
        lookups[lookups.length - 1] = lookup(SINGLE, 0, singles(2, 12));
        GsubSubstitution substitution = read(gsubWithNested(1, lookups));
        int[] text = new int[1000];
        Arrays.fill(text, 1);
        assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> assertEquals(Optional.empty(), substitution.apply(glyphIds(text))));
    }

    @Test
    void skippedGlyphsCountAsWork() throws FontFormatException {
        // Every mark is given to a lookup that skips all of the following ones to find out that nothing matches.
        GsubSubstitution substitution = readWithClasses(gsubWithNested(1,
                lookup(CONTEXT, 0, context(glyphs(5), action(0, 1))),
                lookup(CONTEXT, Lookup.IGNORE_MARKS, context(glyphs(5, 1), action(0, 0)))));
        int[] text = new int[20_000];
        Arrays.fill(text, 5);
        assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> assertEquals(Optional.empty(), substitution.apply(glyphIds(text))));
    }

    @Test
    void longTextsTakeLinearTime() throws FontFormatException {
        // One nested lookup after the other combines the whole input into a single ligature.
        int length = 1000;
        int[][] input = new int[length][];
        Arrays.fill(input, new int[] { 1 });
        int[][] actions = new int[length - 1][];
        Arrays.fill(actions, action(0, 1));
        GsubSubstitution substitution = readWithClasses(gsubWithNested(1,
                lookup(CONTEXT, Lookup.IGNORE_MARKS, context(input, actions)),
                lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 1 }, new int[] { 20, 20, 1 }))));
        int[] text = new int[1_000_000];
        Arrays.setAll(text, i -> i % 5 == 4 ? 5 : 1);
        List<SubstitutedGlyph> result = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> substitution.apply(glyphIds(text)).orElseThrow());
        assertEquals(800 + 200_000, result.size());
        SubstitutedGlyph second = result.get(251);
        assertEquals(20, second.glyphId());
        assertEquals(1000, second.characters().size());
        assertEquals(1250, second.characters().getFirst().textIndex());
        assertEquals(2498, second.characters().getLast().textIndex());
    }

    // Helpers

    /** Returns coverages with one glyph each. */
    private static int[][] glyphs(int... glyphs) {
        return Arrays.stream(glyphs).mapToObj(glyph -> new int[] { glyph }).toArray(int[][]::new);
    }

    private static List<SubstitutedGlyph> glyphIds(int... glyphs) {
        return GsubSubstitutionTest.glyphs(glyphs);
    }

    static int[] action(int sequenceIndex, int lookupIndex) {
        return new int[] { sequenceIndex, lookupIndex };
    }

    /** Creates a subtable of type 5. Every glyph of the input has its own coverage. */
    static byte[] context(int[][] input, int[]... actions) {
        Data header = new Data().int16(3).int16(input.length).int16(actions.length);
        Data coverages = new Data();
        addCoverages(header, coverages, 6 + 2 * input.length + 4 * actions.length, input);
        return withActions(header, actions).bytes(coverages.toArray()).toArray();
    }

    /** Creates a subtable of type 6. The glyphs before the input are listed from the nearest one. */
    static byte[] chain(int[][] before, int[][] input, int[][] after, int[]... actions) {
        int size = 10 + 2 * (before.length + input.length + after.length) + 4 * actions.length;
        Data header = new Data().int16(3);
        Data coverages = new Data();
        for (int[][] part : new int[][][] { before, input, after }) {
            header.int16(part.length);
            addCoverages(header, coverages, size, part);
        }
        header.int16(actions.length);
        return withActions(header, actions).bytes(coverages.toArray()).toArray();
    }

    private static void addCoverages(Data header, Data coverages, int start, int[][] glyphs) {
        for (int[] covered : glyphs) {
            header.int16(start + coverages.toArray().length);
            coverages.bytes(coverage(covered));
        }
    }

    private static Data withActions(Data header, int[][] actions) {
        for (int[] action : actions) {
            header.int16(action[0]).int16(action[1]);
        }
        return header;
    }
}
