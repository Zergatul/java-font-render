package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class TableDirectoryTest {

    private static final int TRUETYPE = 0x00010000;

    @Test
    void readsFontFile(@TempDir Path temp) throws IOException {
        byte[] head = HeadTableTest.validTable().array();
        byte[] maxp = MaxpTableTest.table(0x00010000, 321, 32);
        ByteBuffer font = ByteBuffer.allocate(44 + head.length + maxp.length);
        putHeader(font, TRUETYPE, 2);
        putRecord(font, "head", 1, 44, head.length);
        putRecord(font, "maxp", 2, 44 + head.length, maxp.length);
        font.put(head).put(maxp);
        Path path = temp.resolve("font.ttf");
        Files.write(path, font.array());

        TableDirectory directory = TableDirectory.read(FontReader.open(path), 0);
        assertEquals(2048, HeadTable.read(directory.open(HeadTable.TAG)).unitsPerEm());
        assertEquals(321, MaxpTable.read(directory.open(MaxpTable.TAG)).numGlyphs());
    }

    @Test
    void enumeratesAndFindsRecordsInFileOrder() throws IOException {
        ByteBuffer font = ByteBuffer.allocate(44);
        putHeader(font, TRUETYPE, 2);
        putRecord(font, "zzzz", 0xFEDCBA98, 44, 0);
        putRecord(font, "cvt ", 7, 12, 32);

        TableDirectory directory = read(font, 0);
        TableRecord unknown = new TableRecord("zzzz", 0xFEDCBA98L, 44, 0);
        TableRecord cvt = new TableRecord("cvt ", 7, 12, 32);
        assertEquals(List.of(unknown, cvt), directory.records());
        assertEquals(Optional.of(cvt), directory.find("cvt "));
        assertEquals(Optional.empty(), directory.find("cvt"));
    }

    @Test
    void tableOffsetsAreRelativeToFile() throws IOException {
        ByteBuffer font = ByteBuffer.allocate(60);
        font.put(8, new byte[] { 0x12, 0x34 }); // table data precedes the directory
        font.position(32);
        putHeader(font, TRUETYPE, 1);
        putRecord(font, "test", 0, 8, 2);

        FontReader table = read(font, 32).open("test");
        assertEquals(2, table.length());
        assertEquals(0x1234, table.readUInt16());
    }

    @Test
    void eachOpenReturnsIndependentReader() throws IOException {
        ByteBuffer font = ByteBuffer.allocate(28);
        putHeader(font, TRUETYPE, 1);
        putRecord(font, "test", 0, 0, 4);
        TableDirectory directory = read(font, 0);
        directory.open("test").skip(4);
        assertEquals(0, directory.open("test").position());
    }

    @Test
    void outOfBoundsTableFailsOnlyWhenOpened() throws IOException {
        ByteBuffer font = ByteBuffer.allocate(60);
        putHeader(font, TRUETYPE, 3);
        putRecord(font, "good", 0, 12, 48);
        putRecord(font, "huge", 0, 0xFFFFFFFF, 0xFFFFFFFF);
        putRecord(font, "long", 0, 12, 49);

        TableDirectory directory = read(font, 0);
        assertEquals(48, directory.open("good").length());
        FontFormatException e = assertThrows(FontFormatException.class, () -> directory.open("huge"));
        assertEquals("font file: table 'huge' is out of bounds: "
                + "offset 4294967295, length 4294967295, available length 60", e.getMessage());
        assertThrows(FontFormatException.class, () -> directory.open("long"));
    }

    @Test
    void reportsMissingRequiredTable() throws IOException {
        ByteBuffer font = ByteBuffer.allocate(12);
        putHeader(font, TRUETYPE, 0);
        TableDirectory directory = read(font, 0);
        assertEquals(List.of(), directory.records());
        assertMessageContains("required table 'head' is missing",
                assertThrows(FontFormatException.class, () -> directory.open("head")));
    }

    @Test
    void rejectsDuplicateTables() {
        ByteBuffer font = ByteBuffer.allocate(44);
        putHeader(font, TRUETYPE, 2);
        putRecord(font, "head", 0, 0, 0);
        putRecord(font, "head", 0, 0, 0);
        FontFormatException e = assertThrows(FontFormatException.class, () -> read(font, 0));
        assertEquals("table directory records, offset 16 (file offset 28): duplicate table 'head'", e.getMessage());
    }

    @Test
    void rejectsTruncatedDirectory() {
        assertThrows(FontFormatException.class, () -> read(ByteBuffer.allocate(0), 0));
        assertThrows(FontFormatException.class, () -> read(ByteBuffer.allocate(11), 0));

        ByteBuffer font = ByteBuffer.allocate(27);
        putHeader(font, TRUETYPE, 1);
        assertMessageContains("table directory records is out of bounds",
                assertThrows(FontFormatException.class, () -> read(font, 0)));
    }

    @ParameterizedTest
    @ValueSource(longs = { -1, 1, 0xFFFFFFFFL, Long.MAX_VALUE })
    void rejectsInvalidDirectoryOffset(long offset) {
        ByteBuffer font = ByteBuffer.allocate(12);
        putHeader(font, TRUETYPE, 0);
        assertMessageContains("table directory header is out of bounds",
                assertThrows(FontFormatException.class, () -> read(font, offset)));
    }

    @Test
    void acceptsAppleTrueTypeVersion() throws IOException {
        ByteBuffer font = ByteBuffer.allocate(12);
        putHeader(font, 0x74727565, 0);
        assertEquals(List.of(), read(font, 0).records());
    }

    @Test
    void identifiesCffDirectories() throws IOException {
        ByteBuffer font = ByteBuffer.allocate(12);
        putHeader(font, 0x4F54544F, 0);
        assertTrue(read(font, 0).isCff());
    }

    @Test
    void rejectsUnsupportedVersions() {
        assertVersionRejected(0x74746366, "collection");
        assertVersionRejected(0xDEADBEEF, "0xDEADBEEF");
    }

    private static void assertVersionRejected(int version, String expected) {
        ByteBuffer font = ByteBuffer.allocate(12);
        putHeader(font, version, 0);
        assertMessageContains(expected, assertThrows(FontFormatException.class, () -> read(font, 0)));
    }

    private static void assertMessageContains(String expected, FontFormatException e) {
        assertTrue(e.getMessage().contains(expected), e::getMessage);
    }

    private static TableDirectory read(ByteBuffer font, long offset) throws FontFormatException {
        return TableDirectory.read(new FontReader(font.array()), offset);
    }

    private static void putHeader(ByteBuffer font, int version, int numTables) {
        // Leave searchRange, entrySelector and rangeShift zero, the reader must not depend on them.
        font.putInt(version).putShort((short) numTables).putShort((short) 0).putInt(0);
    }

    private static void putRecord(ByteBuffer font, String tag, int checksum, int offset, int length) {
        font.put(tag.getBytes(StandardCharsets.US_ASCII)).putInt(checksum).putInt(offset).putInt(length);
    }
}
