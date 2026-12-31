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
 * @param kerning        kerning of a line, which does not affect a single glyph
 * @param substitutions  substitutions of a line, which do not affect a single glyph
 * @param marks          positions of the marks of a line, which do not affect a single glyph
 * @param coloring       colors, and whether color layers are used
 * @param fallbackStrategy how the fallback font of a line is used, which does not affect a single glyph
 * @param hinting        whether the glyphs of a line are hinted, which does not affect a single glyph
 * @param letterSpacing  distance in pixels between the characters of a line, which does not affect a single glyph
 */
record RenderSettings(
        int pixelsPerEm, int samplesPerAxis, int stepsX, int stepsY, double originX, double originY,
        Kerning kerning, Substitutions substitutions, MarkPositioning marks, Coloring coloring,
        FallbackStrategy fallbackStrategy, TextHinting hinting, double letterSpacing) {

    static final int MAX_PIXELS_PER_EM = 1024;
    static final int UNRESTRICTED = 0;

    /** Creates parameters without kerning and color layers. */
    RenderSettings(int pixelsPerEm, int samplesPerAxis, int stepsX, int stepsY, double originX, double originY) {
        this(pixelsPerEm, samplesPerAxis, stepsX, stepsY, originX, originY, Kerning.NONE);
    }

    /** Creates parameters without color layers. */
    RenderSettings(
            int pixelsPerEm, int samplesPerAxis, int stepsX, int stepsY, double originX, double originY,
            Kerning kerning) {
        this(pixelsPerEm, samplesPerAxis, stepsX, stepsY, originX, originY, kerning, Coloring.MONOCHROME);
    }

    /** Creates parameters without substitutions. */
    RenderSettings(
            int pixelsPerEm, int samplesPerAxis, int stepsX, int stepsY, double originX, double originY,
            Kerning kerning, Coloring coloring) {
        this(pixelsPerEm, samplesPerAxis, stepsX, stepsY, originX, originY, kerning, Substitutions.NONE, coloring);
    }

    /** Creates parameters that do not attach any marks. */
    RenderSettings(
            int pixelsPerEm, int samplesPerAxis, int stepsX, int stepsY, double originX, double originY,
            Kerning kerning, Substitutions substitutions, Coloring coloring) {
        this(pixelsPerEm, samplesPerAxis, stepsX, stepsY, originX, originY, kerning, substitutions,
                MarkPositioning.NONE, coloring);
    }

    /** Creates parameters that select the font for each character on its own. */
    RenderSettings(
            int pixelsPerEm, int samplesPerAxis, int stepsX, int stepsY, double originX, double originY,
            Kerning kerning, Substitutions substitutions, MarkPositioning marks, Coloring coloring) {
        this(pixelsPerEm, samplesPerAxis, stepsX, stepsY, originX, originY, kerning, substitutions, marks, coloring,
                FallbackStrategy.CHARACTER);
    }

    /** Creates parameters without hinting. */
    RenderSettings(
            int pixelsPerEm, int samplesPerAxis, int stepsX, int stepsY, double originX, double originY,
            Kerning kerning, Substitutions substitutions, MarkPositioning marks, Coloring coloring,
            FallbackStrategy fallbackStrategy) {
        this(pixelsPerEm, samplesPerAxis, stepsX, stepsY, originX, originY, kerning, substitutions, marks, coloring,
                fallbackStrategy, TextHinting.OFF);
    }

    /** Creates parameters without letter spacing. */
    RenderSettings(
            int pixelsPerEm, int samplesPerAxis, int stepsX, int stepsY, double originX, double originY,
            Kerning kerning, Substitutions substitutions, MarkPositioning marks, Coloring coloring,
            FallbackStrategy fallbackStrategy, TextHinting hinting) {
        this(pixelsPerEm, samplesPerAxis, stepsX, stepsY, originX, originY, kerning, substitutions, marks, coloring,
                fallbackStrategy, hinting, 0);
    }

    RenderSettings withColoring(Coloring coloring) {
        return new RenderSettings(
                pixelsPerEm, samplesPerAxis, stepsX, stepsY, originX, originY, kerning, substitutions, marks, coloring,
                fallbackStrategy, hinting, letterSpacing);
    }

    RenderSettings withHinting(TextHinting hinting) {
        return new RenderSettings(
                pixelsPerEm, samplesPerAxis, stepsX, stepsY, originX, originY, kerning, substitutions, marks, coloring,
                fallbackStrategy, hinting, letterSpacing);
    }

    RenderSettings withLetterSpacing(double letterSpacing) {
        return new RenderSettings(
                pixelsPerEm, samplesPerAxis, stepsX, stepsY, originX, originY, kerning, substitutions, marks, coloring,
                fallbackStrategy, hinting, letterSpacing);
    }

    /** Returns what selects and positions the glyphs of a line. */
    LayoutSettings layout() {
        return new LayoutSettings(kerning, substitutions, marks).withLetterSpacing(letterSpacing);
    }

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
