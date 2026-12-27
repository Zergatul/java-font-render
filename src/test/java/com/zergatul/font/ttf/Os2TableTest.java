package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

class Os2TableTest {

    private static final Os2Table.LineMetrics LINE_METRICS =
            new Os2Table.LineMetrics(1500, -500, -30, 40000, 50000);

    @ParameterizedTest
    @CsvSource({ "0, 78", "1, 86", "2, 96", "3, 96", "4, 96", "5, 100" })
    void readsEveryVersionWithItsExactLength(int version, int length) throws IOException {
        boolean hasHeights = version >= 2;
        Os2Table expected = new Os2Table(
                version, 700, 3, 0x0021, Optional.of(LINE_METRICS),
                hasHeights ? OptionalInt.of(-1000) : OptionalInt.empty(),
                hasHeights ? OptionalInt.of(1400) : OptionalInt.empty());
        byte[] table = table(version, 0x0021);
        assertEquals(expected, read(Arrays.copyOf(table, length)));
        assertEquals(expected, read(Arrays.copyOf(table, 120)));

        for (int i = 0; i < length; i++) {
            if (version == 0 && i == 68) {
                continue;
            }
            byte[] truncated = Arrays.copyOf(table, i);
            assertThrows(FontFormatException.class, () -> read(truncated), "length " + i);
        }
    }

    @Test
    void acceptsShortVersion0WithoutLineMetrics() throws IOException {
        Os2Table table = read(Arrays.copyOf(table(0, 0), 68));
        assertEquals(new Os2Table(
                0, 700, 3, 0, Optional.empty(), OptionalInt.empty(), OptionalInt.empty()), table);
    }

    @ParameterizedTest
    @CsvSource({ "0, false", "1, false", "2, false", "3, false", "4, true", "5, true" })
    void typoMetricsFlagRequiresVersion4(int version, boolean expected) throws IOException {
        Os2Table table = read(table(version, 0x0080));
        assertEquals(expected, table.useTypoMetrics());
        assertEquals(0x0080, table.fsSelection());
        assertFalse(read(table(version, 0xFF7F)).useTypoMetrics());
    }

    @ParameterizedTest
    @CsvSource({ "0, 0", "1, 9", "1000, 10", "65535, 65535" })
    void preservesUnusualClasses(int weightClass, int widthClass) throws IOException {
        byte[] data = table(4, 0);
        ByteBuffer.wrap(data).putShort(4, (short) weightClass).putShort(6, (short) widthClass);
        Os2Table table = read(data);
        assertEquals(weightClass, table.weightClass());
        assertEquals(widthClass, table.widthClass());
    }

    @ParameterizedTest
    @ValueSource(ints = { 6, 65535 })
    void rejectsUnsupportedVersion(int version) {
        FontFormatException e = assertThrows(FontFormatException.class, () -> read(table(version, 0)));
        assertEquals("font file, offset 0: unsupported version " + version, e.getMessage());
    }

    /** Creates a table with the longest layout. Older versions must not interpret the additional fields. */
    private static byte[] table(int version, int fsSelection) {
        ByteBuffer table = ByteBuffer.allocate(100);
        Arrays.fill(table.array(), (byte) 0xA5); // fields that are not exposed
        return table
                .putShort(0, (short) version)
                .putShort(4, (short) 700).putShort(6, (short) 3) // usWeightClass, usWidthClass
                .putShort(62, (short) fsSelection)
                .putShort(68, (short) 1500).putShort(70, (short) -500).putShort(72, (short) -30) // sTypo*
                .putShort(74, (short) 40000).putShort(76, (short) 50000) // usWinAscent, usWinDescent
                .putShort(86, (short) -1000).putShort(88, (short) 1400) // sxHeight, sCapHeight
                .array();
    }

    private static Os2Table read(byte[] table) throws FontFormatException {
        return Os2Table.read(new FontReader(table));
    }
}
