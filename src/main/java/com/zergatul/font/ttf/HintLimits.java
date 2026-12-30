package com.zergatul.font.ttf;

/**
 * Limits that {@code maxp} declares for TrueType instructions. They are exactly as stored, and nothing verifies that
 * the programs of the font stay within them.
 *
 * @param maxZones              1 if the font does not use the twilight zone, or else 2
 * @param maxSizeOfInstructions largest size of the instructions of a single glyph in bytes
 */
record HintLimits(
        int maxZones, int maxTwilightPoints, int maxStorage, int maxFunctionDefs, int maxInstructionDefs,
        int maxStackElements, int maxSizeOfInstructions) {

    private static final int VERSION_0_5 = 0x00005000;
    private static final int VERSION_1_0 = 0x00010000;
    private static final int OFFSET = 14; // of the first limit

    /** Rejects numbers that the table cannot have, so that they also limit how much memory the programs need. */
    HintLimits {
        for (int limit : new int[] { maxZones, maxTwilightPoints, maxStorage, maxFunctionDefs, maxInstructionDefs,
                maxStackElements, maxSizeOfInstructions }) {
            if (limit < 0 || limit > 0xFFFF) {
                throw new IllegalArgumentException("Limit must be an unsigned 16-bit number, but it is " + limit);
            }
        }
    }

    /** Reads the limits from a reader positioned at the start of {@code maxp}. */
    static HintLimits read(FontReader maxp) throws FontFormatException {
        int version = maxp.readInt32();
        if (version == VERSION_0_5) {
            throw maxp.error(0, "version 0.5 does not have limits for instructions");
        }
        if (version != VERSION_1_0) {
            throw maxp.error(0, String.format("unsupported version 0x%08X", version));
        }
        maxp.seek(Math.min(OFFSET, maxp.length())); // Reading reports a table that is too short.
        return new HintLimits(maxp.readUInt16(), maxp.readUInt16(), maxp.readUInt16(), maxp.readUInt16(),
                maxp.readUInt16(), maxp.readUInt16(), maxp.readUInt16());
    }
}
