package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class CffIndexTest {

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 3, 4 })
    void readsObjectsWithEveryOffsetSize(int offsetSize) throws FontFormatException {
        byte[] index = CffBuilder.index(offsetSize, bytes(10, 11, 12), bytes(), bytes(13));
        byte[] data = new byte[index.length + 5]; // two bytes before and three after it
        System.arraycopy(index, 0, data, 2, index.length);
        FontReader reader = new FontReader(data);
        reader.skip(2);
        CffIndex actual = CffIndex.read(reader, "test");
        assertEquals(2 + index.length, reader.position());
        assertEquals(3, actual.count());
        assertBytes(actual.get(0), 10, 11, 12);
        assertBytes(actual.get(1));
        assertBytes(actual.get(2), 13);
        assertThrows(IndexOutOfBoundsException.class, () -> actual.get(3));
        assertThrows(IndexOutOfBoundsException.class, () -> actual.get(-1));
    }

    @Test
    void version2HasWiderCount() throws FontFormatException {
        FontReader reader = new FontReader(bytes(0, 0, 0, 2, 1, 1, 3, 4, 10, 11, 12, 99));
        CffIndex index = CffIndex.readCff2(reader, "test");
        assertEquals(11, reader.position());
        assertEquals(2, index.count());
        assertBytes(index.get(0), 10, 11);
        assertBytes(index.get(1), 12);

        FontReader empty = new FontReader(bytes(0, 0, 0, 0, 99));
        assertEquals(0, CffIndex.readCff2(empty, "test").count());
        assertEquals(4, empty.position());

        // Large numbers of objects do not overflow.
        for (int[] count : new int[][] { { 255, 255, 255, 255 }, { 127, 255, 255, 255 }, { 64, 0, 0, 0 } }) {
            FontReader large = new FontReader(bytes(count[0], count[1], count[2], count[3], 4, 0, 0, 0, 1, 0, 0, 0, 1));
            String message = assertThrows(
                    FontFormatException.class, () -> CffIndex.readCff2(large, "test")).getMessage();
            assertTrue(message.contains("test offsets is out of bounds"), message);
        }
        String message = assertThrows(FontFormatException.class,
                () -> CffIndex.readCff2(new FontReader(bytes(0, 0, 0, 1, 5)), "test")).getMessage();
        assertEquals("font file, offset 4: test has invalid offset size 5", message);
    }

    @Test
    void readersAreIndependentAndBounded() throws FontFormatException {
        CffIndex index = read(CffBuilder.index(1, bytes(1, 2), bytes(3)));
        FontReader first = index.get(0);
        first.skip(2);
        assertThrows(FontFormatException.class, first::readUInt8);
        assertBytes(index.get(0), 1, 2);
        assertBytes(index.get(1), 3);
    }

    @Test
    void emptyIndexHasNoOffsets() throws FontFormatException {
        FontReader reader = new FontReader(bytes(0, 0, 99, 99));
        CffIndex index = CffIndex.read(reader, "test");
        assertEquals(2, reader.position());
        assertEquals(0, index.count());
        assertThrows(IndexOutOfBoundsException.class, () -> index.get(0));
    }

    @Test
    void offsetsUseTheirWholeRange() throws FontFormatException {
        // 0x8001 would be negative as a signed number.
        byte[] object = new byte[0x8000];
        object[0x7FFF] = 5;
        FontReader reader = read(CffBuilder.index(2, object, bytes(6))).get(0);
        assertEquals(0x8000, reader.length());
        reader.seek(0x7FFF);
        assertEquals(5, reader.readUInt8());

        assertError("out of bounds", 0, 1, 4, 0, 0, 0, 1, 0xFF, 0xFF, 0xFF, 0xFF); // -1
        assertError("out of bounds", 0, 1, 4, 0, 0, 0, 1, 0x80, 0, 0, 0, 7);
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 5, 255 })
    void rejectsInvalidOffsetSizes(int size) {
        assertError("invalid offset size " + size, 0, 1, size, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11);
    }

    @ParameterizedTest
    @CsvSource({ "0, 2", "2, 3", "1, 0" })
    void rejectsInvalidOuterOffsets(int first, int last) {
        assertError("offset", 0, 1, 1, first, last, 7, 7);
    }

    @Test
    void malformedOffsetsOnlyAffectTheirObjects() throws FontFormatException {
        // offsets 1, 3, 2, 9, 0, 4, 4 and three bytes of objects
        CffIndex index = read(bytes(0, 6, 1, 1, 3, 2, 9, 0, 4, 4, 20, 21, 22));
        assertBytes(index.get(0), 20, 21);
        for (int i = 1; i < 5; i++) {
            int entry = i;
            String message = assertThrows(FontFormatException.class, () -> index.get(entry)).getMessage();
            assertTrue(message.contains("entry " + entry + " has invalid offsets"), message);
        }
        assertBytes(index.get(5));
    }

    @Test
    void rejectsEveryTruncatedLength() {
        byte[] data = CffBuilder.index(2, bytes(1, 2), bytes(3));
        for (int length = 0; length < data.length; length++) {
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
        }
    }

    @Test
    void biasDependsOnTheNumberOfSubroutines() throws FontFormatException {
        assertBias(0, 107);
        assertBias(1239, 107);
        assertBias(1240, 1131);
        assertBias(33899, 1131);
        assertBias(33900, 32768);
        assertBias(65535, 32768);
    }

    private static void assertBias(int count, int bias) throws FontFormatException {
        byte[][] objects = new byte[count][];
        for (int i = 0; i < count; i++) {
            objects[i] = bytes(i >> 8, i);
        }
        CffSubrs subrs = new CffSubrs(read(CffBuilder.index(3, objects)));
        assertEquals(count, subrs.count());
        assertEquals(bias, subrs.bias());
        for (int number : new int[] { -bias - 1, count - bias, Integer.MIN_VALUE, Integer.MAX_VALUE }) {
            String message = assertThrows(FontFormatException.class, () -> subrs.get(number)).getMessage();
            assertTrue(message.startsWith("subroutine " + number + " with bias " + bias), message);
        }
        if (count > 0) {
            assertEquals(0, subrs.get(-bias).readUInt16());
            assertEquals(count - 1, subrs.get(count - 1 - bias).readUInt16());
        }
    }

    static byte[] bytes(int... values) {
        byte[] bytes = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            bytes[i] = (byte) values[i];
        }
        return bytes;
    }

    static void assertBytes(FontReader reader, int... expected) throws FontFormatException {
        assertEquals(0, reader.position());
        assertArrayEquals(bytes(expected), reader.readBytes(reader.length()));
    }

    private static CffIndex read(byte[] data) throws FontFormatException {
        return CffIndex.read(new FontReader(data), "test");
    }

    private static void assertError(String message, int... data) {
        String actual = assertThrows(FontFormatException.class, () -> read(bytes(data))).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}
