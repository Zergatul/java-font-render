package com.zergatul.font.ttf;

import java.util.List;
import java.util.Objects;

/**
 * Selects fallback fonts, features, hinting, colors and rendering quality for {@link ScaledFont#layout(String,
 * TextOptions)}. Options are immutable. Several threads can share them, unless they have a {@link FallbackProvider} that
 * does not support this. Start with {@link #DEFAULT}, and use the result of each method:
 *
 * {@snippet :
 * TextOptions options = TextOptions.DEFAULT
 *         .withFallback(List.of(symbols, emoji))
 *         .withLetterSpacing(0.5);
 * }
 *
 * <p>Every method changes only its own choice, so their order does not matter. All fonts of a line share the choices,
 * and ignore features that they do not have. What a font requires for its script, such as certain ligatures, always
 * applies. Combining marks are always attached to their letters and to each other if the font has anchors for them.
 */
public final class TextOptions {

    /**
     * Enables kerning and standard ligatures, with 4 horizontal positions per pixel and 8 by 8 samples per pixel.
     * There are no fallback fonts, extra letter spacing or small capitals. Digits are those that the font has by
     * default, and color glyphs have its first palette. Features are those for the Latin script and its default
     * language. Glyphs are not hinted. These defaults may change in later versions.
     */
    public static final TextOptions DEFAULT = new TextOptions(
            FontFallback.NONE, FallbackStrategy.COMBINING_SEQUENCE,
            new LayoutSettings(Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.GPOS_STACKED),
            Hinting.NONE, LineRendering.DEFAULT.positioning(), LineRendering.DEFAULT.rasterizer(), FacePalettes.NONE);

    private final FontFallback candidates; // with any strategy
    private final FallbackStrategy strategy;
    private final FontFallback fallback; // the candidates with the strategy
    private final LayoutSettings settings;
    private final Hinting hinting;
    private final GlyphPositioning positioning;
    private final Rasterizer samples; // for everything with antialiasing
    private final FacePalettes palettes;
    private final LineRendering rendering; // the previous four together

    private TextOptions(
            FontFallback candidates, FallbackStrategy strategy, LayoutSettings settings, Hinting hinting,
            GlyphPositioning positioning, Rasterizer samples, FacePalettes palettes) {
        this.candidates = candidates;
        this.strategy = strategy;
        // The layout recognizes this object and does less work for it.
        fallback = candidates == FontFallback.NONE ? FontFallback.NONE : candidates.with(strategy);
        this.settings = settings;
        this.hinting = hinting;
        this.positioning = positioning;
        this.samples = samples;
        this.palettes = palettes;
        rendering = new LineRendering(positioning,
                hinting == Hinting.MONOCHROME ? new HintedMonochromeRasterizer(samples) : samples, palettes);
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
        return new TextOptions(candidates, Objects.requireNonNull(strategy, "strategy"), settings, hinting,
                positioning, samples, palettes);
    }

    /**
     * Selects whether pairs of glyphs are moved closer together or further apart if the font says so.
     *
     * @param kerning true for {@link KerningMode#AUTO}, or false for {@link KerningMode#NONE}
     * @return the options with the requested kerning setting
     */
    public TextOptions withKerning(boolean kerning) {
        return withKerning(kerning ? KerningMode.AUTO : KerningMode.NONE);
    }

    /**
     * Selects which pairs of glyphs are moved closer together or further apart if the font says so. This does not
     * change any glyphs, so it is independent of {@linkplain #withFigureSpacing the widths of digits}.
     *
     * @param mode {@link KerningMode#AUTO} for all pairs of the font, which is the default
     * @return the options with the requested kerning
     */
    public TextOptions withKerning(KerningMode mode) {
        return with(settings.with(Objects.requireNonNull(mode, "mode")));
    }

    /**
     * Selects whether standard ligatures are used, such as a single glyph for "fi". Substitutions that the font
     * requires always apply. With any {@linkplain #withLetterSpacing letter spacing}, there are no standard ligatures.
     *
     * @param ligatures whether to enable standard ligatures
     * @return the options with the requested ligature setting
     */
    public TextOptions withLigatures(boolean ligatures) {
        return with(settings.substitutions().withStandardLigatures(ligatures));
    }

    /**
     * Selects the widths of digits. Tabular ones keep a changing number, such as a counter, from moving the text after
     * it. The font decides which digits these are, and their widths are not checked. Kerning can still move them, so
     * select {@link KerningMode#EXCEPT_DIGITS} or {@link KerningMode#NONE} as well for a stable width.
     *
     * @param spacing {@link FigureSpacing#DEFAULT} for the usual digits of the font
     * @return the options with the requested widths
     */
    public TextOptions withFigureSpacing(FigureSpacing spacing) {
        return with(settings.substitutions().with(spacing));
    }

    /**
     * Selects the heights of digits. This is independent of {@linkplain #withFigureSpacing their widths}. In some fonts
     * another style has other widths by default, so select both if they matter.
     *
     * @param style {@link FigureStyle#DEFAULT} for the usual digits of the font
     * @return the options with the requested style
     */
    public TextOptions withFigureStyle(FigureStyle style) {
        return with(settings.substitutions().with(style));
    }

    /**
     * Selects which letters are replaced by small capitals of the font. They are never made up by scaling other glyphs,
     * so nothing changes if the font has none.
     *
     * @param smallCaps letters to replace, or {@link SmallCaps#NONE}
     * @return the options with the requested small capitals
     */
    public TextOptions withSmallCaps(SmallCaps smallCaps) {
        return with(settings.substitutions()
                .withLowercaseSmallCaps(smallCaps.lowercase).withUppercaseSmallCaps(smallCaps.uppercase));
    }

    /**
     * Selects the features for a script with its default language, see {@link #withScript(String, String)}.
     *
     * @param script OpenType tag of four characters, such as {@code "latn"}, {@code "cyrl"} or {@code "grek"}
     * @return the options with the requested script
     * @throws IllegalArgumentException if the tag does not have four printable ASCII characters
     */
    public TextOptions withScript(String script) {
        return withScript(script, LayoutTable.DEFAULT_LANGUAGE);
    }

    /**
     * Selects the script and language of the whole text, which are not derived from its characters. Fonts can have
     * different ligatures, letter forms, kerning and marks for each of them. This does not add any support for scripts
     * that need complex shaping.
     *
     * <p>A font without the script uses its features for any script, and one without the language those for the default
     * language of the script.
     *
     * @param script   OpenType tag of the script, such as {@code "latn"}
     * @param language OpenType language system tag, which has to be padded with spaces to four characters, such as
     *                 {@code "TRK "} for Turkish
     * @return the options with the requested script and language
     * @throws IllegalArgumentException if a tag does not have four printable ASCII characters
     */
    public TextOptions withScript(String script, String language) {
        return with(settings.withScript(script, language));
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
     * each position, and only one with 1. Fonts that are {@linkplain #withHinting hinted} always use whole pixels.
     *
     * @param stepsPerPixel from 1 to 64
     * @return the options with the requested horizontal resolution
     * @throws IllegalArgumentException if the number is out of range
     */
    public TextOptions withSubpixelSteps(int stepsPerPixel) {
        return new TextOptions(candidates, strategy, settings, hinting,
                new SubpixelPositioning(stepsPerPixel, 1), samples, palettes);
    }

    /**
     * Selects the quality of antialiasing. More samples give smoother edges, but take longer. This does not matter for
     * glyphs that are drawn with {@link Hinting#MONOCHROME}.
     *
     * @param samplesPerAxis number of rows and columns of samples in each pixel, from 1 to 64. With 1, there is no
     *                       antialiasing.
     * @return the options with the requested sample count
     * @throws IllegalArgumentException if the number is out of range
     */
    public TextOptions withSamples(int samplesPerAxis) {
        return new TextOptions(candidates, strategy, settings, hinting, positioning,
                new ReferenceSupersamplingRasterizer(samplesPerAxis), palettes);
    }

    /**
     * Selects whether glyphs are adjusted to whole pixels by the instructions of their font. This changes the layout as
     * well: all glyphs of a hinted font are at whole pixels and have whole advance widths, and kerning is rounded.
     * {@linkplain #withLetterSpacing Letter spacing} keeps its fraction on average.
     *
     * <p>Only TrueType outlines can be hinted, at a whole number of pixels per em up to 8191 and with the default
     * settings of a variable font. Any other font in the line looks the same as without hinting, except that its
     * baseline is rounded together with that of hinted ones. If the instructions of a single glyph fail, it keeps its
     * shape at a whole pixel. Layers of color glyphs are never hinted.
     *
     * <p>If you lay out more than a few lines, use a {@link LayoutCache}. Without one, every layout runs the
     * instructions of the font again.
     *
     * @param hinting the kind of hinting, or {@link Hinting#NONE}
     * @return the options with the requested hinting
     */
    public TextOptions withHinting(Hinting hinting) {
        return new TextOptions(candidates, strategy, settings, Objects.requireNonNull(hinting, "hinting"),
                positioning, samples, palettes);
    }

    /**
     * Selects the colors for the color glyphs of one font, whether this is the primary or a fallback font. Palettes
     * have another meaning in each font, so other fonts keep theirs. Neither the layout nor any {@link GlyphKey}
     * depends on this. The options do not keep the face in memory.
     *
     * @param face    font that has the palettes. This applies to all of its sizes and settings.
     * @param palette index less than {@link FontFace#paletteCount()}, or 0 for the default, which every font accepts
     * @return the options with the requested palette for this font
     * @throws IllegalArgumentException if the font has no such palette
     */
    public TextOptions withPalette(FontFace face, int palette) {
        if (palette < 0 || palette >= Math.max(face.paletteCount(), 1)) {
            throw new IllegalArgumentException(
                    "Palette " + palette + " does not exist, the font has " + face.paletteCount());
        }
        return new TextOptions(
                candidates, strategy, settings, hinting, positioning, samples, palettes.with(face, palette));
    }

    private TextOptions with(FontFallback candidates) {
        return new TextOptions(candidates, strategy, settings, hinting, positioning, samples, palettes);
    }

    /** Without any other choice, {@link Substitutions#NONE} would also turn off what the font requires. */
    private TextOptions with(Substitutions substitutions) {
        return with(settings.with(substitutions.equals(Substitutions.NONE) ? Substitutions.REQUIRED : substitutions));
    }

    private TextOptions with(LayoutSettings settings) {
        return new TextOptions(candidates, strategy, settings, hinting, positioning, samples, palettes);
    }

    FontFallback fallback() {
        return fallback;
    }

    LayoutSettings settings() {
        return settings;
    }

    /** Tells whether to hint the line. The {@link #rendering()} only has the rasterizer for this. */
    Hinting hinting() {
        return hinting;
    }

    LineRendering rendering() {
        return rendering;
    }
}
