package com.zergatul.font.ttf;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BinaryOperator;
import java.util.function.IntConsumer;

/**
 * Naming table. Keeps every decodable record, including all localized variants.
 *
 * <p>Records with an unsupported encoding, malformed text or an undefined language tag are skipped, so that one
 * unusable translation does not hide the others. Ranges outside of the string storage are an error.
 *
 * <p>Lookups prefer US English, then other English, then names without a language, then any other language.
 * Within a language group they prefer the Windows platform, then Unicode, then Macintosh, then the file order.
 * Blank names are treated as absent.
 */
final class NameTable {

    static final String TAG = "name";

    private static final int RECORD_SIZE = 12;
    private static final int LANGUAGE_TAG_RECORD_SIZE = 4;
    private static final int FIRST_LANGUAGE_TAG_ID = 0x8000;

    private static final int PLATFORM_UNICODE = 0;
    private static final int PLATFORM_MACINTOSH = 1;
    private static final int PLATFORM_WINDOWS = 3;

    private static final int FAMILY = 1;
    private static final int SUBFAMILY = 2;
    private static final int FULL_NAME = 4;
    private static final int POSTSCRIPT_NAME = 6;
    private static final int TYPOGRAPHIC_FAMILY = 16;
    private static final int TYPOGRAPHIC_SUBFAMILY = 17;

    /** Mac Roman characters from 0x80. The JDK charset is in an optional module. */
    private static final String MAC_ROMAN_HIGH =
            "ÄÅÇÉÑÖÜáàâäãåçéè"
            + "êëíìîïñóòôöõúùûü"
            + "†°¢£§•¶ß®©™´¨≠ÆØ"
            + "∞±≤≥¥µ∂∑∏π∫ªºΩæø"
            + "¿¡¬√ƒ≈∆«»…\u00A0ÀÃÕŒœ"
            + "–—“”‘’÷◊ÿŸ⁄€‹›ﬁﬂ"
            + "‡·‚„‰ÂÊÁËÈÍÎÏÌÓÔ"
            + "\uF8FFÒÚÛÙıˆ˜¯˘˙˚¸˝˛ˇ";

    private static final Comparator<NameRecord> PREFERENCE = Comparator
            .comparingInt(NameTable::languageRank)
            .thenComparingInt(NameTable::platformRank);

    private final List<NameRecord> records;

    private NameTable(List<NameRecord> records) {
        this.records = records;
    }

    /** Reads the table from a reader positioned at its start. */
    static NameTable read(FontReader table) throws FontFormatException {
        return read(table, _ -> {});
    }

    /**
     * Reads the table like {@link #read(FontReader)}.
     *
     * @param usage receives the length of every string before it is read, also if the table turns out to be malformed
     */
    static NameTable read(FontReader table, IntConsumer usage) throws FontFormatException {
        int version = table.readUInt16();
        if (version > 1) {
            throw table.error(0, "unsupported version " + version);
        }
        int count = table.readUInt16();
        int storageOffset = table.readUInt16();
        StringStorage storage = new StringStorage(table, storageOffset, usage);
        // Both record arrays must fit before string storage, with optional padding after the records.
        FontReader metadata = table.slice(table.position(), storageOffset - table.position(), "name metadata");
        FontReader reader = metadata.slice(0, (long) count * RECORD_SIZE, "name records");
        metadata.skip(reader.length());
        List<String> languageTags = version == 0 ? List.of() : readLanguageTags(metadata, storage);

        List<NameRecord> records = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int platformId = reader.readUInt16();
            int encodingId = reader.readUInt16();
            int languageId = reader.readUInt16();
            int nameId = reader.readUInt16();
            int length = reader.readUInt16();
            int offset = reader.readUInt16();
            byte[] bytes = storage.read(offset, length, "name record " + i);

            String languageTag = null;
            if (version == 1 && languageId >= FIRST_LANGUAGE_TAG_ID) {
                int index = languageId - FIRST_LANGUAGE_TAG_ID;
                languageTag = index < languageTags.size() ? languageTags.get(index) : null;
                if (languageTag == null) {
                    continue;
                }
            }
            String value = decode(platformId, encodingId, languageId, bytes);
            if (value != null) {
                records.add(new NameRecord(platformId, encodingId, languageId, nameId, languageTag, value));
            }
        }
        return new NameTable(List.copyOf(records));
    }

    /** Returns all decoded records in file order. */
    List<NameRecord> records() {
        return records;
    }

    /** Returns the preferred string with the given name ID, without falling back to other IDs. */
    Optional<String> find(int nameId) {
        return records.stream()
                .filter(record -> record.nameId() == nameId && !record.value().isBlank())
                .min(PREFERENCE)
                .map(NameRecord::value);
    }

    /** Returns the preferred string for every name ID that has one, see {@link #find}. */
    Map<Integer, String> findAll() {
        Map<Integer, NameRecord> preferred = new HashMap<>();
        for (NameRecord record : records) {
            if (!record.value().isBlank()) {
                preferred.merge(record.nameId(), record, BinaryOperator.minBy(PREFERENCE)); // the first one if equal
            }
        }
        Map<Integer, String> names = new HashMap<>();
        preferred.forEach((nameId, record) -> names.put(nameId, record.value()));
        return names;
    }

    /** Returns the family that groups all related styles, or the legacy family if it is not stored separately. */
    Optional<String> typographicFamily() {
        return find(TYPOGRAPHIC_FAMILY).or(this::legacyFamily);
    }

    /** Returns the style within the typographic family, or the legacy subfamily if it is not stored separately. */
    Optional<String> typographicSubfamily() {
        return find(TYPOGRAPHIC_SUBFAMILY).or(this::legacySubfamily);
    }

    /** Returns the family in the model limited to regular, bold, italic and bold italic styles. */
    Optional<String> legacyFamily() {
        return find(FAMILY);
    }

    Optional<String> legacySubfamily() {
        return find(SUBFAMILY);
    }

    Optional<String> fullName() {
        return find(FULL_NAME);
    }

    /** Returns all other distinct full names in file order. */
    List<String> alternativeFullNames(String preferred) {
        return records.stream()
                .filter(record -> record.nameId() == FULL_NAME)
                .map(NameRecord::value)
                .filter(value -> !value.isBlank() && !value.equals(preferred))
                .distinct()
                .toList();
    }

    /** Returns the PostScript name as stored, without checking its length and characters. */
    Optional<String> postScriptName() {
        return find(POSTSCRIPT_NAME);
    }

    /** Returns tags in index order, with null in place of unusable ones. */
    private static List<String> readLanguageTags(FontReader table, StringStorage storage) throws FontFormatException {
        int count = table.readUInt16();
        FontReader reader = table.slice(
                table.position(), (long) count * LANGUAGE_TAG_RECORD_SIZE, "language tag records");
        List<String> tags = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int length = reader.readUInt16();
            int offset = reader.readUInt16();
            String tag = decodeUtf16(storage.read(offset, length, "language tag " + i));
            tags.add(tag == null || tag.isBlank() ? null : tag);
        }
        return tags;
    }

    private static final class StringStorage {

        private final FontReader reader;
        private final IntConsumer usage;
        // Overlapping ranges are legal. Count every reference because each one is decoded independently.
        private int remainingBytes = 16 * 1024 * 1024;

        StringStorage(FontReader table, int offset, IntConsumer usage) throws FontFormatException {
            this.usage = usage;
            reader = table.slice(offset, table.length() - offset, "name string storage");
        }

        byte[] read(int offset, int length, String name) throws FontFormatException {
            if (length == 0) {
                return new byte[0]; // The offset of an empty string is irrelevant.
            }
            if (length > remainingBytes) {
                throw reader.error(offset, name + " exceeds the cumulative string data limit");
            }
            remainingBytes -= length;
            usage.accept(length);
            return reader.slice(offset, length, name).readBytes(length);
        }
    }

    /** Returns null if the encoding is not supported or the text is malformed. */
    private static String decode(int platformId, int encodingId, int languageId, byte[] bytes) {
        return switch (platformId) {
            case PLATFORM_UNICODE -> encodingId <= 4 ? decodeUtf16(bytes) : null;
            case PLATFORM_MACINTOSH -> encodingId == 0 ? decodeMacRoman(languageId, bytes) : null;
            // In 'name', only Windows encoding IDs 3, 4 and 5 specify legacy code pages.
            case PLATFORM_WINDOWS -> switch (encodingId) {
                case 0, 1, 2, 6, 10 -> decodeUtf16(bytes);
                default -> null;
            };
            default -> null;
        };
    }

    private static String decodeUtf16(byte[] bytes) {
        try {
            // Unlike the String constructor, a new decoder reports malformed input instead of replacing it.
            return StandardCharsets.UTF_16BE.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    private static String decodeMacRoman(int languageId, byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length);
        for (byte b : bytes) {
            if (b >= 0) {
                builder.append((char) b);
            } else if (usesMacRomanVariant(languageId)) {
                return null;
            } else {
                builder.append(MAC_ROMAN_HIGH.charAt(b & 0x7F));
            }
        }
        return builder.toString();
    }

    /** Some languages share the Roman encoding ID, but use a different character set above ASCII. */
    private static boolean usesMacRomanVariant(int languageId) {
        return switch (languageId) {
            case 15, 30 -> true; // Icelandic, Faroese
            case 17 -> true; // Turkish
            case 18 -> true; // Croatian
            case 24, 25, 26, 27, 28, 36, 38, 39, 40 -> true; // Central European
            case 37 -> true; // Romanian
            default -> false;
        };
    }

    private static int languageRank(NameRecord record) {
        final int usEnglish = 0;
        final int english = 1;
        final int neutral = 2;
        final int other = 3;

        int languageId = record.languageId();
        if (record.languageTag() != null) {
            String tag = record.languageTag().toLowerCase(Locale.ROOT);
            return tag.equals("en-us") ? usEnglish : tag.equals("en") || tag.startsWith("en-") ? english : other;
        }
        return switch (record.platformId()) {
            case PLATFORM_UNICODE -> neutral; // Unicode platform language IDs have no defined meaning.
            case PLATFORM_MACINTOSH -> languageId == 0 ? english : other;
            // The low ten bits are the primary language.
            default -> languageId == 0x0409 ? usEnglish : (languageId & 0x3FF) == 0x09 ? english : other;
        };
    }

    private static int platformRank(NameRecord record) {
        return switch (record.platformId()) {
            case PLATFORM_WINDOWS -> 0;
            case PLATFORM_UNICODE -> 1;
            default -> 2;
        };
    }
}
