package com.zergatul.font.ttf;

/**
 * Adds up the work of the TrueType programs that a caller runs, including those that fail. A single glyph already has a
 * limit, see {@link HintInterpreter#MAX_STEPS}. With this, a caller can also limit a number of glyphs.
 */
final class HintWork {

    private long steps;

    void add(long steps) {
        this.steps += steps;
    }

    /** Returns the steps so far, counted as for {@link HintInterpreter#MAX_STEPS}. */
    long steps() {
        return steps;
    }
}
