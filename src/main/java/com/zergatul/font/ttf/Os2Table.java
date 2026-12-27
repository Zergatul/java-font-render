package com.zergatul.font.ttf;

import java.util.Optional;
import java.util.OptionalInt;

/**
 * OS/2 metrics and style classification, exactly as stored in the font. Coordinates are in font units.
 *
 * @param weightClass nominally from 1 to 1000, but not validated
 * @param widthClass  nominally from 1 to 9, but not validated
 * @param lineMetrics empty only for the short version 0 table from Apple's specification
 * @param xHeight     empty before version 2. Zero can mean that the font does not specify it.
 * @param capHeight   empty before version 2. Zero can mean that the font does not specify it.
 */
record Os2Table(
        int version,
        int weightClass,
        int widthClass,
        int fsSelection,
        Optional<LineMetrics> lineMetrics,
        OptionalInt xHeight,
        OptionalInt capHeight) {

    static final String TAG = "OS/2";

    private static final int USE_TYPO_METRICS = 1 << 7;

    /**
     * Candidate line metrics. The typographic descender is normally negative.
     * The Windows descent is unsigned and extends below the baseline.
     */
    record LineMetrics(int typoAscender, int typoDescender, int typoLineGap, int winAscent, int winDescent) {}

    /** Reads the table from a reader positioned at its start. */
    static Os2Table read(FontReader table) throws FontFormatException {
        int version = table.readUInt16();
        if (version > 5) {
            throw table.error(0, "unsupported version " + version);
        }
        table.skip(2); // xAvgCharWidth
        int weightClass = table.readUInt16();
        int widthClass = table.readUInt16();
        table.skip(54); // fsType through achVendID
        int fsSelection = table.readUInt16();
        table.skip(4); // usFirstCharIndex, usLastCharIndex

        Optional<LineMetrics> lineMetrics = Optional.empty();
        if (version > 0 || table.remaining() > 0) {
            lineMetrics = Optional.of(new LineMetrics(
                    table.readInt16(), table.readInt16(), table.readInt16(), table.readUInt16(), table.readUInt16()));
        }
        if (version >= 1) {
            table.skip(8); // ulCodePageRange1, ulCodePageRange2
        }
        OptionalInt xHeight = OptionalInt.empty();
        OptionalInt capHeight = OptionalInt.empty();
        if (version >= 2) {
            xHeight = OptionalInt.of(table.readInt16());
            capHeight = OptionalInt.of(table.readInt16());
            table.skip(6); // usDefaultChar, usBreakChar, usMaxContext
        }
        if (version >= 5) {
            table.skip(4); // usLowerOpticalPointSize, usUpperOpticalPointSize
        }
        return new Os2Table(version, weightClass, widthClass, fsSelection, lineMetrics, xHeight, capHeight);
    }

    /**
     * Whether the font asks for typographic metrics as its default line spacing.
     * The flag was introduced in version 4, and the specification requires ignoring its bit in older tables.
     */
    boolean useTypoMetrics() {
        return version >= 4 && (fsSelection & USE_TYPO_METRICS) != 0;
    }
}
