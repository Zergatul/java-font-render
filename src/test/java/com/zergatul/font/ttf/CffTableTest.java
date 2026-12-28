package com.zergatul.font.ttf;

import com.zergatul.font.ttf.CffBuilder.Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.Random;

import static com.zergatul.font.ttf.CffIndexTest.assertBytes;
import static com.zergatul.font.ttf.CffIndexTest.bytes;
import static org.junit.jupiter.api.Assertions.*;

class CffTableTest {

    private static final int[] ENDCHAR = { 14 };

    @Test
    void readsFontWithDefaults() throws FontFormatException {
        CffTable table = read(new CffBuilder(bytes(ENDCHAR), bytes(1, 2, 14), bytes()));
        assertEquals(3, table.numGlyphs());
        assertFalse(table.isCidKeyed());
        assertBytes(table.charString(0), ENDCHAR);
        assertBytes(table.charString(1), 1, 2, 14);
        assertBytes(table.charString(2));
        assertEquals(0, table.globalSubrs().count());
        CffFontDict dict = table.fontDict(2);
        assertEquals(new CffMatrix(0.001, 0, 0, 0.001, 0, 0), dict.fontMatrix());
        assertEquals(0, dict.defaultWidthX());
        assertEquals(0, dict.nominalWidthX());
        assertEquals(0, dict.localSubrs().count());
        for (int glyphId : new int[] { -1, 3 }) {
            assertThrows(IndexOutOfBoundsException.class, () -> table.charString(glyphId));
            assertThrows(IndexOutOfBoundsException.class, () -> table.fontDict(glyphId));
        }
    }

    @ParameterizedTest
    @CsvSource({ "4, 1", "4, 2", "5, 3", "255, 4" })
    void readsAllValues(int headerSize, int offsetSize) throws FontFormatException {
        CffTable table = read(new CffBuilder(bytes(14), bytes(15))
                .headerSize(headerSize).offsetSize(offsetSize)
                .top(CffBuilder.CHARSTRING_TYPE, 2)
                .top(CffBuilder.FONT_MATRIX, 0.0005, 0, 0.0001, 0.0005, 0, 0)
                .globalSubrs(bytes(1, 11), bytes(2, 11), bytes(3, 11))
                .font(new Font().value(CffBuilder.DEFAULT_WIDTH_X, 512).value(CffBuilder.NOMINAL_WIDTH_X, -600.5)
                        .subrs(bytes(4, 11), bytes(5, 5, 11))));
        assertBytes(table.charString(1), 15);
        CffFontDict dict = table.fontDict(0);
        assertSame(dict, table.fontDict(1));
        assertEquals(new CffMatrix(0.0005, 0, 0.0001, 0.0005, 0, 0), dict.fontMatrix());
        assertEquals(512, dict.defaultWidthX());
        assertEquals(-600.5, dict.nominalWidthX());
        assertEquals(3, table.globalSubrs().count());
        assertBytes(table.globalSubrs().get(-107), 1, 11);
        assertBytes(table.globalSubrs().get(-105), 3, 11);
        assertEquals(2, dict.localSubrs().count());
        assertBytes(dict.localSubrs().get(-107), 4, 11);
        assertBytes(dict.localSubrs().get(-106), 5, 5, 11);
        assertThrows(FontFormatException.class, () -> dict.localSubrs().get(-105));
    }

    @ParameterizedTest
    @ValueSource(strings = { "00" + "000101020202", "03" + "0003" + "000000" + "000101" + "000302" + "0006" })
    void selectsFontDictionariesOfGlyphs(String selection) throws FontFormatException {
        // Format 0 lists the dictionaries of the glyphs, and format 3 those of the ranges 0-0, 1-2 and 3-5.
        CffTable table = read(new CffBuilder(glyphs(6)).cid(HexFormat.of().parseHex(selection),
                new Font().value(CffBuilder.DEFAULT_WIDTH_X, 100).subrs(bytes(1)),
                new Font().value(CffBuilder.DEFAULT_WIDTH_X, 200),
                new Font().value(CffBuilder.NOMINAL_WIDTH_X, 300).subrs(bytes(3), bytes(4))));
        assertTrue(table.isCidKeyed());
        int[] widths = new int[6];
        int[] subrs = new int[6];
        for (int i = 0; i < 6; i++) {
            widths[i] = (int) table.fontDict(i).defaultWidthX();
            subrs[i] = table.fontDict(i).localSubrs().count();
            assertBytes(table.charString(i), i, 14);
        }
        assertArrayEquals(new int[] { 100, 200, 200, 0, 0, 0 }, widths);
        assertArrayEquals(new int[] { 1, 0, 0, 2, 2, 2 }, subrs);
        assertEquals(300, table.fontDict(3).nominalWidthX());
        assertBytes(table.fontDict(0).localSubrs().get(-107), 1);
        assertBytes(table.fontDict(5).localSubrs().get(-106), 4);
    }

    @Test
    void combinesMatricesOfCidKeyedFonts() throws FontFormatException {
        Font plain = new Font();
        Font scaled = new Font().dict(CffBuilder.FONT_MATRIX, 0.5, 0, 0, 2, 10, 0);
        byte[] selection = { 0, 0, 1 };
        CffTable onlyFont = read(new CffBuilder(glyphs(2)).cid(selection, plain, scaled));
        assertEquals(CffMatrix.DEFAULT, onlyFont.fontDict(0).fontMatrix());
        assertEquals(new CffMatrix(0.5, 0, 0, 2, 10, 0), onlyFont.fontDict(1).fontMatrix());

        CffTable both = read(new CffBuilder(glyphs(2)).cid(selection, plain, scaled)
                .top(CffBuilder.FONT_MATRIX, 0.25, 0, 0, 0.25, 0, 1));
        assertEquals(new CffMatrix(0.25, 0, 0, 0.25, 0, 1), both.fontDict(0).fontMatrix());
        assertEquals(new CffMatrix(0.125, 0, 0, 0.5, 2.5, 1), both.fontDict(1).fontMatrix());

        assertError("font matrix of font dictionary 0 is too large", new CffBuilder(glyphs(1))
                .cid(bytes(0, 0), new Font().dict(CffBuilder.FONT_MATRIX, 1e200, 0, 0, 1, 0, 0))
                .top(CffBuilder.FONT_MATRIX, 1e200, 0, 0, 1, 0, 0));
    }

    @Test
    void fontDictionariesCanShareTheirData() throws FontFormatException {
        // The second Font DICT refers to the Private DICT of the first one.
        Font first = new Font().value(CffBuilder.DEFAULT_WIDTH_X, 77).subrs(bytes(9));
        byte[] alone = new CffBuilder(glyphs(2)).cid(bytes(0, 0, 0), first).build();
        int offset = indexOf(alone, 29, 0, 0, 0, 8, 19); // start of the Private DICT, which begins with Subrs
        int size = 8;
        CffTable table = read(new CffBuilder(glyphs(2)).cid(bytes(0, 0, 1), first,
                new Font().dict(CffBuilder.PRIVATE, size, offset)));
        assertEquals(77, table.fontDict(1).defaultWidthX());
        assertBytes(table.fontDict(1).localSubrs().get(-107), 9);
    }

    @Test
    void supports256FontDictionaries() throws FontFormatException {
        Font[] fonts = new Font[256];
        for (int i = 0; i < fonts.length; i++) {
            fonts[i] = new Font().value(CffBuilder.DEFAULT_WIDTH_X, i);
        }
        assertEquals(255, read(new CffBuilder(glyphs(1)).cid(bytes(0, 255), fonts)).fontDict(0).defaultWidthX());
        Font[] tooMany = Arrays.copyOf(fonts, 257);
        tooMany[256] = new Font();
        assertError("invalid number of font dictionaries 257", new CffBuilder(glyphs(1)).cid(bytes(0, 255), tooMany));
        assertError("invalid number of font dictionaries 0", new CffBuilder(glyphs(1)).cid(bytes(0, 0)));
    }

    @Test
    void rejectsIncompleteCidIdentification() {
        assertError("ROS must have 3 operands", new CffBuilder(glyphs(1))
                .cid(bytes(0, 0), new Font()).top(CffBuilder.ROS, 391, 392));
    }

    @Test
    void rejectsInvalidSelections() {
        assertSelectionError("uses font dictionary 2, but there are 2", 0, 0, 2, 1);
        assertSelectionError("unsupported format 4", 4, 0, 0, 0, 1);
        assertSelectionError("has no ranges", 3, 0, 0, 0, 3);
        assertSelectionError("first range must start at glyph 0", 3, 0, 1, 0, 1, 0, 0, 3);
        assertSelectionError("invalid end 0", 3, 0, 2, 0, 0, 0, 0, 0, 1, 0, 3); // empty range
        assertSelectionError("invalid end 1", 3, 0, 3, 0, 0, 0, 0, 2, 1, 0, 1, 0, 0, 3);
        assertSelectionError("invalid end 4", 3, 0, 1, 0, 0, 0, 0, 4);
        assertSelectionError("ranges end at glyph 2", 3, 0, 1, 0, 0, 0, 0, 2);
        assertSelectionError("uses font dictionary 255", 3, 0, 1, 0, 0, 255, 0, 3);
    }

    private static void assertSelectionError(String message, int... selection) {
        assertError(message, new CffBuilder(glyphs(3)).cid(bytes(selection), new Font(), new Font()));
    }

    @Test
    void glyphCountHasToMatchTheProfile() throws FontFormatException {
        byte[] data = new CffBuilder(glyphs(3)).build();
        assertEquals(3, read(data, 3).numGlyphs());
        assertError("has 3 charstrings, but 'maxp' has 2 glyphs", () -> read(data, 2));
        assertError("has 3 charstrings, but 'maxp' has 4 glyphs", () -> read(data, 4));
        assertError("has 0 charstrings, but 'maxp' has 1 glyphs", () -> read(new CffBuilder().build(), 1));
    }

    @Test
    void rejectsUnsupportedFonts() {
        assertError("unsupported charstring type 1", new CffBuilder(glyphs(1)).top(CffBuilder.CHARSTRING_TYPE, 1));
        assertError("synthetic fonts", new CffBuilder(glyphs(1)).top(CffDict.SYNTHETIC_BASE, 0));
        assertError("multiple master", new CffBuilder(glyphs(1)).top(CffDict.MULTIPLE_MASTER, 0));
        byte[] cff2 = new CffBuilder(glyphs(1)).build();
        cff2[0] = 2;
        assertError("unsupported major version 2", () -> read(cff2, 1));
        assertError("invalid header size 3", new CffBuilder(glyphs(1)).headerSize(3));
    }

    @Test
    void rejectsFontSets() {
        byte[] one = CffBuilder.index(1, bytes('A'));
        byte[] two = CffBuilder.index(1, bytes('A'), bytes('B'));
        byte[] header = bytes(1, 0, 4, 4);
        assertError("Name INDEX must have exactly one entry, but it has 2",
                () -> read(concat(header, two, one), 1));
        assertError("Top DICT INDEX must have exactly one entry, but it has 2",
                () -> read(concat(header, one, two), 1));
        assertError("Name INDEX must have exactly one entry, but it has 0",
                () -> read(concat(header, bytes(0, 0)), 1));
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 3, 4 })
    void headerOffsetSizeAndMinorVersionDoNotChangeIndexes(int size) throws FontFormatException {
        byte[] data = new CffBuilder(glyphs(2)).build();
        data[1] = 9;
        data[3] = (byte) size;
        assertBytes(read(data, 2).charString(1), 1, 14);
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 5, 255 })
    void rejectsInvalidAbsoluteOffsetSizes(int size) {
        byte[] data = new CffBuilder(glyphs(2)).build();
        data[3] = (byte) size;
        assertError("invalid absolute offset size " + size, () -> read(data, 2));
    }

    @ParameterizedTest
    @ValueSource(ints = { Integer.MIN_VALUE, -1, 0, 4, 20, 1_000_000, Integer.MAX_VALUE })
    void rejectsInvalidOffsets(int offset) {
        assertError("CharStrings", new CffBuilder(glyphs(1)).top(CffBuilder.CHAR_STRINGS, offset));
        assertError("Private", new CffBuilder(glyphs(1)).top(CffBuilder.PRIVATE, 1, offset));
        CffBuilder cid = new CffBuilder(glyphs(1)).cid(bytes(0, 0), new Font());
        assertError("FDArray", cid.top(CffBuilder.FD_ARRAY, offset));
        assertError("FDSelect", new CffBuilder(glyphs(1)).cid(bytes(0, 0), new Font())
                .top(CffBuilder.FD_SELECT, offset));
        assertError("Private", new CffBuilder(glyphs(1))
                .cid(bytes(0, 0), new Font().dict(CffBuilder.PRIVATE, 1, offset)));
        if (offset != 20) {
            assertError("local subroutines", new CffBuilder(glyphs(1))
                    .font(new Font().value(CffBuilder.SUBRS, offset)));
        }
    }

    @Test
    void localSubroutinesCannotStartInsideTheirDictionary() throws FontFormatException {
        // The Private DICT has two bytes. An empty INDEX can follow immediately.
        byte[] data = concat(
                new CffBuilder(glyphs(1)).font(new Font().value(CffBuilder.SUBRS, 2)).build(), new byte[2]);
        assertEquals(0, read(data, 1).fontDict(0).localSubrs().count());
        assertError("offset 1 of local subroutines is inside the Private DICT",
                new CffBuilder(glyphs(1)).font(new Font().value(CffBuilder.SUBRS, 1)));
    }

    @Test
    void privateDictionaryIsRequiredButCanBeEmpty() throws FontFormatException {
        CffTable table = read(new CffBuilder(glyphs(1)).top(CffBuilder.PRIVATE, 0, 0));
        assertEquals(0, table.fontDict(0).localSubrs().count());
        assertError("Private", new CffBuilder(glyphs(1)).top(CffBuilder.PRIVATE, -1, 100));
        assertError("Private must have 2 operands", new CffBuilder(glyphs(1)).top(CffBuilder.PRIVATE, 0));

        // A Top DICT without the operator
        byte[] glyphs = CffBuilder.index(1, bytes(14));
        byte[] name = CffBuilder.index(1, bytes('A'));
        int offset = 4 + name.length + 7 + 2 + 2; // The Top DICT INDEX has 7 bytes, and the others are empty.
        byte[] data = concat(bytes(1, 0, 4, 1), name,
                CffBuilder.index(1, CffBuilder.dict(CffBuilder.CHAR_STRINGS, offset)), bytes(0, 0, 0, 0), glyphs);
        assertError("Private is missing", () -> read(data, 1));
    }

    @Test
    void malformedCharstringOffsetsOnlyAffectTheirGlyphs() throws FontFormatException {
        // offsets 1, 2, 9, 3
        CffTable table = read(new CffBuilder().charStringsIndex(bytes(0, 3, 1, 1, 2, 9, 3, 14, 15)).build(), 3);
        assertBytes(table.charString(0), 14);
        assertThrows(FontFormatException.class, () -> table.charString(1));
        assertThrows(FontFormatException.class, () -> table.charString(2));
    }

    @Test
    void skipsUnrelatedData() throws FontFormatException {
        // Offsets of the charset and the encoding are not followed.
        CffTable table = read(new CffBuilder(glyphs(1)).top(15, 1_000_000).top(16, -5).top(0, 60_000));
        assertBytes(table.charString(0), 0, 14);
    }

    @Test
    void sizeOfDictionariesIsLimited() throws FontFormatException {
        // All 256 Font DICTs refer to the same data. It consists of operators without operands.
        byte[] operators = new byte[2_000_000];
        byte[] shared = concat(new CffBuilder(glyphs(1)).cid(bytes(0, 0), privates(0xFFFF)).build(), operators);
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> read(shared, 1));
        byte[] tooLarge = concat(new CffBuilder(glyphs(1)).cid(bytes(0, 0), privates(0x10000)).build(), operators);
        assertError("exceeds the limit of 65535 bytes", () -> read(tooLarge, 1));
    }

    private static Font[] privates(int size) {
        Font[] fonts = new Font[256];
        Arrays.setAll(fonts, _ -> new Font().dict(CffBuilder.PRIVATE, size, 1_000_000));
        return fonts;
    }

    @Test
    void rejectsEveryTruncatedLength() {
        for (byte[] data : new byte[][] { plainFont(), cidFont() }) {
            for (int length = 0; length < data.length; length++) {
                byte[] truncated = Arrays.copyOf(data, length);
                assertThrows(FontFormatException.class, () -> read(truncated, 3), "length " + length);
            }
        }
    }

    @Test
    void damagedDataCausesNoOtherExceptions() {
        Random random = new Random(31);
        for (byte[] data : new byte[][] { plainFont(), cidFont() }) {
            int accepted = 0;
            for (int i = 0; i < 20_000; i++) {
                byte[] damaged = data.clone();
                for (int j = random.nextInt(3); j >= 0; j--) {
                    damaged[random.nextInt(damaged.length)] = (byte) random.nextInt(256);
                }
                try {
                    CffTable table = read(damaged, 3);
                    accepted++;
                    for (int glyphId = 0; glyphId < 3; glyphId++) {
                        table.charString(glyphId);
                        table.fontDict(glyphId).localSubrs().get(-107);
                        table.globalSubrs().get(-107);
                    }
                } catch (FontFormatException _) {
                    // expected for most of them
                }
            }
            assertTrue(accepted > 1000, "only " + accepted + " were accepted");
        }
    }

    @Test
    void opensFontsAndCollections() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.cff("CFF ");
        tables.put("CFF ", new CffBuilder(glyphs(5)).font(new Font().subrs(bytes(8))).build());
        assertBytes(CffTable.read(FontFaceTest.file(tables).directory(0)).charString(4), 4, 14);

        // Offsets are relative to the table, not to the file.
        FontFile file = new FontFile(new FontReader(FontFaceTest.collection(FontFaceTest.trueType(), tables)));
        CffTable table = CffTable.read(file.directory(1));
        assertBytes(table.charString(4), 4, 14);
        assertBytes(table.fontDict(0).localSubrs().get(-107), 8);

        assertError("required table 'CFF ' is missing", () -> CffTable.read(file.directory(0)));
        assertError("required table 'CFF ' is missing",
                () -> CffTable.read(FontFaceTest.file(FontFaceTest.cff("CFF2")).directory(0)));
    }

    @Test
    void malformedTablesDoNotAffectOtherData() throws FontFormatException {
        FontFile file = FontFaceTest.file(FontFaceTest.cff("CFF ")); // The table has only zeros.
        assertThrows(FontFormatException.class, () -> CffTable.read(file.directory(0)));
        FontFace face = file.face(0);
        assertEquals(700, face.metrics(2).orElseThrow().advanceWidth());
        assertEquals(1, face.glyphId('A'));
    }

    private static byte[] plainFont() {
        return new CffBuilder(glyphs(3)).offsetSize(1).globalSubrs(bytes(1))
                .font(new Font().value(CffBuilder.DEFAULT_WIDTH_X, 500).subrs(bytes(2), bytes(3))).build();
    }

    private static byte[] cidFont() {
        return new CffBuilder(glyphs(3)).offsetSize(1).globalSubrs(bytes(1))
                .cid(bytes(3, 0, 2, 0, 0, 0, 0, 2, 1, 0, 3), new Font().subrs(bytes(2)), new Font().subrs(bytes(3)))
                .build();
    }

    /** Creates charstrings that start with the ID of their glyph. */
    private static byte[][] glyphs(int count) {
        byte[][] glyphs = new byte[count][];
        Arrays.setAll(glyphs, i -> bytes(i, 14));
        return glyphs;
    }

    private static int indexOf(byte[] data, int... pattern) {
        byte[] bytes = bytes(pattern);
        for (int i = 0; i <= data.length - bytes.length; i++) {
            if (Arrays.equals(data, i, i + bytes.length, bytes, 0, bytes.length)) {
                return i;
            }
        }
        throw new AssertionError("not found");
    }

    private static byte[] concat(byte[]... parts) {
        GlyfTableTest.Data data = new GlyfTableTest.Data();
        for (byte[] part : parts) {
            data.bytes(part);
        }
        return data.toArray();
    }

    private static CffTable read(CffBuilder builder) throws FontFormatException {
        return read(builder.build(), builder.glyphCount());
    }

    private static CffTable read(byte[] data, int numGlyphs) throws FontFormatException {
        return CffTable.read(new FontReader(data), new MaxpTable(numGlyphs));
    }

    private static void assertError(String message, CffBuilder builder) {
        assertError(message, () -> read(builder));
    }

    private static void assertError(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}
