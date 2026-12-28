package com.zergatul.font.ttf;

import com.zergatul.font.ttf.LayoutTable.Lookup;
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
import static com.zergatul.font.ttf.LayoutTableTest.lookup;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lookups that replace a glyph by several ones. Results are written as in {@link GsubSubstitutionTest}, so the same
 * text index can appear more than once. The classes are those of {@link ContextualSubstitutionTest}.
 */
class MultipleSubstitutionTest {

    private static final int SINGLE = 1;
    private static final int MULTIPLE = 2;
    private static final int LIGATURE = 4;
    private static final int CONTEXT = 5;
    private static final int CHAINED = 6;
    private static final int EXTENSION = 7;

    private static final int[][] NOTHING = {};

    // Expansion

    @Test
    void replacesAGlyphBySeveral() throws FontFormatException {
        byte[] sequences = sequences(new int[] { 1, 11, 12, 13 }, new int[] { 2, 21 }, new int[] { 3, 3, 1 });
        for (byte[] lookup : new byte[][] {
                lookup(MULTIPLE, 0, sequences), lookup(EXTENSION, 0, extension(MULTIPLE, sequences)) }) {
            GsubSubstitution substitution = read(gsub(lookup));
            assertResult("4[0] 11[1] 12[1] 13[1] 21[2] 3[3] 1[3] 4[4]", substitution, 4, 1, 2, 3, 4);
            assertResult("", substitution);
            assertExpanded(substitution, new int[] { 4, 1, 2, 3 }, false, true, true, true, false, true, true);
        }
    }

    /** Neither the first nor any later glyph of the result is looked up again by the same lookup. */
    @Test
    void doesNotExpandItsOwnOutput() throws FontFormatException {
        assertResult("1[0] 1[0] 1[1] 1[1] 1[2] 1[2]",
                read(gsub(lookup(MULTIPLE, 0, sequences(new int[] { 1, 1, 1 })))), 1, 1, 1);
    }

    @Test
    void laterLookupsUseEveryNewGlyph() throws FontFormatException {
        GsubSubstitution substitution = read(gsub(
                lookup(MULTIPLE, 0, sequences(new int[] { 1, 2, 3 })),
                lookup(SINGLE, 0, singles(3, 4)),
                lookup(MULTIPLE, 0, sequences(new int[] { 4, 5, 6 })),
                lookup(CHAINED, 0, chain(input(5), input(6), input(2), action(0, 1)), chain(
                        input(5), input(6), NOTHING, action(0, 4))),
                lookup(SINGLE, 0, singles(6, 7))));
        // The last lookup is applied twice, by the context and on its own, which makes no difference.
        assertResult("2[0] 5[0] 7[0] 2[1] 5[1] 7[1]", substitution, 1, 1);
    }

    @Test
    void firstMatchingSubtableCounts() throws FontFormatException {
        assertResult("1[0] 8[1] 9[1]", read(gsub(lookup(MULTIPLE, 0,
                sequences(new int[] { 1, 1 }), sequences(new int[] { 1, 5, 6 }, new int[] { 2, 8, 9 })))), 1, 2);
    }

    @Test
    void followsTheLookupFlags() throws FontFormatException {
        byte[] sequences = sequences(new int[] { 1, 11, 12 }, new int[] { 5, 15, 16 }); // 5 is a mark
        assertResult("11[0] 12[0] 5[1]",
                readWithClasses(gsub(lookup(MULTIPLE, Lookup.IGNORE_MARKS, sequences))), 1, 5);
        assertResult("11[0] 12[0] 15[1] 16[1]", readWithClasses(gsub(lookup(MULTIPLE, 0, sequences))), 1, 5);
    }

    // Characters

    @Test
    void ligaturesOfPartsHaveEveryCharacterOnce() throws FontFormatException {
        byte[] expand = lookup(MULTIPLE, 0, sequences(new int[] { 1, 1, 2 }));
        GsubSubstitution again = read(gsub(expand, lookup(LIGATURE, 0, ligatures(new int[] { 3, 1, 2 }))));
        assertResult("3[0] 3[1]", again, 1, 1);
        assertExpanded(again, new int[] { 1, 1 }, false, false);

        GsubSubstitution across = read(gsub(expand, lookup(LIGATURE, 0, ligatures(new int[] { 3, 2, 1 }))));
        assertResult("1[0] 3[0 1] 3[1 2] 2[2]", across, 1, 1, 1);
        assertExpanded(across, new int[] { 1, 1, 1 }, true, true, true, true);
        assertExpanded(across, new int[] { 9, 1, 9 }, false, true, true, false);

        GsubSubstitution all = read(gsub(expand, lookup(LIGATURE, 0, ligatures(new int[] { 3, 2, 1 })),
                lookup(LIGATURE, 0, ligatures(new int[] { 4, 1, 3, 3, 2 }))));
        assertResult("4[0 1 2] 9[3]", all, 1, 1, 1, 9);
        assertExpanded(all, new int[] { 1, 1, 1, 9 }, false, false);
    }

    @Test
    void partsOfALigatureHaveAllOfItsCharacters() throws FontFormatException {
        GsubSubstitution substitution = readWithClasses(gsub(
                lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2 })),
                lookup(MULTIPLE, 0, sequences(new int[] { 5, 5, 6 }, new int[] { 20, 21, 22 })),
                lookup(LIGATURE, 0, ligatures(new int[] { 23, 22, 5 }))));
        assertResult("21[0 1] 22[0 1]", substitution, 1, 2);
        assertResult("21[0 2] 23[0 1 2] 6[1]", substitution, 1, 5, 2); // in the order of the text
        assertExpanded(substitution, new int[] { 1, 5, 2 }, true, true, true);
    }

    // Marks and ligatures

    /** The new marks belong to the same component as the original one. HarfBuzz loses it for all but the first. */
    @Test
    void expandedMarksKeepTheirComponent() throws FontFormatException {
        byte[] ligature = lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2 }));
        byte[] expand = lookup(MULTIPLE, 0, sequences(new int[] { 6, 5, 5 }));
        byte[] marks = lookup(LIGATURE, 0, ligatures(new int[] { 7, 5, 5 }));
        GsubSubstitution substitution = readWithClasses(gsub(ligature, expand, marks));
        assertResult("20[0 2] 7[1] 5[3]", substitution, 1, 6, 2, 5);
        assertResult("20[0 2] 5[1] 7[3]", substitution, 1, 5, 2, 6);
        // Also if the ligature becomes a part of another one afterwards
        GsubSubstitution later = readWithClasses(gsub(
                ligature, expand, lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 21, 20, 1 })), marks));
        assertResult("21[0 1 3] 7[2]", later, 1, 2, 6, 1);
    }

    @Test
    void rejoiningExpandedGlyphsDoesNotMultiplyTheComponentCount() throws FontFormatException {
        // Doubling the component count on every round would wrap it to zero. The skipped mark
        // would then lose its component and could combine with the unrelated mark after 2.
        int[][] actions = new int[64][];
        Arrays.setAll(actions, i -> action(0, 3 + i % 2));
        GsubSubstitution rules = readWithClasses(gsubWithNested(3,
                lookup(CONTEXT, 0, context(input(1), actions)),
                lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2 })),
                lookup(LIGATURE, 0, ligatures(new int[] { 6, 5, 5 })),
                lookup(MULTIPLE, 0, sequences(new int[] { 1, 3, 4 })),
                lookup(LIGATURE, 0, ligatures(new int[] { 1, 3, 4 }))));
        assertResult("20[0 2] 5[1] 5[3]", rules, 1, 5, 2, 5);
    }

    @Test
    void marksStillBelongToAnExpandedLigature() throws FontFormatException {
        byte[] ligature = lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2 }));
        byte[] marks = ligatures(new int[] { 6, 5, 5 });
        // Marks of different components are only combined if the lookup skips the glyph in front of them.
        GsubSubstitution substitution = readWithClasses(gsub(ligature,
                lookup(MULTIPLE, 0, sequences(new int[] { 20, 3, 4 })),
                lookup(LIGATURE, Lookup.IGNORE_BASE_GLYPHS, marks)));
        assertResult("3[0 2] 4[0 2] 5[1] 5[3]", substitution, 1, 5, 2, 5);
        assertResult("3[0 2] 4[0 2] 6[1 3]", readWithClasses(gsub(ligature,
                lookup(MULTIPLE, 0, sequences(new int[] { 20, 3, 4 })),
                lookup(LIGATURE, Lookup.IGNORE_LIGATURES, marks))), 1, 5, 2, 5);
    }

    // Contexts

    @Test
    void contextsExpandGlyphs() throws FontFormatException {
        byte[] sequences = sequences(new int[] { 1, 11, 12 });
        for (byte[] nested : new byte[][] {
                lookup(MULTIPLE, 0, sequences), lookup(EXTENSION, 0, extension(MULTIPLE, sequences)) }) {
            GsubSubstitution substitution = read(gsubWithNested(1,
                    lookup(EXTENSION, 0, extension(CHAINED, chain(NOTHING, input(1), input(2), action(0, 1)))),
                    nested));
            assertResult("1[0] 11[1] 12[1] 2[2] 1[3]", substitution, 1, 1, 2, 1);
        }
    }

    @Test
    void laterActionsCountNewGlyphs() throws FontFormatException {
        byte[] expand = lookup(MULTIPLE, 0, sequences(new int[] { 1, 1, 7, 8 }));
        byte[] single = lookup(SINGLE, 0, singles(1, 11, 2, 12, 7, 17, 8, 18));
        String[] expected = { "11[0] 7[0] 8[0] 2[1]", "1[0] 17[0] 8[0] 2[1]", "1[0] 7[0] 18[0] 2[1]",
                "1[0] 7[0] 8[0] 12[1]", "1[0] 7[0] 8[0] 2[1]" };
        for (int i = 0; i < expected.length; i++) {
            // Even an index beyond the original input is valid after an expansion. Beyond the new one, it does nothing.
            GsubSubstitution substitution = read(gsubWithNested(1,
                    lookup(CONTEXT, 0, context(input(1, 2), action(0, 1), action(i, 2))), expand, single));
            assertResult(expected[i], substitution, 1, 2);
        }
        assertResult("1[0] 7[0] 8[0] 1[1] 7[1] 18[1]", read(gsubWithNested(1, lookup(CONTEXT, 0,
                context(input(1, 1), action(1, 1), action(0, 1), action(5, 2))), expand, single)), 1, 1);
    }

    /** Skipped glyphs do not count, but new ones do, even if the context would have skipped them. */
    @Test
    void newGlyphsCountInSpiteOfTheFilter() throws FontFormatException {
        byte[] expand = lookup(MULTIPLE, 0, sequences(new int[] { 1, 1, 5, 7 }));
        byte[] single = lookup(SINGLE, 0, singles(1, 11, 2, 12, 5, 15, 7, 17));
        String[] expected = { "11[0] 5[0] 7[0] 5[1] 2[2] 5[3]", "1[0] 15[0] 7[0] 5[1] 2[2] 5[3]",
                "1[0] 5[0] 17[0] 5[1] 2[2] 5[3]", "1[0] 5[0] 7[0] 5[1] 12[2] 5[3]" };
        for (int i = 0; i < expected.length; i++) {
            GsubSubstitution substitution = readWithClasses(gsubWithNested(1, lookup(CONTEXT, Lookup.IGNORE_MARKS,
                    context(input(1, 2), action(0, 1), action(i, 2))), expand, single));
            assertResult(expected[i], substitution, 1, 5, 2, 5);
        }
    }

    @Test
    void ligaturesAndExpansionsCanAlternate() throws FontFormatException {
        byte[] expand = lookup(MULTIPLE, 0, sequences(new int[] { 1, 1, 7 }));
        byte[] combine = lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 7, 2 }));
        byte[] single = lookup(SINGLE, 0, singles(1, 11, 3, 13, 20, 30));
        // 1 2 3 becomes 1 7 2 3 and then 1 20 3, so the length is the same as at first.
        assertResult("11[0] 30[0 2] 5[1] 13[3]", readWithClasses(gsubWithNested(1,
                lookup(CONTEXT, Lookup.IGNORE_MARKS, context(input(1, 2, 3), action(0, 1), action(1, 2),
                        action(2, 3), action(1, 3), action(0, 3), action(3, 3))),
                expand, combine, single)), 1, 5, 2, 3);
        // Both happen in a single nested context, so only the positions change.
        assertResult("1[0] 20[0 1] 13[2]", read(gsubWithNested(1,
                lookup(CONTEXT, 0, context(input(1, 2, 3), action(0, 4), action(2, 3))),
                expand, combine, single, lookup(CONTEXT, 0, context(input(1), action(0, 1), action(1, 2))))),
                1, 2, 3);
    }

    /** What counts is which glyph was expanded, not where the nested context started. */
    @Test
    void nestedContextsExpandAnyPartOfTheInput() throws FontFormatException {
        byte[] expand = lookup(MULTIPLE, 0, sequences(new int[] { 2, 7, 8 }, new int[] { 5, 5, 9 }));
        byte[] single = lookup(SINGLE, 0, singles(3, 13, 5, 15, 7, 17, 8, 18, 9, 19));
        byte[] second = lookup(CONTEXT, Lookup.IGNORE_MARKS, context(input(1, 2), action(1, 1)));
        String[] expected = { "1[0] 5[1] 7[2] 8[2] 5[3] 3[4]", "1[0] 5[1] 17[2] 8[2] 5[3] 3[4]",
                "1[0] 5[1] 7[2] 18[2] 5[3] 3[4]", "1[0] 5[1] 7[2] 8[2] 5[3] 13[4]" };
        for (int i = 0; i < expected.length; i++) {
            assertResult(expected[i], readWithClasses(gsubWithNested(1, lookup(CONTEXT, Lookup.IGNORE_MARKS,
                    context(input(1, 2, 3), action(0, 3), action(i, 2))), expand, single, second)), 1, 5, 2, 5, 3);
        }
        // The parts of a glyph that the outer context skips are not a part of its input either.
        assertResult("1[0] 5[1] 9[1] 2[2] 13[3]", readWithClasses(gsubWithNested(1, lookup(
                CONTEXT, Lookup.IGNORE_MARKS, context(input(1, 2, 3), action(0, 3), action(2, 2))), expand, single,
                lookup(CONTEXT, 0, context(input(1, 5), action(1, 1))))), 1, 5, 2, 3);
    }

    @Test
    void matchingResumesAfterTheExpandedInput() throws FontFormatException {
        byte[] expand = lookup(MULTIPLE, 0, sequences(new int[] { 1, 1, 1 }));
        assertResult("1[0] 1[0] 1[1] 1[1] 1[2] 1[2] 2[3]", read(gsubWithNested(1,
                lookup(CONTEXT, 0, context(input(1), action(0, 1))), expand)), 1, 1, 1, 2);
        // The second glyph is a part of the input, and the third one starts the next match.
        assertResult("1[0] 1[0] 1[1] 1[2] 1[2] 1[3] 1[4]", read(gsubWithNested(1,
                lookup(CONTEXT, 0, context(input(1, 1), action(0, 1))), expand)), 1, 1, 1, 1, 1);
        // The lookahead is not a part of the input. The new glyphs are the context before it.
        assertResult("1[0] 1[0] 1[1] 1[1] 1[2]", read(gsubWithNested(1,
                lookup(CHAINED, 0, chain(NOTHING, input(1), input(1), action(0, 1))), expand)), 1, 1, 1);
        assertResult("2[0] 3[1] 4[1] 13[2]", read(gsubWithNested(1,
                lookup(CHAINED, 0, chain(input(2), input(3), NOTHING, action(0, 1)),
                        chain(input(4), input(3), NOTHING, action(0, 2))),
                lookup(MULTIPLE, 0, sequences(new int[] { 3, 3, 4 })), lookup(SINGLE, 0, singles(3, 13)))), 2, 3, 3);
    }

    /** Nested contexts can also change what follows. The first of the new glyphs is then next. */
    @Test
    void glyphsAfterTheInputCanBeExpanded() throws FontFormatException {
        GsubSubstitution substitution = read(gsubWithNested(1,
                lookup(CONTEXT, 0, context(input(1), action(0, 1)), context(input(7), action(0, 3)),
                        context(input(8), action(0, 3))),
                lookup(CONTEXT, 0, context(input(1, 2), action(1, 2))),
                lookup(MULTIPLE, 0, sequences(new int[] { 2, 7, 8 })),
                lookup(SINGLE, 0, singles(7, 17, 8, 18))));
        assertResult("1[0] 17[1] 18[1] 3[2]", substitution, 1, 2, 3);
    }

    // Malformed data

    @Test
    void rejectsMalformedSequences() throws FontFormatException {
        assertInvalid("unsupported multiple substitution format 2", words(2, 8, 1, 14, 1, 1, 1, 1, 5));
        assertInvalid("offset 6 of coverage points into the header", words(1, 6, 1, 14, 1, 1, 1, 1, 5));
        assertInvalid("offset 6 of sequence 0 points into the header", words(1, 8, 1, 6, 1, 1, 1));
        assertInvalid("2 glyphs are covered, but there are only 1 sequences", words(1, 8, 1, 16, 1, 2, 1, 2, 1, 5));
        assertInvalid("sequence without glyphs", sequences(new int[] { 1, 5 }, new int[] { 2 }));
        assertInvalid("glyph 1000 does not exist, glyph count is 1000", sequences(new int[] { 1, 5, 6, NUM_GLYPHS }));
        // A sequence that belongs to no covered glyph is never used.
        assertResult("5[0]", read(gsub(lookup(MULTIPLE, 0, words(1, 10, 2, 16, 0, 1, 1, 1, 1, 5)))), 1);

        byte[] data = gsub(lookup(MULTIPLE, 0, sequences(new int[] { 1, 5, 6 }, new int[] { 2, 7, 8, 9 })));
        read(data);
        for (int length = 0; length < data.length; length++) {
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
        }
    }

    @Test
    void malformedSequencesRejectAllOfTheSubstitutions() {
        byte[] single = lookup(SINGLE, 0, singles(1, 2));
        byte[] empty = lookup(MULTIPLE, 0, sequences(new int[] { 3 }));
        assertThrows(FontFormatException.class, () -> read(gsub(single, empty)));
        assertThrows(FontFormatException.class, () -> read(gsubWithNested(2,
                single, lookup(CONTEXT, 0, context(input(3), action(0, 2))), empty)));
        assertDoesNotThrow(() -> read(gsubWithNested(1, single, empty)));
    }

    /** An index beyond the original input needs an earlier action that can add glyphs. */
    @Test
    void sequenceIndexesAreCheckedAsFarAsPossible() {
        byte[] expand = lookup(MULTIPLE, 0, sequences(new int[] { 1, 1, 1 }));
        byte[] single = lookup(SINGLE, 0, singles(1, 11));
        assertDoesNotThrow(() -> read(gsubWithNested(1,
                lookup(CONTEXT, 0, context(input(1), action(0, 1), action(1, 2))), expand, single)));
        for (int[][] actions : new int[][][] {
                { action(1, 1) }, { action(1, 2), action(0, 1) }, { action(0, 2), action(1, 1) } }) {
            String message = assertThrows(FontFormatException.class, () -> read(gsubWithNested(1,
                    lookup(CONTEXT, 0, context(input(1), actions)), expand, single))).getMessage();
            assertTrue(message.contains("sequence index 1 is out of range, input glyph count is 1"), message);
        }
    }

    @Test
    void limitsTheAmountOfData() throws FontFormatException {
        int[] sequence = IntStream.concat(IntStream.of(1), IntStream.range(0, 60_000).map(i -> i % 1000)).toArray();
        byte[] subtable = sequences(sequence);
        read(gsub(lookup(MULTIPLE, 0, subtable)));
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertError(
                "GSUB selection has more than 4194304 bytes",
                () -> read(sharedSubtable(MULTIPLE, 100, subtable))));
        assertError("GSUB selection has more than 4096 subtables", () -> read(sharedSubtable(
                MULTIPLE, GsubSubstitution.MAX_SUBTABLES + 1, sequences(new int[] { 1, 2, 3 }))));
    }

    // Limits

    @Test
    void limitsTheNumberOfNewGlyphs() throws FontFormatException {
        // Each lookup doubles the number of glyphs.
        byte[] twice = lookup(MULTIPLE, 0, sequences(new int[] { 1, 1, 1 }));
        int[] text = ones(1000);
        assertEquals(8000, read(gsub(twice, twice, twice)).apply(glyphs(text)).orElseThrow().size());
        byte[][] lookups = new byte[40][];
        Arrays.fill(lookups, twice);
        GsubSubstitution endless = read(gsub(lookups));
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertEquals(Optional.empty(), endless.apply(glyphs(text)));
            assertEquals(Optional.empty(), endless.apply(glyphs(1), _ -> fail()));
        });
        assertResult("2[0]", endless, 2); // depends on the text
    }

    @Test
    void theLimitForNewGlyphsIsExact() throws FontFormatException {
        int length = 100;
        int limit = GsubSubstitution.MIN_ADDITIONS + GsubSubstitution.MAX_ADDITIONS_PER_GLYPH * length;
        for (int added : new int[] { limit, limit + 1 }) {
            int[] sequence = new int[added + 2];
            Arrays.fill(sequence, 2);
            sequence[0] = 1;
            int[] text = new int[length];
            text[50] = 1;
            Optional<List<SubstitutedGlyph>> result =
                    read(gsub(lookup(MULTIPLE, 0, sequences(sequence)))).apply(glyphs(text));
            assertEquals(added == limit ? Optional.of(length + limit) : Optional.empty(), result.map(List::size));
        }
    }

    /** Ligatures undo every expansion, so the run never becomes longer. The work still counts. */
    @Test
    void limitsCyclesOfExpansionsAndLigatures() throws FontFormatException {
        for (int cycles : new int[] { 40, 60 }) {
            int[][] actions = new int[2 * cycles][];
            Arrays.setAll(actions, i -> action(0, 1 + i % 2));
            GsubSubstitution substitution = read(gsubWithNested(1,
                    lookup(CONTEXT, 0, context(input(1), actions)),
                    lookup(MULTIPLE, 0, sequences(new int[] { 1, 2, 3 })),
                    lookup(LIGATURE, 0, ligatures(new int[] { 1, 2, 3 }))));
            List<SubstitutedGlyph> text = glyphs(ones(100));
            // 4000 of 4896 new glyphs, or 6000. The result still counts as ligatures.
            assertEquals(cycles == 40 ? Optional.of(text) : Optional.empty(), substitution.apply(text).map(
                    result -> result.stream().map(glyph -> new SubstitutedGlyph(
                            glyph.glyphId(), glyph.characters(), glyph.isExpanded(), LigaturePart.NONE)).toList()));
        }
    }

    /** Glyphs that are added after the input could be expanded again and again. */
    @Test
    void givesUpOnEndlessGrowth() throws FontFormatException {
        GsubSubstitution substitution = read(gsubWithNested(1,
                lookup(CONTEXT, 0, context(input(1), action(0, 1))),
                lookup(CONTEXT, 0, context(input(1, 1), action(1, 2))),
                lookup(MULTIPLE, 0, sequences(new int[] { 1, 1, 1 }))));
        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertEquals(Optional.empty(), substitution.apply(glyphs(ones(1000)))));
        assertResult("1[0] 2[1]", substitution, 1, 2);
    }

    @Test
    void limitsTheCharactersOfAllGlyphs() throws FontFormatException {
        // A ligature of the whole run is replaced by many glyphs, which all stand for the whole run.
        int length = 600;
        int[] ligature = ones(length + 1);
        ligature[0] = 20;
        for (int count : new int[] { 100, 1000 }) {
            int[] sequence = new int[count + 1];
            Arrays.fill(sequence, 2);
            sequence[0] = 20;
            GsubSubstitution substitution = read(gsub(
                    lookup(LIGATURE, 0, ligatures(ligature)), lookup(MULTIPLE, 0, sequences(sequence))));
            Optional<List<SubstitutedGlyph>> result = substitution.apply(glyphs(ones(length)));
            assertEquals(count == 100, result.isPresent());
            result.ifPresent(glyphs -> {
                assertEquals(count, glyphs.size());
                assertTrue(glyphs.stream().allMatch(
                        glyph -> glyph.isExpanded() && glyph.characters().size() == length));
            });
        }
    }

    /**
     * Two glyphs exchange parts, so each has the characters of both. If these were copied or counted again every time,
     * their number would grow exponentially.
     */
    @Test
    void charactersDoNotMultiply() throws FontFormatException {
        int cycles = 60;
        List<int[]> actions = new ArrayList<>();
        for (int i = 0; i < cycles; i++) {
            actions.addAll(List.of(action(0, 1), action(1, 2), action(1, 1), action(0, 2)));
        }
        GsubSubstitution substitution = read(gsubWithNested(1,
                lookup(CONTEXT, 0, context(input(1, 2), actions.toArray(int[][]::new))),
                lookup(MULTIPLE, 0, sequences(new int[] { 1, 1, 3 }, new int[] { 2, 4, 2 })),
                lookup(LIGATURE, 0, ligatures(new int[] { 1, 1, 4 }, new int[] { 2, 3, 2 }))));
        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertResult("1[0 1] 2[0 1] 9[2]", substitution, 1, 2, 9));
    }

    /** Every glyph after an expansion has a new position, and the next lookups go over all of them. */
    @Test
    void longTextsTakeLinearTime() throws FontFormatException {
        int count = 300_000;
        GsubSubstitution substitution = read(gsubWithNested(2,
                lookup(CONTEXT, 0, context(input(1, 1), action(1, 2), action(0, 2))),
                lookup(LIGATURE, 0, ligatures(new int[] { 7, 3, 2 })),
                lookup(MULTIPLE, 0, sequences(new int[] { 1, 2, 3 }))));
        List<SubstitutedGlyph> result = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> substitution.apply(glyphs(ones(count))).orElseThrow());
        assertEquals(count + 1, result.size());
        SubstitutedGlyph last = result.get(count - 1);
        assertEquals(7, last.glyphId());
        assertEquals(List.of(count - 2, count - 1),
                last.characters().stream().map(ResolvedGlyph::textIndex).toList());
    }

    // Helpers

    /** Creates a subtable from ascending glyphs, each followed by the glyphs that replace it. */
    static byte[] sequences(int[]... sequences) {
        return SubstitutionFeaturesTest.alternates(sequences); // has the same layout
    }

    /** Returns coverages with one glyph each. */
    private static int[][] input(int... glyphs) {
        return Arrays.stream(glyphs).mapToObj(glyph -> new int[] { glyph }).toArray(int[][]::new);
    }

    private static int[] ones(int length) {
        int[] text = new int[length];
        Arrays.fill(text, 1);
        return text;
    }

    private static void assertExpanded(GsubSubstitution substitution, int[] text, Boolean... expected) {
        assertEquals(List.of(expected), substitution.apply(GsubSubstitutionTest.glyphs(text)).orElseThrow().stream()
                .map(SubstitutedGlyph::isExpanded).toList());
    }

    private static void assertInvalid(String message, byte[] subtable) {
        String actual = assertThrows(FontFormatException.class,
                () -> read(gsub(lookup(MULTIPLE, 0, subtable)))).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}
