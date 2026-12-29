package com.zergatul.font.ttf;

import com.zergatul.font.ttf.FvarTableTest.Axis;
import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.GvarBuilder.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.StringJoiner;

import static com.zergatul.font.ttf.GvarBuilder.*;
import static org.junit.jupiter.api.Assertions.*;

class GvarTableTest {

    private static final double[] NONE = {};
    private static final double[][] SHARED = { { 1, 0 }, { -0.5, 1 } }; // for two axes
    private static final byte[] ALL = bytes(0);
    private static final Glyph EMPTY = new Glyph.Empty(); // It has only the four phantom points.

    /** Moves all four points of an empty glyph by 1,2. */
    private static final byte[] SAME = bytes(3, 1, 1, 1, 1, 3, 2, 2, 2, 2);
    private static final String SAME_DELTAS = "0:1,2 1:1,2 2:1,2 3:1,2";

    // Header

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void readsTheHeaderAndBothKindsOfOffsets(boolean longOffsets) throws FontFormatException {
        byte[] first = glyph(ALL, new Tuple(0, NONE, SAME));
        byte[] third = glyph(ALL, new Tuple(1, NONE, bytes(0x83, 0x83)), new Tuple(0, NONE, SAME));
        byte[] data = table(2, longOffsets, SHARED, first, new byte[0], third);
        GvarTable table = GvarTable.read(new FontReader(data), 2, 5);
        assertEquals(2, table.axisCount());
        assertEquals(3, table.glyphCount());
        assertEquals(2, table.sharedTupleCount());
        assertEquals(longOffsets, table.hasLongOffsets());

        assertEquals(SAME_DELTAS, deltas(only(table.glyph(0, EMPTY))));
        assertEquals(new GlyphVariations(4, List.of()), table.glyph(1, EMPTY));
        List<TupleVariation> tuples = table.glyph(2, EMPTY).tuples();
        assertEquals(2, tuples.size());
        assertEquals("0:0,0 1:0,0 2:0,0 3:0,0", deltas(tuples.get(0)));
        assertEquals(SAME_DELTAS, deltas(tuples.get(1)));
        // The table has fewer glyphs than the font.
        assertEquals(new GlyphVariations(4, List.of()), table.glyph(3, EMPTY));
        assertEquals(new GlyphVariations(4, List.of()), table.glyph(4, EMPTY));
        for (int glyphId : new int[] { -1, 5, Integer.MAX_VALUE }) {
            assertThrows(IndexOutOfBoundsException.class, () -> table.glyph(glyphId, EMPTY));
        }
    }

    @Test
    void shortOffsetsAreUnsignedAndDoubled() throws FontFormatException {
        byte[] padding = new byte[0xC000]; // malformed variations of glyph 0
        GvarTable table = read(table(2, false, SHARED, padding, glyph(ALL, new Tuple(0, NONE, SAME))));
        assertEquals(SAME_DELTAS, deltas(only(table.glyph(1, EMPTY))));
        GvarTable far = read(table(2, false, SHARED, padding, padding, glyph(ALL, new Tuple(0, NONE, SAME))));
        assertEquals(SAME_DELTAS, deltas(only(far.glyph(2, EMPTY)))); // at offset 0x18000, stored as 0xC000
    }

    @Test
    void partsCanHaveAnotherOrderAndUnknownFlags() throws FontFormatException {
        byte[] glyph = glyph(ALL, new Tuple(0, NONE, SAME));
        byte[] data = table(2, true, SHARED, glyph);
        int tuplesOffset = 28;
        ByteBuffer swapped = ByteBuffer.allocate(data.length + 3).put(data, 0, tuplesOffset).put(glyph)
                .position(tuplesOffset + glyph.length + 3).put(data, tuplesOffset, 8);
        swapped.putShort(2, (short) 9).putInt(8, tuplesOffset + glyph.length + 3).putShort(14, (short) 0xFFFF)
                .putInt(16, tuplesOffset);
        TupleVariation tuple = only(read(swapped.array()).glyph(0, EMPTY));
        assertEquals("0..1..1 0..0..0", region(tuple));
        assertEquals(SAME_DELTAS, deltas(tuple));
    }

    @Test
    void unusedOffsetOfSharedTuplesIsIgnored() throws FontFormatException {
        byte[] data = table(1, false, new double[0][],
                glyph(ALL, new Tuple(EMBEDDED_PEAK, new double[] { 1 }, SAME)));
        ByteBuffer.wrap(data).putInt(8, -1);
        GvarTable table = GvarTable.read(new FontReader(data), 1, 1);
        assertEquals(0, table.sharedTupleCount());
        assertEquals("0..1..1", region(only(table.glyph(0, EMPTY))));
    }

    @Test
    void rejectsUnusableTables() {
        byte[] data = table(2, false, SHARED, glyph(ALL, new Tuple(0, NONE, SAME)));
        assertError("offset 4: there are no axes",
                () -> GvarTable.read(new FontReader(changed(data, 4, 0)), 0, 1));
        assertError("offset 0: unsupported version 2.0", () -> read(changed(data, 0, 2)));
        assertError("offset 4: there are regions for 3 axes, but the font has 2", () -> read(changed(data, 4, 3)));
        assertError("offset 12: there are variations for 1 glyphs, but the font has 0",
                () -> GvarTable.read(new FontReader(data), 2, 0));
        assertError("glyph variation offsets is out of bounds",
                () -> GvarTable.read(new FontReader(changed(data, 12, 5000)), 2, 5000));
        assertError("shared tuples is out of bounds", () -> read(changed(data, 6, 0xFFFF)));
        assertError("offset 8: offset 23 of the shared tuples is inside the header", () -> read(changed(data, 10, 23)));
        assertError("offset 16: offset 0 of the glyph variations is inside the header",
                () -> read(changed(data, 18, 0)));
        assertError("glyph variations is out of bounds", () -> read(changed(data, 16, 0xFFFF)));
        for (int length = 0; length < 24 + 8; length++) { // the header and the shared tuples
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
        }
    }

    // Regions

    @Test
    void startAndEndFollowFromThePeak() throws FontFormatException {
        assertEquals("0..1..1 0..0..0", region(tuple(new Tuple(0, NONE, SAME))));
        assertEquals("-0.5..-0.5..0 0..1..1", region(tuple(new Tuple(1, NONE, SAME))));
        // The index is ignored, and so is the reserved flag.
        TupleVariation embedded = tuple(new Tuple(EMBEDDED_PEAK | 0x1FFF, new double[] { 0.25, -1 }, SAME));
        assertEquals("0..0.25..0.25 -1..-1..0", region(embedded));
        assertFalse(embedded.region().isIntermediate());
    }

    @Test
    void intermediateRegionsHaveTheirOwnStartAndEnd() throws FontFormatException {
        TupleVariation shared = tuple(new Tuple(INTERMEDIATE | 1, new double[] { -1, 0.5, -0.25, 1 }, SAME));
        assertEquals("-1..-0.5..-0.25 0.5..1..1", region(shared));
        assertTrue(shared.region().isIntermediate());
        assertEquals("-0.5..0.25..0.75 0..0.5..1", region(tuple(new Tuple(
                EMBEDDED_PEAK | INTERMEDIATE, new double[] { 0.25, 0.5, -0.5, 0, 0.75, 1 }, SAME))));
        // Invalid ones stay as they are.
        TupleRegion region = tuple(new Tuple(INTERMEDIATE, new double[] { 1.5, -2, -1, 0 }, SAME)).region();
        assertEquals("1.5..1..-1 -2..0..0", region(region));
        for (int axis : new int[] { -1, 2 }) {
            assertThrows(IndexOutOfBoundsException.class, () -> region.start(axis));
            assertThrows(IndexOutOfBoundsException.class, () -> region.peak(axis));
            assertThrows(IndexOutOfBoundsException.class, () -> region.end(axis));
        }
    }

    @Test
    void rejectsUnknownSharedTuples() {
        assertError("offset 6: shared tuple 2 does not exist, there are 2", () -> tuple(new Tuple(2, NONE, SAME)));
        byte[] table = table(1, false, new double[0][], glyph(ALL, new Tuple(0, NONE, SAME)));
        assertError("shared tuple 0 does not exist, there are 0",
                () -> GvarTable.read(new FontReader(table), 1, 1).glyph(0, EMPTY));
    }

    // Points

    @Test
    void pointsDependOnTheTypeOfTheGlyph() throws FontFormatException {
        Data simple = new Data().header(1).int16(2).int16(0).int8(0x31, 0x31, 0x31);
        // Two components, the first of which has three points of its own.
        Data composite = new Data().header(-1).int16(0x0022).int16(0).int8(1, 2).int16(0x0002).int16(1).int8(3, 4);
        GlyfTable glyphs = GlyfTableTest.table(simple, new Data(), composite, new Data().header(0));
        byte[] variations = glyph(ALL, new Tuple(0, NONE, bytes(0x86, 0x86)));
        assertEquals(7, GlyphVariations.pointCount(glyphs.glyph(0)));
        assertEquals("0:0,0 1:0,0 2:0,0 3:0,0 4:0,0 5:0,0 6:0,0", deltas(read(variations, glyphs.glyph(0))));
        assertEquals(4, GlyphVariations.pointCount(glyphs.glyph(1)));
        assertEquals(6, GlyphVariations.pointCount(glyphs.glyph(2)));
        assertEquals("0:1,0 1:2,0 2:3,0 3:4,0 4:5,0 5:6,0", deltas(read(
                glyph(ALL, new Tuple(0, NONE, bytes(5, 1, 2, 3, 4, 5, 6, 0x85))), glyphs.glyph(2))));
        assertEquals(4, GlyphVariations.pointCount(glyphs.glyph(3)));

        // The outline and its variations do not match.
        assertError("run of 7 deltas, but only 6 remain", () -> read(variations, glyphs.glyph(2)).deltas());
    }

    @Test
    void missingDeltasAreNotZero() throws FontFormatException {
        PointDeltas deltas = tuple(new Tuple(PRIVATE_POINTS, NONE, bytes(2, 1, 1, 2, 0x81, 1, 5, 0))).deltas();
        assertEquals("1:0,5 3:0,0", deltas(deltas));
        assertEquals(2, deltas.size());
        assertEquals(-1, deltas.indexOf(0));
        assertEquals(0, deltas.indexOf(1));
        assertEquals(-1, deltas.indexOf(2));
        assertEquals(1, deltas.indexOf(3)); // explicit deltas of 0
        assertEquals(-1, deltas.indexOf(4));
    }

    @Test
    void readsAllEncodingsOfPointNumbers() throws FontFormatException {
        Glyph glyph = points(1000);
        // Differences continue from one run to the next.
        assertEquals("3:1,0 5:1,0 305:1,0 306:1,0 1003:1,0", deltas(read(glyph(null, new Tuple(PRIVATE_POINTS, NONE,
                bytes(5, 1, 3, 2, 0x81, 1, 44, 0, 1, 0x80, 2, 0xB9, 4, 1, 1, 1, 1, 1, 0x84))), glyph)));
        // The count can have two bytes, also if one would do.
        assertEquals("7:1,2", deltas(read(glyph(null, new Tuple(PRIVATE_POINTS, NONE,
                bytes(0x80, 1, 0, 7, 0, 1, 0, 2))), glyph)));
        assertEquals("0:1,2 1:1,2 2:1,2 3:1,2", deltas(tuple(new Tuple(PRIVATE_POINTS, NONE,
                concat(bytes(0x80, 0), SAME)))));

        byte[] numbers = new byte[2 + 130 + 2];
        Arrays.fill(numbers, (byte) 2);
        System.arraycopy(bytes(0x80, 130, 0x7F), 0, numbers, 0, 3);
        numbers[3 + 128] = 1; // second run with two numbers
        PointDeltas deltas = read(glyph(numbers, new Tuple(0, NONE,
                bytes(0xBF, 0xBF, 0x81, 0xBF, 0xBF, 0x81))), glyph).deltas();
        assertEquals(130, deltas.size());
        assertEquals(2, deltas.point(0));
        assertEquals(260, deltas.point(129));
    }

    @Test
    void variationsUseSharedOrTheirOwnPoints() throws FontFormatException {
        List<TupleVariation> tuples = read(table(2, false, SHARED, glyph(bytes(2, 1, 0, 2),
                new Tuple(0, NONE, bytes(1, 1, 2, 1, 3, 4)),
                new Tuple(PRIVATE_POINTS, NONE, bytes(1, 0, 3, 0, 9, 0x80)),
                new Tuple(PRIVATE_POINTS, NONE, concat(ALL, SAME)),
                new Tuple(1, NONE, bytes(0x81, 1, 5, 6, 0xFF))))) // with padding
                .glyph(0, EMPTY).tuples();
        assertEquals("0:1,3 2:2,4", deltas(tuples.get(0)));
        assertEquals("3:9,0", deltas(tuples.get(1)));
        assertEquals(SAME_DELTAS, deltas(tuples.get(2)));
        assertEquals("0:0,5 2:0,6", deltas(tuples.get(3)));
        assertEquals("0:1,3 2:2,4", deltas(tuples.get(0))); // Reading them again has the same result.
        assertEquals("3:9,0", deltas(tuples.get(1)));
    }

    /** The specification requires this, unlike fontTools, which uses the last ones. */
    @Test
    void deltasOfRepeatedPointsAreAddedUp() throws FontFormatException {
        byte[] points = bytes(5, 4, 0, 0, 1, 2, 0);
        List<TupleVariation> tuples = read(table(2, false, SHARED, glyph(points,
                new Tuple(0, NONE, bytes(4, 1, 2, 3, 4, 5, 4, 10, 20, 30, 40, 0xD8)),
                new Tuple(1, NONE, bytes(0x44, 0x7F, 0xFF, 0x7F, 0xFF, 0, 0, 0x80, 0, 0x80, 0, 0x84)))))
                .glyph(0, EMPTY).tuples();
        assertEquals("0:3,30 1:3,30 3:9,0", deltas(tuples.get(0)));
        assertEquals("0:65534,0 1:0,0 3:-65536,0", deltas(tuples.get(1)));
    }

    @Test
    void rejectsMalformedPointNumbers() {
        assertError("offset 2: point 4 does not exist, there are 4 including the phantom points",
                () -> privateData(1, 0, 4, 0x80, 0x80));
        assertError("point 65535 does not exist", () -> privateData(1, 0x80, 0xFF, 0xFF, 0x80, 0x80));
        assertError("point 4 does not exist", () -> privateData(2, 1, 3, 1, 0x81, 0x81));
        assertError("offset 1: run of 3 point numbers, but only 2 remain",
                () -> privateData(2, 2, 0, 1, 1, 0x81, 0x81));
        assertError("offset 0: there is no data for 32767 point numbers",
                () -> privateData(0xFF, 0xFF, 0x7F, 0, 0, 0));
        assertError("unexpected end of data", () -> privateData());
        assertError("unexpected end of data", () -> privateData(0x80));
        assertError("unexpected end of data", () -> privateData(3, 0x82, 0, 0, 0));
        // Without this information, it is unclear which points the deltas belong to.
        assertError("offset 4: tuple variation 0 uses shared point numbers, but there are none",
                () -> read(glyph(null, new Tuple(0, NONE, SAME)), EMPTY));
    }

    // Deltas

    @Test
    void readsTheExampleOfTheSpecification() throws FontFormatException {
        int[] packed = { 0x03, 0x0A, 0x97, 0x00, 0xC6, 0x87, 0x41, 0x10, 0x22, 0xFB, 0x34 };
        PointDeltas deltas = read(glyph(ALL, new Tuple(0, NONE, concat(bytes(packed), bytes(0x8D)))), points(10))
                .deltas();
        assertEquals(14, deltas.size());
        assertEquals("0:10,0 1:-105,0 2:0,0 3:-58,0 4:0,0 5:0,0 6:0,0 7:0,0 8:0,0 9:0,0 10:0,0 11:0,0 "
                + "12:4130,0 13:-1228,0", deltas(deltas));
    }

    @Test
    void rejectsMalformedDeltas() {
        // A run cannot continue with the other axis.
        assertError("offset 1: run of 8 deltas, but only 4 remain", () -> privateData(0, 0x87, 0));
        assertError("offset 5: run of 2 deltas, but only 1 remain", () -> privateData(0, 2, 1, 1, 1, 0x81, 0x83));
        assertError("offset 1: run of deltas has conflicting flags",
                () -> privateData(0, 0xC3, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0x83));
        assertError("offset 1: there is no data for the deltas of 4 points", () -> privateData(0, 0x83));
        assertError("unexpected end of data", () -> privateData(0, 0x83, 3, 1, 2, 3));
        assertError("unexpected end of data", () -> privateData(0, 0x43, 0, 0, 0, 0, 0, 0, 0));
        assertError("there is no data for the deltas of 4 points",
                () -> tuple(new Tuple(0, NONE, new byte[0])).deltas());
    }

    @Test
    void readsTheMaximumNumberOfPoints() throws FontFormatException {
        int count = 65536 + 4;
        byte[] axis = new byte[count / 64 + 1];
        Arrays.fill(axis, (byte) 0xBF);
        axis[axis.length - 1] = (byte) 0x83;
        PointDeltas deltas = read(glyph(ALL, new Tuple(0, NONE, concat(axis, axis))), points(65536)).deltas();
        assertEquals(count, deltas.size());
        assertEquals(count - 1, deltas.point(count - 1));

        // The last point is too far away for a single difference.
        assertEquals("65535:0,0 65539:1,2", deltas(read(glyph(null, new Tuple(PRIVATE_POINTS, NONE,
                bytes(2, 0x80, 0xFF, 0xFF, 0, 4, 1, 0, 1, 1, 0, 2))), points(65536))));
    }

    /** Each point number refers to a large glyph, but only takes a few bytes. */
    @Test
    void sparseDeltasTakeLittleMemory() throws FontFormatException {
        Tuple[] tuples = new Tuple[4095];
        Arrays.fill(tuples, new Tuple(PRIVATE_POINTS, NONE, bytes(1, 0, 3, 0, 1, 0x80)));
        List<TupleVariation> variations = read(table(2, true, SHARED, glyph(null, tuples)))
                .glyph(0, points(65536)).tuples();
        assertEquals(4095, variations.size());
        PointDeltas[] deltas = new PointDeltas[4095]; // Arrays for all points would take more than 2 GB.
        for (int i = 0; i < deltas.length; i++) {
            deltas[i] = variations.get(i).deltas();
        }
        assertEquals("3:1,0", deltas(deltas[4094]));
    }

    // Malformed glyphs

    @Test
    void malformedGlyphsDoNotAffectOthers() throws FontFormatException {
        byte[] valid = glyph(ALL, new Tuple(0, NONE, SAME));
        byte[] unknownTuple = glyph(ALL, new Tuple(7, NONE, SAME));
        GvarTable table = read(table(2, true, SHARED, valid, unknownTuple, new byte[1], valid));
        assertEquals(SAME_DELTAS, deltas(only(table.glyph(0, EMPTY))));
        assertError("variations of glyph 1, offset 6", () -> table.glyph(1, EMPTY));
        assertError("variations of glyph 2, offset 0", () -> table.glyph(2, EMPTY));
        assertEquals(SAME_DELTAS, deltas(only(table.glyph(3, EMPTY))));
    }

    @Test
    void malformedOffsetsOnlyAffectTheirGlyphs() throws FontFormatException {
        byte[] valid = glyph(ALL, new Tuple(0, NONE, SAME));
        byte[] data = table(2, true, SHARED, valid, valid, valid, valid);
        int size = valid.length;
        GvarTable descending = read(ByteBuffer.wrap(data.clone()).putInt(24, 3 * size).array());
        assertError("variations of glyph 1 start at offset " + 3 * size + " and end at " + 2 * size,
                () -> descending.glyph(1, EMPTY));
        assertEquals(SAME_DELTAS, deltas(only(descending.glyph(2, EMPTY))));

        GvarTable outside = read(ByteBuffer.wrap(data.clone()).putInt(36, -1).array());
        assertError("variations of glyph 3 is out of bounds", () -> outside.glyph(3, EMPTY));
        assertEquals(SAME_DELTAS, deltas(only(outside.glyph(2, EMPTY))));

        // Equal offsets describe an empty range, but its start still has to be inside the table or at its end.
        GvarTable emptyOutside = read(ByteBuffer.wrap(data.clone()).putInt(32, -1).putInt(36, -1).array());
        assertError("variations of glyph 3 is out of bounds", () -> emptyOutside.glyph(3, EMPTY));
        assertEquals(SAME_DELTAS, deltas(only(emptyOutside.glyph(1, EMPTY))));
    }

    @Test
    void malformedDeltasOnlyAffectTheirVariation() throws FontFormatException {
        List<TupleVariation> tuples = read(table(2, false, SHARED, glyph(ALL,
                new Tuple(PRIVATE_POINTS, NONE, bytes(1, 0, 9, 0x80, 0x80)), new Tuple(1, NONE, SAME))))
                .glyph(0, EMPTY).tuples();
        assertError("variations of glyph 0, tuple variation 0, offset 2", () -> tuples.get(0).deltas());
        assertEquals("0..1..1 0..0..0", region(tuples.get(0)));
        assertEquals(SAME_DELTAS, deltas(tuples.get(1)));
    }

    @Test
    void rejectsMalformedHeadersOfGlyphs() throws FontFormatException {
        byte[] glyph = glyph(ALL, new Tuple(EMBEDDED_PEAK | INTERMEDIATE, new double[6], SAME));
        only(read(table(2, true, SHARED, glyph)).glyph(0, EMPTY));
        for (int length = 1; length < glyph.length; length++) {
            byte[] truncated = Arrays.copyOf(glyph, length);
            assertThrows(FontFormatException.class, () -> read(truncated, EMPTY), "length " + length);
        }
        assertError("offset 2: offset 7 of the serialized data is inside the header",
                () -> read(changed(glyph, 2, 7), EMPTY));
        assertError("coordinates is out of bounds",
                () -> read(changed(changed(glyph, 2, 19), 4, 0), EMPTY));
        assertError("tuple variation 0 is out of bounds", () -> read(changed(glyph, 4, SAME.length + 1), EMPTY));
        assertThrows(FontFormatException.class, () -> read(changed(glyph, 0, 0x8FFF), EMPTY));
        // The specification requires at least one, but it is clear what this means.
        assertEquals(List.of(), read(table(2, true, SHARED, new byte[4])).glyph(0, EMPTY).tuples());
    }

    @Test
    void damagedDataCausesNoOtherExceptions() {
        Tuple[] tuples = {
                new Tuple(0, NONE, bytes(0x41, 1, 2, 3, 4, 1, 5, 6)),
                new Tuple(PRIVATE_POINTS | INTERMEDIATE | 1, new double[] { -1, 0, 0, 1 }, concat(ALL, SAME)),
                new Tuple(EMBEDDED_PEAK | PRIVATE_POINTS, new double[] { 1, 1 }, bytes(1, 0x80, 0, 3, 0, 7, 0x80)) };
        byte[] data = table(2, false, SHARED, glyph(bytes(2, 1, 0, 2), tuples), glyph(ALL, tuples[1], tuples[2]));
        Random random = new Random(44);
        int accepted = 0;
        for (int i = 0; i < 50_000; i++) {
            byte[] damaged = data.clone();
            for (int j = random.nextInt(3); j >= 0; j--) {
                damaged[random.nextInt(damaged.length)] = (byte) random.nextInt(256);
            }
            try {
                GvarTable table = read(damaged);
                for (int glyphId = 0; glyphId < 2; glyphId++) {
                    for (TupleVariation tuple : table.glyph(glyphId, EMPTY).tuples()) {
                        region(tuple);
                        deltas(tuple);
                    }
                }
                accepted++;
            } catch (FontFormatException _) {
                // expected for many of them
            }
        }
        assertTrue(accepted > 1000 && accepted < 50_000, accepted + " were accepted");
    }

    /** Whether the table is valid or not, the default instance does not need it. Others do, see {@link GvarFaceTest}. */
    @Test
    void theDefaultInstanceNeverNeedsTheTable() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.trueType();
        tables.put("fvar", FvarTableTest.table(false, List.of(new Axis("wght", 100, 400, 900, 0, 256))));
        FontFace fixed = FontFaceTest.face(tables);
        byte[] valid = table(1, false, new double[0][],
                glyph(ALL, new Tuple(EMBEDDED_PEAK, new double[] { 1 }, SAME)));
        for (byte[] gvar : List.of(new byte[0], Arrays.copyOf(valid, 21), changed(valid, 4, 9), valid)) {
            tables.put(GvarTable.TAG, gvar);
            FontFace face = FontFaceTest.face(tables);
            assertEquals(fixed.outline(2).bounds(), face.outline(2).bounds());
            assertSame(face.defaultInstance(), face.instance(VariationSettings.DEFAULT));
            VariationSettings bold = VariationSettings.DEFAULT.with("wght", 900);
            if (gvar == valid) {
                assertFalse(face.instance(bold).coordinates().isDefault());
            } else {
                assertError("table 'gvar'", () -> face.instance(bold));
            }
        }
    }

    /** Unpacks a variation that begins with its own point numbers. */
    private static void privateData(int... data) throws FontFormatException {
        tuple(new Tuple(PRIVATE_POINTS, NONE, bytes(data))).deltas();
    }

    private static TupleVariation tuple(Tuple tuple) throws FontFormatException {
        return read(glyph(ALL, tuple), EMPTY);
    }

    private static TupleVariation read(byte[] variations, Glyph glyph) throws FontFormatException {
        return only(read(table(2, true, SHARED, variations)).glyph(0, glyph));
    }

    private static TupleVariation only(GlyphVariations variations) {
        assertEquals(1, variations.tuples().size());
        return variations.tuples().getFirst();
    }

    private static GvarTable read(byte[] data) throws FontFormatException {
        return GvarTable.read(new FontReader(data), 2, 5);
    }

    /** Returns a copy with another 16-bit number at the given offset. */
    private static byte[] changed(byte[] data, int offset, int value) {
        return ByteBuffer.wrap(data.clone()).putShort(offset, (short) value).array();
    }

    private static byte[] concat(byte[] first, byte[] second) {
        return ByteBuffer.allocate(first.length + second.length).put(first).put(second).array();
    }

    /** Creates a simple glyph with the given number of points, all at 0,0. */
    private static Glyph points(int count) throws FontFormatException {
        Data glyph = new Data().header(1).int16(count - 1).int16(0);
        for (int i = count; i > 0; i -= 256) {
            glyph.int8(0x39, Math.min(i, 256) - 1);
        }
        return GlyfTableTest.table(glyph).glyph(0);
    }

    private static String region(TupleVariation tuple) {
        return region(tuple.region());
    }

    /** Formats the start, peak and end of all axes. */
    private static String region(TupleRegion region) {
        StringJoiner axes = new StringJoiner(" ");
        for (int i = 0; i < region.axisCount(); i++) {
            axes.add(number(region.start(i)) + ".." + number(region.peak(i)) + ".." + number(region.end(i)));
        }
        return axes.toString();
    }

    private static String number(int value) {
        return value % 16384 == 0 ? Integer.toString(value / 16384) : Double.toString(value / 16384.0);
    }

    private static String deltas(TupleVariation tuple) throws FontFormatException {
        return deltas(tuple.deltas());
    }

    /** Formats the points with their explicit deltas. */
    private static String deltas(PointDeltas deltas) {
        StringJoiner points = new StringJoiner(" ");
        for (int i = 0; i < deltas.size(); i++) {
            points.add(deltas.point(i) + ":" + deltas.x(i) + "," + deltas.y(i));
        }
        return points.toString();
    }

    private static void assertError(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage()
                .replaceAll(" \\(file offset \\d+\\)", "");
        assertTrue(actual.contains(message), actual);
    }
}
