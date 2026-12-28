package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.GposPositioning.Adjustments;
import com.zergatul.font.ttf.Substitutions.FigureSpacing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GposKerningTest.gdef;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.GsubSubstitutionTest.assertError;
import static com.zergatul.font.ttf.GsubSubstitutionTest.coverage;
import static com.zergatul.font.ttf.GsubSubstitutionTest.extension;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** Single adjustments, and features other than kerning. See {@link GposKerningTest} for pairs. */
class GposPositioningTest {

    private static final int SINGLE = 1;
    private static final int PAIR = 2;
    private static final int CHAINED_CONTEXT = 8;
    private static final int EXTENSION = 9;

    private static final int Y_PLACEMENT = 2;
    private static final int X_ADVANCE = 4;

    private static final Substitutions SMALL_CAPS = Substitutions.NONE.withLowercaseSmallCaps(true);
    private static final Substitutions TABULAR = Substitutions.NONE.with(FigureSpacing.TABULAR);

    // Single adjustments

    @Test
    void formatOneHasTheSameValueForAllGlyphs() throws FontFormatException {
        GposPositioning positioning = smallCaps(lookup(SINGLE, 0,
                shared(7, words(2, 2, 3, 5, 0, 0x9000, 0x9000, 3), -10, 200, 30)));
        ValueRecord value = new ValueRecord(-10, 200, 30);
        assertPositioning(positioning, new int[] { 2, 3, 5, 6, 0x9000, 3 },
                ValueRecord.ZERO, value, value, ValueRecord.ZERO, value, value);
        assertPositioning(positioning, new int[0]);
    }

    @Test
    void formatTwoHasOneValueForEachGlyph() throws FontFormatException {
        // The offset of a device table is skipped, and so is the vertical advance.
        GposPositioning positioning = smallCaps(lookup(SINGLE, 0, individual(
                0x4F, coverage(3, 7), 1, 2, 3, 99, 0x7001, -4, -5, -6, 99, 0x7002)));
        assertPositioning(positioning, new int[] { 7, 3, 4 },
                new ValueRecord(-4, -5, -6), new ValueRecord(1, 2, 3), ValueRecord.ZERO);
        // More values than glyphs are harmless.
        assertAdvances(smallCaps(lookup(SINGLE, 0, individual(X_ADVANCE, coverage(3), 10, 20))),
                new int[] { 3 }, 10);
    }

    @Test
    void firstMatchHidesTheOtherSubtables() throws FontFormatException {
        GposPositioning positioning = smallCaps(lookup(SINGLE, 0,
                individual(X_ADVANCE, coverage(1, 2), 0, 5), shared(0, coverage(3)),
                shared(X_ADVANCE, coverage(1, 2, 3, 4), 100)));
        assertAdvances(positioning, new int[] { 1, 2, 3, 4 }, 0, 5, 0, 100);
    }

    @Test
    void lookupsAddUpWithoutSkippingAny() throws FontFormatException {
        GposPositioning positioning = smallCaps(
                lookup(SINGLE, 0, shared(X_ADVANCE, coverage(1), 5)),
                lookup(PAIR, 0, pairs(1, 1, -7)),
                lookup(EXTENSION, 0, extension(SINGLE, shared(Y_PLACEMENT, coverage(1), 9)),
                        extension(SINGLE, individual(X_ADVANCE, coverage(1, 2), 100, 200))));
        assertPositioning(positioning, new int[] { 1, 1, 2 },
                new ValueRecord(0, 9, -2), new ValueRecord(0, 9, 5), new ValueRecord(0, 0, 200));
    }

    /** See {@link GposKerningTest#skipsGlyphsAccordingToTheFlags} for the classes of the glyphs. */
    @ParameterizedTest
    @CsvSource({
            "0x00, ''", "0x01, ''", "0x02, 3", "0x04, 4", "0x08, 5 6", "0x100, 6", "0x200, 5", "0x10, 5", "0x110, 5",
            "0x18, 5 6",
    })
    void skipsGlyphsAccordingToTheFlags(String flags, String skipped) throws FontFormatException {
        byte[] gpos = features("smcp", new int[] { 0 },
                lookup(SINGLE, Integer.decode(flags), 1, shared(X_ADVANCE, coverage(3, 4, 5, 6, 7), 5)));
        GposPositioning positioning = tryRead(gpos, Optional.of(GdefTable.read(new FontReader(gdef()))), SMALL_CAPS)
                .orElseThrow();
        for (int glyph = 3; glyph <= 7; glyph++) {
            int expected = skipped.contains(Integer.toString(glyph)) ? 0 : 5;
            assertAdvances(positioning, new int[] { glyph, 1, glyph }, expected, 0, expected);
            assertAdvances(tryRead(gpos, SMALL_CAPS).orElseThrow(), new int[] { glyph }, 5); // no classes
        }
    }

    @Test
    void kerningCanHaveSingleAdjustments() throws FontFormatException {
        LayoutTable table = LayoutTable.read(new FontReader(GposKerningTest.gpos(
                lookup(SINGLE, 0, shared(X_ADVANCE, coverage(1), 5)), lookup(PAIR, 0, pairs(1, 1, -7)))));
        List<PairAdjustment> trace = new ArrayList<>();
        Adjustments adjustments = GposPositioning.readKerning(table, Optional.empty(), "latn", "dflt").orElseThrow()
                .adjustments(new int[] { 1, 1 }, trace::add);
        assertArrayEquals(new ValueRecord[] { advance(-2), advance(5) }, adjustments.kerning());
        assertArrayEquals(new ValueRecord[] { ValueRecord.ZERO, ValueRecord.ZERO }, adjustments.positioning());
        assertEquals(List.of(new PairAdjustment(0, 1, advance(-7), Optional.empty(),
                new PairAdjustment.GposSource(1, 0, false, Optional.empty()))), trace);
    }

    // Selection

    @Test
    void usesTheSelectedFeaturesAndTheRequiredOnes() throws FontFormatException {
        byte[] gpos = table(
                list(script("DFLT", langSys(NONE, 0)),
                        script("latn", langSys(4, 0, 1, 2, 3), tagged("DEU ", langSys(NONE, 1)))),
                list(tagged("kern", feature(0)), tagged("rlig", feature(1)), tagged("smcp", feature(2, 1)),
                        tagged("tnum", feature(3)), tagged("zero", feature(4))),
                offsets(advances(1), advances(10), advances(100), advances(1000), advances(10_000)));
        assertEquals(Optional.empty(), tryRead(gpos, Substitutions.NONE));
        assertAdvances(tryRead(gpos, Substitutions.STANDARD).orElseThrow(), new int[] { 1 }, 10_010);
        assertAdvances(tryRead(gpos, SMALL_CAPS).orElseThrow(), new int[] { 1 }, 10_110);
        assertAdvances(tryRead(gpos, SMALL_CAPS.with(FigureSpacing.TABULAR)).orElseThrow(), new int[] { 1 }, 11_110);

        LayoutTable table = LayoutTable.read(new FontReader(gpos));
        GposPositioning german = GposPositioning.readFeatures(
                table, Optional.empty(), "latn", "DEU ", SMALL_CAPS).orElseThrow();
        assertAdvances(german, new int[] { 1 }, 10);
        assertEquals(Set.of(), german.features());
        assertEquals(Optional.empty(),
                GposPositioning.readFeatures(table, Optional.empty(), "cyrl", "dflt", SMALL_CAPS));
        for (Substitutions requested : List.of(Substitutions.NONE, SMALL_CAPS)) {
            assertThrows(IllegalArgumentException.class,
                    () -> GposPositioning.readFeatures(table, Optional.empty(), "latin", "dflt", requested));
        }
    }

    /** Otherwise it would apply without kerning, or together with that of the kern table. */
    @Test
    void requiredKerningIsStillKerning() throws FontFormatException {
        LayoutTable table = LayoutTable.read(new FontReader(table(list(script("latn", langSys(0, 1))),
                list(tagged("kern", feature(0)), tagged("smcp", feature(1))), offsets(advances(1), advances(10)))));
        assertAdvances(GposPositioning.readFeatures(table, Optional.empty(), "latn", "dflt", SMALL_CAPS)
                .orElseThrow(), new int[] { 1 }, 10);
        assertArrayEquals(new ValueRecord[] { advance(1) }, GposPositioning.readKerning(
                table, Optional.empty(), "latn", "dflt").orElseThrow().adjustments(new int[] { 1 }).kerning());
    }

    @Test
    void sharedLookupsApplyOnceAndCountAsKerning() throws FontFormatException {
        LayoutTable table = LayoutTable.read(new FontReader(table(
                list(script("latn", langSys(NONE, 0, 1, 2))),
                list(tagged("kern", feature(2, 0)), tagged("smcp", feature(1, 0)), tagged("tnum", feature(1, 0, 3))),
                offsets(lookup(PAIR, 0, pairs(1, 1, -1)), lookup(PAIR, 0, pairs(1, 1, -10)),
                        lookup(PAIR, 0, pairs(1, 1, -100)), lookup(CHAINED_CONTEXT, 0, words(9))))));
        Optional<GposPositioning> kerning = GposPositioning.readKerning(table, Optional.empty(), "latn", "dflt");
        Optional<GposPositioning> features = GposPositioning.readFeatures(
                table, Optional.empty(), "latn", "dflt", SMALL_CAPS.with(FigureSpacing.TABULAR));
        int[] glyphs = { 1, 1 };
        assertAdvances(features.orElseThrow(), glyphs, -11, 0);

        List<PairAdjustment> trace = new ArrayList<>();
        Adjustments both = GposPositioning.combine(kerning, features).orElseThrow().adjustments(glyphs, trace::add);
        assertArrayEquals(new ValueRecord[] { advance(-101), ValueRecord.ZERO }, both.kerning());
        assertArrayEquals(new ValueRecord[] { advance(-10), ValueRecord.ZERO }, both.positioning());
        assertEquals(Set.of("smcp", "tnum"), both.effectiveFeatures());
        // Only the kerning is explained, in the order of the lookups instead of the feature.
        assertEquals(List.of(0, 2), trace.stream()
                .map(pair -> ((PairAdjustment.GposSource) pair.source()).lookup()).toList());

        assertSame(kerning, GposPositioning.combine(kerning, Optional.empty()));
        assertEquals(features, GposPositioning.combine(Optional.empty(), features));
        assertEquals(Optional.empty(), GposPositioning.combine(Optional.empty(), Optional.empty()));
    }

    @Test
    void tellsWhichFeaturesAreUsableAndEffective() throws FontFormatException {
        byte[] gpos = table(list(script("latn", langSys(NONE, 0, 1, 2, 3))),
                list(tagged("c2sc", feature(2)), tagged("liga", feature(3)), tagged("smcp", feature(0)),
                        tagged("tnum", feature(1))),
                offsets(advances(5), lookup(SINGLE, 0, individual(X_ADVANCE, coverage(1, 2), 0, 7)),
                        lookup(CHAINED_CONTEXT, 0, words(9)), lookup(SINGLE, 0, shared(X_ADVANCE, coverage(), 5))));
        GposPositioning positioning = tryRead(gpos, Substitutions.STANDARD.withLowercaseSmallCaps(true)
                .withUppercaseSmallCaps(true).with(FigureSpacing.TABULAR)).orElseThrow();
        assertEquals(Set.of("smcp", "tnum"), positioning.features());
        assertEquals(Set.of("smcp"), positioning.adjustments(new int[] { 1 }).effectiveFeatures()); // zero for tnum
        assertEquals(Set.of("tnum"), positioning.adjustments(new int[] { 2 }).effectiveFeatures());
        assertEquals(Set.of(), positioning.adjustments(new int[] { 3 }).effectiveFeatures());
        assertEquals(Optional.empty(), tryRead(gpos, Substitutions.STANDARD));
    }

    // Malformed data

    @Test
    void rejectsInvalidSubtables() {
        assertInvalid("unsupported single adjustment format 3", words(3, 0, 0));
        assertInvalid("unsupported single adjustment format 0", words(0, 0, 0));
        assertInvalid("2 glyphs are covered, but there are only 1 values",
                individual(X_ADVANCE, coverage(1, 2), 5));
        assertInvalid("points into the header", words(1, 6, X_ADVANCE, 1, 1, 7)); // overlaps the value
        assertInvalid("points into the header", words(2, 8, X_ADVANCE, 1, 1, 1, 7));
        assertInvalid("single values is out of bounds", words(2, 8, 0xFFFF, 0xFFFF));
        assertInvalid("unsupported coverage format 3", shared(X_ADVANCE, words(3, 0), 5));
        assertInvalid("is not greater than the previous glyph", shared(X_ADVANCE, words(1, 2, 5, 5), 5));
        assertThrows(FontFormatException.class, () -> smallCaps(lookup(EXTENSION, 0,
                extension(SINGLE, shared(X_ADVANCE, coverage(1), 5)), extension(PAIR, pairs(1, 1, 5)))));
        assertThrows(FontFormatException.class, () -> smallCaps(advances(5), lookup(SINGLE, 0, words(9))));
    }

    @Test
    void rejectsEveryTruncatedLength() throws FontFormatException {
        for (byte[] lookup : new byte[][] {
                lookup(SINGLE, 0, shared(7, coverage(1, 2), 1, 2, 3)),
                lookup(SINGLE, 0, individual(X_ADVANCE, coverage(1, 2), 1, 2)),
                lookup(EXTENSION, 0, extension(SINGLE, individual(X_ADVANCE, words(2, 1, 1, 2, 0), 1, 2))) }) {
            byte[] data = features("smcp", new int[] { 0 }, lookup);
            assertTrue(tryRead(data, SMALL_CAPS).isPresent());
            for (int length = 0; length < data.length; length++) {
                byte[] truncated = Arrays.copyOf(data, length);
                assertThrows(FontFormatException.class, () -> tryRead(truncated, SMALL_CAPS), "length " + length);
            }
        }
    }

    /** What one of them cannot use does not make the other one unavailable. */
    @Test
    void kerningAndFeaturesFailIndependently() throws FontFormatException {
        byte[] malformed = lookup(SINGLE, 0, words(9));
        for (boolean isKerningMalformed : new boolean[] { false, true }) {
            LayoutTable table = LayoutTable.read(new FontReader(table(
                    list(script("latn", langSys(NONE, 0, 1))),
                    list(tagged("kern", feature(0)), tagged("smcp", feature(1))),
                    offsets(isKerningMalformed ? malformed : advances(5),
                            isKerningMalformed ? advances(5) : malformed))));
            if (isKerningMalformed) {
                assertThrows(FontFormatException.class,
                        () -> GposPositioning.readKerning(table, Optional.empty(), "latn", "dflt"));
                assertTrue(GposPositioning.readFeatures(
                        table, Optional.empty(), "latn", "dflt", SMALL_CAPS).isPresent());
            } else {
                assertThrows(FontFormatException.class, () -> GposPositioning.readFeatures(
                        table, Optional.empty(), "latn", "dflt", SMALL_CAPS));
                assertTrue(GposPositioning.readKerning(table, Optional.empty(), "latn", "dflt").isPresent());
            }
            assertEquals(Optional.empty(), GposPositioning.readFeatures( // does not even look at the lookups
                    table, Optional.empty(), "latn", "dflt", TABULAR));
        }
    }

    @Test
    void limitsSharedData() throws FontFormatException {
        assertAdvances(smallCaps(sharedSubtable(GposPositioning.MAX_SUBTABLES, shared(4, coverage(1), 5))),
                new int[] { 1 }, 5);
        assertError("GPOS selection has more than 4096 subtables", () -> smallCaps(
                sharedSubtable(GposPositioning.MAX_SUBTABLES + 1, shared(4, coverage(1), 5))));
        // 1000 subtables with the same 25,000 values
        byte[] subtable = individual(X_ADVANCE, words(2, 1, 0, 24_999, 0), new int[25_000]);
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> assertError(
                "GPOS selection has more than 16777216 bytes", () -> smallCaps(sharedSubtable(1000, subtable))));
    }

    /** Values without any fields take no space in the font, so they must not take any in memory either. */
    @Test
    void emptyValuesAreNotExpanded() throws FontFormatException {
        byte[] subtable = new Data().bytes(words(2, 8, 0, 0xFFFF)).bytes(words(2, 1, 0, 0xFFFE, 0)).toArray();
        GposPositioning positioning = smallCaps(sharedSubtable(GposPositioning.MAX_SUBTABLES, subtable));
        assertAdvances(positioning, new int[] { 0, 0xFFFE }, 0, 0);
    }

    // Helpers

    private static byte[] sharedSubtable(int count, byte[] subtable) {
        return sharedSubtable(SINGLE, count, subtable);
    }

    /** Creates a lookup that uses the same subtable several times. */
    static byte[] sharedSubtable(int type, int count, byte[] subtable) {
        ByteBuffer lookup = ByteBuffer.allocate(6 + 2 * count + subtable.length);
        lookup.putShort((short) type).putShort((short) 0).putShort((short) count);
        for (int i = 0; i < count; i++) {
            lookup.putShort((short) (6 + 2 * count));
        }
        return lookup.put(subtable).array();
    }

    /** Creates a lookup that changes the advance of glyph 1. */
    static byte[] advances(int value) {
        return lookup(SINGLE, 0, shared(X_ADVANCE, coverage(1), value));
    }

    /** Creates a subtable in format 1. */
    static byte[] shared(int valueFormat, byte[] coverage, int... value) {
        return new Data().int16(1).int16(6 + 2 * value.length).int16(valueFormat).bytes(words(value)).bytes(coverage)
                .toArray();
    }

    /** Creates a subtable in format 2 from the values of all glyphs. */
    static byte[] individual(int valueFormat, byte[] coverage, int... values) {
        return new Data().int16(2).int16(8 + 2 * values.length).int16(valueFormat)
                .int16(values.length / Integer.bitCount(valueFormat)).bytes(words(values)).bytes(coverage).toArray();
    }

    /** Creates a table where a feature for Latin text uses some of the lookups. */
    static byte[] features(String tag, int[] indexes, byte[]... lookups) {
        return table(list(script("latn", langSys(NONE, 0))), list(tagged(tag, feature(indexes))), offsets(lookups));
    }

    private static GposPositioning smallCaps(byte[]... lookups) throws FontFormatException {
        int[] indexes = new int[lookups.length];
        Arrays.setAll(indexes, i -> i);
        return tryRead(features("smcp", indexes, lookups), SMALL_CAPS).orElseThrow();
    }

    private static Optional<GposPositioning> tryRead(byte[] gpos, Substitutions requested)
            throws FontFormatException {
        return tryRead(gpos, Optional.empty(), requested);
    }

    private static Optional<GposPositioning> tryRead(byte[] gpos, Optional<GdefTable> gdef, Substitutions requested)
            throws FontFormatException {
        return GposPositioning.readFeatures(LayoutTable.read(new FontReader(gpos)), gdef, "latn", "dflt", requested);
    }

    private static ValueRecord advance(int value) {
        return new ValueRecord(0, 0, value);
    }

    private static void assertAdvances(GposPositioning positioning, int[] glyphs, int... expected)
            throws FontFormatException {
        assertPositioning(positioning, glyphs, Arrays.stream(expected).mapToObj(GposPositioningTest::advance)
                .toArray(ValueRecord[]::new));
    }

    /** Expects the values as positioning, and no kerning. */
    private static void assertPositioning(GposPositioning positioning, int[] glyphs, ValueRecord... expected)
            throws FontFormatException {
        Adjustments adjustments = positioning.adjustments(glyphs, _ -> fail("This is not kerning"));
        assertArrayEquals(expected, adjustments.positioning(), () -> Arrays.toString(glyphs));
        assertTrue(Arrays.stream(adjustments.kerning()).allMatch(ValueRecord.ZERO::equals));
    }

    private static void assertInvalid(String message, byte[] subtable) {
        String actual = assertThrows(FontFormatException.class,
                () -> smallCaps(lookup(SINGLE, 0, subtable))).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}
