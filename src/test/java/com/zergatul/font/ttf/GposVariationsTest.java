package com.zergatul.font.ttf;

import com.zergatul.font.ttf.FvarTableTest.Axis;
import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.GposPositioning.Adjustments;
import com.zergatul.font.ttf.GposPositioning.Attachment;
import com.zergatul.font.ttf.MarkAttachment.Anchor;
import com.zergatul.font.ttf.MarkAttachment.Anchors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

import static com.zergatul.font.ttf.CoverageTableTest.words;
import static com.zergatul.font.ttf.GposKerningTest.gdef;
import static com.zergatul.font.ttf.GposKerningTest.gpos;
import static com.zergatul.font.ttf.GposPositioningTest.features;
import static com.zergatul.font.ttf.GsubSubstitutionTest.coverage;
import static com.zergatul.font.ttf.GsubSubstitutionTest.extension;
import static com.zergatul.font.ttf.ItemVariationStoreTest.coordinates;
import static com.zergatul.font.ttf.LayoutTableTest.*;
import static com.zergatul.font.ttf.VariationBuilder.variationIndex;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Variations of the values in {@code GPOS}, from single subtables to a {@link FontInstance}. The offsets are written
 * out, because most errors would be in what they are relative to.
 *
 * <p>Unless a test says otherwise, each delta set applies in full at the maximum of a single axis, and its number is a
 * tenth of the only delta. Glyphs 5 and 6 are marks.
 */
class GposVariationsTest {

    private static final int SINGLE = 1;
    private static final int PAIR = 2;
    private static final int MARK_TO_BASE = 4;
    private static final int MARK_TO_LIGATURE = 5;
    private static final int MARK_TO_MARK = 6;
    private static final int EXTENSION = 9;

    private static final int X_ADVANCE = 4;
    private static final int X_ADVANCE_DEVICE = 0x40;
    private static final int VARYING_ADVANCE = X_ADVANCE | X_ADVANCE_DEVICE;

    private static final double[][] REGIONS = { { 0, 1, 1 } };
    private static final byte[] STORE = VariationBuilder.store(1, REGIONS, VariationBuilder.list(1, new int[] { 0 },
            new int[] { 0 }, new int[] { 10 }, new int[] { 20 }, new int[] { 30 }, new int[] { 40 }, new int[] { 50 },
            new int[] { 60 }));

    private static final VariationSettings BOLD = VariationSettings.DEFAULT.with("wght", 900);

    // Values

    @Test
    void singleAdjustmentsVary() throws FontFormatException {
        // The value takes 14 bytes after a header of 6. The last offset is for the vertical advance.
        byte[] shared = concat(words(1, 20, 0xF7, 1, 2, 3, 38, 26, 32, 38), coverage(1), variationIndex(0, 1),
                variationIndex(0, 2), variationIndex(0, 3));
        assertValues(shared, new int[] { 1 }, new ValueRecord(1, 2, 3));
        // Coverage is at 20 to 26. X refers to 38, y to 26 and the advance to 32.
        assertVaried(shared, new int[] { 1 }, new ValueRecord(31, 12, 23));

        byte[] individual = concat(words(2, 16, VARYING_ADVANCE, 2, -5, 24, 7, 0), coverage(1, 2),
                variationIndex(0, 4));
        assertValues(individual, new int[] { 1, 2, 3 }, advance(-5), advance(7), ValueRecord.ZERO);
        assertVaried(individual, new int[] { 1, 2, 3 }, advance(35), advance(7), ValueRecord.ZERO);
    }

    /** The format does not have to include the value itself. */
    @Test
    void valuesThatAreNotPresentVary() throws FontFormatException {
        byte[] subtable = concat(words(1, 8, X_ADVANCE_DEVICE, 14), coverage(1), variationIndex(0, 5));
        assertValues(subtable, new int[] { 1 }, ValueRecord.ZERO);
        assertVaried(subtable, new int[] { 1 }, advance(50));
    }

    /** Each set is at another place, so offsets that were relative to the subtable would lead to another delta set. */
    @Test
    void valuesOfGlyphPairsAreRelativeToTheirSet() throws FontFormatException {
        byte[] first = concat(words(1, 1, -100, 12, 3, 18), variationIndex(0, 1), variationIndex(0, 2));
        byte[] second = concat(words(2, 1, -200, 28, 4, 22, 2, -300, 0, 5, 28), words(0, 0, 0),
                variationIndex(0, 3));
        byte[] subtable = GposKerningTest.glyphPairs(VARYING_ADVANCE, VARYING_ADVANCE, coverage(1, 2), first, second);
        // The second set has 22 bytes before its first table, which is a device table without any effect.
        int[][] pairs = { { 1, 1 }, { 2, 1 }, { 2, 2 }, { 1, 2 } };
        ValueRecord[][] defaults = {
                { advance(-100), advance(3) }, { advance(-200), advance(4) }, { advance(-300), advance(5) },
                { ValueRecord.ZERO, ValueRecord.ZERO } };
        ValueRecord[][] varied = {
                { advance(-90), advance(23) }, { advance(-170), advance(4) }, { advance(-300), advance(35) },
                { ValueRecord.ZERO, ValueRecord.ZERO } };
        for (byte[] lookup : List.of(lookup(PAIR, 0, subtable), lookup(EXTENSION, 0, extension(PAIR, subtable)))) {
            GposPositioning kerning = kerning(lookup);
            for (int i = 0; i < pairs.length; i++) {
                assertArrayEquals(defaults[i], kerning.adjustments(pairs[i]).kerning());
                assertArrayEquals(varied[i], kerning.at(variations(1)).adjustments(pairs[i]).kerning());
            }
        }
    }

    @Test
    void valuesOfClassPairsAreRelativeToTheSubtable() throws FontFormatException {
        // One class of left glyphs and two of right ones, where glyph 2 is in class 1
        byte[] coverage = coverage(1);
        byte[] left = words(1, 0, 0);
        byte[] right = words(1, 2, 1, 1);
        int offset = 16 + 2 * 2 * 4;
        int tables = offset + coverage.length + left.length + right.length;
        byte[] subtable = concat(words(2, offset, VARYING_ADVANCE, 0x11, offset + coverage.length,
                        offset + coverage.length + left.length, 1, 2,
                        -10, tables, 1, tables + 6, -20, tables + 6, 2, tables + 12),
                coverage, left, right, variationIndex(0, 1), variationIndex(0, 2), variationIndex(0, 3));
        for (byte[] lookup : List.of(lookup(PAIR, 0, subtable), lookup(EXTENSION, 0, extension(PAIR, subtable)))) {
            GposPositioning kerning = kerning(lookup);
            assertArrayEquals(new ValueRecord[] { advance(-20), new ValueRecord(2, 0, 0) },
                    kerning.adjustments(new int[] { 1, 2 }).kerning());
            assertArrayEquals(new ValueRecord[] { advance(0), new ValueRecord(32, 0, 0) },
                    kerning.at(variations(1)).adjustments(new int[] { 1, 2 }).kerning());
            List<PairAdjustment> trace = new ArrayList<>();
            kerning.at(variations(1)).adjustments(new int[] { 1, 1 }, trace::add);
            assertEquals(List.of(new PairAdjustment(0, 1, advance(0), Optional.of(new ValueRecord(21, 0, 0)),
                    new PairAdjustment.GposSource(0, 0, lookup[1] == EXTENSION,
                            Optional.of(new PairAdjustment.ClassPair(0, 0))))), trace);
        }
    }

    /** Variations do not change which subtable applies, even if the value is only zero in the default instance. */
    @Test
    void variationsDoNotAffectMatching() throws FontFormatException {
        byte[] zero = concat(words(1, 10, VARYING_ADVANCE, 0, 16), coverage(1), variationIndex(0, 2));
        GposPositioning positioning = GposPositioning.readFeatures(
                LayoutTable.read(new FontReader(features("smcp", new int[] { 0 },
                        lookup(SINGLE, 0, zero, GposPositioningTest.shared(X_ADVANCE, coverage(1), 100))))),
                Optional.empty(), "latn", "dflt", Substitutions.NONE.withLowercaseSmallCaps(true)).orElseThrow();
        Adjustments defaults = positioning.adjustments(new int[] { 1 });
        assertArrayEquals(new ValueRecord[] { ValueRecord.ZERO }, defaults.positioning());
        assertEquals(Set.of(), defaults.effectiveFeatures());
        Adjustments varied = positioning.at(variations(1)).adjustments(new int[] { 1 });
        assertArrayEquals(new ValueRecord[] { advance(20) }, varied.positioning());
        assertEquals(Set.of("smcp"), varied.effectiveFeatures());
    }

    // Anchors

    /**
     * Both anchors of a mark and a base glyph vary. Offsets are relative to the anchor itself. The two of the base
     * glyph refer to the same table.
     */
    @ParameterizedTest
    @ValueSource(ints = { MARK_TO_BASE, MARK_TO_MARK })
    void anchorsVary(int type) throws FontFormatException {
        int base = type == MARK_TO_BASE ? 1 : 6;
        byte[] markAnchor = concat(words(3, 10, 20, 16, 10), variationIndex(0, 1), variationIndex(0, 2));
        byte[] baseAnchor = concat(words(3, 100, 200, 10, 10), variationIndex(0, 3));
        byte[] subtable = concat(words(1, 12, 18, 1, 24, 30 + markAnchor.length), coverage(5), coverage(base),
                words(1, 0, 6), markAnchor, words(1, 4), baseAnchor);
        for (byte[] lookup : List.of(lookup(type, 0, subtable), lookup(EXTENSION, 0, extension(type, subtable)))) {
            GposPositioning marks = marks(type == MARK_TO_BASE ? "mark" : "mkmk", lookup);
            int[] glyphs = { base, 5 };
            assertAnchors(marks, glyphs, new Anchor(100, 200), new Anchor(10, 20));
            assertAnchors(marks.at(variations(1)), glyphs, new Anchor(130, 230), new Anchor(30, 30));
            assertAnchors(marks.at(variations(0.5)), glyphs, new Anchor(115, 215), new Anchor(20, 25));
            // Rounding the anchors separately gives (93, 187). Round the distance at attachment time instead.
            Attachment fractional = marks.at(variations(0.375)).adjustments(glyphs).attachments()[1];
            assertEquals(new Anchor(111.25, 211.25), fractional.anchors().base());
            assertEquals(new Anchor(17.5, 23.75), fractional.anchors().mark());
            assertEquals(94, fractional.anchors().xOffset());
            assertEquals(188, fractional.yPlacement());
        }
    }

    @Test
    void aDistanceJustBelowHalfStaysBelowHalf() {
        // Bahnschrift, glyphs 48 and 790. Subtracting in single precision would produce exactly 576.5.
        Anchor base = new Anchor(253.8072509765625, 1454);
        Anchor mark = new Anchor(-322.6927229166031, 1454);
        assertEquals(576, new Anchors(base, mark, 0, 3, 0, false).xOffset());
    }

    @Test
    void anchorsOfComponentsVary() throws FontFormatException {
        byte[] markAnchor = words(1, 1, 2);
        // Two components, where only y varies for the first one and only x for the second one
        byte[] ligature = concat(words(2, 6, 22), words(3, 100, 200, 0, 10), variationIndex(0, 1),
                words(3, 300, 400, 10, 0), variationIndex(0, 2));
        byte[] subtable = concat(words(1, 12, 18, 1, 24, 30 + markAnchor.length), coverage(5), coverage(4),
                words(1, 0, 6), markAnchor, words(1, 4), ligature);
        for (byte[] lookup : List.of(lookup(MARK_TO_LIGATURE, 0, subtable),
                lookup(EXTENSION, 0, extension(MARK_TO_LIGATURE, subtable)))) {
            GposPositioning marks = GposPositioning.readLigatureMarks(LayoutTable.read(new FontReader(
                    features("mark", new int[] { 0 }, lookup))), classes(), "latn", "dflt", false).orElseThrow();
            Anchor mark = new Anchor(1, 2);
            assertAnchors(marks, new int[] { 4, 5 }, new Anchor(300, 400), mark); // the last component
            assertAnchors(marks.at(variations(1)), new int[] { 4, 5 }, new Anchor(320, 400), mark);
        }
        // The first component is selected by the relation from a substitution.
        FontReader first = new FontReader(ligature).sliceFrom(6, "first component");
        assertEquals(new Anchor(100, 210), Anchor.read(first, variations(1)));
    }

    /** The placement of a glyph and the anchors on it add up, and marks still have no width. */
    @Test
    void placementsAndAnchorsAddUp() throws FontFormatException {
        byte[] placement = concat(words(1, 14, 0x66, 7, 9, 22, 28), coverage(1, 5), variationIndex(0, 1),
                variationIndex(0, 2));
        byte[] baseAnchor = concat(words(3, 100, 200, 0, 10), variationIndex(0, 3));
        byte[] attachment = concat(words(1, 12, 18, 1, 24, 36), coverage(5), coverage(1),
                words(1, 0, 6), words(1, 10, 20), words(1, 4), baseAnchor);
        GposPositioning marks = marks("mark", lookup(SINGLE, 0, placement), lookup(MARK_TO_BASE, 0, attachment))
                .at(variations(1));
        Adjustments adjustments = marks.adjustments(new int[] { 1, 5 });
        assertArrayEquals(new ValueRecord[] { new ValueRecord(0, 17, 29), ValueRecord.ZERO },
                adjustments.positioning());
        Attachment attached = adjustments.attachments()[1];
        assertEquals(17, attached.baseYPlacement());
        assertEquals(17 + 230 - 20, attached.yPlacement());
    }

    // Numbers

    /** Ties go to the greater number, also for negative ones. Only the adjustment is rounded. */
    @ParameterizedTest
    @CsvSource({
            "0, 1, 0.5, 1", "0, -1, 0.5, 0", "0, 3, 0.5, 2", "0, -3, 0.5, -1", "-7, 1, 0.5, -6", "-7, -1, 0.5, -7",
            "10, 5, 0.25, 11", "10, -5, 0.25, 9", "10, 1, 0.25, 10", "-10, -1, 0.75, -11", "5, 100, -1, 5",
            "32767, 1, 1, 32767", "-32768, -1, 1, -32768", "32000, 1000, 1, 32767", "0, 2147483647, 1, 32767",
            "0, -2147483648, 1, -32768", "-32768, 2147483647, 1, 32767", "-32768, 65535, 1, 32767" })
    void adjustmentsAreRoundedAndLimited(int value, int delta, double coordinate, int expected)
            throws FontFormatException {
        byte[] store = VariationBuilder.store(1, REGIONS, VariationBuilder.list(
                VariationBuilder.LONG_WORDS | 1, new int[] { 0 }, new int[] { delta }));
        GposVariations variations = variations(store, coordinate);
        FontReader table = new FontReader(concat(new byte[2], variationIndex(0, 0)));
        table.skip(2);
        assertEquals(expected, variations.adjust(value, table, 2));
        assertEquals(value, variations.adjust(value, table, 0));
        assertEquals(value, GposVariations.NONE.adjust(value, table, 2));
    }

    /** Fractions of several regions add up before the result is rounded. */
    @Test
    void sumsAreRoundedOnce() throws FontFormatException {
        byte[] store = VariationBuilder.store(1, new double[][] { { 0, 1, 1 }, { 0, 0.5, 1 }, { -1, -1, 0 } },
                VariationBuilder.list(0, new int[] { 0, 1, 2 }, new int[] { 1, 1, 100 }));
        FontReader table = new FontReader(concat(new byte[2], variationIndex(0, 0)));
        table.skip(2);
        assertEquals(1, variations(store, 0.25).adjust(0, table, 2)); // 0.25 + 0.5
        assertEquals(1, variations(store, 0.375).adjust(0, table, 2)); // 0.375 + 0.75, not 0 + 1 by chance
        assertEquals(25, variations(store, -0.25).adjust(0, table, 2));
    }

    // Malformed data

    @Test
    void conventionalDeviceTablesHaveNoEffect() throws FontFormatException {
        for (int format : new int[] { 1, 2, 3, 0, 4, 0x7FFF, 0x8001, 0xFFFF }) {
            byte[] subtable = concat(words(1, 10, VARYING_ADVANCE, 5, 16), coverage(1), words(0, 1, format, 0x7F7F));
            assertVaried(subtable, new int[] { 1 }, advance(5));
        }
    }

    /** Only the value itself falls back to the default instance, and the other one of the same record still varies. */
    @Test
    void malformedReferencesOnlyAffectTheirValue() throws FontFormatException {
        Map<Integer, byte[]> malformed = new LinkedHashMap<>(); // offset and the end of the table
        malformed.put(2, words(0, 1, 0x8000)); // inside the header
        malformed.put(12, words(0, 1, 0x8000)); // inside the record
        malformed.put(26, words(0, 1)); // truncated
        malformed.put(30, words(0, 1)); // at the end
        malformed.put(0x7001, words(0, 1, 0x8000));
        malformed.put(0xFFFF, words(0, 1, 0x8000));
        malformed.forEach((offset, end) -> {
            byte[] subtable = concat(words(1, 14, 0x55, 5, 7, offset, 20), coverage(1), variationIndex(0, 1), end);
            assertValues(subtable, new int[] { 1 }, new ValueRecord(5, 0, 7));
            assertVaried(subtable, new int[] { 1 }, new ValueRecord(5, 0, 17));
        });
    }

    /** Delta sets that do not exist mean that nothing varies. This includes the reserved index. */
    @Test
    void missingAndMalformedDeltaSetsKeepTheDefault() throws FontFormatException {
        byte[] store = VariationBuilder.store(1, REGIONS,
                VariationBuilder.list(0, new int[] { 0 }, new int[] { 10 }), null,
                VariationBuilder.list(0, new int[] { 9 }, new int[] { 10 }), // no such region
                VariationBuilder.list(5, new int[] { 0 }, new int[] { 10 }), // too many large deltas
                new byte[] { 0, 9, 0, 0, 0, 1, 0, 0, 1 }); // truncated after the first of nine delta sets
        GposVariations variations = variations(store, 1);
        int[][] expected = { // list, delta set and result
                { 0, 0, 15 }, { 0, 1, 5 }, { 1, 0, 5 }, { 2, 0, 5 }, { 3, 0, 5 }, { 4, 0, 6 }, { 4, 8, 5 },
                { 5, 0, 5 }, { 0xFFFF, 0xFFFF, 5 }, { 0, 0xFFFF, 5 }, { 0xFFFF, 0, 5 } };
        for (int[] test : expected) {
            byte[] anchor = concat(words(3, 5, 5, 10, 0), variationIndex(test[0], test[1]));
            assertEquals(new Anchor(test[2], 5), Anchor.read(new FontReader(anchor), variations),
                    Arrays.toString(test));
        }
    }

    @Test
    void anchorsWithMalformedReferencesStayUsable() throws FontFormatException {
        for (int offset : new int[] { 1, 9, 15, 0x7001, 0xFFFF }) {
            byte[] anchor = concat(words(3, 5, 6, offset, 10), variationIndex(0, 1));
            assertEquals(new Anchor(5, 16), Anchor.read(new FontReader(anchor), variations(1)), "offset " + offset);
        }
        // Everything that every instance needs still has to be valid.
        byte[] anchor = words(3, 5, 6, 10, 10);
        for (int length = 0; length < anchor.length; length++) {
            FontReader truncated = new FontReader(Arrays.copyOf(anchor, length));
            assertThrows(FontFormatException.class, () -> Anchor.read(truncated, variations(1)));
        }
    }

    @Test
    void limitsTheNumberOfRegions() throws FontFormatException {
        for (int excess = 0; excess < 2; excess++) {
            int[] regions = new int[GposVariations.MAX_REGIONS + excess];
            int[] deltas = new int[regions.length];
            Arrays.fill(deltas, 1);
            GposVariations variations = variations(VariationBuilder.store(
                    1, REGIONS, VariationBuilder.list(0, regions, deltas)), 1);
            FontReader anchor = new FontReader(concat(words(3, 5, 5, 10, 0), variationIndex(0, 0)));
            assertEquals(5 + (excess == 0 ? GposVariations.MAX_REGIONS : 0), Anchor.read(anchor, variations).x());
        }
    }

    /** A small font can refer to a large list from every lookup, so this is about the worst that one can do. */
    @Test
    void largestListsInAllLookupsTakeLimitedTime() throws FontFormatException {
        int[] regions = new int[GposVariations.MAX_REGIONS];
        int[] deltas = new int[regions.length];
        deltas[0] = 1;
        GposVariations variations = variations(VariationBuilder.store(
                1, REGIONS, VariationBuilder.list(0, regions, deltas)), 1);
        byte[] subtable = concat(words(1, 10, VARYING_ADVANCE, 0, 16), coverage(1), variationIndex(0, 0));
        byte[][] lookups = new byte[2000][];
        Arrays.fill(lookups, lookup(SINGLE, 0, subtable));
        GposPositioning kerning = kerning(lookups).at(variations);
        assertEquals(advance(2000), assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> kerning.adjustments(new int[] { 1 }).kerning()[0]));
    }

    /** Whatever the bytes are, no error may escape, and the default instance does not change. */
    @Test
    void damagedVariationsNeverPreventPositioning() throws FontFormatException {
        byte[] subtable = concat(words(1, 14, 0x55, 5, 7, 20, 26), coverage(1), variationIndex(0, 1),
                variationIndex(0, 2));
        Random random = new Random(42);
        int varied = 0;
        for (int i = 0; i < 20_000; i++) {
            byte[] store = STORE.clone();
            byte[] table = subtable.clone();
            for (int j = random.nextInt(4); j >= 0; j--) {
                store[random.nextInt(store.length)] = (byte) random.nextInt();
                table[20 + random.nextInt(12)] = (byte) random.nextInt(3);
            }
            GposVariations variations;
            try {
                variations = variations(store, 1);
            } catch (FontFormatException _) {
                continue;
            }
            GposPositioning kerning = kerning(lookup(SINGLE, 0, table));
            assertEquals(new ValueRecord(5, 0, 7), kerning.adjustments(new int[] { 1 }).kerning()[0]);
            varied += kerning.at(variations).adjustments(new int[] { 1 }).kerning()[0].xPlacement() == 5 ? 0 : 1;
        }
        assertTrue(varied > 100, varied + " varied");
    }

    // Faces

    /** Kerning, small capitals and marks on base glyphs, ligatures and other marks, all with the same variations. */
    @Test
    void instancesProvideAllParts() throws FontFormatException {
        FontFace face = FontFaceTest.face(tables());
        assertEquals(Optional.empty(), face.gposVariationProblem());
        Substitutions smallCaps = Substitutions.NONE.withLowercaseSmallCaps(true);
        FontInstance bold = face.instance(BOLD);
        for (boolean isBold : new boolean[] { false, true, false }) { // They do not affect each other.
            FontInstance instance = isBold ? bold : face.instance(VariationSettings.DEFAULT);
            GposPositioning kerning = instance.gposKerning("latn", "dflt").orElseThrow();
            assertEquals(advance(isBold ? 15 : 5), kerning.adjustments(new int[] { 1 }).kerning()[0]);
            assertEquals(advance(5), face.gposKerning("latn", "dflt").orElseThrow()
                    .adjustments(new int[] { 1 }).kerning()[0]);
            GposPositioning positioning = instance.gposPositioning("latn", "dflt", smallCaps).orElseThrow();
            assertEquals(advance(isBold ? 25 : 5), positioning.adjustments(new int[] { 1 }).positioning()[0]);
            assertEquals(Set.of("smcp"), positioning.features());
            GposPositioning marks = instance.gposMarks("latn", "dflt").orElseThrow();
            Anchor mark = new Anchor(10, 20);
            assertAnchors(marks, new int[] { 1, 5 }, new Anchor(isBold ? 130 : 100, 200), mark);
            assertAnchors(marks, new int[] { 4, 5 }, new Anchor(isBold ? 140 : 100, 200), mark);
            GposPositioning stacked = instance.gposStackedMarks("latn", "dflt").orElseThrow();
            assertAnchors(stacked, new int[] { 6, 5 }, new Anchor(isBold ? 150 : 100, 200), mark);

            Optional<GposPositioning> all = Optional.empty();
            for (GposPositioning part : List.of(kerning, positioning, marks, stacked)) {
                all = GposPositioning.combine(all, Optional.of(part));
            }
            Adjustments adjustments = all.orElseThrow().adjustments(new int[] { 1, 5, 4, 6, 5 });
            assertEquals(advance(isBold ? 15 : 5), adjustments.kerning()[0]);
            assertEquals(advance(isBold ? 25 : 5), adjustments.positioning()[0]);
            assertEquals(isBold ? 130 : 100, adjustments.attachments()[1].anchors().base().x());
            assertEquals(isBold ? 150 : 100, adjustments.attachments()[4].anchors().base().x());
        }
        assertEquals(Optional.empty(), bold.gposKerning("cyrl", "dflt"));
        assertThrows(IllegalArgumentException.class, () -> bold.gposKerning("latin", "dflt"));
    }

    @Test
    void partsOfDifferentInstancesCannotBeCombined() throws FontFormatException {
        FontFace face = FontFaceTest.face(tables());
        FontInstance bold = face.instance(BOLD);
        Optional<GposPositioning> kerning = bold.gposKerning("latn", "dflt");
        assertTrue(GposPositioning.combine(kerning, bold.gposMarks("latn", "dflt")).isPresent());
        for (Optional<GposPositioning> marks : List.of(
                face.gposMarks("latn", "dflt"), face.instance(BOLD).gposMarks("latn", "dflt"))) {
            assertThrows(IllegalArgumentException.class, () -> GposPositioning.combine(kerning, marks));
        }
        // The default instance is the face.
        FontInstance regular = face.instance(VariationSettings.DEFAULT);
        assertTrue(GposPositioning.combine(
                regular.gposKerning("latn", "dflt"), face.gposMarks("latn", "dflt")).isPresent());
    }

    /** As for metrics, a region without a peak applies everywhere except for the default instance. */
    @Test
    void defaultInstanceIgnoresRegionsThatAlwaysApply() throws FontFormatException {
        Map<String, byte[]> tables = tables();
        tables.put("GDEF", VariationBuilder.withStore(gdef(), VariationBuilder.store(1, new double[][] { { 0, 0, 0 } },
                VariationBuilder.list(0, new int[] { 0 }, new int[] { 0 }, new int[] { 9 }))));
        FontFace face = FontFaceTest.face(tables);
        assertKerning(5, face, VariationSettings.DEFAULT);
        assertKerning(14, face, VariationSettings.DEFAULT.with("wght", 401));
    }

    /** Everything else has to stay as it is, including the classes from the same table. */
    @Test
    void unusableVariationsKeepTheDefaultPositioning() throws FontFormatException {
        byte[] valid = VariationBuilder.withStore(gdef(), STORE);
        Map<byte[], String> problems = new LinkedHashMap<>();
        problems.put(ByteBuffer.wrap(valid.clone()).putInt(14, 3).array(), "points into the header");
        problems.put(ByteBuffer.wrap(valid.clone()).putInt(14, valid.length + 1).array(), "out of bounds");
        problems.put(ByteBuffer.wrap(valid.clone()).putShort(gdef().length + 4, (short) 2).array(),
                "unsupported format 2");
        problems.put(VariationBuilder.withStore(gdef(), VariationBuilder.store(
                        2, new double[][] { { 0, 1, 1, 0, 0, 0 } })),
                "there are regions for 2 axes, but the font has 1");
        problems.put(gdef(), null); // There is no data at all, so nothing is supposed to vary.
        problems.put(VariationBuilder.withStore(gdef(), VariationBuilder.store(0, new double[0][])), null);
        for (var problem : problems.entrySet()) {
            Map<String, byte[]> tables = tables();
            tables.put("GDEF", problem.getKey());
            FontFace face = FontFaceTest.face(tables);
            if (problem.getValue() == null) {
                assertEquals(Optional.empty(), face.gposVariationProblem());
            } else {
                String actual = face.gposVariationProblem().orElseThrow();
                assertTrue(actual.contains(problem.getValue()), actual);
            }
            FontInstance instance = face.instance(BOLD);
            assertKerning(5, face, BOLD);
            GposPositioning marks = instance.gposMarks("latn", "dflt").orElseThrow();
            assertAnchors(marks, new int[] { 1, 5 }, new Anchor(100, 200), new Anchor(10, 20));
            assertTrue(marks.adjustments(new int[] { 6 }).marks().get(0)); // from its class
            assertTrue(instance.outline(0).contourCount() > 0);
        }

        Map<String, byte[]> tables = tables();
        tables.put("GDEF", words(9, 9));
        FontFace face = FontFaceTest.face(tables);
        assertEquals(Optional.of("the 'GDEF' table is malformed or not supported"), face.gposVariationProblem());
        assertKerning(5, face, BOLD);
        for (String missing : List.of("GPOS", "fvar", "GDEF")) {
            tables.remove(missing);
            assertEquals(Optional.empty(), FontFaceTest.face(tables).gposVariationProblem());
            tables = tables();
            tables.put("GDEF", words(9, 9));
        }
    }

    /** The position alone is enough, so the values can be used even if the outlines cannot. */
    @Test
    void doesNotDependOnOutlines() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.trueType();
        for (String tag : List.of("GPOS", "GDEF", "fvar")) {
            tables.put(tag, tables().get(tag));
        }
        assertKerning(15, FontFaceTest.face(tables), BOLD); // static outlines
        tables.put("gvar", new byte[1]);
        FontFace face = FontFaceTest.face(tables);
        assertThrows(FontFormatException.class, () -> face.instance(BOLD));
        assertEquals(advance(15), face.gposKerning("latn", "dflt").orElseThrow()
                .at(face.gposVariations(coordinates(1))).adjustments(new int[] { 1 }).kerning()[0]);
        assertSame(GposVariations.NONE, face.gposVariations(coordinates(0)));
        assertTrue(face.hasVaryingPositioning());
        assertThrows(IllegalArgumentException.class, () -> face.gposVariations(coordinates(1, 1)));
        assertThrows(IllegalArgumentException.class, () -> face.gposVariations(coordinates(0, 0)));
    }

    // Helpers

    /** Creates a font whose outlines, kerning, small capitals and three kinds of attachments vary with the weight. */
    private static Map<String, byte[]> tables() {
        byte[] outlines = Cff2Builder.store(1, REGIONS, new int[] { 0 });
        Map<String, byte[]> tables = CffFaceTest.tables(1000, "CFF2", 1,
                Cff2FaceTest.builder("0 hmoveto 100 50 1 blend hlineto 200 vlineto").store(outlines).build());
        tables.put("fvar", FvarTableTest.table(false, List.of(new Axis("wght", 100, 400, 900, 0, 256))));
        tables.put("GDEF", VariationBuilder.withStore(gdef(), STORE));
        tables.put("GPOS", table(list(script("latn", langSys(NONE, 0, 1, 2, 3))),
                list(tagged("kern", feature(0)), tagged("mark", feature(2, 3)), tagged("mkmk", feature(4)),
                        tagged("smcp", feature(1))),
                offsets(lookup(SINGLE, 0, varyingAdvance(1)), lookup(SINGLE, 0, varyingAdvance(2)),
                        lookup(MARK_TO_BASE, 0, attachment(1, 3, false)),
                        lookup(MARK_TO_LIGATURE, 0, attachment(4, 4, true)),
                        lookup(MARK_TO_MARK, 0, attachment(6, 5, false)))));
        return tables;
    }

    private static byte[] varyingAdvance(int deltaSet) {
        return concat(words(1, 10, VARYING_ADVANCE, 5, 16), coverage(1), variationIndex(0, deltaSet));
    }

    /** Attaches glyph 5 to another one at (100, 200), where x varies. */
    private static byte[] attachment(int base, int deltaSet, boolean isLigature) {
        byte[] anchors = concat(words(1, 4), words(3, 100, 200, 10, 0), variationIndex(0, deltaSet));
        return concat(words(1, 12, 18, 1, 24, 36), coverage(5), coverage(base), words(1, 0, 6), words(1, 10, 20),
                isLigature ? words(1, 4) : new byte[0], anchors);
    }

    private static GposVariations variations(double coordinate) throws FontFormatException {
        return variations(STORE, coordinate);
    }

    private static GposVariations variations(byte[] store, double coordinate) throws FontFormatException {
        return GposVariations.of(ItemVariationStore.read(new FontReader(store)).scalars(coordinates(coordinate)));
    }

    private static GposPositioning kerning(byte[]... lookups) throws FontFormatException {
        return GposPositioning.readKerning(
                LayoutTable.read(new FontReader(gpos(lookups))), Optional.empty(), "latn", "dflt").orElseThrow();
    }

    private static GposPositioning marks(String feature, byte[]... lookups) throws FontFormatException {
        int[] indexes = new int[lookups.length];
        Arrays.setAll(indexes, i -> i);
        LayoutTable table = LayoutTable.read(new FontReader(features(feature, indexes, lookups)));
        return (feature.equals("mark") ? GposPositioning.readMarks(table, classes(), "latn", "dflt")
                : GposPositioning.readStackedMarks(table, classes(), "latn", "dflt")).orElseThrow();
    }

    private static Optional<GdefTable> classes() throws FontFormatException {
        return Optional.of(GdefTable.read(new FontReader(gdef())));
    }

    private static ValueRecord advance(int value) {
        return new ValueRecord(0, 0, value);
    }

    private static byte[] concat(byte[]... parts) {
        Data data = new Data();
        for (byte[] part : parts) {
            data.bytes(part);
        }
        return data.toArray();
    }

    /** Expects the values of single adjustments in the default instance. */
    private static void assertValues(byte[] subtable, int[] glyphs, ValueRecord... expected) {
        assertDoesNotThrow(() -> assertArrayEquals(expected,
                kerning(lookup(SINGLE, 0, subtable)).adjustments(glyphs).kerning()));
    }

    /** Expects the values of single adjustments at the maximum of the axis, also in an extension. */
    private static void assertVaried(byte[] subtable, int[] glyphs, ValueRecord... expected) {
        for (byte[] lookup : List.of(
                lookup(SINGLE, 0, subtable), lookup(EXTENSION, 0, extension(SINGLE, subtable)))) {
            assertDoesNotThrow(() -> assertArrayEquals(expected,
                    kerning(lookup).at(variations(1)).adjustments(glyphs).kerning()));
        }
    }

    /** Expects that the second glyph is attached to the first one. */
    private static void assertAnchors(GposPositioning marks, int[] glyphs, Anchor base, Anchor mark)
            throws FontFormatException {
        Attachment attachment = marks.adjustments(glyphs).attachments()[1];
        assertEquals(0, attachment.base());
        Anchors anchors = attachment.anchors();
        assertEquals(base, anchors.base());
        assertEquals(mark, anchors.mark());
    }

    private static void assertKerning(int expected, FontFace face, VariationSettings settings)
            throws FontFormatException {
        assertEquals(advance(expected), face.instance(settings).gposKerning("latn", "dflt").orElseThrow()
                .adjustments(new int[] { 1 }).kerning()[0]);
    }
}
