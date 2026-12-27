package com.zergatul.font.ttf;

/**
 * Rendering parameters chosen in the viewer.
 *
 * @param pixelsPerEm    glyph size
 * @param samplesPerAxis supersampling level
 * @param stepsX         horizontal positions per pixel, or {@link #UNRESTRICTED}
 * @param stepsY         vertical positions per pixel, or {@link #UNRESTRICTED}
 * @param originX        requested horizontal position of the glyph origin in pixels
 * @param originY        requested position of the baseline in pixels, pointing down
 */
record RenderSettings(
        int pixelsPerEm, int samplesPerAxis, int stepsX, int stepsY, double originX, double originY) {

    static final int MAX_PIXELS_PER_EM = 1024;
    static final int UNRESTRICTED = 0;

    /** Applies the positioning of each axis independently. */
    GlyphPosition position() {
        if (stepsX != UNRESTRICTED && stepsY != UNRESTRICTED) {
            return new SubpixelPositioning(stepsX, stepsY).resolve(originX, originY);
        }
        GlyphPosition exact = GlyphPosition.unrestricted(originX, originY);
        if (stepsX == UNRESTRICTED && stepsY == UNRESTRICTED) {
            return exact;
        }
        // The library restricts both axes or none, so take each one from the matching result.
        GlyphPosition rounded = new SubpixelPositioning(Math.max(stepsX, 1), Math.max(stepsY, 1))
                .resolve(originX, originY);
        GlyphPosition x = stepsX == UNRESTRICTED ? exact : rounded;
        GlyphPosition y = stepsY == UNRESTRICTED ? exact : rounded;
        return new GlyphPosition.Unrestricted(x.x(), y.baselineY(), x.fractionX(), y.fractionY());
    }
}
