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

    private static final int HEADER_SIZE = 12;
    private static final int RECORD_SIZE = 16;

    private static final int VERSION_TRUETYPE = 0x00010000;
    private static final int VERSION_APPLE_TRUETYPE = 0x74727565; // 'true'
    private static final int VERSION_CFF = 0x4F54544F; // 'OTTO'
    private static final int VERSION_COLLECTION = 0x74746366; // 'ttcf'

    private final FontReader file;
    private final FontReader header;
    private final Map<String, TableRecord> records;

    private TableDirectory(FontReader file, FontReader header, Map<String, TableRecord> records) {
        this.file = file;
        this.header = header;
        this.records = records;
    }

    /**
     * Reads the directory at the given offset.
     *
     * @param file reader over the whole file, because table offsets are relative to the file and not to the directory
     */
    static TableDirectory read(FontReader file, long directoryOffset) throws FontFormatException {
        FontReader header = file.slice(directoryOffset, HEADER_SIZE, "table directory header");
        checkVersion(header);
        int numTables = header.readUInt16();
        // searchRange, entrySelector and rangeShift are derived from numTables, so there is no need to trust them.

        FontReader reader = file.slice(
                directoryOffset + HEADER_SIZE, (long) numTables * RECORD_SIZE, "table directory records");
        Map<String, TableRecord> records = new LinkedHashMap<>();
        for (int i = 0; i < numTables; i++) {
            int recordOffset = reader.position();
            TableRecord record = new TableRecord(
                    reader.readTag(), reader.readUInt32(), reader.readUInt32(), reader.readUInt32());
            if (records.putIfAbsent(record.tag(), record) != null) {
                throw reader.error(recordOffset, "duplicate table '" + record.tag() + "'");
            }
        }
        return new TableDirectory(file, header, Collections.unmodifiableMap(records));
    }

    private static void checkVersion(FontReader header) throws FontFormatException {
        int version = header.readInt32();
        switch (version) {
            case VERSION_TRUETYPE, VERSION_APPLE_TRUETYPE -> {}
            case VERSION_CFF -> throw header.error(0, "fonts with CFF outlines are not supported");
            case VERSION_COLLECTION -> throw header.error(0, "expected a single font, found a font collection");
            default -> throw header.error(0, String.format("unsupported sfnt version 0x%08X", version));
        }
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
