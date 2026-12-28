package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.LayoutTable.Lookup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static org.junit.jupiter.api.Assertions.*;

class GposKerningTest {

    private static final int PAIR = 2;
    private static final int CHAINED_CONTEXT = 8;
    private static final int EXTENSION = 9;
    private static final int X_ADVANCE = 4;

    // Subtables

    @Test
    void listsGlyphPairs() throws FontFormatException {
        GposPositioning kerning = kerning(pairs(1, 2, -50, 1, 0x9000, 70, 0x8001, 0xFFFF, -32768, 0x8001, 3, 32767));
        assertAdvances(kerning, new int[] { 1, 2 }, -50, 0);
        assertAdvances(kerning, new int[] { 1, 0x9000 }, 70, 0);
        assertAdvances(kerning, new int[] { 0x8001, 0xFFFF }, -32768, 0);
        assertAdvances(kerning, new int[] { 0x8001, 3 }, 32767, 0);
        assertAdvances(kerning, new int[] { 2, 1 }, 0, 0);
        assertAdvances(kerning, new int[] { 1, 3 }, 0, 0);
        assertAdvances(kerning, new int[] { 1 }, 0);
        assertAdvances(kerning, new int[0]);
    }

    @Test
    void combinesClassesOfGlyphs() throws FontFormatException {
        // Glyphs 1 to 3 are covered, with classes 0, 1 and 2. Class 2 is outside of the matrix.
        GposPositioning kerning = kerning(classPairs(X_ADVANCE, 0, coverage(1, 2, 3),
                words(1, 1, 3, 0, 1, 2), words(1, 5, 2, 1, 3), 2, 2, 10, 20, -30, 40));
        assertAdvances(kerning, new int[] { 1, 9 }, 10, 0); // both in class 0
        assertAdvances(kerning, new int[] { 1, 5 }, 20, 0);
        assertAdvances(kerning, new int[] { 2, 9 }, -30, 0);
        assertAdvances(kerning, new int[] { 2, 5 }, 40, 0);
        assertAdvances(kerning, new int[] { 3, 5 }, 0, 0);
        assertAdvances(kerning, new int[] { 2, 6 }, 0, 0);
        assertAdvances(kerning, new int[] { 9, 5 }, 0, 0); // class 0, but not covered
    }

    @Test
    void firstMatchHidesTheOtherSubtables() throws FontFormatException {
        GposPositioning kerning = kerning(
                pairs(1, 2, 0, 1, 3, -5),
                classPairs(X_ADVANCE, 0, coverage(1, 4), words(1, 4, 1, 1), words(1, 9, 1, 1), 2, 2, 0, 7, 0, 8),
                pairs(1, 2, 100, 1, 3, 100, 1, 6, 100, 4, 5, 100, 5, 6, 100));
        assertAdvances(kerning, new int[] { 1, 2 }, 0, 0); // listed as zero
        assertAdvances(kerning, new int[] { 1, 3 }, -5, 0);
        assertAdvances(kerning, new int[] { 1, 9 }, 7, 0); // the first subtable covers glyph 1, but not this pair
        assertAdvances(kerning, new int[] { 1, 6 }, 0, 0); // zero for class 0
        assertAdvances(kerning, new int[] { 4, 5 }, 0, 0);
        assertAdvances(kerning, new int[] { 5, 6 }, 100, 0); // not covered by the others
    }

    @Test
    void lookupsAddUp() throws FontFormatException {
        GposPositioning kerning = read(gpos(
                lookup(PAIR, 0, pairs(1, 2, 0), pairs(1, 2, 1000)),
                lookup(PAIR, 0, pairs(1, 2, -30, 2, 3, 4)),
                lookup(PAIR, 0, pairs(1, 2, -5))));
        assertAdvances(kerning, new int[] { 1, 2, 3 }, -35, 4, 0);
    }

    @Test
    void sumsExceedSixteenBits() throws FontFormatException {
        byte[][] lookups = new byte[100][];
        Arrays.fill(lookups, lookup(PAIR, 0, pairs(1, 1, -32768)));
        assertAdvances(read(gpos(lookups)), new int[] { 1, 1, 1 }, -3_276_800, -3_276_800, 0);
    }

    /** What follows a pair depends on whether there is a value format for the right glyph, not on the values. */
    @Test
    void rightValuesEndThePair() throws FontFormatException {
        int[] glyphs = { 1, 1, 1, 1, 1 };
        assertAdvances(kerning(pairs(1, 1, -5)), glyphs, -5, -5, -5, -5, 0);
        assertAdvances(kerning(classPairs(X_ADVANCE, X_ADVANCE, coverage(1), words(1, 0, 0), words(1, 0, 0), 1, 1,
                -5, 3)), glyphs, -5, 3, -5, 3, 0);
        int yAdvance = 8;
        for (int rightFormat : new int[] { X_ADVANCE, yAdvance }) {
            byte[] table = glyphPairs(X_ADVANCE, rightFormat, coverage(1), words(1, 1, -5, 0));
            assertAdvances(kerning(table), glyphs, -5, 0, -5, 0, 0);
        }
        // Without a match, the right glyph can start a pair.
        byte[] table = glyphPairs(X_ADVANCE, X_ADVANCE, coverage(1), words(1, 2, -5, 3));
        assertAdvances(kerning(table), new int[] { 1, 1, 2, 2 }, 0, -5, 3, 0);
        // The next lookup starts with all pairs again.
        assertAdvances(read(gpos(lookup(PAIR, 0, table), lookup(PAIR, 0, pairs(2, 2, 7)))),
                new int[] { 1, 2, 2 }, -5, 10, 0);
    }

    @Test
    void neitherFormatStillMatches() throws FontFormatException {
        GposPositioning kerning = kerning(glyphPairs(0, 0, coverage(1), words(1, 1)), pairs(1, 1, 5, 1, 2, 6));
        assertAdvances(kerning, new int[] { 1, 1, 2 }, 0, 6, 0);
    }

    @Test
    void readsAllValueFormats() throws FontFormatException {
        // Each field that is not supported has a value that would be an invalid offset.
        int[] fields = { -1, -2, -3, 0x7001, 0x7002, 0x7003, 0x7004, 0x7005, 0x7006, 0x7007 };
        for (int format = 0; format < 1 << fields.length; format++) {
            int[] record = selectFields(fields, format);
            ValueRecord expected = new ValueRecord(
                    (format & 1) == 0 ? 0 : -1, (format & 2) == 0 ? 0 : -2, (format & 4) == 0 ? 0 : -3);
            FontReader reader = new FontReader(words(record));
            assertEquals(expected, ValueRecord.read(reader, format, reader, GposVariations.NONE));
            assertEquals(ValueRecord.size(format), reader.position());
        }
        // Both formats together, where every record must have the right size
        int left = 0x4F;
        int right = 0x8016;
        GposPositioning kerning = kerning(glyphPairs(left, right, coverage(5),
                words(2, 6, 10, 20, 30, 99, 99, 40, 50, 99, 99, 7, -1, -2, -3, 99, 99, -4, -5, 99, 99)));
        assertArrayEquals(new ValueRecord[] { new ValueRecord(10, 20, 30), new ValueRecord(0, 40, 50) },
                kerning.adjustments(new int[] { 5, 6 }).kerning());
        assertArrayEquals(new ValueRecord[] { new ValueRecord(-1, -2, -3), new ValueRecord(0, -4, -5) },
                kerning.adjustments(new int[] { 5, 7 }).kerning());
    }

    private static int[] selectFields(int[] fields, int format) {
        int[] selected = new int[Integer.bitCount(format)];
        int count = 0;
        for (int i = 0; i < fields.length; i++) {
            if ((format & 1 << i) != 0) {
                selected[count++] = fields[i];
            }
        }
        return selected;
    }

    // Lookups

    @Test
    void resolvesExtensions() throws FontFormatException {
        byte[] classes = classPairs(
                X_ADVANCE, 0, coverage(1, 2), words(1, 0, 0), words(1, 0, 0), 1, 1, 9);
        GposPositioning kerning = read(gpos(
                lookup(EXTENSION, 0, extension(PAIR, pairs(1, 2, -50)), extension(PAIR, classes)),
                lookup(PAIR, 0, pairs(1, 2, 1))));
        assertAdvances(kerning, new int[] { 1, 2, 3 }, -49, 9, 0);
    }

    @Test
    void extensionsReachBeyondShortOffsets() throws FontFormatException {
        int distance = 0x12345;
        byte[] table = gpos(lookup(EXTENSION, 0, words(1, PAIR, distance >> 16, distance)));
        byte[] target = pairs(1, 2, -50);
        byte[] data = Arrays.copyOf(table, table.length - 8 + distance + target.length);
        System.arraycopy(target, 0, data, table.length - 8 + distance, target.length);
        assertAdvances(read(data), new int[] { 1, 2 }, -50, 0);
        assertThrows(FontFormatException.class, () -> read(Arrays.copyOf(data, data.length - 1)));
    }

    @Test
    void leavesOutOtherTypesOfLookups() throws FontFormatException {
        byte[] garbage = words(0xFFFF, 0xFFFF, 0xFFFF, 0xFFFF);
        GposPositioning kerning = read(gpos(
                lookup(CHAINED_CONTEXT, Lookup.USE_MARK_FILTERING_SET, garbage),
                lookup(EXTENSION, 0, words(1, CHAINED_CONTEXT, 0xFFFF, 0xFFFF), garbage),
                lookup(PAIR, 0, pairs(1, 2, -50)),
                lookup(EXTENSION, 0, extension(EXTENSION, extension(PAIR, pairs(1, 2, 100))))));
        assertAdvances(kerning, new int[] { 1, 2 }, -50, 0);
        assertEquals(Optional.empty(), tryRead(gpos(lookup(CHAINED_CONTEXT, 0, garbage))));
    }

    @Test
    void withoutAnyPossiblePairThereIsNoKerning() throws FontFormatException {
        for (byte[] subtable : new byte[][] {
                pairs(), glyphPairs(X_ADVANCE, 0, coverage(1, 2), words(0), words(0)),
                classPairs(X_ADVANCE, 0, coverage(), words(1, 0, 0), words(1, 0, 0), 1, 1, 5),
                classPairs(X_ADVANCE, 0, coverage(1), words(1, 0, 0), words(1, 0, 0), 1, 0) }) {
            assertEquals(Optional.empty(), tryRead(gpos(lookup(PAIR, 0, subtable))));
        }
        assertEquals(Optional.empty(), tryRead(gpos(lookup(PAIR, 0), lookup(EXTENSION, 0))));
        assertEquals(Optional.empty(), tryRead(gpos()));
        assertTrue(tryRead(gpos(lookup(PAIR, 0, pairs(1, 2, 0)))).isPresent()); // a listed pair counts
    }

    @Test
    void usesOnlyTheKerningOfTheScriptAndLanguage() throws FontFormatException {
        LayoutTable table = LayoutTable.read(new FontReader(table(
                list(script("DFLT", langSys(NONE, 0)),
                        script("latn", langSys(4, 1, 3), tagged("DEU ", langSys(NONE, 2))),
                        script("thai", langSys(NONE, 3))),
                list(tagged("kern", feature(0)), tagged("kern", feature(1)), tagged("kern", feature(2)),
                        tagged("dist", feature(3)), tagged("cpsp", feature(3))),
                offsets(lookup(PAIR, 0, pairs(1, 2, 10)), lookup(PAIR, 0, pairs(1, 2, 20)),
                        lookup(PAIR, 0, pairs(1, 2, 30)), lookup(PAIR, 0, pairs(1, 2, 100))))));
        String[] selections = {
                "latn", "dflt", "20", "latn", "DEU ", "30", "latn", "FRA ", "20", "cyrl", "dflt", "10" };
        for (int i = 0; i < selections.length; i += 3) {
            GposPositioning kerning = GposPositioning.readKerning(
                    table, Optional.empty(), selections[i], selections[i + 1]).orElseThrow();
            assertAdvances(kerning, new int[] { 1, 2 }, Integer.parseInt(selections[i + 2]), 0);
        }
        assertEquals(Optional.empty(), GposPositioning.readKerning(table, Optional.empty(), "thai", "dflt"));
        assertThrows(IllegalArgumentException.class,
                () -> GposPositioning.readKerning(table, Optional.empty(), "latin", "dflt"));
    }

    // Explanation

    @Test
    void tracesTheSourceOfEveryPair() throws FontFormatException {
        byte[] empty = pairs();
        byte[] both = glyphPairs(X_ADVANCE, 7, coverage(1), words(1, 2, -50, 3, 4, 5));
        byte[] classes = classPairs(X_ADVANCE, 0, coverage(1, 2), words(1, 1, 2, 0, 1), words(1, 2, 1, 1), 2, 2,
                0, -7, 0, -9);
        GdefTable gdef = GdefTable.read(new FontReader(gdef()));
        GposPositioning kerning = tryRead(gpos(
                lookup(CHAINED_CONTEXT, 0, words(0)), // neither this one nor the empty subtable shifts the indexes
                lookup(PAIR, 0, empty, both),
                lookup(EXTENSION, Lookup.IGNORE_MARKS, extension(PAIR, classes))), Optional.of(gdef)).orElseThrow();

        int[] glyphs = { 1, 2, 5, 2 };
        List<PairAdjustment> trace = new ArrayList<>();
        ValueRecord[] adjustments = kerning.adjustments(glyphs, trace::add).kerning();
        PairAdjustment.GposSource pair = new PairAdjustment.GposSource(1, 1, false, Optional.empty());
        assertEquals(List.of(
                new PairAdjustment(0, 1, new ValueRecord(0, 0, -50), Optional.of(new ValueRecord(3, 4, 5)), pair),
                new PairAdjustment(0, 1, new ValueRecord(0, 0, -7), Optional.empty(), classSource(0, 1)),
                new PairAdjustment(1, 3, new ValueRecord(0, 0, -9), Optional.empty(), classSource(1, 1))), trace);
        assertArrayEquals(kerning.adjustments(glyphs).kerning(), adjustments);
        assertArrayEquals(new ValueRecord[] { new ValueRecord(0, 0, -57), new ValueRecord(3, 4, -4),
                ValueRecord.ZERO, ValueRecord.ZERO }, adjustments);
    }

    private static PairAdjustment.GposSource classSource(int left, int right) {
        return new PairAdjustment.GposSource(2, 0, true, Optional.of(new PairAdjustment.ClassPair(left, right)));
    }

    /** They explain why later subtables have no effect. */
    @Test
    void tracesPairsWithZeroValues() throws FontFormatException {
        List<PairAdjustment> trace = new ArrayList<>();
        kerning(pairs(1, 2, 0), pairs(1, 2, -50)).adjustments(new int[] { 1, 2 }, trace::add);
        assertEquals(List.of(new PairAdjustment(0, 1, ValueRecord.ZERO, Optional.empty(),
                new PairAdjustment.GposSource(0, 0, false, Optional.empty()))), trace);
    }

    // Skipped glyphs

    /** Glyph 3 is a base, 4 a ligature, 5 and 6 are marks with attachment classes 1 and 2, and 7 has no class. */
    @ParameterizedTest
    @CsvSource({
            "0x00, ''",
            "0x01, ''", // only for cursive attachment
            "0x02, 3",
            "0x04, 4",
            "0x08, 5 6",
            "0x0E, 3 4 5 6",
            "0x100, 6",
            "0x200, 5",
            "0x300, 5 6",
            "0x108, 5 6",
            "0x10, 5", // the set contains glyph 6
            "0x110, 5", // and takes precedence over the class
            "0x18, 5 6",
    })
    void skipsGlyphsAccordingToTheFlags(String flags, String skipped) throws FontFormatException {
        byte[] gpos = gpos(lookup(PAIR, Integer.decode(flags), 1, pairs(1, 2, -50)));
        GdefTable gdef = GdefTable.read(new FontReader(gdef()));
        GposPositioning kerning = tryRead(gpos, Optional.of(gdef)).orElseThrow();
        for (int glyph = 3; glyph <= 7; glyph++) {
            int expected = skipped.contains(Integer.toString(glyph)) ? -50 : 0;
            assertAdvances(kerning, new int[] { 1, glyph, 2 }, expected, 0, 0);
            assertAdvances(kerning, new int[] { glyph, 1, glyph, glyph, 2, glyph }, 0, expected, 0, 0, 0, 0);
            assertAdvances(read(gpos), new int[] { 1, glyph, 2 }, 0, 0, 0); // no classes
        }
    }

    @Test
    void skippedGlyphsAreNotPartOfAPair() throws FontFormatException {
        byte[] gpos = gpos(
                lookup(PAIR, Lookup.IGNORE_MARKS, pairs(1, 5, -50, 5, 1, -50, 5, 5, -50, 1, 1, -7)),
                lookup(PAIR, 0, pairs(1, 5, 3)));
        GposPositioning kerning = tryRead(gpos, Optional.of(GdefTable.read(new FontReader(gdef())))).orElseThrow();
        assertAdvances(kerning, new int[] { 5, 1, 5, 5, 1 }, 0, -4, 0, 0, 0);
    }

    @Test
    void ignoreMarksSupersedesTheMarkFilteringSet() throws FontFormatException {
        int flags = Lookup.IGNORE_MARKS | Lookup.USE_MARK_FILTERING_SET;
        byte[] data = gpos(lookup(PAIR, flags, 99, pairs(1, 2, -50)));
        GdefTable gdef = GdefTable.read(new FontReader(gdef()));
        // The unused index does not refer to a real set.
        GposPositioning kerning = tryRead(data, Optional.of(gdef)).orElseThrow();
        assertAdvances(kerning, new int[] { 1, 5, 6, 2 }, -50, 0, 0, 0);
    }

    @Test
    void markFilteringSetHasToExist() throws FontFormatException {
        byte[] gpos = gpos(lookup(PAIR, Lookup.USE_MARK_FILTERING_SET, 2, pairs(1, 2, -50)));
        GdefTable gdef = GdefTable.read(new FontReader(gdef()));
        assertError("mark glyph sets: mark glyph set 2 is out of range, count is 2",
                () -> tryRead(gpos, Optional.of(gdef)));
        GdefTable withoutSets = GdefTable.read(new FontReader(words(1, 0, 0, 0, 0, 0)));
        assertError("GDEF has no mark glyph sets", () -> tryRead(gpos, Optional.of(withoutSets)));
    }

    // Malformed data

    @Test
    void rejectsInvalidSubtables() {
        assertInvalid("unsupported pair adjustment format 3", words(3, 0, 0, 0, 0));
        assertInvalid("2 glyphs are covered, but there are only 1 pair sets",
                words(1, 12, X_ADVANCE, 0, 1, 20, 1, 2, 1, 2, 0));
        assertInvalid("right glyph 5 is not greater than the previous one 5",
                glyphPairs(X_ADVANCE, 0, coverage(1), words(2, 5, 1, 5, 2)));
        assertInvalid("right glyph 4 is not greater than the previous one 5",
                glyphPairs(X_ADVANCE, 0, coverage(1), words(2, 5, 1, 4, 2)));
        assertInvalid("points into the header", words(1, 8, X_ADVANCE, 0, 0, 1, 0));
        assertInvalid("points into the header", words(1, 12, X_ADVANCE, 0, 1, 10, 1, 1, 7));
        // More than 2^37 bytes, which wraps around to a small int
        assertInvalid("class pairs is out of bounds", words(2, 16, 0xFFFF, 0xFFFF, 16, 16, 0xFFFF, 0xFFFF, 1, 0, 0));
        assertInvalid("class pairs is out of bounds", words(2, 16, 0xFF, 0, 16, 16, 0x8000, 0x2000, 1, 0, 0));
    }

    @Test
    void rejectsInvalidExtensions() {
        for (byte[] extension : new byte[][] {
                words(2, PAIR, 0, 8), words(1, PAIR, 0, 7), words(1, PAIR, 0, 0), words(1, PAIR, 0xFFFF, 0xFFFF),
                words(1, PAIR, 0) }) {
            assertThrows(FontFormatException.class, () -> read(gpos(lookup(EXTENSION, 0, extension))));
        }
        assertError("lookup subtable 1, offset 2: type 8 differs from the other subtables of the lookup",
                () -> read(gpos(lookup(EXTENSION, 0,
                        extension(PAIR, pairs(1, 2, 3)), extension(CHAINED_CONTEXT, words(1))))));
    }

    /** One bad subtable could expose values of later ones, so nothing is used. */
    @Test
    void malformedPartRejectsAllOfTheKerning() {
        assertThrows(FontFormatException.class,
                () -> read(gpos(lookup(PAIR, 0, pairs(1, 2, 3)), lookup(PAIR, 0, words(9)))));
    }

    @Test
    void rejectsEveryTruncatedLength() throws FontFormatException {
        byte[] classes = classPairs(
                X_ADVANCE, 0, words(2, 1, 1, 2, 0), words(1, 1, 1, 1), words(2, 1, 5, 6, 1), 2, 2, 1, 2, 3, 4);
        for (byte[] lookup : new byte[][] {
                lookup(PAIR, 0, glyphPairs(X_ADVANCE, X_ADVANCE, coverage(1), words(2, 2, 3, 4, 5, 6, 7))),
                lookup(PAIR, 0, classes),
                lookup(EXTENSION, 0, extension(PAIR, pairs(1, 2, 3))) }) {
            byte[] data = gpos(lookup);
            read(data);
            for (int length = 0; length < data.length; length++) {
                byte[] truncated = Arrays.copyOf(data, length);
                assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
            }
        }
    }

    @Test
    void limitsTheNumberOfSubtables() throws FontFormatException {
        for (int count : new int[] { GposPositioning.MAX_SUBTABLES, GposPositioning.MAX_SUBTABLES + 1 }) {
            byte[] data = gposWithSharedSubtable(count, pairs(1, 2, -50));
            if (count <= GposPositioning.MAX_SUBTABLES) {
                assertAdvances(read(data), new int[] { 1, 2 }, -50, 0);
            } else {
                assertError("kern feature has more than 4096 subtables", () -> read(data));
            }
        }
    }

    @Test
    void limitsTheAmountOfSharedData() {
        // 1000 subtables with the same 60,000 pairs
        int[] set = new int[1 + 2 * 60_000];
        set[0] = 60_000;
        for (int i = 0; i < set[0]; i++) {
            set[1 + 2 * i] = i;
        }
        byte[] subtable = glyphPairs(X_ADVANCE, 0, coverage(1), words(set));
        byte[] data = gposWithSharedSubtable(1000, subtable);
        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertError("kern feature has more than 16777216 bytes", () -> read(data)));
    }

    @Test
    void countsSharedClassMatricesTowardsTheLimit() {
        byte[] subtable = classPairs(X_ADVANCE, 0, coverage(1), words(1, 0, 0), words(1, 0, 0),
                150, 200, new int[30_000]);
        byte[] data = gposWithSharedSubtable(300, subtable);
        assertError("kern feature has more than 16777216 bytes", () -> read(data));
    }

    private static byte[] gposWithSharedSubtable(int count, byte[] subtable) {
        ByteBuffer lookup = ByteBuffer.allocate(6 + 2 * count + subtable.length);
        lookup.putShort((short) PAIR).putShort((short) 0).putShort((short) count);
        for (int i = 0; i < count; i++) {
            lookup.putShort((short) (6 + 2 * count));
        }
        return gpos(lookup.put(subtable).array());
    }

    /** Many glyphs share a set. Reading it again for each of them would exceed the limit. */
    @Test
    void sharedPairSetsAreReadOnce() throws FontFormatException {
        int count = 0x7000;
        int[] set = new int[1 + 2 * 1000];
        set[0] = 1000;
        for (int i = 0; i < 1000; i++) {
            set[1 + 2 * i] = i;
            set[2 + 2 * i] = -i;
        }
        Data header = new Data().int16(1).int16(10 + 2 * count).int16(X_ADVANCE).int16(0).int16(count);
        byte[] coverage = words(2, 1, 0, count - 1, 0);
        for (int i = 0; i < count; i++) {
            header.int16(10 + 2 * count + coverage.length);
        }
        GposPositioning kerning = kerning(header.bytes(coverage).bytes(words(set)).toArray());
        assertAdvances(kerning, new int[] { count - 1, 999, 5, 0x7000 }, -999, -5, 0, 0);
    }

    // Helpers

    private static GposPositioning kerning(byte[]... subtables) throws FontFormatException {
        return read(gpos(lookup(PAIR, 0, subtables)));
    }

    private static GposPositioning read(byte[] gpos) throws FontFormatException {
        return tryRead(gpos).orElseThrow();
    }

    private static Optional<GposPositioning> tryRead(byte[] gpos) throws FontFormatException {
        return tryRead(gpos, Optional.empty());
    }

    private static Optional<GposPositioning> tryRead(byte[] gpos, Optional<GdefTable> gdef) throws FontFormatException {
        return GposPositioning.readKerning(LayoutTable.read(new FontReader(gpos)), gdef, "latn", "dflt");
    }

    /** Creates a table where the kerning for Latin text uses all of the lookups. */
    static byte[] gpos(byte[]... lookups) {
        int[] indexes = new int[lookups.length];
        Arrays.setAll(indexes, i -> i);
        return table(list(script("latn", langSys(NONE, 0))), list(tagged("kern", feature(indexes))),
                offsets(lookups));
    }

    /** Creates a subtable from triples of the left glyph, the right glyph and the change of the left advance. */
    static byte[] pairs(int... triples) {
        Map<Integer, Map<Integer, Integer>> values = new TreeMap<>();
        for (int i = 0; i < triples.length; i += 3) {
            values.computeIfAbsent(triples[i], _ -> new TreeMap<>()).put(triples[i + 1], triples[i + 2]);
        }
        byte[][] sets = values.values().stream().map(set -> {
            Data data = new Data().int16(set.size());
            set.forEach((glyph, value) -> data.int16(glyph).int16(value));
            return data.toArray();
        }).toArray(byte[][]::new);
        return glyphPairs(X_ADVANCE, 0,
                coverage(values.keySet().stream().mapToInt(Integer::intValue).toArray()), sets);
    }

    /** Creates a subtable in format 1. */
    static byte[] glyphPairs(int leftFormat, int rightFormat, byte[] coverage, byte[]... sets) {
        int offset = 10 + 2 * sets.length;
        Data table = new Data().int16(1).int16(offset).int16(leftFormat).int16(rightFormat).int16(sets.length);
        offset += coverage.length;
        for (byte[] set : sets) {
            table.int16(offset);
            offset += set.length;
        }
        table.bytes(coverage);
        for (byte[] set : sets) {
            table.bytes(set);
        }
        return table.toArray();
    }

    /** Creates a subtable in format 2. */
    private static byte[] classPairs(
            int leftFormat, int rightFormat, byte[] coverage, byte[] leftClasses, byte[] rightClasses,
            int leftCount, int rightCount, int... matrix) {
        int offset = 16 + 2 * matrix.length;
        return new Data().int16(2).int16(offset).int16(leftFormat).int16(rightFormat)
                .int16(offset + coverage.length).int16(offset + coverage.length + leftClasses.length)
                .int16(leftCount).int16(rightCount)
                .bytes(words(matrix)).bytes(coverage).bytes(leftClasses).bytes(rightClasses).toArray();
    }

    private static byte[] extension(int type, byte[] subtable) {
        return new Data().bytes(words(1, type, 0, 8)).bytes(subtable).toArray();
    }

    private static byte[] coverage(int... glyphs) {
        return new Data().int16(1).int16(glyphs.length).bytes(words(glyphs)).toArray();
    }

    /** See {@link #skipsGlyphsAccordingToTheFlags}. The second of two sets of marks contains glyph 6. */
    static byte[] gdef() {
        byte[] classes = words(1, 3, 4, GdefTable.BASE, GdefTable.LIGATURE, GdefTable.MARK, GdefTable.MARK);
        byte[] attachmentClasses = words(1, 5, 2, 1, 2);
        byte[] sets = words(1, 2, 0, 12, 0, 16, 1, 0, 1, 1, 6);
        return new Data().int16(1).int16(2).int16(14).int16(0).int16(0)
                .int16(14 + classes.length).int16(14 + classes.length + attachmentClasses.length)
                .bytes(classes).bytes(attachmentClasses).bytes(sets).toArray();
    }

    /** Expects that nothing but the advances changes. */
    private static void assertAdvances(GposPositioning kerning, int[] glyphs, int... expected)
            throws FontFormatException {
        ValueRecord[] records = Arrays.stream(expected).mapToObj(value -> new ValueRecord(0, 0, value))
                .toArray(ValueRecord[]::new);
        assertArrayEquals(records, kerning.adjustments(glyphs).kerning(), () -> Arrays.toString(glyphs));
    }

    private static void assertInvalid(String message, byte[] subtable) {
        String actual = assertThrows(FontFormatException.class, () -> kerning(subtable)).getMessage();
        assertTrue(actual.contains(message), actual);
    }

    private static void assertError(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage();
        assertTrue(actual.replaceAll(" \\(file offset \\d+\\)", "").startsWith(message), actual);
    }
}
