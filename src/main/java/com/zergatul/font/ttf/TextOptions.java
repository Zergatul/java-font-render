package com.zergatul.font.ttf;

import java.util.List;

/**
 * Selects fallback fonts, features and rendering quality for {@link ScaledFont#layout(String, TextOptions)}. Options
 * are immutable, so several threads can share them. Start with {@link #DEFAULT}, and use the result of each method:
 *
 * {@snippet :
 * TextOptions options = TextOptions.DEFAULT
 *         .withFallback(List.of(symbols, emoji))
 *         .withLetterSpacing(0.5);
 * }
 *
 * <p>Some things are always the same. Combining marks are attached to their letters and to each other if the font has
 * anchors for them. Features are those for the Latin script and its default language. Color layers use the first
 * palette of their font. Glyphs are not hinted.
 */
public final class TextOptions {

    /**
     * Enables kerning and standard ligatures, with 4 horizontal positions per pixel and 8 by 8 samples per pixel.
     * There are no fallback fonts or extra letter spacing. These defaults may change in later versions.
     */
    public static final TextOptions DEFAULT = new TextOptions(
            FontFallback.NONE,
            new LayoutSettings(Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.GPOS_STACKED),
            LineRendering.DEFAULT);

    private final FontFallback fallback;
    private final LayoutSettings settings;
    private final LineRendering rendering;

    private TextOptions(FontFallback fallback, LayoutSettings settings, LineRendering rendering) {
        this.fallback = fallback;
        this.settings = settings;
        this.rendering = rendering;
    }

    /**
     * Replaces the fonts for characters that the primary font does not have. The options keep a copy of the list and
     * refer to its faces.
     *
     * <p>A character uses the first font that has it, starting with the primary one. A letter and its combining marks
     * use the first font that has all of them, if there is any. A font that supports a character together with the
     * variation selector after it is preferred to one that only has the character. Faces without usable outlines or
     * advance widths are skipped. If no font has a character, the primary one shows its glyph for missing characters.
     *
     * <p>All fonts have the same size in pixels per em and share the baseline. The line metrics are always those of the
     * primary font. There are neither ligatures nor kerning between glyphs of different fonts.
     *
     * @param faces fonts in the order of preference. An empty list turns fallback off. System fonts are never searched.
     * @return the options with the supplied fallback list
     */
    public TextOptions withFallback(List<FontFace> faces) {
        List<FontFace> candidates = List.copyOf(faces);
        return new TextOptions(
                candidates.isEmpty() ? FontFallback.NONE
                        : FontFallback.of(candidates).with(FallbackStrategy.COMBINING_SEQUENCE),
                settings, rendering);
    }

    /**
     * Selects whether pairs of glyphs are moved closer together or further apart if the font says so.
     *
     * @param kerning true for the kerning in {@code GPOS}, or else in {@code kern} if the font has none there
     * @return the options with the requested kerning setting
     */
    public TextOptions withKerning(boolean kerning) {
        return with(new LayoutSettings(kerning ? Kerning.AUTO : Kerning.NONE, settings.substitutions(),
                settings.marks(), settings.script(), settings.language(), settings.letterSpacing()));
    }

    /**
     * Selects whether standard ligatures are used, such as a single glyph for "fi". Substitutions that the font
     * requires always apply. With any {@linkplain #withLetterSpacing letter spacing}, there are no standard ligatures.
     *
     * @param ligatures whether to enable standard ligatures
     * @return the options with the requested ligature setting
     */
    public TextOptions withLigatures(boolean ligatures) {
        Substitutions substitutions =
                ligatures ? Substitutions.STANDARD : Substitutions.STANDARD.withoutOptionalLigatures();
        return with(new LayoutSettings(settings.kerning(), substitutions,
                settings.marks(), settings.script(), settings.language(), settings.letterSpacing()));
    }

    /**
     * Selects the distance to add between characters, in addition to any kerning. There is none before the first and
     * after the last character, or between a letter and its combining marks. Anything but 0 also turns off standard
     * ligatures, whose characters could not be spaced.
     *
     * @param pixels distance in pixels, which can be fractional, or negative to move characters closer together
     * @return the options with the requested spacing
     * @throws IllegalArgumentException if the distance is not a finite number
     */
    public TextOptions withLetterSpacing(double pixels) {
        return with(settings.withLetterSpacing(pixels));
    }

    /**
     * Selects how many horizontal positions a glyph can have within a pixel. With 1, glyphs are drawn at whole pixels,
     * so equal glyphs look the same, but their distances are less even. The baseline is always drawn at a whole pixel.
     * This does not affect the advance width. With {@link TextLine#drawDeferred}, a glyph can need a separate mask for
     * each position, and only one with 1.
     *
     * @param stepsPerPixel from 1 to 64
     * @return the options with the requested horizontal resolution
     * @throws IllegalArgumentException if the number is out of range
     */
    public TextOptions withSubpixelSteps(int stepsPerPixel) {
        return new TextOptions(fallback, settings,
                new LineRendering(new SubpixelPositioning(stepsPerPixel, 1), rendering.rasterizer()));
    }

    /**
     * Selects the quality of antialiasing. More samples give smoother edges, but take longer.
     *
     * @param samplesPerAxis number of rows and columns of samples in each pixel, from 1 to 64. With 1, there is no
     *                       antialiasing.
     * @return the options with the requested sample count
     * @throws IllegalArgumentException if the number is out of range
     */
    public TextOptions withSamples(int samplesPerAxis) {
        return new TextOptions(fallback, settings,
                new LineRendering(rendering.positioning(), new ReferenceSupersamplingRasterizer(samplesPerAxis)));
    }

    private TextOptions with(LayoutSettings settings) {
        return new TextOptions(fallback, settings, rendering);
    }

    FontFallback fallback() {
        return fallback;
    }

    LayoutSettings settings() {
        return settings;
    }

    LineRendering rendering() {
        return rendering;
    }
}
