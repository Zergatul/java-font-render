package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class HheaTableTest {

    @Test
    void readsProperties() throws IOException {
        HheaTable expected = new HheaTable(1900, -500, -10, 40000, -300, -200, 2500, 1000, -7, -20, 50000);
        assertEquals(expected, read(validTable(50000)));
    }

    @Test
    void acceptsNewerMinorVersionAndIgnoresReservedFields() throws IOException {
        ByteBuffer table = validTable(1).putShort(2, (short) 1).putLong(24, -1);
        assertEquals(1, read(table).numberOfHMetrics());
    }

    @ParameterizedTest
    @CsvSource({
            "0, 2, unsupported version 2.0",
            "32, 1, unsupported metricDataFormat 1",
            "32, -1, unsupported metricDataFormat -1",
            "34, 0, numberOfHMetrics must be at least 1"
    })
    void rejectsInvalidField(int offset, int value, String expected) {
        ByteBuffer table = validTable(1).putShort(offset, (short) value);
        FontFormatException e = assertThrows(FontFormatException.class, () -> read(table));
        assertEquals("font file, offset " + offset + ": " + expected, e.getMessage());
    }

    @Test
    void rejectsEveryTruncatedLength() {
        byte[] table = validTable(1).array();
        for (int length = 0; length < table.length; length++) {
            byte[] truncated = Arrays.copyOf(table, length);
            assertThrows(FontFormatException.class, () -> HheaTable.read(new FontReader(truncated)),
                    "length " + length);
        }
    }

    static ByteBuffer validTable(int numberOfHMetrics) {
        return ByteBuffer.allocate(36)
                .putShort((short) 1).putShort((short) 0) // version
                .putShort((short) 1900).putShort((short) -500).putShort((short) -10) // ascender, descender, lineGap
                .putShort((short) 40000) // advanceWidthMax
                .putShort((short) -300).putShort((short) -200) // minLeftSideBearing, minRightSideBearing
                .putShort((short) 2500) // xMaxExtent
                .putShort((short) 1000).putShort((short) -7).putShort((short) -20) // caret slope rise, run, offset
                .putLong(0) // reserved
                .putShort((short) 0) // metricDataFormat
                .putShort((short) numberOfHMetrics);
    }

    private static HheaTable read(ByteBuffer table) throws FontFormatException {
        return HheaTable.read(new FontReader(table.array()));
    }
}
