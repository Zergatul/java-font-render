package com.zergatul.font.ttf;

/**
 * Adjustment of one glyph from a {@code GPOS} value record, or the sum of several. All values are in font units.
 *
 * <p>Only what affects horizontal text is kept. Vertical advances and corrections for certain sizes are
 * skipped. The values of other instances of a variable font include their variations, see {@link GposVariations}.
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
    private static final int X_PLACEMENT_DEVICE = 1 << 4;
    private static final int Y_PLACEMENT_DEVICE = 1 << 5;
    private static final int X_ADVANCE_DEVICE = 1 << 6;

    /** Returns the number of bytes of a record. Every bit of the format stands for a 16-bit field, even if reserved. */
    static int size(int format) {
        return 2 * Integer.bitCount(format);
    }

    /**
     * Reads the fields that are present according to the format, from the lowest bit to the highest.
     *
     * @param parent     table that contains the record and that its offsets are relative to, see
     *                   {@link GposVariations#adjust}. For pairs of glyphs, this is their set and not the subtable.
     * @param variations adjustments of the values, which apply to those that are not present as well
     */
    static ValueRecord read(FontReader reader, int format, FontReader parent, GposVariations variations)
            throws FontFormatException {
        int xPlacement = 0;
        int yPlacement = 0;
        int xAdvance = 0;
        for (int bits = format; bits != 0; bits &= bits - 1) {
            int value = reader.readInt16();
            switch (Integer.lowestOneBit(bits)) {
                case X_PLACEMENT -> xPlacement = value;
                case Y_PLACEMENT -> yPlacement = value;
                case X_ADVANCE -> xAdvance = value;
                // The offsets always follow the values.
                case X_PLACEMENT_DEVICE -> xPlacement = variations.adjust(xPlacement, parent, value & 0xFFFF);
                case Y_PLACEMENT_DEVICE -> yPlacement = variations.adjust(yPlacement, parent, value & 0xFFFF);
                case X_ADVANCE_DEVICE -> xAdvance = variations.adjust(xAdvance, parent, value & 0xFFFF);
                default -> {} // vertical advance and its variations, reserved fields
            }
        }
        return of(xPlacement, yPlacement, xAdvance);
    }

    /** Returns {@link #ZERO} itself for zero values, which are the most common ones. */
    private static ValueRecord of(int xPlacement, int yPlacement, int xAdvance) {
        return (xPlacement | yPlacement | xAdvance) == 0 ? ZERO : new ValueRecord(xPlacement, yPlacement, xAdvance);
    }

    ValueRecord plus(ValueRecord other) {
        if (equals(ZERO)) {
            return other;
        }
        return other.equals(ZERO) ? this : new ValueRecord(
                xPlacement + other.xPlacement, yPlacement + other.yPlacement, xAdvance + other.xAdvance);
    }
}
