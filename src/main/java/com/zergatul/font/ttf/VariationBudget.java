package com.zergatul.font.ttf;

/**
 * Limits how much work the variations of all components of a glyph, or of all layers of a color glyph, can cause.
 * Variations are read again for every reference to a glyph, and each of them can have deltas for the same points, so a
 * small table could otherwise require an enormous amount of work even for an outline with few points or none.
 *
 * <p>The work is counted in steps, which are the units of data and the axes, points and deltas that are processed. A
 * single variation is counted before or right after it is unpacked, so the limit cannot be exceeded by much more than
 * what the format allows for one of them.
 */
final class VariationBudget {

    /**
     * Largest number of steps for a composite glyph, and for all layers of a color glyph together. This is about as many
     * as the heaviest simple glyph needs, with 65,536 points and 4,095 variations. Real fonts need thousands of times
     * less.
     */
    static final int MAX_STEPS = 1 << 28;

    /** Steps for each variation in addition to its data, because even the smallest one has to be decoded. */
    static final int STEPS_PER_VARIATION = 32;

    private final String name;
    private final long maxSteps;
    private long steps;

    private VariationBudget(String name, long maxSteps) {
        this.name = name;
        this.maxSteps = maxSteps;
    }

    /** Creates the budget for a composite glyph and everything it refers to. */
    static VariationBudget composite(int glyphId) {
        return new VariationBudget("glyph " + glyphId + ": variations of all components", MAX_STEPS);
    }

    /** Creates the budget for all layers of a color glyph, which can refer to the same outlines any number of times. */
    static VariationBudget layers() {
        return new VariationBudget("color glyph: variations of all layers", MAX_STEPS);
    }

    /** Creates a budget for a single glyph, whose variations are already limited by the format. */
    static VariationBudget unlimited() {
        return new VariationBudget("glyph", Long.MAX_VALUE);
    }

    void use(long count) throws FontFormatException {
        steps += count;
        if (steps > maxSteps) {
            throw new FontFormatException(name + " need more than " + maxSteps + " steps");
        }
    }
}
