package com.zergatul.font.ttf;

/**
 * Adjustment of one glyph from a {@code GPOS} value record, or the sum of several. All values are in font units.
 *
 * <p>Only what affects horizontal text is kept. Vertical advances, corrections for certain sizes and variations of
 * variable fonts are skipped.
 *
 * @param xPlacement moves the glyph to the right without moving the ones after it
 * @param yPlacement moves the glyph up
 * @param xAdvance   change of the advance width, which moves everything after the glyph
 */
record ValueRecord(int xPlacement, int yPlacement, int xAdvance) {

    static final ValueRecord ZERO = new ValueRecord(0, 0, 0);

    private static final int X_PLACEMENT = 1;
    private static final int Y_PLACEMENT = 1 << 1;
    private static final int X_ADVANCE = 1 << 2;

    /** Returns the number of bytes of a record. Every bit of the format stands for a 16-bit field, even if reserved. */
    static int size(int format) {
        return 2 * Integer.bitCount(format);
    }

    /** Reads the fields that are present according to the format, from the lowest bit to the highest. */
    static ValueRecord read(FontReader reader, int format) throws FontFormatException {
        int xPlacement = 0;
        int yPlacement = 0;
        int xAdvance = 0;
        for (int bits = format; bits != 0; bits &= bits - 1) {
            int value = reader.readInt16();
            switch (Integer.lowestOneBit(bits)) {
                case X_PLACEMENT -> xPlacement = value;
                case Y_PLACEMENT -> yPlacement = value;
                case X_ADVANCE -> xAdvance = value;
                default -> {} // vertical advance, offsets of device and variation tables, reserved fields
            }
        }
        return new ValueRecord(xPlacement, yPlacement, xAdvance);
    }

    ValueRecord plus(ValueRecord other) {
        return new ValueRecord(
                xPlacement + other.xPlacement, yPlacement + other.yPlacement, xAdvance + other.xAdvance);
    }
}
