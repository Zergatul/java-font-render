package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HexFormat;
import java.util.Optional;

import static com.zergatul.font.ttf.CffIndexTest.bytes;
import static org.junit.jupiter.api.Assertions.*;

class CffDictTest {

    private static final int WIDTH = CffDict.DEFAULT_WIDTH_X;

    @ParameterizedTest
    @CsvSource({
            "8b, 0", "ef, 100", "27, -100", "20, -107", "f6, 107", "f700, 108", "faff, 1131", "fb00, -108",
            "feff, -1131", "fa7c, 1000", "fe7c, -1000", "1c2710, 10000", "1cd8f0, -10000", "1c8000, -32768",
            "1d000186a0, 100000", "1dfffe7960, -100000", "1d7fffffff, 2147483647", "1d80000000, -2147483648"
    })
    void readsIntegers(String operand, int expected) throws FontFormatException {
        CffDict dict = read(operand + "14");
        assertEquals(expected, dict.integer(WIDTH, 0, 1));
        assertEquals(expected, dict.number(WIDTH, 7));
    }

    @ParameterizedTest
    @CsvSource({
            "1ee2a25f, -2.25", "1e0a140541c3ff, 0.140541E-3", "1ea5ff, 0.5", "1e5aff, 5", "1e1b3f, 1000",
            "1ee0ff, 0", "1e1c999f, 0", "1e0b9999ff, 0", "1e1f, 1", "1e12345678901234567890ff, 12345678901234567890"
    })
    void readsRealNumbers(String operand, double expected) throws FontFormatException {
        assertEquals(expected, read(operand + "14").number(WIDTH, 7), 0.0);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "1eff", "1eaf", "1eef", "1e1b", "1e1bff", "1e1cff", "1e1ceff1", "1e1a2a3f", "1e1e2f", "1eee1f", "1eb5ff",
            "1e1b999f", "1e1dff", "1e12", "1e"
    })
    void rejectsInvalidRealNumbers(String operand) {
        assertThrows(FontFormatException.class, () -> read(operand + "14"));
    }

    @ParameterizedTest
    @ValueSource(ints = { 22, 23, 24, 25, 26, 27, 31, 255 })
    void rejectsReservedBytes(int value) {
        FontFormatException e = assertThrows(
                FontFormatException.class, () -> CffDict.read(new FontReader(bytes(139, value, 20))));
        assertEquals("font file, offset 1: reserved byte " + value, e.getMessage());
    }

    @Test
    void skipsOtherOperators() throws FontFormatException {
        // Without operands, with an unknown operator, and with one whose second byte looks like the wanted operator.
        CffDict dict = read("00" + "8b0f" + "8b0cff" + "8c0c14" + "8d14");
        assertEquals(2, dict.number(WIDTH, 7));
        assertTrue(dict.has(CffDict.SYNTHETIC_BASE));
        assertFalse(dict.has(CffDict.PRIVATE));
    }

    @Test
    void lastOccurrenceCounts() throws FontFormatException {
        assertEquals(3, read("8c14" + "8e14").number(WIDTH, 7));
    }

    @Test
    void missingOperatorsHaveDefaults() throws FontFormatException {
        CffDict dict = read("");
        assertEquals(7, dict.number(WIDTH, 7));
        assertEquals(Optional.empty(), dict.fontMatrix());
        assertError("CharStrings is missing", () -> dict.integer(CffDict.CHAR_STRINGS, 0, 1));
    }

    @Test
    void checksOperandsOfUsedOperators() throws FontFormatException {
        CffDict dict = read("14" + "8b8b8b8b8b0c07" + "1e1a5f8b12" + "1e1b99ff11");
        assertError("defaultWidthX must have 1 operands, but it has 0", () -> dict.number(WIDTH, 0));
        assertError("FontMatrix must have 6 operands, but it has 5", dict::fontMatrix);
        assertError("Private must be an integer, but it is 1.5", () -> dict.integer(CffDict.PRIVATE, 0, 2));
        assertEquals(0, dict.integer(CffDict.PRIVATE, 1, 2));
        assertError("CharStrings must be an integer", () -> dict.integer(CffDict.CHAR_STRINGS, 0, 1)); // too large
    }

    @Test
    void readsMatrices() throws FontFormatException {
        CffDict dict = CffDict.read(new FontReader(
                CffBuilder.dict(CffBuilder.FONT_MATRIX, 0.00048828125, 0, 1.5e-4, 0.001, -10, 0.25)));
        assertEquals(Optional.of(new CffMatrix(0.00048828125, 0, 1.5e-4, 0.001, -10, 0.25)), dict.fontMatrix());
    }

    @Test
    void combinesMatricesInOrder() {
        // The first one stretches, and the second one turns by 90 degrees and moves the result.
        CffMatrix first = new CffMatrix(2, 0, 0, 3, 5, 7);
        CffMatrix second = new CffMatrix(0, 1, -1, 0, 100, 200);
        assertEquals(new CffMatrix(0, 2, -3, 0, 93, 205), first.then(second));
        assertEquals(new CffMatrix(0, 3, -2, 0, 205, 607), second.then(first));
    }

    @Test
    void limitsOperandsAndLength() throws FontFormatException {
        CffDict dict = read("8b".repeat(47) + "8c" + "05" + "8b".repeat(48) + "06");
        assertEquals(1, dict.integer(5, 47, 48));
        assertError("more than 48 operands", () -> read("8b".repeat(49) + "05"));

        assertTrue(CffDict.read(new FontReader(new byte[CffDict.MAX_LENGTH])).has(0));
        assertError("exceeds the limit", () -> CffDict.read(new FontReader(new byte[CffDict.MAX_LENGTH + 1])));
    }

    @ParameterizedTest
    @ValueSource(strings = { "8b", "8b148b", "1c00", "1d000000", "f7", "fb", "0c", "8b0c" })
    void rejectsIncompleteData(String data) {
        assertThrows(FontFormatException.class, () -> read(data));
    }

    // Version 2

    @Test
    void version2HasMoreOperators() throws FontFormatException {
        CffDict dict = CffDict.readCff2(reader("8c18" + "8d16" + "8e17"));
        assertEquals(1, dict.integer(CffDict.VARIATION_STORE, 0, 1));
        assertEquals(2, dict.vsindex());
        assertTrue(dict.has(CffDict.BLEND)); // It only has a meaning in a Private DICT.
        assertEquals(0, CffDict.readCff2(reader("")).vsindex());
        for (String reserved : new String[] { "19", "1a", "1b", "1f", "ff" }) {
            assertError("reserved byte", () -> CffDict.readCff2(reader(reserved)));
            assertError("reserved byte", () -> CffDict.readCff2Private(reader(reserved), null));
        }
    }

    @Test
    void version2HasMoreOperands() throws FontFormatException {
        assertEquals(1, CffDict.readCff2(reader("8b".repeat(512) + "8c05")).integer(5, 512, 513));
        assertError("more than 513 operands", () -> CffDict.readCff2(reader("8b".repeat(514) + "05")));
    }

    @ParameterizedTest
    @ValueSource(strings = { "1eff", "1eaf", "1eef", "1eeaff" })
    void realNumbersOfVersion2CanHaveNoDigits(String operand) throws FontFormatException {
        assertEquals(0, CffDict.readCff2(reader(operand + "14")).number(WIDTH, 7));
        assertThrows(FontFormatException.class, () -> CffDict.readCff2(reader("1eb5ff14"))); // E5
    }

    @Test
    void blendsWhileReading() throws FontFormatException {
        ItemVariationStore store = ItemVariationStore.read(new FontReader(Cff2Builder.store(1,
                new double[][] { { 0, 1, 1 }, { 0, 0, 0 } }, new int[] { 0 }, new int[] { 1 })));
        RegionScalars regions = store.defaultScalars();
        // 1 (2 +4) (3 +5) 9, of which the deltas only apply with the second list
        String values = "8c" + "8d8e" + "8f90" + "8d17" + "94" + "06";
        assertArrayEquals(new double[] { 1, 2, 3, 9 },
                CffDict.readCff2Private(reader(values), regions).values(6).orElseThrow());
        assertArrayEquals(new double[] { 1, 6, 8, 9 },
                CffDict.readCff2Private(reader("8c16" + values), regions).values(6).orElseThrow());

        // The deltas of the first list apply elsewhere.
        assertArrayEquals(new double[] { 1, 4, 5.5, 9 }, CffDict.readCff2Private(reader(values),
                store.scalars(ItemVariationStoreTest.coordinates(0.5))).values(6).orElseThrow());

        assertError("offset 2: vsindex after the first blended value",
                () -> CffDict.readCff2Private(reader("8b17" + "16"), regions));
        assertError("blend must have operands", () -> CffDict.readCff2Private(reader("17"), regions));
        assertError("offset 2: blend: cannot blend 1 values with deltas for 1 regions, there are 1 operands",
                () -> CffDict.readCff2Private(reader("8c8c17"), regions));
        assertError("cannot blend -1 values", () -> CffDict.readCff2Private(reader("8c8a17"), regions));
        assertError("the number of values must be an integer, but it is 0.5",
                () -> CffDict.readCff2Private(reader("8c1ea5ff17"), regions));
        assertError("cannot blend 2147483647 values",
                () -> CffDict.readCff2Private(reader("8c1d7fffffff17"), regions));
        assertError("variation data 5 does not exist",
                () -> CffDict.readCff2Private(reader("9016" + "8c8c8c17"), regions));
        assertError("ends with operands that have no operator",
                () -> CffDict.readCff2Private(reader("8c8c8c17"), regions));
        assertError("blended value is too large",
                () -> CffDict.readCff2Private(reader("8c16" + "1e1b308f1e1b308f8c1706"), regions));
        assertError("the font has no variation store", () -> CffDict.readCff2Private(reader("8b17"), null));
    }

    private static FontReader reader(String hex) {
        return new FontReader(HexFormat.of().parseHex(hex));
    }

    private static CffDict read(String hex) throws FontFormatException {
        return CffDict.read(new FontReader(HexFormat.of().parseHex(hex)));
    }

    private static void assertError(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}
