package com.zergatul.font.ttf;

/**
 * TrueType font whose {@code fpgm} has run, so that it can be prepared for any number of sizes.
 *
 * <p>It never changes and does not read the font anymore, so several threads can use it at once. Nothing is cached:
 * keep the {@link HintState} of a size to run several glyphs. {@link HintedFace} does this together with the glyphs of
 * the font. Rendering does not use either class yet.
 */
final class HintFont {

    /** Largest size for which the scale of every font fits into a 16.16 fixed-point number. */
    static final int MAX_PIXELS_PER_EM = 8191;

    private final HintState font; // after fpgm
    private final HintProgram prep;
    private final short[] controlValues; // in font units
    private final int unitsPerEm;

    private HintFont(HintState font, HintProgram prep, short[] controlValues, int unitsPerEm) {
        this.font = font;
        this.prep = prep;
        this.controlValues = controlValues;
        this.unitsPerEm = unitsPerEm;
    }

    /**
     * Reads everything except for the glyphs and runs {@code fpgm}. A font without this program has no functions, one
     * without {@code cvt} has no control values, and one without {@code prep} uses the default graphics state.
     *
     * @throws FontFormatException if a required table is missing, a table is malformed or {@code fpgm} fails. Then the
     *                             instructions of this font cannot be used at all.
     */
    static HintFont prepare(TrueTypeHints hints) throws FontFormatException {
        HintState initial = HintState.initial(hints.limits());
        int unitsPerEm = hints.unitsPerEm();
        short[] controlValues = hints.controlValues(HintState.MAX_CONTROL_VALUES)
                .map(TrueTypeHints.ControlValues::values).orElse(new short[0]);
        HintProgram prep = hints.controlValueProgram().orElse(HintProgram.EMPTY);
        HintProgram fpgm = hints.fontProgram().orElse(HintProgram.EMPTY);
        HintState font = HintInterpreter.run(HintInterpreter.Kind.FPGM, fpgm, initial).state();
        return new HintFont(font, prep, controlValues, unitsPerEm);
    }

    /**
     * Scales the control values and runs {@code prep}. Every call starts with the state after {@code fpgm}, so sizes do
     * not affect each other. Run glyphs with the result, unless it {@linkplain HintState#skipsGlyphs skips} them.
     *
     * @throws FontFormatException      if {@code prep} fails. Other sizes can still work.
     * @throws IllegalArgumentException if the size is not from 1 to {@value #MAX_PIXELS_PER_EM}
     */
    HintState atSize(int pixelsPerEm) throws FontFormatException {
        if (pixelsPerEm < 1 || pixelsPerEm > MAX_PIXELS_PER_EM) {
            throw new IllegalArgumentException(
                    "Pixels per em must be from 1 to " + MAX_PIXELS_PER_EM + ", but it is " + pixelsPerEm);
        }
        int scale = (int) Fixed.multiplyDivide((long) pixelsPerEm * F26Dot6.ONE, Fixed.ONE, unitsPerEm);
        return HintInterpreter.run(HintInterpreter.Kind.PREP, prep,
                font.withControlValues(controlValues, scale, pixelsPerEm)).state();
    }
}
