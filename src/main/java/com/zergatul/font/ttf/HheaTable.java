package com.zergatul.font.ttf;

/**
 * Horizontal header. Metrics are the raw values in font units.
 *
 * @param numberOfHMetrics number of glyphs with their own advance width in {@code hmtx}, at least 1
 */
record HheaTable(
        int ascender,
        int descender,
        int lineGap,
        int advanceWidthMax,
        int minLeftSideBearing,
        int minRightSideBearing,
        int xMaxExtent,
        int caretSlopeRise,
        int caretSlopeRun,
        int caretOffset,
        int numberOfHMetrics) {

    static final String TAG = "hhea";

    /** Reads the table from a reader positioned at its start. */
    static HheaTable read(FontReader table) throws FontFormatException {
        int majorVersion = table.readUInt16();
        int minorVersion = table.readUInt16();
        if (majorVersion != 1) {
            throw table.error(0, "unsupported version " + majorVersion + "." + minorVersion);
        }
        int ascender = table.readInt16();
        int descender = table.readInt16();
        int lineGap = table.readInt16();
        int advanceWidthMax = table.readUInt16();
        int minLeftSideBearing = table.readInt16();
        int minRightSideBearing = table.readInt16();
        int xMaxExtent = table.readInt16();
        int caretSlopeRise = table.readInt16();
        int caretSlopeRun = table.readInt16();
        int caretOffset = table.readInt16();
        table.skip(4 * 2); // reserved
        int metricDataFormat = table.readInt16();
        if (metricDataFormat != 0) {
            throw table.error(32, "unsupported metricDataFormat " + metricDataFormat);
        }
        int numberOfHMetrics = table.readUInt16();
        if (numberOfHMetrics == 0) {
            throw table.error(34, "numberOfHMetrics must be at least 1");
        }
        return new HheaTable(
                ascender, descender, lineGap, advanceWidthMax, minLeftSideBearing, minRightSideBearing, xMaxExtent,
                caretSlopeRise, caretSlopeRun, caretOffset, numberOfHMetrics);
    }
}
