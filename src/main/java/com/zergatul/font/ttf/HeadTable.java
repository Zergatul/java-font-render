package com.zergatul.font.ttf;

/**
 * Font header. Coordinates are in font units.
 *
 * @param indexToLocFormat format of {@code loca} offsets: 0 for 16-bit, 1 for 32-bit
 */
record HeadTable(
        double fontRevision,
        int flags,
        int unitsPerEm,
        int xMin,
        int yMin,
        int xMax,
        int yMax,
        int macStyle,
        int lowestRecPPEM,
        int indexToLocFormat) {

    static final String TAG = "head";

    private static final int MAGIC_NUMBER = 0x5F0F3CF5;

    /** Reads the table from a reader positioned at its start. */
    static HeadTable read(FontReader table) throws FontFormatException {
        int majorVersion = table.readUInt16();
        int minorVersion = table.readUInt16();
        if (majorVersion != 1) {
            throw table.error(0, "unsupported version " + majorVersion + "." + minorVersion);
        }
        double fontRevision = table.readFixed();
        table.skip(4); // checksumAdjustment
        int magicNumber = table.readInt32();
        if (magicNumber != MAGIC_NUMBER) {
            throw table.error(12, String.format("invalid magic number 0x%08X", magicNumber));
        }
        int flags = table.readUInt16();
        int unitsPerEm = table.readUInt16();
        if (unitsPerEm < 16 || unitsPerEm > 16384) {
            throw table.error(18, "unitsPerEm must be from 16 to 16384, found " + unitsPerEm);
        }
        table.skip(16); // created, modified
        int xMin = table.readInt16();
        int yMin = table.readInt16();
        int xMax = table.readInt16();
        int yMax = table.readInt16();
        int macStyle = table.readUInt16();
        int lowestRecPPEM = table.readUInt16();
        table.skip(2); // fontDirectionHint, deprecated
        int indexToLocFormat = table.readInt16();
        if (indexToLocFormat != 0 && indexToLocFormat != 1) {
            throw table.error(50, "indexToLocFormat must be 0 or 1, found " + indexToLocFormat);
        }
        int glyphDataFormat = table.readInt16();
        if (glyphDataFormat != 0) {
            throw table.error(52, "unsupported glyphDataFormat " + glyphDataFormat);
        }
        return new HeadTable(
                fontRevision, flags, unitsPerEm, xMin, yMin, xMax, yMax, macStyle, lowestRecPPEM, indexToLocFormat);
    }
}
