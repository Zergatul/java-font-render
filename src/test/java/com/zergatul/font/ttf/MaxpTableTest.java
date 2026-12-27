package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

class MaxpTableTest {

    @Test
    void readsUnsignedGlyphCount() throws IOException {
        assertEquals(65535, read(table(0x00010000, 65535, 32)).numGlyphs());
        assertEquals(1, read(table(0x00010000, 1, 32)).numGlyphs());
    }

    @Test
    void rejectsCffProfileForTrueTypeOutlines() {
        assertThrows(FontFormatException.class, () -> read(table(0x00005000, 40000, 6)));
    }

    @Test
    void cffUsesTheShortProfile() throws FontFormatException {
        assertEquals(40000, MaxpTable.readCff(new FontReader(table(0x00005000, 40000, 6))).numGlyphs());
        assertThrows(FontFormatException.class, () -> MaxpTable.readCff(new FontReader(table(0x00010000, 1, 32))));
        assertThrows(FontFormatException.class, () -> MaxpTable.readCff(new FontReader(table(0x00005000, 0, 6))));
    }

    @Test
    void requiresGlyphZero() {
        assertThrows(FontFormatException.class, () -> read(table(0x00010000, 0, 32)));
    }

    @Test
    void rejectsUnsupportedVersion() {
        FontFormatException e = assertThrows(FontFormatException.class, () -> read(table(0x00008000, 1, 32)));
        assertEquals("font file, offset 0: unsupported version 0x00008000", e.getMessage());
    }

    @Test
    void rejectsTruncatedTable() {
        assertThrows(FontFormatException.class, () -> read(new byte[3]));
        assertThrows(FontFormatException.class, () -> read(new byte[] { 0, 1, 0, 0, 0 }));
        assertThrows(FontFormatException.class, () -> read(table(0x00010000, 1, 31)));
    }

    static byte[] table(int version, int numGlyphs, int length) {
        return ByteBuffer.allocate(length).putInt(version).putShort((short) numGlyphs).array();
    }

    private static MaxpTable read(byte[] table) throws FontFormatException {
        return MaxpTable.read(new FontReader(table));
    }
}
