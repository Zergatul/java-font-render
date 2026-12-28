package com.zergatul.font.ttf;

import com.zergatul.font.ttf.DeltaSetIndexMap.Entry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;

import static com.zergatul.font.ttf.CffIndexTest.bytes;
import static org.junit.jupiter.api.Assertions.*;

class DeltaSetIndexMapTest {

    @ParameterizedTest
    @CsvSource({ "1, 1, 127, 1", "1, 4, 15, 15", "1, 8, 0, 255", "2, 1, 32767, 1", "2, 6, 1023, 63", "2, 16, 0, 65535",
            "3, 8, 65535, 255", "3, 16, 255, 65535", "4, 16, 65535, 65535", "4, 9, 65535, 511" })
    void readsAllSizesOfEntries(int entrySize, int innerBits, int outer, int inner) throws FontFormatException {
        for (int format = 0; format < 2; format++) {
            DeltaSetIndexMap map = read(VariationBuilder.map(format, entrySize, innerBits,
                    new int[] { outer, 0 }, new int[] { 0, inner }, new int[] { outer, inner }, new int[] { 0, 1 }));
            assertEquals(new Entry(outer, 0), map.get(0));
            assertEquals(new Entry(0, inner), map.get(1));
            assertEquals(new Entry(outer, inner), map.get(2));
            assertEquals(new Entry(0, 1), map.get(3));
        }
    }

    @Test
    void readsKnownBytes() throws FontFormatException {
        // 2 bytes for each entry, the lower 4 bits of which are the inner index
        assertEquals(new Entry(0x123, 4), read(bytes(0, 0x13, 0, 1, 0x12, 0x34)).get(0));
        assertEquals(new Entry(0x123, 4), read(bytes(1, 0x13, 0, 0, 0, 1, 0x12, 0x34)).get(0));
        assertEquals(new Entry(0x123, 4), read(bytes(0, 0xD3, 0, 1, 0x12, 0x34)).get(0)); // reserved bits
        // The outer index can have up to 31 bits, but is never negative.
        assertEquals(new Entry(Integer.MAX_VALUE, 1), read(bytes(0, 0x30, 0, 1, 0xFF, 0xFF, 0xFF, 0xFF)).get(0));
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1 })
    void lastEntryAppliesToAllOthers(int format) throws FontFormatException {
        byte[] data = VariationBuilder.map(format, 1, 4, new int[] { 1, 2 }, new int[] { 3, 4 });
        DeltaSetIndexMap map = read(Arrays.copyOf(data, data.length + 10)); // The next table does not matter.
        assertEquals(new Entry(1, 2), map.get(0));
        for (int index : new int[] { 1, 2, 0xFFFF, Integer.MAX_VALUE }) {
            assertEquals(new Entry(3, 4), map.get(index));
        }
    }

    @Test
    void longFormatCanHaveMoreEntries() throws FontFormatException {
        byte[] data = new byte[6 + 70_000];
        System.arraycopy(bytes(1, 0x03, 0, 1, 0x11, 0x70), 0, data, 0, 6);
        data[6 + 69_998] = 0x12;
        data[6 + 69_999] = 0x34;
        DeltaSetIndexMap map = read(data);
        assertEquals(new Entry(0, 0), map.get(69_997));
        assertEquals(new Entry(1, 2), map.get(69_998));
        assertEquals(new Entry(3, 4), map.get(70_000));
    }

    @Test
    void rejectsMalformedMaps() {
        assertError("unsupported format 2", bytes(2, 0, 0, 1, 0));
        assertError("there are no entries", bytes(0, 0, 0, 0, 1));
        assertError("there are no entries", bytes(1, 0, 0, 0, 0, 0, 1));
        assertError("entries is out of bounds", bytes(0, 0x10, 0, 2, 1, 1, 1));
        // These entries would have 16 GB.
        assertError("entries is out of bounds", bytes(1, 0x30, 0xFF, 0xFF, 0xFF, 0xFF, 1, 1, 1));
        byte[] data = VariationBuilder.map(1, 3, 8, new int[] { 1, 2 }, new int[] { 3, 4 });
        for (int length = 0; length < data.length; length++) {
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
        }
    }

    private static DeltaSetIndexMap read(byte[] data) throws FontFormatException {
        return DeltaSetIndexMap.read(new FontReader(data));
    }

    private static void assertError(String message, byte[] data) {
        Executable reading = () -> read(data);
        String actual = assertThrows(FontFormatException.class, reading).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}
