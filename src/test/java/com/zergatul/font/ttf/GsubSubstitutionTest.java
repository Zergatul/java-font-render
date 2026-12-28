package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.LayoutTable.Lookup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Results are written as a list of glyphs, such as {@code "20[0 2] 5[1]"}. The brackets contain the text indices of the
 * characters that a glyph stands for, where character number n is at index n.
 */
class GsubSubstitutionTest {

    private static final int SINGLE = 1;
    private static final int MULTIPLE = 2;
    private static final int LIGATURE = 4;
    private static final int REVERSE_CHAINED_CONTEXT = 8;
    private static final int EXTENSION = 7;

    static final int NUM_GLYPHS = 1000;

    // Single substitutions

    @Test
    void addsADelta() throws FontFormatException {
        assertResult("11[0] 9[1] 13[2] 2[3]", read(gsub(lookup(SINGLE, 0, delta(10, 1, 3)))), 1, 9, 3, 2);
        assertResult("1[0] 5[1]", read(gsub(lookup(SINGLE, 0, delta(-4, 5, 9)))), 5, 9);
        // Ranges, and a delta that wraps around
        byte[] ranges = words(1, 6, 0xFFFE, 2, 2, 5, 7, 0, 20, 20, 3);
        assertResult("4[0] 3[1] 5[2] 18[3] 8[4]", read(gsub(lookup(SINGLE, 0, ranges))), 4, 5, 7, 20, 8);
    }

    @Test
    void listsSubstitutes() throws FontFormatException {
        assertResult("999[0] 0[1] 7[2]", read(gsub(lookup(SINGLE, 0, singles(3, 999, 5, 0)))), 3, 5, 7);
        // More substitutes than covered glyphs are harmless, even if they do not exist.
        byte[] tooMany = words(2, 10, 2, 8, 0xFFFF, 1, 1, 3);
        assertResult("8[0]", read(gsub(lookup(SINGLE, 0, tooMany))), 3);
    }

    // Ligatures

    @Test
    void combinesGlyphs() throws FontFormatException {
        GsubSubstitution substitution = read(gsub(lookup(LIGATURE, 0, ligatures(
                new int[] { 20, 1, 1, 2 }, new int[] { 21, 1, 2 }, new int[] { 22, 3, 1 }))));
        assertResult("", substitution);
        assertResult("1[0]", substitution, 1);
        assertResult("21[0 1]", substitution, 1, 2);
        assertResult("20[0 1 2]", substitution, 1, 1, 2);
        assertResult("1[0] 20[1 2 3] 22[4 5] 1[6] 1[7]", substitution, 1, 1, 1, 2, 3, 1, 1, 1);
        assertResult("1[0] 4[1] 2[2]", substitution, 1, 4, 2);
    }

    @Test
    void prefersLigaturesInTheOrderOfTheFont() throws FontFormatException {
        int[] shorter = { 21, 1, 2 };
        int[] longer = { 20, 1, 2, 3 };
        assertResult("21[0 1] 3[2]", read(gsub(lookup(LIGATURE, 0, ligatures(shorter, longer)))), 1, 2, 3);
        assertResult("20[0 1 2]", read(gsub(lookup(LIGATURE, 0, ligatures(longer, shorter)))), 1, 2, 3);
        assertResult("21[0 1] 4[2]", read(gsub(lookup(LIGATURE, 0, ligatures(longer, shorter)))), 1, 2, 4);
    }

    @Test
    void ligaturesCanHaveASingleComponent() throws FontFormatException {
        GsubSubstitution substitution = read(gsub(lookup(LIGATURE, 0, ligatures(
                new int[] { 20, 1, 2 }, new int[] { 21, 1 }))));
        assertResult("20[0 1] 21[2] 3[3]", substitution, 1, 2, 1, 3);
    }

    // Lookups

    @Test
    void firstMatchingSubtableCounts() throws FontFormatException {
        assertResult("5[0] 7[1]", read(gsub(lookup(SINGLE, 0, singles(1, 5), singles(1, 6, 2, 7)))), 1, 2);
        assertResult("1[0]", read(gsub(lookup(SINGLE, 0, singles(1, 1), singles(1, 6)))), 1); // unchanged
        // A subtable that covers the glyph without a matching ligature does not hide the next one.
        assertResult("21[0 1]", read(gsub(lookup(LIGATURE, 0,
                ligatures(new int[] { 20, 1, 3 }), ligatures(new int[] { 21, 1, 2 }),
                ligatures(new int[] { 22, 1, 2 })))),
                1, 2);
    }

    @Test
    void doesNotSubstituteItsOwnOutput() throws FontFormatException {
        assertResult("2[0] 3[1] 1[2]", read(gsub(lookup(SINGLE, 0, singles(1, 2, 2, 3, 3, 1)))), 1, 2, 3);
        // Neither as the first component nor as a later one
        assertResult("1[0 1] 1[2 3] 1[4]", read(gsub(lookup(LIGATURE, 0, ligatures(new int[] { 1, 1, 1 })))),
                1, 1, 1, 1, 1);
    }

    @Test
    void lookupsSeeTheResultOfEarlierOnes() throws FontFormatException {
        GsubSubstitution substitution = read(gsub(
                lookup(SINGLE, 0, singles(5, 1)),
                lookup(LIGATURE, 0, ligatures(new int[] { 20, 1, 1 })),
                lookup(LIGATURE, 0, ligatures(new int[] { 21, 20, 20, 2 }, new int[] { 22, 20, 2 })),
                lookup(SINGLE, 0, singles(1, 31, 22, 30))));
        assertResult("21[0 1 2 3 4]", substitution, 5, 1, 5, 5, 2);
        assertResult("30[0 1 2] 31[3] 2[4]", substitution, 1, 5, 2, 1, 2);
    }

    @Test
    void resolvesExtensions() throws FontFormatException {
        assertResult("21[0 1]", read(gsub(
                lookup(EXTENSION, 0, extension(SINGLE, singles(1, 5)), extension(SINGLE, singles(2, 6))),
                lookup(EXTENSION, 0, extension(LIGATURE, ligatures(new int[] { 21, 5, 6 }))))), 1, 2);
    }

    /** They could have changed the input of the others, but there is no way to tell. */
    @Test
    void leavesOutOtherTypesOfLookups() throws FontFormatException {
        byte[] garbage = words(0xFFFF, 0xFFFF, 0xFFFF);
        assertResult("5[0]", read(gsub(
                lookup(REVERSE_CHAINED_CONTEXT, 0, garbage),
                lookup(MULTIPLE, Lookup.USE_MARK_FILTERING_SET, garbage),
                lookup(EXTENSION, 0, words(1, REVERSE_CHAINED_CONTEXT, 0xFFFF, 0xFFFF), garbage),
                lookup(EXTENSION, 0, extension(EXTENSION, extension(SINGLE, singles(5, 6)))),
                lookup(SINGLE, 0, singles(1, 5)))), 1);
        assertEquals(Optional.empty(), tryRead(gsub(lookup(REVERSE_CHAINED_CONTEXT, 0, garbage))));
        assertEquals(Optional.empty(), tryRead(gsub(lookup(SINGLE, 0), lookup(LIGATURE, 0, ligatures()))));
        assertEquals(Optional.empty(), tryRead(gsub()));
    }

    // Features

    @Test
    void combinesTheStandardFeaturesInLookupOrder() throws FontFormatException {
        // Every lookup turns 1 into 2 or the like, so any other order or a repetition would give another result.
        byte[] lookups = offsets(
                lookup(SINGLE, 0, singles(1, 2, 4, 9)), lookup(SINGLE, 0, singles(2, 3)),
                lookup(SINGLE, 0, singles(3, 4)), lookup(SINGLE, 0, singles(1, 9, 4, 5)),
                lookup(SINGLE, 0, singles(5, 100)));
        byte[] features = list(tagged("liga", feature(3, 0)), tagged("rlig", feature(2, 0)),
                tagged("ccmp", feature(1)), tagged("calt", feature(4)), tagged("clig", feature(4)),
                tagged("dlig", feature(4)), tagged("locl", feature(4)));
        // The required feature is not one of the standard ones here. The others are not enabled.
        assertResult("5[0]", read(table(list(script("latn", langSys(2, 0, 1, 3, 4, 5, 6))), features, lookups)), 1);
        assertResult("2[0] 5[1]",
                read(table(list(script("latn", langSys(NONE, 0, 1, 2, 3, 4, 5, 6))), features, lookups)), 1, 3);
        assertResult("3[0]", read(table(list(script("latn", langSys(2))), features, lookups)), 2);
        assertEquals(Optional.empty(),
                tryRead(table(list(script("latn", langSys(NONE, 2, 3, 4, 5, 6))), features, lookups)));
    }

    @Test
    void selectsTheScriptAndLanguage() throws FontFormatException {
        LayoutTable table = LayoutTable.read(new FontReader(table(
                list(script("DFLT", langSys(NONE, 0)),
                        script("latn", langSys(NONE, 1), tagged("TRK ", langSys(NONE))),
                        script("thai", null)),
                list(tagged("liga", feature(0)), tagged("liga", feature(1))),
                offsets(lookup(SINGLE, 0, singles(1, 5)), lookup(SINGLE, 0, singles(1, 6))))));
        assertEquals("5[0]", result(read(table, "cyrl", "dflt").orElseThrow(), 1));
        assertEquals("6[0]", result(read(table, "latn", "DEU ").orElseThrow(), 1));
        assertEquals(Optional.empty(), read(table, "latn", "TRK ")); // turned off, as real fonts do
        assertEquals(Optional.empty(), read(table, "thai", "dflt"));
        assertThrows(IllegalArgumentException.class, () -> read(table, "latin", "dflt"));
    }

    private static Optional<GsubSubstitution> read(LayoutTable table, String script, String language)
            throws FontFormatException {
        return GsubSubstitution.read(table, Optional.empty(), NUM_GLYPHS, script, language);
    }

    // Skipped glyphs. See GposKerningTest: 3 is a base, 4 a ligature, 5 and 6 are marks, and 7 has no class.

    @ParameterizedTest
    @CsvSource({
            "0x00, ''",
            "0x02, 3",
            "0x04, 4",
            "0x08, 5 6",
            "0x0E, 3 4 5 6",
            "0x100, 6",
            "0x200, 5",
            "0x10, 5", // the set contains glyph 6
            "0x110, 5", // and takes precedence over the class
            "0x18, 5 6",
    })
    void skippedGlyphsStayBehindTheLigature(String flags, String skipped) throws FontFormatException {
        byte[] gsub = gsub(lookup(LIGATURE, Integer.decode(flags), 1, ligatures(new int[] { 20, 1, 2, 2 })));
        for (int glyph = 3; glyph <= 7; glyph++) {
            boolean isSkipped = skipped.contains(Integer.toString(glyph));
            String expected = isSkipped
                    ? "%d[0] 20[1 3 6] %1$d[2] %1$d[4] %1$d[5] %1$d[7]"
                    : "%d[0] 1[1] %1$d[2] 2[3] %1$d[4] %1$d[5] 2[6] %1$d[7]";
            assertResult(String.format(expected, glyph), readWithClasses(gsub),
                    glyph, 1, glyph, 2, glyph, glyph, 2, glyph);
        }
        assertResult("1[0] 5[1] 2[2] 2[3]", read(gsub), 1, 5, 2, 2); // no classes
    }

    @Test
    void skippedGlyphsAreNotSubstituted() throws FontFormatException {
        GsubSubstitution substitution = readWithClasses(gsub(
                lookup(SINGLE, Lookup.IGNORE_MARKS, singles(1, 11, 5, 15)), lookup(SINGLE, 0, singles(6, 16))));
        assertResult("11[0] 5[1] 16[2]", substitution, 1, 5, 6);
    }

    /** After a ligature with skipped marks, a later lookup finds these marks next to each other. */
    @Test
    void marksOfDifferentComponentsAreNotCombined() throws FontFormatException {
        byte[] first = lookup(
                LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2 }, new int[] { 21, 20, 1 }));
        byte[] marks = lookup(LIGATURE, 0, ligatures(new int[] { 6, 5, 5 }));
        GsubSubstitution substitution = readWithClasses(gsub(first, marks));
        assertResult("6[0 1]", substitution, 5, 5);
        assertResult("20[0 3] 6[1 2]", substitution, 1, 5, 5, 2); // the same component
        assertResult("20[0 1] 6[2 3]", substitution, 1, 2, 5, 5); // after the ligature
        assertResult("20[0 2] 5[1] 5[3]", substitution, 1, 5, 2, 5);

        // The components are still known after a ligature becomes a part of another one.
        GsubSubstitution chained = readWithClasses(gsub(
                lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2 })),
                lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 21, 20, 1 }, new int[] { 22, 3, 20 })),
                marks));
        assertResult("21[0 2 4] 5[1] 5[3]", chained, 1, 5, 2, 5, 1);
        assertResult("21[0 1 4] 6[2 3]", chained, 1, 2, 5, 5, 1);
        assertResult("22[0 2 4] 5[1] 5[3]", chained, 3, 5, 1, 5, 2);
        assertResult("22[0 1 3] 5[2] 5[4]", chained, 3, 1, 5, 2, 5);
    }

    @Test
    void ligaturesCanIncludeTheirOwnMarks() throws FontFormatException {
        GsubSubstitution substitution = readWithClasses(gsub(
                lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2 })),
                lookup(LIGATURE, 0, ligatures(new int[] { 21, 20, 5 }))));
        // The characters are in the order of the text, not in the order of the components.
        assertResult("21[0 1 2] 5[3]", substitution, 1, 5, 2, 5);
    }

    @Test
    void ignoredLigaturesDoNotSeparateTheirMarks() throws FontFormatException {
        GsubSubstitution substitution = readWithClasses(gsub(
                lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 4, 1, 2 })),
                lookup(LIGATURE, Lookup.IGNORE_LIGATURES, ligatures(new int[] { 6, 5, 5 }))));
        assertResult("4[0 2] 6[1 3]", substitution, 1, 5, 2, 5);
    }

    // Malformed data

    @Test
    void rejectsInvalidSubtables() {
        assertInvalid("unsupported single substitution format 3", SINGLE, words(3, 6, 0, 1, 0));
        assertInvalid("unsupported ligature substitution format 2", LIGATURE, words(2, 6, 0, 1, 0));
        assertInvalid("points into the header", SINGLE, words(1, 4, 1, 1, 0));
        assertInvalid("points into the header", LIGATURE, words(1, 8, 1, 6, 1, 1, 7));
        assertInvalid("2 glyphs are covered, but there are only 1 substitutes",
                SINGLE, words(2, 8, 1, 5, 1, 2, 1, 2));
        assertInvalid("2 glyphs are covered, but there are only 1 ligature sets",
                LIGATURE, words(1, 8, 1, 16, 1, 2, 1, 2, 0));
        assertInvalid("ligature without components", LIGATURE, words(1, 8, 1, 14, 1, 1, 1, 1, 4, 20, 0));
        assertError("lookup subtable 1, offset 2: type 4 differs from the other subtables of the lookup",
                () -> read(gsub(lookup(EXTENSION, 0,
                        extension(SINGLE, singles(1, 2)), extension(LIGATURE, ligatures(new int[] { 1, 2, 3 }))))));
    }

    @Test
    void resultsHaveToExist() throws FontFormatException {
        String message = "glyph 1000 does not exist, glyph count is 1000";
        assertInvalid(message, SINGLE, singles(1, 1000));
        assertInvalid(message, SINGLE, delta(1, 5, 999));
        assertInvalid(message, SINGLE, words(1, 6, 1, 2, 1, 5, 999, 0));
        assertInvalid(message, LIGATURE, ligatures(new int[] { 1000, 1, 2 }));
        assertInvalid("glyph 65535 does not exist", SINGLE, delta(-1, 0));
        // The results for both ends of this range exist, but not those in between.
        byte[] wrapped = gsub(lookup(SINGLE, 0, words(1, 6, 39_000, 2, 1, 0, 39_999, 0)));
        assertError("lookup subtable 0: glyph 65535 does not exist, glyph count is 40000", () -> GsubSubstitution.read(
                LayoutTable.read(new FontReader(wrapped)), Optional.empty(), 40_000, "latn", "dflt"));
        // Covered glyphs that do not exist are never looked up.
        assertResult("2[0]", read(gsub(lookup(SINGLE, 0, delta(1, 1, 1000)))), 1);
        assertResult("2[0]", read(gsub(lookup(SINGLE, 0, words(1, 6, 1, 2, 2, 1, 1, 0, 1000, 0xFFFF, 1)))), 1);
    }

    @Test
    void malformedPartRejectsAllOfTheSubstitutions() {
        assertThrows(FontFormatException.class,
                () -> read(gsub(lookup(SINGLE, 0, singles(1, 2)), lookup(LIGATURE, 0, words(9)))));
        GdefTable gdef = gdef();
        byte[] gsub = gsub(lookup(SINGLE, Lookup.USE_MARK_FILTERING_SET, 2, singles(1, 2)));
        assertError("mark glyph sets: mark glyph set 2 is out of range",
                () -> GsubSubstitution.read(
                        LayoutTable.read(new FontReader(gsub)), Optional.of(gdef), NUM_GLYPHS, "latn", "dflt"));
    }

    @Test
    void rejectsEveryTruncatedLength() throws FontFormatException {
        for (byte[] lookup : new byte[][] {
                lookup(SINGLE, 0, delta(10, 1, 3)), lookup(SINGLE, 0, words(2, 10, 2, 5, 6, 2, 1, 1, 2, 0)),
                lookup(EXTENSION, 0, extension(LIGATURE, ligatures(new int[] { 20, 1, 2, 3 }))) }) {
            byte[] data = gsub(lookup);
            read(data);
            for (int length = 0; length < data.length; length++) {
                byte[] truncated = Arrays.copyOf(data, length);
                assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
            }
        }
    }

    // Limits

    @Test
    void limitsTheNumberOfSubtables() throws FontFormatException {
        assertResult("2[0]", read(sharedSubtable(SINGLE, GsubSubstitution.MAX_SUBTABLES, singles(1, 2))), 1);
        byte[] tooMany = sharedSubtable(SINGLE, GsubSubstitution.MAX_SUBTABLES + 1, singles(1, 2));
        assertError("standard substitutions has more than 4096 subtables", () -> read(tooMany));
    }

    @Test
    void limitsTheAmountOfSharedData() {
        int[] components = new int[10_000];
        components[0] = 20;
        byte[] data = sharedSubtable(LIGATURE, 1000, ligatures(components));
        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertError("standard substitutions has more than 4194304 bytes", () -> read(data)));
    }

    /** The ligatures only differ from the text in their last component, so each glyph takes about 30,000 steps. */
    @Test
    void givesUpIfMatchingTakesTooLong() throws FontFormatException {
        int[][] similar = new int[300][];
        for (int i = 0; i < similar.length; i++) {
            similar[i] = new int[100];
            Arrays.fill(similar[i], 1);
            similar[i][99] = 2 + i;
        }
        GsubSubstitution slow = read(gsub(lookup(SINGLE, 0, singles(9, 10)), lookup(LIGATURE, 0, ligatures(similar))));
        int[] text = new int[100_000];
        Arrays.fill(text, 1);
        text[0] = 9;
        assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> assertEquals(Optional.empty(), slow.apply(glyphs(text)))); // not even the first lookup
        // The limit is for the average, so a short text is not affected by it.
        assertResult("10[0] 1[1] 1[2]", slow, 9, 1, 1);
    }

    @Test
    void longTextsTakeLinearTime() throws FontFormatException {
        int count = 1_000_000;
        GsubSubstitution substitution = readWithClasses(gsub(
                lookup(LIGATURE, Lookup.IGNORE_MARKS, ligatures(new int[] { 20, 1, 2 }, new int[] { 21, 1, 3 })),
                lookup(LIGATURE, 0, ligatures(new int[] { 6, 5, 5 }))));
        // All marks have to be skipped to find out that there is no ligature, for each of the first glyphs.
        int[] text = new int[count];
        Arrays.fill(text, 5);
        for (int i = 0; i < count / 2; i++) {
            text[i] = i % 2 == 0 ? 1 : 2;
        }
        List<SubstitutedGlyph> result = assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> substitution.apply(glyphs(text)).orElseThrow());
        assertEquals(count / 2, result.size());
        assertEquals(new SubstitutedGlyph(20, glyphs(text).subList(2, 4).stream()
                .flatMap(glyph -> glyph.characters().stream()).toList()), result.get(1));
    }

    // Helpers

    private static byte[] sharedSubtable(int type, int count, byte[] subtable) {
        ByteBuffer lookup = ByteBuffer.allocate(6 + 2 * count + subtable.length);
        lookup.putShort((short) type).putShort((short) 0).putShort((short) count);
        for (int i = 0; i < count; i++) {
            lookup.putShort((short) (6 + 2 * count));
        }
        return gsub(lookup.put(subtable).array());
    }

    static GsubSubstitution read(byte[] gsub) throws FontFormatException {
        return tryRead(gsub).orElseThrow();
    }

    static Optional<GsubSubstitution> tryRead(byte[] gsub) throws FontFormatException {
        return read(LayoutTable.read(new FontReader(gsub)), "latn", "dflt");
    }

    static GsubSubstitution readWithClasses(byte[] gsub) throws FontFormatException {
        return GsubSubstitution.read(
                LayoutTable.read(new FontReader(gsub)), Optional.of(gdef()), NUM_GLYPHS, "latn", "dflt").orElseThrow();
    }

    private static GdefTable gdef() {
        try {
            return GdefTable.read(new FontReader(GposKerningTest.gdef()));
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }

    /** Creates a table where the standard ligatures for Latin text use all of the lookups. */
    static byte[] gsub(byte[]... lookups) {
        return gsubWithNested(lookups.length, lookups);
    }

    /** Creates a table where the standard ligatures for Latin text only use a number of lookups at the start. */
    static byte[] gsubWithNested(int count, byte[]... lookups) {
        int[] indexes = new int[count];
        Arrays.setAll(indexes, i -> i);
        return table(list(script("latn", langSys(NONE, 0))), list(tagged("liga", feature(indexes))),
                offsets(lookups));
    }

    /** Creates a single substitution in format 1. */
    static byte[] delta(int delta, int... glyphs) {
        return new Data().int16(1).int16(6).int16(delta).bytes(coverage(glyphs)).toArray();
    }

    /** Creates a single substitution in format 2 from pairs of an ascending glyph and its substitute. */
    static byte[] singles(int... pairs) {
        int[] glyphs = new int[pairs.length / 2];
        Data table = new Data().int16(2).int16(6 + pairs.length).int16(glyphs.length);
        for (int i = 0; i < glyphs.length; i++) {
            glyphs[i] = pairs[2 * i];
            table.int16(pairs[2 * i + 1]);
        }
        return table.bytes(coverage(glyphs)).toArray();
    }

    /** Creates a subtable from ligatures in the order of preference, each with its glyph and all components. */
    static byte[] ligatures(int[]... ligatures) {
        Map<Integer, List<byte[]>> sets = new TreeMap<>();
        for (int[] ligature : ligatures) {
            sets.computeIfAbsent(ligature[1], _ -> new ArrayList<>()).add(
                    new Data().int16(ligature[0]).int16(ligature.length - 1)
                            .bytes(words(Arrays.copyOfRange(ligature, 2, ligature.length))).toArray());
        }
        byte[] coverage = coverage(sets.keySet().stream().mapToInt(Integer::intValue).toArray());
        int offset = 6 + 2 * sets.size();
        Data table = new Data().int16(1).int16(offset).int16(sets.size());
        Data data = new Data().bytes(coverage);
        offset += coverage.length;
        for (List<byte[]> set : sets.values()) {
            byte[] bytes = offsets(set.toArray(byte[][]::new));
            table.int16(offset);
            data.bytes(bytes);
            offset += bytes.length;
        }
        return table.bytes(data.toArray()).toArray();
    }

    static byte[] extension(int type, byte[] subtable) {
        return new Data().bytes(words(1, type, 0, 8)).bytes(subtable).toArray();
    }

    static byte[] coverage(int... glyphs) {
        return new Data().int16(1).int16(glyphs.length).bytes(words(glyphs)).toArray();
    }

    static List<SubstitutedGlyph> glyphs(int... glyphIds) {
        List<SubstitutedGlyph> glyphs = new ArrayList<>();
        for (int i = 0; i < glyphIds.length; i++) {
            glyphs.add(SubstitutedGlyph.of(new ResolvedGlyph('a', Optional.empty(), i, null, glyphIds[i])));
        }
        return glyphs;
    }

    private static String result(GsubSubstitution substitution, int... glyphIds) {
        return substitution.apply(glyphs(glyphIds)).orElseThrow().stream()
                .map(glyph -> glyph.glyphId() + glyph.characters().stream()
                        .map(character -> Integer.toString(character.textIndex()))
                        .collect(Collectors.joining(" ", "[", "]")))
                .collect(Collectors.joining(" "));
    }

    static void assertResult(String expected, GsubSubstitution substitution, int... glyphIds) {
        assertEquals(expected, result(substitution, glyphIds), () -> Arrays.toString(glyphIds));
    }

    private static void assertInvalid(String message, int type, byte[] subtable) {
        String actual = assertThrows(FontFormatException.class,
                () -> read(gsub(lookup(type, 0, subtable)))).getMessage();
        assertTrue(actual.contains(message), actual);
    }

    static void assertError(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage();
        assertTrue(actual.replaceAll(" \\(file offset \\d+\\)", "").startsWith(message), actual);
    }
}
