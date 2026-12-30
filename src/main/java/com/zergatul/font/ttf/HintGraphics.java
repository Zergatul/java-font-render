package com.zergatul.font.ttf;

/**
 * Variables of the TrueType graphics state. A new instance has their default values.
 *
 * <p>{@link HintInterpreter} modifies its own instance while it runs a program. Afterwards, it belongs to a
 * {@link HintState}, and nothing may change it anymore.
 */
final class HintGraphics {

    /** Value of {@link #instructControl} for not running the programs of glyphs. */
    static final int SKIP_GLYPHS = 1;
    /** Value of {@link #instructControl} for running the programs of glyphs with the default graphics state. */
    static final int IGNORE_PREP = 2;

    HintVector projection = HintVector.X_AXIS;
    HintVector freedom = HintVector.X_AXIS;
    HintVector dual = HintVector.X_AXIS; // projection vector for the original outline

    // Unsigned 16-bit point numbers. Nothing checks them until they are used.
    int rp0;
    int rp1;
    int rp2;
    // 0 is the twilight zone and 1 the glyph.
    int zp0 = 1;
    int zp1 = 1;
    int zp2 = 1;
    int loop = 1;
    HintRounding rounding = HintRounding.TO_GRID;

    // prep can change the following values for all glyphs. Distances are 26.6 numbers.
    int minimumDistance = F26Dot6.ONE;
    int controlValueCutIn = 68; // 17/16 of a pixel
    int singleWidthCutIn;
    int singleWidth;
    int deltaBase = 9;
    int deltaShift = 3;
    boolean autoFlip = true;
    boolean scanControl;
    int scanType;
    // Local to this program. A composite can override its components with the same mode as prep.
    boolean scanModeSet;

    int instructControl; // flags from INSTCTRL

    /**
     * Returns a new state for a glyph if this is the state after {@code prep}. As in FreeType, the vectors, reference
     * points, zones, loop and rounding always start with their defaults. The other values only do so if {@code prep}
     * has requested it.
     */
    HintGraphics forGlyph() {
        HintGraphics glyph = new HintGraphics();
        glyph.instructControl = instructControl;
        if ((instructControl & IGNORE_PREP) == 0) {
            glyph.minimumDistance = minimumDistance;
            glyph.controlValueCutIn = controlValueCutIn;
            glyph.singleWidthCutIn = singleWidthCutIn;
            glyph.singleWidth = singleWidth;
            glyph.deltaBase = deltaBase;
            glyph.deltaShift = deltaShift;
            glyph.autoFlip = autoFlip;
            glyph.scanControl = scanControl;
            glyph.scanType = scanType;
        }
        return glyph;
    }
}
