package com.zergatul.font.ttf;

/**
 * Rendering parameters chosen in the viewer.
 *
 * @param pixelsPerEm    glyph size
 * @param samplesPerAxis supersampling level
 * @param stepsX         horizontal positions per pixel, or {@link #UNRESTRICTED}
 * @param stepsY         vertical positions per pixel, or {@link #UNRESTRICTED}
 * @param originX        requested horizontal position of the glyph origin, or the start of the line, in pixels
 * @param originY        requested position of the baseline in pixels, pointing down
 */
record RenderSettings(
        int pixelsPerEm, int samplesPerAxis, int stepsX, int stepsY, double originX, double originY) {

    static final int MAX_PIXELS_PER_EM = 1024;
    static final int UNRESTRICTED = 0;

    /** Resolves the requested origin. */
    GlyphPosition position() {
        return positioning().resolve(originX, originY);
    }

    /** Returns the positioning of any glyph, which is independent for each axis. */
    GlyphPositioning positioning() {
        if (stepsX == UNRESTRICTED && stepsY == UNRESTRICTED) {
            return GlyphPositioning.UNRESTRICTED;
        }
        SubpixelPositioning steps = new SubpixelPositioning(Math.max(stepsX, 1), Math.max(stepsY, 1));
        if (stepsX != UNRESTRICTED && stepsY != UNRESTRICTED) {
            return steps;
        }
        return (x, baselineY) -> {
            // The library restricts both axes or none, so take each one from the matching result.
            GlyphPosition exact = GlyphPosition.unrestricted(x, baselineY);
            GlyphPosition rounded = steps.resolve(x, baselineY);
            GlyphPosition horizontal = stepsX == UNRESTRICTED ? exact : rounded;
            GlyphPosition vertical = stepsY == UNRESTRICTED ? exact : rounded;
            return new GlyphPosition.Unrestricted(
                    horizontal.x(), vertical.baselineY(), horizontal.fractionX(), vertical.fractionY());
        };
    }
}
