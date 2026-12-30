package com.zergatul.font.ttf;

/**
 * Everything that TrueType programs pass on to later ones: functions, instructions, the storage area, the scaled
 * control values and the graphics state.
 *
 * <p>A state never changes. {@link HintInterpreter} returns a new one instead, which shares the parts that a program
 * did not modify. This makes it the choice of the caller what a program can see:
 *
 * <ol>
 * <li>{@code fpgm} runs once with the {@linkplain #initial initial} state.
 * <li>For each size, {@code prep} runs with the result of {@link #withControlValues}.
 * <li>Each glyph runs with the state after {@code prep}. Passing the state after the glyph to another one would make
 *     the result depend on the order of glyphs, so it is only for inspection.
 * <li>The components of a composite glyph are the exception. They and the glyph itself run one after another, each with
 *     the result of {@link #withChangesOf}.
 * </ol>
 *
 * <p>{@link HintFont} does the first two for a font.
 */
final class HintState {

    /** Limit for the size of {@code cvt}, since programs copy the values. The format itself has none. */
    static final int MAX_CONTROL_VALUES = 1 << 16;

    private static final int MIN_FUNCTIONS = 64;
    private static final int MIN_SPARE_ELEMENTS = 128;
    private static final int MIN_TWILIGHT_POINTS = 30;
    private static final int SPARE_TWILIGHT_POINTS = 4;
    private static final HintZone NO_POINTS = HintZone.twilight(0);
    private static final HintFunction[] NO_INSTRUCTIONS = new HintFunction[InstructionReader.OPCODE_COUNT];

    final HintLimits limits;

    // Shared by several states, so nothing may modify the arrays.
    final HintFunction[] functions; // by their number, null if not defined. The length does not matter.
    final int functionCount;
    final HintFunction[] instructions; // by their opcode, null if not defined by the font
    final int instructionCount;
    final int[] storage;
    final int[] controlValues;
    final HintZone twilight; // has more points for glyphs than for prep if maxTwilightPoints returns more
    private final int twilightLimit; // for the number of these points

    /** What the program left behind, and not yet what the next one starts with. */
    final HintGraphics graphics;

    final int scale;
    final int pixelsPerEm;

    HintState(HintLimits limits, HintFunction[] functions, int functionCount, HintFunction[] instructions,
              int instructionCount, int[] storage, int[] controlValues, HintZone twilight, int twilightLimit,
              HintGraphics graphics, int scale, int pixelsPerEm) {
        this.limits = limits;
        this.functions = functions;
        this.functionCount = functionCount;
        this.instructions = instructions;
        this.instructionCount = instructionCount;
        this.storage = storage;
        this.controlValues = controlValues;
        this.twilight = twilight;
        this.twilightLimit = twilightLimit;
        this.graphics = graphics;
        this.scale = scale;
        this.pixelsPerEm = pixelsPerEm;
    }

    /**
     * Returns the state for {@code fpgm}, which does not belong to any size. There are no functions, instructions and
     * control values, and the storage area is 0.
     */
    static HintState initial(HintLimits limits) {
        int twilightLimit = Math.min(limits.maxTwilightPoints() + SPARE_TWILIGHT_POINTS, HintZone.MAX_POINTS);
        return new HintState(limits, new HintFunction[0], 0, NO_INSTRUCTIONS, 0, new int[limits.maxStorage()],
                new int[0], NO_POINTS, twilightLimit, new HintGraphics(), 0, 0);
    }

    /**
     * Returns the state for {@code prep} at a size. It keeps the functions and instructions, but not the storage area,
     * which is 0 again, and the graphics state, which has its default values.
     *
     * @param values      in font units
     * @param scale       26.6 units per font unit as a 16.16 fixed-point number, the same for both axes
     * @param pixelsPerEm size that the scale belongs to, also the same for both axes
     * @throws FontFormatException if there are more than {@value #MAX_CONTROL_VALUES} values
     */
    HintState withControlValues(short[] values, int scale, int pixelsPerEm) throws FontFormatException {
        if (values.length > MAX_CONTROL_VALUES) {
            throw new FontFormatException("cvt has " + values.length + " values, but at most " + MAX_CONTROL_VALUES
                    + " are supported");
        }
        int[] scaled = new int[values.length];
        for (int i = 0; i < scaled.length; i++) {
            scaled[i] = F26Dot6.scale(values[i], scale);
        }
        return new HintState(limits, functions, functionCount, instructions, instructionCount,
                new int[limits.maxStorage()], scaled, NO_POINTS, twilightLimit, new HintGraphics(), scale, pixelsPerEm);
    }

    /**
     * Returns the state for the next program of the same composite glyph, which can belong to another component or to
     * the composite glyph itself. As in FreeType, it sees the changes that preceding programs have made to the storage
     * area, the control values and the twilight zone, but its graphics state starts as {@code prep} has left it. The
     * twilight zone never gets more points again than a preceding program had.
     *
     * @param glyph state after a program that has run with this state
     */
    HintState withChangesOf(HintState glyph) {
        return new HintState(limits, functions, functionCount, instructions, instructionCount, glyph.storage,
                glyph.controlValues, glyph.twilight, glyph.twilight.count(), graphics, scale, pixelsPerEm);
    }

    /**
     * Returns how many elements a program had to copy, because it has changed this state. The number of its steps does
     * not include them.
     *
     * @param next state after the program
     */
    int copiedElements(HintState next) {
        return (next.storage == storage ? 0 : storage.length)
                + (next.controlValues == controlValues ? 0 : controlValues.length)
                + (next.twilight == twilight ? 0 : next.twilight.count());
    }

    /** Returns the most points that the twilight zone can have, regardless of what a program works with. */
    int twilightLimit() {
        return twilightLimit;
    }

    /** Tells whether {@code prep} has disabled the programs of all glyphs at this size. The caller has to obey it. */
    boolean skipsGlyphs() {
        return (graphics.instructControl & HintGraphics.SKIP_GLYPHS) != 0;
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

    /**
     * Returns how many points the twilight zone has while a program runs. Like FreeType, this allows 4 more than the
     * font declares, but limits the sum based on what the program works with. Whether the font declares the zone itself
     * does not matter.
     *
     * @param glyphPoints including phantom points, or 0 for {@code prep}
     */
    int maxTwilightPoints(int glyphPoints) {
        return Math.min(twilightLimit, Math.max(MIN_TWILIGHT_POINTS, 2 * (glyphPoints + controlValues.length)));
    }
}
