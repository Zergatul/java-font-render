package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class HeadTableTest {

    @Test
    void readsProperties() throws IOException {
        HeadTable expected = new HeadTable(2.5, 0x8003, 2048, -100, -500, 1500, 2000, 3, 9, 1);
        assertEquals(expected, read(validTable()));
    }

    @Test
    void acceptsShortLocaFormatAndNewerMinorVersion() throws IOException {
        ByteBuffer table = validTable().putShort(2, (short) 1).putShort(50, (short) 0);
        assertEquals(0, read(table).indexToLocFormat());
    }

    @ParameterizedTest
    @ValueSource(ints = { 16, 1000, 16384 })
    void acceptsUnitsPerEmInRange(int unitsPerEm) throws IOException {
        assertEquals(unitsPerEm, read(validTable().putShort(18, (short) unitsPerEm)).unitsPerEm());
    }

    @ParameterizedTest
    @CsvSource({
            "0, 2, unsupported version 2.0",
            "12, 0, invalid magic number 0x00003CF5",
            "18, 0, 'unitsPerEm must be from 16 to 16384, found 0'",
            "18, 15, 'unitsPerEm must be from 16 to 16384, found 15'",
            "18, 16385, 'unitsPerEm must be from 16 to 16384, found 16385'",
            "50, 2, 'indexToLocFormat must be 0 or 1, found 2'",
            "50, -1, 'indexToLocFormat must be 0 or 1, found -1'",
            "52, 1, unsupported glyphDataFormat 1"
    })
    void rejectsInvalidField(int offset, int value, String expected) {
        ByteBuffer table = validTable().putShort(offset, (short) value);
        FontFormatException e = assertThrows(FontFormatException.class, () -> read(table));
        assertEquals("font file, offset " + offset + ": " + expected, e.getMessage());
    }

    @Test
    void rejectsEveryTruncatedLength() {
        byte[] table = validTable().array();
        for (int length = 0; length < table.length; length++) {
            byte[] truncated = Arrays.copyOf(table, length);
            assertThrows(FontFormatException.class, () -> HeadTable.read(new FontReader(truncated)),
                    "length " + length);
        }
    }

    static ByteBuffer validTable() {
        return ByteBuffer.allocate(54)
                .putShort((short) 1).putShort((short) 0) // version
                .putInt(0x00028000) // fontRevision
                .putInt(0x12345678) // checksumAdjustment
                .putInt(0x5F0F3CF5) // magicNumber
                .putShort((short) 0x8003) // flags
                .putShort((short) 2048) // unitsPerEm
                .putLong(1).putLong(2) // created, modified
                .putShort((short) -100).putShort((short) -500) // xMin, yMin
                .putShort((short) 1500).putShort((short) 2000) // xMax, yMax
                .putShort((short) 3) // macStyle
                .putShort((short) 9) // lowestRecPPEM
                .putShort((short) 2) // fontDirectionHint
                .putShort((short) 1) // indexToLocFormat
                .putShort((short) 0); // glyphDataFormat
    }

    private static HeadTable read(ByteBuffer table) throws FontFormatException {
        return HeadTable.read(new FontReader(table.array()));
    }
}
