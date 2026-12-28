package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class NameTableTest {

    private static final int EN_US = 0x0409;
    private static final int EN_GB = 0x0809;
    private static final int GERMAN = 0x0407;
    private static final int JAPANESE = 0x0411;

    @Test
    void preservesLocalizedRecordsInFileOrder() throws IOException {
        NameTable table = new Builder()
                .utf16(0, 4, 0, 1, "Neutral")
                .add(1, 0, 0, 1, "Mac")
                .utf16(3, 1, EN_US, 1, "Font")
                .utf16(3, 10, JAPANESE, 1, "\u30D5\u30A9\u30F3\u30C8 \uD83D\uDE00")
                .utf16(3, 0, GERMAN, 300, "")
                .read();
        assertEquals(List.of(
                new NameRecord(0, 4, 0, 1, null, "Neutral"),
                new NameRecord(1, 0, 0, 1, null, "Mac"),
                new NameRecord(3, 1, EN_US, 1, null, "Font"),
                new NameRecord(3, 10, JAPANESE, 1, null, "\u30D5\u30A9\u30F3\u30C8 \uD83D\uDE00"),
                new NameRecord(3, 0, GERMAN, 300, null, "")), table.records());
    }

    @Test
    void findsIdentity() throws IOException {
        NameTable table = new Builder()
                .utf16(3, 1, EN_US, 1, "Font Light")
                .utf16(3, 1, EN_US, 2, "Italic")
                .utf16(3, 1, EN_US, 4, "Font Light Italic")
                .utf16(3, 1, EN_US, 6, "Font-LightItalic")
                .utf16(3, 1, EN_US, 16, "Font")
                .utf16(3, 1, EN_US, 17, "Light Italic")
                .read();
        assertEquals(Optional.of("Font"), table.typographicFamily());
        assertEquals(Optional.of("Light Italic"), table.typographicSubfamily());
        assertEquals(Optional.of("Font Light"), table.legacyFamily());
        assertEquals(Optional.of("Italic"), table.legacySubfamily());
        assertEquals(Optional.of("Font Light Italic"), table.fullName());
        assertEquals(Optional.of("Font-LightItalic"), table.postScriptName());
    }

    @Test
    void typographicNamesFallBackToLegacyIndependently() throws IOException {
        NameTable table = new Builder()
                .utf16(3, 1, EN_US, 1, "Legacy")
                .utf16(3, 1, EN_US, 2, "Regular")
                .utf16(3, 1, EN_US, 16, " ") // blank is the same as missing
                .utf16(3, 1, EN_US, 17, "Book")
                .read();
        assertEquals(Optional.of("Legacy"), table.typographicFamily());
        assertEquals(Optional.of("Book"), table.typographicSubfamily());
        assertEquals(Map.of(1, "Legacy", 2, "Regular", 17, "Book"), table.findAll());
        assertEquals(Optional.of("Regular"), table.legacySubfamily());
    }

    @Test
    void missingNamesAreEmpty() throws IOException {
        NameTable table = new Builder().read();
        assertEquals(List.of(), table.records());
        assertEquals(Optional.empty(), table.typographicFamily());
        assertEquals(Optional.empty(), table.typographicSubfamily());
        assertEquals(Optional.empty(), table.fullName());
        assertEquals(Optional.empty(), table.postScriptName());
    }

    @Test
    void prefersLanguageThenPlatformThenFileOrder() throws IOException {
        // From the most to the least preferred.
        List<Builder.Name> names = new Builder(1, "de", "en-us", "en-AU")
                .utf16(3, 1, EN_US, 1, "Windows US English")
                .utf16(0, 4, 0x8001, 1, "tagged US English")
                .utf16(3, 1, EN_GB, 1, "Windows British English")
                .utf16(0, 4, 0x8002, 1, "tagged Australian English")
                .add(1, 0, 0, 1, "Mac English")
                .utf16(0, 3, 0, 1, "neutral")
                .utf16(3, 1, GERMAN, 1, "Windows German")
                .utf16(0, 4, 0x8000, 1, "tagged German")
                .add(1, 0, 2, 1, "Mac German")
                .names;
        for (int i = 0; i < names.size(); i++) {
            Builder forward = new Builder(1, "de", "en-us", "en-AU");
            forward.names.addAll(names.subList(i, names.size()));
            Builder backward = new Builder(1, "de", "en-us", "en-AU");
            backward.names.addAll(names.subList(i, names.size()).reversed());
            String expected = forward.read().records().getFirst().value();
            assertEquals(Optional.of(expected), forward.read().find(1));
            assertEquals(Optional.of(expected), backward.read().find(1));
            assertEquals(Map.of(1, expected), forward.read().findAll());
            assertEquals(Map.of(1, expected), backward.read().findAll());
        }

        NameTable tied = new Builder()
                .utf16(3, 1, GERMAN, 1, "first").utf16(3, 1, JAPANESE, 1, "second").read();
        assertEquals(Optional.of("first"), tied.find(1));
        assertEquals(Map.of(1, "first"), tied.findAll());
    }

    @Test
    void resolvesLanguageTagsAndSkipsUndefinedOnes() throws IOException {
        NameTable table = new Builder(1, "sr-Latn", "")
                .utf16(3, 1, 0x8000, 1, "Tagged")
                .utf16(3, 1, 0x8001, 1, "Empty tag")
                .utf16(3, 1, 0x8002, 1, "First undefined")
                .utf16(3, 1, 0xFFFF, 1, "Last undefined")
                .utf16(3, 1, EN_US, 2, "Regular")
                .read();
        assertEquals(List.of(
                new NameRecord(3, 1, 0x8000, 1, "sr-Latn", "Tagged"),
                new NameRecord(3, 1, EN_US, 2, null, "Regular")), table.records());
    }

    @Test
    void version0HasNoLanguageTags() throws IOException {
        NameTable table = new Builder().utf16(0, 3, 0xFFFF, 1, "Font").read();
        assertEquals(List.of(new NameRecord(0, 3, 0xFFFF, 1, null, "Font")), table.records());
    }

    @Test
    void decodesMacRoman() throws IOException {
        byte[] bytes = { 'A', 0x7F, (byte) 0x80, (byte) 0x8A, (byte) 0xA9, (byte) 0xCA, (byte) 0xDB, (byte) 0xDE,
                (byte) 0xF0, (byte) 0xFF };
        NameTable table = new Builder().add(1, 0, 0, 1, bytes).read();
        assertEquals("A\u007F\u00C4\u00E4\u00A9\u00A0\u20AC\uFB01\uF8FF\u02C7", table.records().getFirst().value());
    }

    @ParameterizedTest
    @ValueSource(ints = { 15, 17, 18, 25, 30, 37 })
    void decodesOnlyAsciiForLanguagesWithMacRomanVariants(int language) throws IOException {
        NameTable table = new Builder()
                .add(1, 0, language, 1, "ASCII")
                .add(1, 0, language, 2, new byte[] { (byte) 0xDE })
                .read();
        assertEquals(List.of(new NameRecord(1, 0, language, 1, null, "ASCII")), table.records());
    }

    @ParameterizedTest
    @ValueSource(ints = { 2, 6 })
    void decodesWindowsShiftJisAndJohabNamesAsUtf16(int encoding) throws IOException {
        NameTable table = new Builder().utf16(3, encoding, JAPANESE, 1, "フォント").read();
        assertEquals(Optional.of("フォント"), table.legacyFamily());
    }

    @ParameterizedTest
    @CsvSource({ "0, 5", "1, 1", "2, 1", "3, 3", "3, 4", "3, 5", "3, 7", "4, 0", "65535, 65535" })
    void skipsUnsupportedEncodings(int platform, int encoding) throws IOException {
        NameTable table = new Builder()
                .utf16(platform, encoding, 0, 1, "Skipped")
                .utf16(3, 1, GERMAN, 1, "Font")
                .read();
        assertEquals(1, table.records().size());
        assertEquals(Optional.of("Font"), table.legacyFamily());
    }

    @Test
    void skipsMalformedUtf16() throws IOException {
        NameTable table = new Builder()
                .add(3, 1, EN_US, 1, new byte[] { 0, 'A', 0 })
                .add(3, 1, EN_US, 1, new byte[] { (byte) 0xD8, 0 })
                .add(3, 1, EN_US, 1, new byte[] { (byte) 0xDC, 0, 0, 'A' })
                .add(1, 0, 0, 1, "Font")
                .read();
        assertEquals(1, table.records().size());
        assertEquals(Optional.of("Font"), table.legacyFamily());
    }

    @Test
    void sharesStorageAndIgnoresOffsetOfEmptyString() throws IOException {
        byte[] data = new Builder()
                .add(1, 0, 0, 1, "Font Bold")
                .add(1, 0, 0, 2, "Bold")
                .add(1, 0, 0, 3, "")
                .build();
        ByteBuffer.wrap(data).putShort(6 + 12 + 10, (short) 5).putShort(6 + 24 + 10, (short) 0xFFFF);
        NameTable table = read(data);
        assertEquals(List.of("Font Bold", "Bold", ""), table.records().stream().map(NameRecord::value).toList());
    }

    @ParameterizedTest
    @CsvSource({
            "14, 5", "14, 65535", // length of the only string
            "16, 1", "16, 65535", // its offset
            "4, 23", "4, 65535", // storage offset
            "2, 2", "2, 65535" // record count
    })
    void rejectsOutOfBoundsRange(int offset, int value) {
        byte[] data = new Builder().add(1, 0, 0, 1, "Font").build();
        assertEquals(22, data.length);
        ByteBuffer.wrap(data).putShort(offset, (short) value);
        assertThrows(FontFormatException.class, () -> read(data));
    }

    @Test
    void rejectsExcessiveExpansionOfSharedStringData() {
        int count = 260;
        int storageOffset = 6 + 12 * count;
        ByteBuffer table = ByteBuffer.allocate(storageOffset + 65534);
        table.putShort((short) 0).putShort((short) count).putShort((short) storageOffset);
        for (int i = 0; i < count; i++) {
            // Distinct prefixes of the same string occupy less than 64 KiB together on disk.
            table.putShort((short) 3).putShort((short) 1).putShort((short) EN_US).putShort((short) (256 + i));
            table.putShort((short) (65534 - 2 * i)).putShort((short) 0);
        }
        FontFormatException e = assertThrows(FontFormatException.class, () -> read(table.array()));
        assertTrue(e.getMessage().contains("string data limit"), e::getMessage);
    }

    @Test
    void storageCannotOverlapHeaderOrRecords() {
        byte[] header = new Builder().build();
        ByteBuffer.wrap(header).putShort(4, (short) 5);
        assertThrows(FontFormatException.class, () -> read(header));

        byte[] names = new Builder().add(1, 0, 0, 1, "Font").build();
        ByteBuffer.wrap(names).putShort(4, (short) 17);
        assertThrows(FontFormatException.class, () -> read(names));

        byte[] tags = new Builder(1, "en").build();
        ByteBuffer.wrap(tags).putShort(4, (short) 11);
        assertThrows(FontFormatException.class, () -> read(tags));
    }

    @Test
    void allowsPaddingBeforeStorage() throws IOException {
        byte[] table = new Builder().add(1, 0, 0, 1, "  Font").build();
        ByteBuffer.wrap(table).putShort(4, (short) 20).putShort(14, (short) 4);
        assertEquals(Optional.of("Font"), read(table).legacyFamily());
    }

    @Test
    void stringsCannotReachPastTableIntoFile() throws IOException {
        byte[] data = new Builder().add(1, 0, 0, 1, "Font").build();
        FontReader file = new FontReader(Arrays.copyOf(data, 100));
        assertEquals(Optional.of("Font"), NameTable.read(file.slice(0, data.length, "table 'name'")).find(1));
        ByteBuffer.wrap(data).putShort(14, (short) 5);
        FontReader table = new FontReader(Arrays.copyOf(data, 100)).slice(0, data.length, "table 'name'");
        FontFormatException e = assertThrows(FontFormatException.class, () -> NameTable.read(table));
        assertEquals("name string storage: name record 0 is out of bounds: offset 0, length 5, available length 4",
                e.getMessage());
    }

    @ParameterizedTest
    @CsvSource({ "6, 2", "6, 65535", "8, 5", "10, 1" }) // tag count, tag length, tag offset
    void rejectsOutOfBoundsLanguageTag(int offset, int value) {
        byte[] data = new Builder(1, "en").build();
        assertEquals(16, data.length);
        ByteBuffer.wrap(data).putShort(offset, (short) value);
        assertThrows(FontFormatException.class, () -> read(data));
    }

    @Test
    void rejectsEveryTruncatedLength() {
        byte[] data = new Builder(1, "en").add(1, 0, 0, 1, "Font").utf16(3, 1, 0x8000, 1, "Font").build();
        for (int length = 0; length < data.length; length++) {
            byte[] truncated = Arrays.copyOf(data, length);
            assertThrows(FontFormatException.class, () -> read(truncated), "length " + length);
        }
    }

    @Test
    void rejectsUnsupportedVersion() {
        FontFormatException e = assertThrows(FontFormatException.class, () -> new Builder(2).read());
        assertEquals("font file, offset 0: unsupported version 2", e.getMessage());
    }

    private static NameTable read(byte[] table) throws FontFormatException {
        return NameTable.read(new FontReader(table));
    }

    /** Builds a table whose strings follow each other in storage, language tags first. */
    private static final class Builder {

        private record Name(int platform, int encoding, int language, int id, byte[] value) {}

        private final int version;
        private final String[] languageTags;
        private final List<Name> names = new ArrayList<>();

        Builder() {
            this(0);
        }

        Builder(int version, String... languageTags) {
            this.version = version;
            this.languageTags = languageTags;
        }

        Builder add(int platform, int encoding, int language, int id, byte[] value) {
            names.add(new Name(platform, encoding, language, id, value));
            return this;
        }

        Builder add(int platform, int encoding, int language, int id, String ascii) {
            return add(platform, encoding, language, id, ascii.getBytes(StandardCharsets.US_ASCII));
        }

        Builder utf16(int platform, int encoding, int language, int id, String value) {
            return add(platform, encoding, language, id, value.getBytes(StandardCharsets.UTF_16BE));
        }

        byte[] build() {
            int headerSize = 6 + names.size() * 12 + (version == 0 ? 0 : 2 + languageTags.length * 4);
            ByteBuffer header = ByteBuffer.allocate(headerSize)
                    .putShort((short) version).putShort((short) names.size()).putShort((short) headerSize);
            ByteArrayOutputStream storage = new ByteArrayOutputStream();
            ByteBuffer tags = header.slice(headerSize - languageTags.length * 4, languageTags.length * 4);
            for (String tag : languageTags) {
                byte[] bytes = tag.getBytes(StandardCharsets.UTF_16BE);
                tags.putShort((short) bytes.length).putShort((short) storage.size());
                storage.writeBytes(bytes);
            }
            for (Name name : names) {
                header.putShort((short) name.platform).putShort((short) name.encoding)
                        .putShort((short) name.language).putShort((short) name.id)
                        .putShort((short) name.value.length).putShort((short) storage.size());
                storage.writeBytes(name.value);
            }
            if (version != 0) {
                header.putShort((short) languageTags.length);
            }
            return ByteBuffer.allocate(headerSize + storage.size())
                    .put(header.array()).put(storage.toByteArray()).array();
        }

        NameTable read() throws FontFormatException {
            return NameTableTest.read(build());
        }
    }
}
