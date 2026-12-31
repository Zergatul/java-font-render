package com.zergatul.font.ttf;

/**
 * {@link HintedFace} at one size, which can hint any number of glyphs. Every glyph starts with the same state after
 * {@code prep}, so the result does not depend on the order.
 */
final class HintedSize {

    /** What {@code prep} has left behind, for inspection. */
    final HintState state;

    private final HintedFace face;

    HintedSize(HintedFace face, HintState state) {
        this.face = face;
        this.state = state;
    }

    /**
     * Reads a glyph with all of its components and runs their instructions. The result is the one of FreeType for
     * {@code FT_LOAD_TARGET_MONO} with version 35 of the interpreter:
     *
     * <ul>
     * <li>Without instructions, points are only scaled, but the origin and the advance width are still rounded to whole
     *     pixels before the outline is moved to the origin.
     * <li>If {@code prep} has {@linkplain HintState#skipsGlyphs disabled} the programs of glyphs, the outline is moved
     *     by the exact origin instead.
     * <li>This also applies to a composite glyph without its own instructions, unless a component provides the origin
     *     and the advance width with USE_MY_METRICS. Then they are those of the component after its program.
     * <li>Without contours, there is an advance width but no outline. Instructions of such a glyph are not run.
     * </ul>
     *
     * @throws FontFormatException       if the glyph or one of its components is malformed, if the program of either
     *                                   fails, or if the glyph exceeds a limit for its components, points or steps.
     *                                   Other glyphs can still work. There is no fallback to an outline without
     *                                   hinting.
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    HintedGlyph glyph(int glyphId) throws FontFormatException {
        return glyph(glyphId, new HintWork());
    }

    /**
     * Returns the same as {@link #glyph(int)}.
     *
     * @param work receives the steps of all programs, even if one of them fails
     */
    HintedGlyph glyph(int glyphId, HintWork work) throws FontFormatException {
        return HintedGlyphResolver.resolve(face, state, glyphId, work);
    }
}
