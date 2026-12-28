package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.Variation.Support;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Covers {@link VariationSequences} and how {@link CmapTable} uses it. */
class VariationSequencesTest {

    private static final int NUM_GLYPHS = 100;
    private static final int TEXT = Variation.TEXT;
    private static final int EMOJI = Variation.EMOJI;
    private static final int SUPPLEMENTARY = 0xE0100; // selector 17
    private static final int HEART = 0x2764;
    private static final int KANJI = 0x20B9F; // in the supplementary planes
    private static final int UNMAPPED = 0x2665;

    /** Maps the heart to glyph 5, the kanji to glyph 6 and "a" to "z" to glyph 10 and up. */
    private static final byte[] CHARACTERS = TextLineTest.cmap(characters());

    private static int[][] characters() {
        int[][] mappings = new int[28][];
        for (int i = 0; i < 26; i++) {
            mappings[i] = new int[] { 'a' + i, 10 + i };
        }
        mappings[26] = new int[] { HEART, 5 };
        mappings[27] = new int[] { KANJI, 6 };
        return mappings;
    }

    // Lookup

    @Test
    void tellsDefaultAlternateAndUnsupportedSequencesApart() throws FontFormatException {
        CmapTable table = read(
                new Selector(TEXT, null, new int[][] { { HEART, 20 }, { KANJI, 21 } }),
                new Selector(EMOJI, new int[][] { { HEART, 0 }, { KANJI, 0 } }, null),
                new Selector(SUPPLEMENTARY, new int[][] { { HEART, 0 } }, new int[][] { { KANJI, 22 } }),
                new Selector(SUPPLEMENTARY + 1, null, null));
        assertVariation(Support.ALTERNATE, 20, table, HEART, TEXT);
        assertVariation(Support.ALTERNATE, 21, table, KANJI, TEXT);
        assertVariation(Support.DEFAULT, 5, table, HEART, EMOJI);
        assertVariation(Support.DEFAULT, 6, table, KANJI, EMOJI);
        assertVariation(Support.DEFAULT, 5, table, HEART, SUPPLEMENTARY);
        assertVariation(Support.ALTERNATE, 22, table, KANJI, SUPPLEMENTARY);

        assertVariation(Support.UNSUPPORTED, 10, table, 'a', EMOJI); // not in the list
        assertVariation(Support.UNSUPPORTED, 5, table, HEART, SUPPLEMENTARY + 1); // selector without lists
        assertVariation(Support.UNSUPPORTED, 5, table, HEART, 0xFE00); // before the first selector
        assertVariation(Support.UNSUPPORTED, 5, table, HEART, 0xE01EF); // after the last one
        assertVariation(Support.UNSUPPORTED, 0, table, UNMAPPED, EMOJI);
        assertVariation(Support.UNSUPPORTED, 0, table, 0xD800, EMOJI);
        assertVariation(Support.UNSUPPORTED, 0, table, -1, EMOJI);
        assertVariation(Support.UNSUPPORTED, 0, table, 0x110000, EMOJI);
        assertEquals(5, table.glyphId(HEART)); // unchanged without a selector
    }

    @Test
    void rangesIncludeBothEnds() throws FontFormatException {
        CmapTable table = read(new Selector(
                EMOJI, new int[][] { { 'b', 2 }, { 'e', 0 }, { 'g', 255 }, { KANJI, 255 } }, null));
        for (int codePoint = 'a'; codePoint <= 'z'; codePoint++) {
            boolean isListed = codePoint != 'a' && codePoint != 'f';
            assertVariation(isListed ? Support.DEFAULT : Support.UNSUPPORTED, 10 + codePoint - 'a',
                    table, codePoint, EMOJI);
        }
        assertVariation(Support.DEFAULT, 6, table, KANJI, EMOJI);
        VariationSequences edges = parse(new Selector(EMOJI, new int[][] {
                { 0xD7FF, 0 }, { 0xE000, 0 }, { 0x10FF00, 255 } }, null));
        for (int codePoint : new int[] { 0xD7FF, 0xE000, 0x10FF00, 0x10FFFF }) {
            assertTrue(edges.isDefault(codePoint, EMOJI));
        }
        assertFalse(edges.isDefault(0xE001, EMOJI));
    }

    @Test
    void sequencesWithoutAUsableGlyphAreNotSupported() throws FontFormatException {
        CmapTable table = read(new Selector(EMOJI, new int[][] { { UNMAPPED, 0 } }, new int[][] {
                { 'a', NUM_GLYPHS - 1 }, { 'b', NUM_GLYPHS }, { 'c', 0xFFFF }, { 'd', 0 } }));
        assertVariation(Support.ALTERNATE, NUM_GLYPHS - 1, table, 'a', EMOJI);
        assertVariation(Support.UNSUPPORTED, 11, table, 'b', EMOJI);
        assertVariation(Support.UNSUPPORTED, 12, table, 'c', EMOJI);
        assertVariation(Support.UNSUPPORTED, 13, table, 'd', EMOJI);
        assertVariation(Support.UNSUPPORTED, 0, table, UNMAPPED, EMOJI);
    }

    @Test
    void alternateGlyphsDoNotNeedAUsualOne() throws FontFormatException {
        CmapTable table = read(new Selector(EMOJI, null, new int[][] { { UNMAPPED, 7 } }));
        assertEquals(0, table.glyphId(UNMAPPED));
        assertVariation(Support.ALTERNATE, 7, table, UNMAPPED, EMOJI);
    }

    @Test
    void usualGlyphWinsIfASequenceIsListedTwice() throws FontFormatException {
        assertVariation(Support.DEFAULT, 5,
                read(new Selector(EMOJI, new int[][] { { HEART, 0 } }, new int[][] { { HEART, 7 } })), HEART, EMOJI);
    }

    @Test
    void recognizesOnlyGenericSelectors() {
        for (int selector : new int[] { 0xFE00, TEXT, EMOJI, 0xE0100, 0xE01EF }) {
            assertTrue(Variation.isSelector(selector));
        }
        for (int other : new int[] { 0xFDFF, 0xFE10, 0xE00FF, 0xE01F0, 0x180B, 0x200D, 0 }) {
            assertFalse(Variation.isSelector(other));
        }
    }

    @Test
    void ordinaryCharactersCannotActAsSelectors() throws FontFormatException {
        CmapTable table = read(
                new Selector('b', null, new int[][] { { 'a', 42 } }),
                new Selector(EMOJI, new int[][] { { HEART, 0 } }, null));
        assertVariation(Support.UNSUPPORTED, 10, table, 'a', 'b');
        assertVariation(Support.DEFAULT, 5, table, HEART, EMOJI);
    }

    // Sharing and limits

    @Test
    void selectorsCanShareLists() throws FontFormatException {
        // Two selectors with the same lists, which are stored once.
        Data shared = header(2, 10 + 22 + 8 + 9);
        for (int selector : new int[] { TEXT, EMOJI }) {
            int24(shared, selector);
            int32(shared, 32);
            int32(shared, 40);
        }
        int32(shared, 1);
        int24(shared, HEART).int8(0);
        int32(shared, 1);
        int24(shared, KANJI).int16(9);
        CmapTable table = readTable(shared.toArray());
        for (int selector : new int[] { TEXT, EMOJI }) {
            assertVariation(Support.DEFAULT, 5, table, HEART, selector);
            assertVariation(Support.ALTERNATE, 9, table, KANJI, selector);
        }
    }

    /** Lists at slightly different offsets could otherwise describe much more data than there is in the file. */
    @Test
    void refusesOverlappingLists() throws FontFormatException {
        // As a range, each element is one character in ascending order. As a count, it is a large but possible one.
        int elements = 55_000;
        for (int count : new int[] { 1, 200 }) {
            int listsOffset = 10 + 11 * count;
            ByteBuffer subtable = ByteBuffer.allocate(listsOffset + 4 * elements);
            subtable.putShort((short) 14).putInt(subtable.capacity()).putInt(count);
            for (int i = 0; i < count; i++) {
                subtable.put((byte) 0).putShort((short) (i + 1)).putInt(listsOffset + 4 * (200 - count + i)).putInt(0);
            }
            for (int i = 0; i < elements; i++) {
                subtable.putInt(i + 1 << 8);
            }
            FontReader reader = new FontReader(subtable.array());
            if (count == 1) {
                assertTrue(VariationSequences.read(reader).isDefault(256 * 200, 1)); // fine on its own
            } else {
                FontFormatException e = assertThrows(
                        FontFormatException.class, () -> VariationSequences.read(reader));
                assertEquals("cmap format 14 subtable: lists of different selectors overlap", e.getMessage());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void rejectsOverlappingListsEvenWithUnusedSpace(boolean reverse) throws FontFormatException {
        // The second list uses the first one's U+0000 range as its count of zero. Both fit in the subtable.
        Data data = header(2, 48);
        int32(int32(int24(data, TEXT), reverse ? 36 : 32), 0);
        int32(int32(int24(data, EMOJI), reverse ? 32 : 36), 0);
        int32(int32(data, 1), 0);
        int32(int32(data, 0), 0); // padding
        assertThrows(FontFormatException.class, () -> VariationSequences.read(new FontReader(data.toArray())));
        assertEquals(5, readTable(data.toArray()).glyphId(HEART));
    }

    // Malformed data

    @Test
    void rejectsInvalidValues() {
        int[][] none = null;
        assertError("0x110000 is not a Unicode character", new Selector(0x110000, none, none));
        assertError("0xD800 is not a Unicode character", new Selector(0xD800, none, none));
        assertError("selectors are not in ascending order",
                new Selector(EMOJI, none, none), new Selector(TEXT, none, none));
        assertError("selectors are not in ascending order",
                new Selector(EMOJI, none, none), new Selector(EMOJI, none, none));

        assertError("not a Unicode character", new Selector(EMOJI, new int[][] { { 0xFFFFFF, 0 } }, none));
        assertError("not a Unicode character", new Selector(EMOJI, new int[][] { { 0xDFFF, 0 } }, none));
        assertError("values that are not characters", new Selector(EMOJI, new int[][] { { 0x10FFFF, 1 } }, none));
        assertError("values that are not characters", new Selector(EMOJI, new int[][] { { 0xD7FF, 1 } }, none));
        assertError("range 1 is not sorted", new Selector(EMOJI, new int[][] { { 'a', 2 }, { 'c', 0 } }, none));
        assertError("range 1 is not sorted", new Selector(EMOJI, new int[][] { { 'b', 0 }, { 'a', 0 } }, none));

        assertError("not a Unicode character", new Selector(EMOJI, none, new int[][] { { 0x110000, 1 } }));
        assertError("not in ascending order", new Selector(EMOJI, none, new int[][] { { 'a', 1 }, { 'a', 2 } }));
        assertError("not in ascending order", new Selector(EMOJI, none, new int[][] { { 'b', 1 }, { 'a', 2 } }));
    }

    private static void assertError(String expected, Selector... selectors) {
        FontFormatException e = assertThrows(FontFormatException.class, () -> parse(selectors));
        assertTrue(e.getMessage().contains(expected), e.getMessage());
    }

    @ParameterizedTest
    @CsvSource({
            "0, 0", // format
            "2, 0", "2, 9", "2, 28", "2, 30", "2, -1", // length, where 29 is the actual one
            "6, 2", "6, 390451573", "6, -1", // number of selectors, whose size in bytes can wrap around to 11
            "13, 1", "13, 10", "13, 20", "13, 26", "13, 2147483647", "13, -1", // offset of the default ranges
            "17, 1", "17, 20", "17, 26", "17, -1", // offset of the other mappings
            "21, 2", "21, 1073741825", "21, -1", // number of ranges
    })
    void rejectsSizesAndOffsetsOutOfBounds(int position, int value) throws FontFormatException {
        byte[] data = subtable(new Selector(EMOJI, new int[][] { { HEART, 0 } }, null));
        assertEquals(29, data.length);
        VariationSequences.read(new FontReader(data));
        ByteBuffer.wrap(data).putInt(position, value);
        assertThrows(FontFormatException.class, () -> VariationSequences.read(new FontReader(data)));
        // The sequences are optional, so the characters are not affected.
        byte[] file = Arrays.copyOf(cmap(CHARACTERS, data), 1000);
        CmapTable table = CmapTable.read(
                new FontReader(file).slice(0, file.length, "table 'cmap'"), new MaxpTable(NUM_GLYPHS));
        assertEquals(5, table.glyphId(HEART));
        if (position != 2 || value != 30) { // more data follows here
            assertVariation(Support.UNSUPPORTED, 5, table, HEART, EMOJI);
        }
    }

    @Test
    void rejectsEveryTruncatedLength() throws FontFormatException {
        byte[] data = subtable(
                new Selector(TEXT, new int[][] { { HEART, 0 } }, null),
                new Selector(EMOJI, new int[][] { { 'a', 3 } }, new int[][] { { KANJI, 9 } }));
        for (int length = 0; length < data.length; length++) {
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class, () -> VariationSequences.read(new FontReader(truncated)));
            byte[] declared = data.clone();
            ByteBuffer.wrap(declared).putInt(2, length);
            assertThrows(FontFormatException.class, () -> VariationSequences.read(new FontReader(declared)));
            CmapTable table = readTable(truncated);
            assertEquals(6, table.glyphId(KANJI));
            assertVariation(Support.UNSUPPORTED, 6, table, KANJI, EMOJI);
        }
    }

    // Selection of the subtable

    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 4, 10, 27, 0x7FFFFFFF, -1 })
    void ignoresInvalidSubtableOffsets(int offset) throws FontFormatException {
        byte[] data = cmap(CHARACTERS, subtable(new Selector(EMOJI, new int[][] { { HEART, 0 } }, null)));
        ByteBuffer.wrap(data).putInt(8, offset);
        CmapTable table = CmapTable.read(new FontReader(data), new MaxpTable(NUM_GLYPHS));
        assertVariation(Support.UNSUPPORTED, 5, table, HEART, EMOJI);
    }

    @ParameterizedTest
    @CsvSource({ "0, 4", "0, 6", "1, 5", "3, 5", "3, 10" })
    void requiresTheRightEncoding(int platform, int encoding) throws FontFormatException {
        byte[] data = cmap(CHARACTERS, subtable(new Selector(EMOJI, new int[][] { { HEART, 0 } }, null)));
        ByteBuffer.wrap(data).putShort(4, (short) platform).putShort(6, (short) encoding);
        CmapTable table = CmapTable.read(new FontReader(data), new MaxpTable(NUM_GLYPHS));
        assertVariation(Support.UNSUPPORTED, 5, table, HEART, EMOJI);
    }

    @Test
    void sequencesAloneAreNotACharacterMap() throws FontFormatException {
        byte[] data = subtable(new Selector(EMOJI, null, new int[][] { { HEART, 1 } }));
        ByteBuffer table = ByteBuffer.allocate(12 + data.length)
                .putInt(1).putShort((short) 0).putShort((short) 5).putInt(12).put(data);
        assertThrows(FontFormatException.class,
                () -> CmapTable.read(new FontReader(table.array()), new MaxpTable(NUM_GLYPHS)));
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("cmap", table.array());
        FontFace face = FontFaceTest.face(tables);
        assertFalse(face.hasCharacterMap());
        assertEquals(new VariationGlyph(Support.UNSUPPORTED, 0), face.variation(HEART, EMOJI));
    }

    // Test data

    /**
     * Lists of one selector.
     *
     * @param defaults   first character and number of further ones for each range, or null
     * @param alternates character and glyph ID for each mapping, or null
     */
    record Selector(int codePoint, int[][] defaults, int[][] alternates) {}

    private static void assertVariation(
            Support support, int glyphId, CmapTable table, int codePoint, int selector) {
        assertEquals(new VariationGlyph(support, glyphId), table.variation(codePoint, selector));
    }

    private static VariationSequences parse(Selector... selectors) throws FontFormatException {
        return VariationSequences.read(new FontReader(subtable(selectors)));
    }

    private static CmapTable read(Selector... selectors) throws FontFormatException {
        return readTable(subtable(selectors));
    }

    private static CmapTable readTable(byte[] subtable) throws FontFormatException {
        return CmapTable.read(new FontReader(cmap(CHARACTERS, subtable)), new MaxpTable(NUM_GLYPHS));
    }

    /** Adds a subtable for variation sequences to a table that has a single one so far. */
    static byte[] cmap(byte[] characters, byte[] variations) {
        ByteBuffer original = ByteBuffer.wrap(characters);
        assertEquals(1, original.getShort(2));
        int end = characters.length + 8;
        return ByteBuffer.allocate(end + variations.length)
                .putShort((short) 0).putShort((short) 2)
                .putShort((short) 0).putShort((short) 5).putInt(end)
                .putInt(original.getInt(4)).putInt(20)
                .put(characters, 12, characters.length - 12).put(variations).array();
    }

    static byte[] subtable(Selector... selectors) {
        Data lists = new Data();
        Data records = new Data();
        int listsOffset = 10 + 11 * selectors.length;
        for (Selector selector : selectors) {
            int24(records, selector.codePoint);
            int32(records, selector.defaults == null ? 0 : listsOffset + lists.toArray().length);
            if (selector.defaults != null) {
                int32(lists, selector.defaults.length);
                for (int[] range : selector.defaults) {
                    int24(lists, range[0]).int8(range[1]);
                }
            }
            int32(records, selector.alternates == null ? 0 : listsOffset + lists.toArray().length);
            if (selector.alternates != null) {
                int32(lists, selector.alternates.length);
                for (int[] mapping : selector.alternates) {
                    int24(lists, mapping[0]).int16(mapping[1]);
                }
            }
        }
        return header(selectors.length, listsOffset + lists.toArray().length)
                .bytes(records.toArray()).bytes(lists.toArray()).toArray();
    }

    private static Data header(int selectorCount, int length) {
        return int32(int32(new Data().int16(14), length), selectorCount);
    }

    private static Data int24(Data data, int value) {
        return data.int8(value >> 16).int16(value);
    }

    private static Data int32(Data data, int value) {
        return data.int16(value >> 16).int16(value);
    }
}
