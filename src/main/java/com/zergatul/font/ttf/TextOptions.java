package com.zergatul.font.ttf;

import java.util.List;
import java.util.Objects;

/**
 * Selects fallback fonts, features and rendering quality for {@link ScaledFont#layout(String, TextOptions)}. Options
 * are immutable. Several threads can share them, unless they have a {@link FallbackProvider} that does not support
 * this. Start with {@link #DEFAULT}, and use the result of each method:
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
            FontFallback.NONE, FallbackStrategy.COMBINING_SEQUENCE,
            new LayoutSettings(Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.GPOS_STACKED),
            LineRendering.DEFAULT);

    private final FontFallback candidates; // with any strategy
    private final FallbackStrategy strategy;
    private final FontFallback fallback; // the candidates with the strategy
    private final LayoutSettings settings;
    private final LineRendering rendering;

    private TextOptions(
            FontFallback candidates, FallbackStrategy strategy, LayoutSettings settings, LineRendering rendering) {
        this.candidates = candidates;
        this.strategy = strategy;
        // The layout recognizes this object and does less work for it.
        fallback = candidates == FontFallback.NONE ? FontFallback.NONE : candidates.with(strategy);
        this.settings = settings;
        this.rendering = rendering;
    }

    /**
     * Replaces the fonts for characters that the primary font does not have. The options keep a copy of the list and
     * refer to its faces. This also replaces a {@linkplain #withFallbackProvider provider}. Variable fonts have their
     * default settings. A provider can select others.
     *
     * <p>A character uses the first font that has it, starting with the primary one. A letter and its combining marks
     * use the first font that has all of them, if there is any, unless you select another
     * {@linkplain #withFallbackStrategy strategy}. A font that supports a character together with the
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
        List<FontFace> copy = List.copyOf(faces);
        return with(copy.isEmpty() ? FontFallback.NONE : FontFallback.of(copy));
    }

    /**
     * Replaces the fonts for characters that the primary font does not have by those that a provider supplies during a
     * layout. Use this to load fonts only when they are needed, or to select the settings of variable fonts. Fonts are
     * chosen in the same way as from a {@linkplain #withFallback list}, which this replaces as well.
     *
     * <p>The options keep the provider in memory, while lines, requests and caches do not. If several threads use these
     * options at the same time, the provider has to support that, see {@link FallbackProvider}.
     *
     * @param provider supplies the fonts for each character
     * @return the options with the supplied provider
     */
    public TextOptions withFallbackProvider(FallbackProvider provider) {
        return with(FontFallback.of(provider));
    }

    /**
     * Selects how characters are divided among the fonts. This applies to a {@linkplain #withFallback list} and to a
     * {@linkplain #withFallbackProvider provider}, whether it is supplied before or after this. The default is
     * {@link FallbackStrategy#COMBINING_SEQUENCE}, which keeps combining marks in the same font as their letter.
     *
     * @param strategy decides whether characters are resolved together
     * @return the options with the requested strategy
     */
    public TextOptions withFallbackStrategy(FallbackStrategy strategy) {
        return new TextOptions(candidates, Objects.requireNonNull(strategy, "strategy"), settings, rendering);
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
        return new TextOptions(candidates, strategy, settings,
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
        return new TextOptions(candidates, strategy, settings,
                new LineRendering(rendering.positioning(), new ReferenceSupersamplingRasterizer(samplesPerAxis)));
    }

    private TextOptions with(FontFallback candidates) {
        return new TextOptions(candidates, strategy, settings, rendering);
    }

    private TextOptions with(LayoutSettings settings) {
        return new TextOptions(candidates, strategy, settings, rendering);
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
