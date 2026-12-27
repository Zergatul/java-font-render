package com.zergatul.font.ttf;

/**
 * Maximum profile. Only the glyph count is exposed so far.
 */
record MaxpTable(int numGlyphs) {

    static final String TAG = "maxp";

    private static final int VERSION_0_5 = 0x00005000;
    private static final int VERSION_1_0 = 0x00010000;

    /** Reads the table from a reader positioned at its start. */
    static MaxpTable read(FontReader table) throws FontFormatException {
        return read(table, VERSION_1_0);
    }

    static MaxpTable readCff(FontReader table) throws FontFormatException {
        return read(table, VERSION_0_5);
    }

    private static MaxpTable read(FontReader table, int expectedVersion) throws FontFormatException {
        int version = table.readInt32();
        if (version != expectedVersion) {
            throw table.error(0, String.format("unsupported version 0x%08X", version));
        }
        int numGlyphs = table.readUInt16();
        if (numGlyphs == 0) {
            throw table.error(4, "numGlyphs must include glyph 0 (.notdef)");
        }
        if (version == VERSION_1_0) {
            table.skip(13 * 2);
        }
        return new MaxpTable(numGlyphs);
    }
}
