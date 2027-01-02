package com.zergatul.font.ttf;

import java.util.Objects;
import java.util.Optional;

/**
 * A font at a certain size, for laying out text.
 *
 * {@snippet :
 * FontFace face = FontFile.open(path).face(0);
 * ScaledFont font = new ScaledFont(face, 32);
 * ColorImage image = font.layout("Hello").toImage(0xFF202020);
 * }
 *
 * <p>For other settings of a variable font, create it from a {@link FontInstance} instead of a face.
 *
 * <p>Measurements of a font are in pixels and never rounded, also if its lines are hinted. Fonts are equal if they have
 * the same {@link #instance()} object and size. They are immutable, and several threads can use one at the same time,
 * as long as each has its own {@link LayoutCache}, if any.
 */
public final class ScaledFont {

    // An instance is a position in the design space of the face, which only matters for variable fonts. Measurements
    // keep the direction they have in the font, with y pointing up from the baseline. Outlines stay in font units and
    // are available from the instance. Pass them to a Rasterizer together with scale().

    /** Horizontal metrics of one glyph in pixels. */
    record ScaledGlyphMetrics(double advanceWidth, double leftSideBearing) {}

    /**
     * Line metrics in pixels, which are those of the default instance. Signs and sources are the same as in
     * {@link LineMetrics}.
     */
    record ScaledLineMetrics(LineMetrics.Source source, double ascender, double descender, double lineGap) {

        /**
         * Returns the distance between the baselines of consecutive lines. On a canvas with y pointing down, add it to
         * a baseline to get the next one.
         */
        double lineHeight() {
            return ascender - descender + lineGap;
        }
    }

    private final FontInstance instance;
    private final double pixelsPerEm;

    /**
     * Selects a size for certain settings of a variable font. The line metrics are the same as for the face.
     *
     * @param instance primary font for glyphs and line metrics, see {@link FontFace#instance(VariationSettings)}
     * @param pixelsPerEm size of the em square in pixels, which does not have to be whole
     * @throws IllegalArgumentException if the size is not positive and finite, or too extreme to represent measurements
     */
    public ScaledFont(FontInstance instance, double pixelsPerEm) {
        Objects.requireNonNull(instance, "instance");
        if (!(pixelsPerEm > 0) || !Double.isFinite(pixelsPerEm)) {
            throw new IllegalArgumentException("Pixels per em must be positive and finite: " + pixelsPerEm);
        }
        // Preserve a nonzero scale and room for the widest unsigned advance and a full line.
        double scale = pixelsPerEm / instance.face().unitsPerEm();
        if (scale == 0 || !Double.isFinite(scale * Math.max(0xFFFF, instance.face().lineMetrics().lineHeight()))) {
            throw new IllegalArgumentException("Cannot represent scaled font metrics at " + pixelsPerEm + " ppem");
        }
        this.instance = instance;
        this.pixelsPerEm = pixelsPerEm;
    }

    /**
     * Selects a size for a face. A variable font has its default settings. For others, use
     * {@link #ScaledFont(FontInstance, double)}.
     *
     * @param face primary face for glyphs and line metrics
     * @param pixelsPerEm size of the em square in pixels, which does not have to be whole. This is the usual font size,
     *                    while the height of a line and of the letters depends on the font.
     * @throws IllegalArgumentException if the size is not positive and finite, or too extreme to represent measurements
     */
    public ScaledFont(FontFace face, double pixelsPerEm) {
        this(face.defaultInstance(), pixelsPerEm);
    }

    /**
     * Scales the default instance by the distance from ascender to descender in the horizontal header
     * ({@code hhea}), excluding the line gap. If that distance is missing or nonpositive, uses the
     * normal line metrics instead. This only selects the scale. The font can specify different
     * typographic metrics for layout, so {@link #lineHeight()} can differ from the requested height.
     *
     * @param face primary face
     * @param height distance in pixels
     * @return the scaled font
     * @throws IllegalArgumentException if the size is invalid or cannot be represented
     */
    public static ScaledFont forPixelHeight(FontFace face, double height) {
        return new ScaledFont(face, height * face.unitsPerEm() / face.horizontalHeight());
    }

    /**
     * {@return the settings of the face that the font was created with} For a font that was created with a face, these
     * are the default ones, also if the font is not variable.
     */
    public FontInstance instance() {
        return instance;
    }

    /** {@return the face that provides the glyphs and line metrics, which is that of the {@link #instance()}} */
    public FontFace face() {
        return instance.face();
    }

    /** {@return the size of the em square in pixels} */
    public double pixelsPerEm() {
        return pixelsPerEm;
    }

    /** {@return the distance in pixels from the baseline up to the top of a line, which is at least 0} */
    public double ascender() {
        return lineMetrics().ascender();
    }

    /**
     * {@return the position in pixels of the bottom of a line relative to the baseline} It is at most 0, because it is
     * below the baseline.
     */
    public double descender() {
        return lineMetrics().descender();
    }

    /**
     * {@return the distance in pixels between the baselines of consecutive lines} This is the distance from the ascender
     * to the descender and any gap that the font asks for. Add it to a baseline to get the next one, and keep its
     * fraction so that rounding errors do not add up.
     */
    public double lineHeight() {
        return lineMetrics().lineHeight();
    }

    /**
     * Lays out a line of text with {@link TextOptions#DEFAULT}, see {@link #layout(SegmentedText, TextOptions)}.
     *
     * @param text single line of text
     * @return a reusable layout with the default options
     * @throws IllegalArgumentException if the text contains a line break, a tab or another control character
     * @throws FontFormatException      if the font cannot be used for lines, or if a glyph is malformed
     */
    public TextLine layout(String text) throws FontFormatException {
        return layout(text, TextOptions.DEFAULT);
    }

    /**
     * Lays out a line of text, see {@link #layout(SegmentedText, TextOptions)}.
     *
     * @param text single line of text
     * @param options layout and rendering settings
     * @return a reusable layout for this line
     * @throws IllegalArgumentException if the text contains a line break, a tab or another control character, or if the
     *                                  line is too wide to be measured
     * @throws FontFormatException      if a font cannot be used for lines, or if a glyph is malformed
     */
    public TextLine layout(String text, TextOptions options) throws FontFormatException {
        return layout(SegmentedText.of(text), options);
    }

    /**
     * Lays out a line of text with a cache, see {@link #layout(SegmentedText, TextOptions, LayoutCache)}.
     *
     * @param text single line of text
     * @param options layout and rendering settings
     * @param cache has what earlier layouts have read from their fonts, and receives what is missing
     * @return a reusable layout for this line, which does not refer to the cache
     * @throws IllegalArgumentException if the text contains a line break, a tab or another control character, or if the
     *                                  line is too wide to be measured
     * @throws FontFormatException      if a font cannot be used for lines, or if a glyph is malformed
     */
    public TextLine layout(String text, TextOptions options, LayoutCache cache) throws FontFormatException {
        return layout(SegmentedText.of(text), options, cache);
    }

    /**
     * Lays out a text of several segments as one line. Boundaries between segments only prevent ligatures and other
     * substitutions across them. Kerning applies as if the text was a single string.
     *
     * <p>The text can be empty. Characters that no font has appear as the glyph of this font for missing characters.
     * There is no support for scripts with complex shaping, or for text from right to left.
     *
     * <p>A {@link FallbackProvider} of the options is only called while this method runs. Unchecked exceptions that it
     * throws are passed on.
     *
     * @param text segments in display order
     * @param options layout and rendering settings
     * @return a reusable layout preserving segment boundaries
     * @throws IllegalArgumentException if the text contains a control character, such as a tab, or a line or paragraph
     *                                  separator, or if the line is too wide to be measured. Split the text and replace
     *                                  such characters first.
     * @throws FontFormatException      if the text is not empty and the font has no usable advance widths or outlines,
     *                                  or if a glyph is malformed
     */
    public TextLine layout(SegmentedText text, TextOptions options) throws FontFormatException {
        return layout(text, options, Optional.empty());
    }

    /**
     * Lays out a text of several segments like {@link #layout(SegmentedText, TextOptions)}, but reads less from the
     * fonts if the cache has it. The result is the same, and so are all exceptions.
     *
     * @param text segments in display order
     * @param options layout and rendering settings
     * @param cache has what earlier layouts have read from their fonts, and receives what is missing. It can be used
     *              with any fonts and options, but only by one thread at a time.
     * @return a reusable layout preserving segment boundaries, which does not refer to the cache
     * @throws IllegalArgumentException if the text contains a control character, such as a tab, or a line or paragraph
     *                                  separator, or if the line is too wide to be measured
     * @throws FontFormatException      if the text is not empty and the font has no usable advance widths or outlines,
     *                                  or if a glyph is malformed
     */
    public TextLine layout(SegmentedText text, TextOptions options, LayoutCache cache) throws FontFormatException {
        return layout(text, options, Optional.of(cache));
    }

    private TextLine layout(SegmentedText text, TextOptions options, Optional<LayoutCache> cache)
            throws FontFormatException {
        LayoutPlanCache plans = cache.map(LayoutCache::plans).orElseGet(() -> new LayoutPlanCache(0));
        TextLine line = TextLine.layOut(this, options.fallback(), text, options.settings(), PairAdjustment.NO_TRACE,
                plans, cache.map(LayoutCache::outlines));
        if (options.hinting() != Hinting.NONE) {
            line = line.hinted(cache.map(LayoutCache::hints).orElseGet(() -> new HintCache(0, 0)));
        }
        return line.with(options.rendering());
    }

    /** Returns the number of pixels per font unit. */
    double scale() {
        return pixelsPerEm / face().unitsPerEm();
    }

    /**
     * Returns the scaled metrics of a glyph in the instance, or empty if the font has no usable ones. What the font
     * cannot adjust to the instance has the default value.
     *
     * @throws FontFormatException       if the font has metrics, but the glyph is malformed
     * @throws IndexOutOfBoundsException if the font has no such glyph
     * @see FontInstance#metrics(int)
     */
    Optional<ScaledGlyphMetrics> metrics(int glyphId) throws FontFormatException {
        return instance.metrics(glyphId).map(this::scale);
    }

    /** Returns the scaled metrics that apply to an outline of the instance, or empty if the font has no usable ones. */
    Optional<ScaledGlyphMetrics> metrics(FaceOutline outline) {
        return instance.metrics(outline).map(this::scale);
    }

    ScaledLineMetrics lineMetrics() {
        LineMetrics metrics = face().lineMetrics();
        double scale = scale();
        return new ScaledLineMetrics(
                metrics.source(), scale * metrics.ascender(), scale * metrics.descender(), scale * metrics.lineGap());
    }

    private ScaledGlyphMetrics scale(InstanceMetrics metrics) {
        double scale = scale();
        return new ScaledGlyphMetrics(scale * metrics.advanceWidth(), scale * metrics.leftSideBearing());
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ScaledFont that
                && instance.equals(that.instance) && Double.compare(pixelsPerEm, that.pixelsPerEm) == 0;
    }

    @Override
    public int hashCode() {
        return 31 * instance.hashCode() + Double.hashCode(pixelsPerEm);
    }

    @Override
    public String toString() {
        return "ScaledFont[instance=" + instance + ", pixelsPerEm=" + pixelsPerEm + "]";
    }
}
