package com.zergatul.font.ttf;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The sfnt table directory of a single font.
 */
final class TableDirectory {

    static final int HEADER_SIZE = 12;
    private static final int RECORD_SIZE = 16;

    private static final int VERSION_TRUETYPE = 0x00010000;
    private static final int VERSION_APPLE_TRUETYPE = 0x74727565; // 'true'
    private static final int VERSION_CFF = 0x4F54544F; // 'OTTO'
    private static final int VERSION_COLLECTION = 0x74746366; // 'ttcf'

    private final FontReader file;
    private final FontReader header;
    private final boolean cff;
    private final Map<String, TableRecord> records;

    private record Header(FontReader reader, boolean cff, int numTables) {
        int recordsLength() {
            return numTables * RECORD_SIZE;
        }
    }

    private TableDirectory(FontReader file, FontReader header, boolean cff, Map<String, TableRecord> records) {
        this.file = file;
        this.header = header;
        this.cff = cff;
        this.records = records;
    }

    /**
     * Reads the directory at the given offset.
     *
     * @param file reader over the whole file, because table offsets are relative to the file and not to the directory
     */
    static TableDirectory read(FontReader file, long directoryOffset) throws FontFormatException {
        Header header = readHeader(file, directoryOffset);
        FontReader reader = file.slice(
                directoryOffset + HEADER_SIZE, header.recordsLength(), "table directory records");
        Map<String, TableRecord> records = new LinkedHashMap<>();
        for (int i = 0; i < header.numTables; i++) {
            int recordOffset = reader.position();
            TableRecord record = new TableRecord(
                    reader.readTag(), reader.readUInt32(), reader.readUInt32(), reader.readUInt32());
            if (records.putIfAbsent(record.tag(), record) != null) {
                throw reader.error(recordOffset, "duplicate table '" + record.tag() + "'");
            }
        }
        return new TableDirectory(file, header.reader, header.cff, Collections.unmodifiableMap(records));
    }

    /**
     * Returns the length of a directory with all of its records.
     *
     * @param directory reader over at least the first {@link #HEADER_SIZE} bytes, whose position does not matter
     */
    static int length(FontReader directory) throws FontFormatException {
        return HEADER_SIZE + readHeader(directory, 0).recordsLength();
    }

    private static Header readHeader(FontReader file, long directoryOffset) throws FontFormatException {
        FontReader header = file.slice(directoryOffset, HEADER_SIZE, "table directory header");
        int version = header.readInt32();
        boolean cff = switch (version) {
            case VERSION_TRUETYPE, VERSION_APPLE_TRUETYPE -> false;
            case VERSION_CFF -> true;
            case VERSION_COLLECTION -> throw header.error(0, "expected a single font, found a font collection");
            default -> throw header.error(0, String.format("unsupported sfnt version 0x%08X", version));
        };
        // searchRange, entrySelector and rangeShift are derived from numTables, so there is no need to trust them.
        return new Header(header, cff, header.readUInt16());
    }

    boolean isCff() {
        return cff;
    }

    /** Returns all records in file order, including tables unknown to this library. */
    List<TableRecord> records() {
        return List.copyOf(records.values());
    }

    Optional<TableRecord> find(String tag) {
        return Optional.ofNullable(records.get(tag));
    }

    /** Returns a new reader bounded to a required table. */
    FontReader open(String tag) throws FontFormatException {
        TableRecord record = records.get(tag);
        if (record == null) {
            throw header.error(0, "required table '" + tag + "' is missing");
        }
        return file.slice(record.offset(), record.length(), "table '" + tag + "'");
    }
}
