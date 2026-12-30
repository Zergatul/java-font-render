package com.zergatul.font.ttf;

/**
 * Everything that TrueType programs pass on to later ones: functions, the storage area and the scaled control values.
 *
 * <p>A state never changes. {@link HintInterpreter} returns a new one instead, which shares the parts that a program
 * did not modify. This makes it the choice of the caller what a program can see:
 *
 * <ol>
 * <li>{@code fpgm} runs once with the {@linkplain #initial initial} state.
 * <li>For each size, {@code prep} runs with the result of {@link #withControlValues}.
 * <li>Each glyph runs with the state after {@code prep}. The state after the glyph is only for inspection. Passing it
 *     to another glyph would make the result depend on the order of glyphs.
 * </ol>
 */
final class HintState {

    /** Limit for the size of {@code cvt}, since programs copy the values. The format itself has none. */
    static final int MAX_CONTROL_VALUES = 1 << 16;

    private static final int MIN_FUNCTIONS = 64;
    private static final int MIN_SPARE_ELEMENTS = 128;

    final HintLimits limits;

    // Shared by several states, so nothing may modify the arrays.
    final HintFunction[] functions; // by their number, null if not defined. The length does not matter.
    final int functionCount;
    final int[] storage;
    final int[] controlValues;

    final int scale;

    HintState(HintLimits limits, HintFunction[] functions, int functionCount, int[] storage, int[] controlValues,
              int scale) {
        this.limits = limits;
        this.functions = functions;
        this.functionCount = functionCount;
        this.storage = storage;
        this.controlValues = controlValues;
        this.scale = scale;
    }

    /**
     * Returns the state for {@code fpgm}, which does not belong to any size. There are no functions and no control
     * values, and the storage area is 0.
     */
    static HintState initial(HintLimits limits) {
        return new HintState(limits, new HintFunction[0], 0, new int[limits.maxStorage()], new int[0], 0);
    }

    /**
     * Returns the state for {@code prep} at a size. It keeps the functions, but not the storage area, which is 0 again.
     *
     * @param values in font units
     * @param scale  26.6 units per font unit as a 16.16 fixed-point number, the same for both axes
     * @throws FontFormatException if there are more than {@value #MAX_CONTROL_VALUES} values
     */
    HintState withControlValues(short[] values, int scale) throws FontFormatException {
        if (values.length > MAX_CONTROL_VALUES) {
            throw new FontFormatException("cvt has " + values.length + " values, but at most " + MAX_CONTROL_VALUES
                    + " are supported");
        }
        int[] scaled = new int[values.length];
        for (int i = 0; i < scaled.length; i++) {
            scaled[i] = F26Dot6.scale(values[i], scale);
        }
        return new HintState(limits, functions, functionCount, new int[limits.maxStorage()], scaled, scale);
    }

    /**
     * Returns how many functions there can be. Like FreeType, this allows at least 64, because there are fonts that
     * declare too few.
     */
    int maxFunctions() {
        return Math.max(limits.maxFunctionDefs(), MIN_FUNCTIONS);
    }

    /**
     * Returns how many elements the stack can have. Like FreeType, this allows half more than the font declares and at
     * least 128 more, because there are fonts that declare too few.
     */
    int maxStackElements() {
        return limits.maxStackElements() + Math.max(limits.maxStackElements() / 2, MIN_SPARE_ELEMENTS);
    }
}
