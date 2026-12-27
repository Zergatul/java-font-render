package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class GlyfTableTest {

    private static final int ON = 0x01;
    private static final int X_SHORT = 0x02;
    private static final int Y_SHORT = 0x04;
    private static final int REPEAT = 0x08;
    private static final int X_SAME = 0x10; // or positive if short
    private static final int Y_SAME = 0x20; // or positive if short
    private static final int OVERLAP = 0x40;
    private static final int RESERVED = 0x80;

    static final GlyphBounds BOUNDS = new GlyphBounds(-100, -200, 300, 32767);

    @Test
    void readsEveryDeltaEncoding() throws IOException {
        SimpleGlyph glyph = simple(new Data().header(1).int16(5).int16(0)
                .int8(ON) // both as words
                .int8(X_SHORT | X_SAME | Y_SHORT) // positive x, negative y
                .int8(ON | X_SHORT | Y_SHORT | Y_SAME) // negative x, positive y
                .int8(X_SAME | Y_SAME) // both unchanged
                .int8(ON | X_SAME) // unchanged x
                .int8(ON | Y_SAME) // unchanged y
                .int16(-300).int8(255).int8(200).int16(1000)
                .int16(500).int8(255).int8(128).int16(-700));
        assertEquals(BOUNDS, glyph.bounds());
        assertContourEnds(glyph, 5);
        assertPoints(glyph, "-300,500 on", "-45,245 off", "-245,373 on", "-245,373 off", "-245,-327 on",
                "755,-327 on");
        assertFalse(glyph.overlap());
    }

    @Test
    void coordinatesAccumulateAcrossContours() throws IOException {
        SimpleGlyph glyph = simple(new Data().header(3).int16(2).int16(3).int16(5).int16(0)
                .int8(ON, ON, 0, ON, 0, 0)
                .int16(10).int16(20).int16(30).int16(-5).int16(1).int16(2)
                .int16(-1).int16(-2).int16(-3).int16(100).int16(0).int16(4));
        assertContourEnds(glyph, 2, 3, 5);
        // Consecutive off-curve points stay as they are, without implied points between them.
        assertPoints(glyph, "10,-1 on", "30,-3 on", "60,-6 off", "55,94 on", "56,94 off", "58,98 off");
    }

    @Test
    void expandsRepeatedFlags() throws IOException {
        SimpleGlyph glyph = simple(new Data().header(2).int16(1).int16(5).int16(0)
                .int8(ON | X_SHORT | X_SAME | Y_SAME | REPEAT, 3) // crosses the contour boundary
                .int8(X_SAME | Y_SHORT | Y_SAME | REPEAT, 0) // applies once
                .int8(ON | X_SAME | Y_SAME)
                .int8(1, 2, 3, 4)
                .int8(7));
        assertContourEnds(glyph, 1, 5);
        assertPoints(glyph, "1,0 on", "3,0 on", "6,0 on", "10,0 on", "10,7 off", "10,7 on");
    }

    @Test
    void readsMaximumPointCount() throws IOException {
        Data data = new Data().header(1).int16(65535).int16(0);
        for (int i = 0; i < 256; i++) {
            data.int8(ON | Y_SAME | REPEAT, 255);
        }
        for (int i = 0; i < 65536; i++) {
            data.int16(-32768);
        }
        SimpleGlyph glyph = simple(data);
        assertEquals(65536, glyph.pointCount());
        assertEquals(65535, glyph.contourEnd(0));
        assertEquals(-32768, glyph.x(0));
        assertEquals(Integer.MIN_VALUE, glyph.x(65535));
    }

    @Test
    void skipsInstructions() throws IOException {
        SimpleGlyph glyph = simple(new Data().header(1).int16(0).int16(300)
                .bytes(filled(300, 0xFF))
                .int8(ON).int16(12).int16(34));
        assertPoints(glyph, "12,34 on");
    }

    @Test
    void ignoresPadding() throws IOException {
        assertPoints(simple(onePoint(ON).int8(0xFF, 0xFF, 0xFF)), "1,2 on");
    }

    @Test
    void overlapIsTakenFromTheFirstFlag() throws IOException {
        SimpleGlyph glyph = simple(onePoint(ON | OVERLAP));
        assertTrue(glyph.overlap());
        assertPoints(glyph, "1,2 on");
        assertFalse(simple(new Data().header(1).int16(1).int16(0)
                .int8(ON | X_SAME | Y_SAME, ON | X_SAME | Y_SAME | OVERLAP)).overlap());
    }

    @Test
    void glyphWithoutContoursKeepsItsBounds() throws IOException {
        Data[] glyphs = {
                new Data().header(0),
                new Data().header(0).int8(0, 0), // padding or no instructions
                new Data().header(0).int16(3).int8(1, 2, 3)
        };
        for (Data data : glyphs) {
            SimpleGlyph glyph = simple(data);
            assertEquals(BOUNDS, glyph.bounds());
            assertEquals(0, glyph.contourCount());
            assertEquals(0, glyph.pointCount());
            assertFalse(glyph.overlap());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { -1, -2, -32768 })
    void negativeContourCountDenotesCompositeGlyph(int numberOfContours) throws IOException {
        Data data = new Data().header(numberOfContours).int16(0x0002).int16(0).int8(0, 0);
        assertEquals(BOUNDS, assertInstanceOf(CompositeGlyph.class, read(data)).bounds());
    }

    @Test
    void emptyGlyphsShareTheOffsetOfTheNextGlyph() throws IOException {
        byte[] first = onePoint(ON).toArray();
        byte[] last = onePoint(0).toArray();
        byte[] table = new Data().bytes(first).bytes(last).toArray();
        int end = table.length;
        GlyfTable glyf = table(table, 0, 0, first.length, first.length, end, end);

        assertEquals(5, glyf.numGlyphs());
        assertEquals(new Glyph.Empty(), glyf.glyph(0));
        assertPoints(assertInstanceOf(SimpleGlyph.class, glyf.glyph(1)), "1,2 on");
        assertEquals(new Glyph.Empty(), glyf.glyph(2));
        assertPoints(assertInstanceOf(SimpleGlyph.class, glyf.glyph(3)), "1,2 off");
        assertEquals(new Glyph.Empty(), glyf.glyph(4));
    }

    @Test
    void glyphsAreIndependentAndRepeatable() throws IOException {
        byte[] valid = onePoint(ON).toArray();
        byte[] table = new Data().bytes(filled(4, 0)).bytes(valid).toArray();
        GlyfTable glyf = table(table, 0, 4, table.length);
        assertPoints(assertInstanceOf(SimpleGlyph.class, glyf.glyph(1)), "1,2 on");
        assertThrows(FontFormatException.class, () -> glyf.glyph(0));
        assertPoints(assertInstanceOf(SimpleGlyph.class, glyf.glyph(1)), "1,2 on");
    }

    @Test
    void truncatedGlyphDoesNotReadTheNextOne() {
        byte[] glyph = onePoint(ON).toArray();
        byte[] table = new Data().bytes(glyph).bytes(glyph).toArray();
        FontFormatException e = assertThrows(FontFormatException.class,
                () -> table(table, 0, glyph.length, glyph.length * 2 - 1, table.length).glyph(1));
        assertEquals("glyph 1, offset 17 (file offset 36): unexpected end of data, need 2 bytes, 1 remaining",
                e.getMessage());
    }

    @Test
    void rejectsEveryTruncatedLength() {
        byte[] glyph = new Data().header(2).int16(1).int16(4).int16(2).int8(0, 0)
                .int8(ON | X_SHORT | REPEAT, 2).int8(Y_SHORT, ON)
                .int8(1, 2, 3).int16(4).int16(5)
                .int16(1).int16(2).int16(3).int8(4).int16(5)
                .toArray();
        assertDoesNotThrow(() -> read(glyph));
        for (int length = 1; length < glyph.length; length++) {
            byte[] truncated = Arrays.copyOf(glyph, length);
            assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
        }
    }

    @Test
    void rejectsContourEndsOutOfOrder() {
        assertError("glyph 0, offset 12: contour 1 ends at point 2, which is not after the previous end point 3",
                new Data().header(2).int16(3).int16(2));
        assertError("glyph 0, offset 12: contour 1 ends at point 3, which is not after the previous end point 3",
                new Data().header(2).int16(3).int16(3));
    }

    @Test
    void rejectsInstructionsOutsideOfGlyph() {
        assertError("glyph 0, offset 14: cannot skip 65535 bytes, 2 remaining",
                new Data().header(1).int16(0).int16(65535).int8(0, 0));
    }

    @Test
    void zeroContourInstructionsCannotExtendIntoTheNextGlyph() throws IOException {
        byte[] first = new Data().header(0).int16(3).int8(1, 2).toArray();
        byte[] bytes = new Data().bytes(first).bytes(onePoint(ON).toArray()).toArray();
        GlyfTable glyf = table(bytes, 0, first.length, bytes.length);
        assertThrows(FontFormatException.class, () -> glyf.glyph(0));
        assertPoints(assertInstanceOf(SimpleGlyph.class, glyf.glyph(1)), "1,2 on");
    }

    @Test
    void rejectsFlagsRepeatedPastTheLastPoint() {
        assertError("glyph 0, offset 15: flag of point 1 applies to 3 points, but only 2 remain",
                new Data().header(1).int16(2).int16(0).int8(ON, ON | X_SAME | Y_SAME | REPEAT, 2, 0, 0, 0, 0));
    }

    @Test
    void rejectsReservedFlagOfCubicCurves() {
        assertError("glyph 0, offset 15: unsupported reserved bit 7 in the flag of point 1",
                new Data().header(1).int16(1).int16(0).int8(ON | X_SAME | Y_SAME, RESERVED | X_SAME | Y_SAME));
    }

    @ParameterizedTest
    @ValueSource(ints = { -1, 1, 65535, Integer.MAX_VALUE, Integer.MIN_VALUE })
    void rejectsUnknownGlyph(int glyphId) throws IOException {
        byte[] glyph = onePoint(ON).toArray();
        GlyfTable glyf = table(glyph, 0, glyph.length);
        assertThrows(IndexOutOfBoundsException.class, () -> glyf.glyph(glyphId));
    }

    private static void assertContourEnds(SimpleGlyph glyph, int... expected) {
        int[] actual = new int[glyph.contourCount()];
        Arrays.setAll(actual, glyph::contourEnd);
        assertArrayEquals(expected, actual);
    }

    private static void assertPoints(SimpleGlyph glyph, String... expected) {
        String[] actual = new String[glyph.pointCount()];
        Arrays.setAll(actual, i -> glyph.x(i) + "," + glyph.y(i) + (glyph.onCurve(i) ? " on" : " off"));
        assertArrayEquals(expected, actual);
    }

    private static void assertError(String expected, Data glyph) {
        FontFormatException e = assertThrows(FontFormatException.class, () -> read(glyph));
        assertEquals(expected, e.getMessage());
    }

    private static SimpleGlyph simple(Data glyph) throws FontFormatException {
        return assertInstanceOf(SimpleGlyph.class, read(glyph));
    }

    private static Glyph read(Data glyph) throws FontFormatException {
        return read(glyph.toArray());
    }

    private static Glyph read(byte[] glyph) throws FontFormatException {
        return table(glyph, 0, glyph.length).glyph(0);
    }

    /** Creates a table with the given glyphs in order. Those without any data are empty. */
    static GlyfTable table(Data... glyphs) throws FontFormatException {
        Data table = new Data();
        int[] offsets = new int[glyphs.length + 1];
        for (int i = 0; i < glyphs.length; i++) {
            table.bytes(glyphs[i].toArray());
            offsets[i + 1] = table.output.size();
        }
        return table(table.toArray(), offsets);
    }

    private static GlyfTable table(byte[] table, int... offsets) throws FontFormatException {
        return new GlyfTable(new FontReader(table), LocaTableTest.read(1, table.length, offsets));
    }

    /** Builds a 19-byte glyph with a single point at 1,2. */
    private static Data onePoint(int flag) {
        return new Data().header(1).int16(0).int16(0).int8(flag).int16(1).int16(2);
    }

    private static byte[] filled(int length, int value) {
        byte[] bytes = new byte[length];
        Arrays.fill(bytes, (byte) value);
        return bytes;
    }

    static final class Data {

        private final ByteArrayOutputStream output = new ByteArrayOutputStream();

        Data header(int numberOfContours) {
            return int16(numberOfContours)
                    .int16(BOUNDS.xMin()).int16(BOUNDS.yMin()).int16(BOUNDS.xMax()).int16(BOUNDS.yMax());
        }

        Data int8(int... values) {
            for (int value : values) {
                output.write(value);
            }
            return this;
        }

        Data int16(int value) {
            return int8(value >> 8, value);
        }

        Data bytes(byte[] bytes) {
            output.writeBytes(bytes);
            return this;
        }

        byte[] toArray() {
            return output.toByteArray();
        }
    }
}
