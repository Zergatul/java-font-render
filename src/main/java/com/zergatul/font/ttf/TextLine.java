package com.zergatul.font.ttf;

import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * A single line of text laid out from left to right, not yet placed on a canvas. {@link ScaledFont#layout(String)}
 * creates it.
 *
 * <p>For an image of the line alone, call {@link #toImage}. To measure it or to draw it together with others, use
 * {@link #place} first. To draw with a glyph atlas or to rasterize on other threads, use {@link #drawDeferred(double,
 * double, Consumer)}.
 *
 * <p>A line is immutable, and can be placed and drawn any number of times, also by several threads at the same time. It
 * keeps its {@link #font()} and the fonts of its glyphs in memory, but neither its {@link TextOptions} nor a
 * {@link LayoutCache}.
 */
public final class TextLine {

    // Every character becomes one glyph at first, in the order of the text. A variation selector after it can only
    // change which glyph this is, see ResolvedGlyph. If Substitutions are enabled, the font can then replace glyphs,
    // combine several of them into a ligature, or expand one into several. Each glyph starts where the advance width of
    // the previous one ends, moved by kerning if it is enabled. The features selected with Substitutions can also
    // position glyphs, whether they replace any or not. There is no complete shaping or bidirectional reordering, so
    // scripts that need them are not displayed properly. Combining marks and invisible format characters are treated
    // like any others. They also separate the glyphs around them for substitutions and kerning, except where a lookup
    // of the font skips them.
    //
    // If MarkPositioning is enabled, combining marks are attached to the glyph or the component of a ligature that they
    // belong to, or also to each other, and do not take up any space. The text is never normalized, so a letter and its
    // accent stay two characters with a glyph each, even if the font also has a single one for both.
    //
    // Characters that the primary font does not have can come from other fonts, see FontFallback. These have the same
    // size in pixels per em and share the baseline, while the instance of each variable font is selected on its own. It
    // affects outlines, advances, kerning, marks and other positions, but neither the choice of fonts and glyphs nor
    // the line metrics. Consecutive glyphs of the same font form a Run. Every run is substituted and kerned on its own,
    // so there are neither ligatures nor kerning between different fonts. A mark is not attached to a glyph of another
    // font either. FallbackStrategy.COMBINING_SEQUENCE avoids this if possible.
    //
    // A text can also consist of several segments, see SegmentedText. They share the line with its fonts, runs, kerning
    // and positions, and only substitutions are limited to one segment at a time.
    //
    // Within a run, the pen is tracked in whole font units, which are scaled only once for each position. Neither
    // rounding errors nor positioning on the pixel grid accumulate along it. LetterSpacing is in pixels instead, and
    // added to the scaled positions.
    //
    // A line is not hinted at first. The method "hinted" returns one with hinted glyphs at whole pixels.

    /**
     * Consecutive glyphs of the same font. A line in a single font has one run, or none if it is empty.
     *
     * @param font          the primary font of the line or one from its fallback, at the same size in pixels per
     *                      em. All runs of a face have the same instance.
     * @param substitutions the ones that were applied, whether they changed anything or not. If the font has nothing
     *                      usable, or if applying them would take too long, this is {@link Substitutions#NONE}.
     *                      Some of the features can still be missing, see {@link GsubSubstitution#features()}. The
     *                      positions of the requested features do not depend on this.
     * @param kerning       source of the kerning that was used. It depends only on the font, see
     *                      {@link TextLine#kerning()}.
     * @param start         index of the first glyph in the line, after substitutions
     * @param end           index after the last glyph
     * @param x             distance in pixels from the start of the line to the start of the run, not rounded and
     *                      without any letter spacing, see {@link LineGlyph#spacing()}
     * @param substitutionLimitReached whether the run was left unchanged because substitutions exceeded a limit, see
     *                      {@link GsubSubstitution}
     * @param positioningFeatures tags of the requested features that the font supports in {@code GPOS}, apart from
     *                      kerning, see {@link GposPositioning#features()}
     * @param effectivePositioning tags of those that adjusted any glyph of the run, see
     *                      {@link GposPositioning.Adjustments#effectiveFeatures()}
     * @param marks         source of the positions of marks that was used. Like the kerning, it does not depend on the
     *                      text, and is {@link MarkPositioning#NONE} if the font has nothing usable. If marks can be
     *                      attached to each other, it is {@link MarkPositioning#GPOS_STACKED}, even if the font has no
     *                      usable anchors of base glyphs. If they cannot, it is {@link MarkPositioning#GPOS} at most.
     * @param hinting       whether the font is hinted, or empty if this was not requested with {@link TextLine#hinted}
     */
    record Run(ScaledFont font, Substitutions substitutions, Kerning kerning, int start, int end, double x,
               boolean substitutionLimitReached, Set<String> positioningFeatures,
               Set<String> effectivePositioning, MarkPositioning marks, Optional<RunHinting> hinting) {

        /** Creates a run without hinting. */
        Run(ScaledFont font, Substitutions substitutions, Kerning kerning, int start, int end, double x,
            boolean substitutionLimitReached, Set<String> positioningFeatures, Set<String> effectivePositioning,
            MarkPositioning marks) {
            this(font, substitutions, kerning, start, end, x, substitutionLimitReached, positioningFeatures,
                    effectivePositioning, marks, Optional.empty());
        }

        /** Creates a run without any features. */
        Run(ScaledFont font, Kerning kerning, int start, int end, double x) {
            this(font, Substitutions.NONE, kerning, start, end, x, false, Set.of(), Set.of(), MarkPositioning.NONE);
        }

        /** Returns the same run at another place, because the runs before it can have another width with hinting. */
        Run hinted(double x, RunHinting hinting) {
            return new Run(font, substitutions, kerning, start, end, x, substitutionLimitReached, positioningFeatures,
                    effectivePositioning, marks, Optional.of(hinting));
        }
    }

    /**
     * One glyph of the line in units of its own font. In a hinted run, {@link #fit} has the actual place in pixels,
     * while the units are still those of the layout before hinting.
     *
     * @param run          run that the glyph belongs to
     * @param characters   characters that the glyph stands for, see {@link SubstitutedGlyph}. There is exactly one
     *                     unless the glyph is a ligature, or comes from one.
     * @param isExpanded   whether other glyphs of the line stand for any of these characters as well
     * @param glyphId      glyph after substitutions, or 0 (.notdef) of the primary font if no font has the character
     * @param outline      outline relative to the glyph origin, which already includes the left side bearing. All
     *                     occurrences of a glyph in the line share it.
     * @param x            distance from the start of the run to the pen position of the glyph without any letter
     *                     spacing, negative if adjustments move it there
     * @param advanceWidth advance width from the font without any adjustments, can be 0. It is that of the instance,
     *                     or the default one if the font cannot adjust it, see {@link FontInstance#metrics(int)}.
     * @param kerning      adjustment of the distance to the next pen position by the kerning, negative if the glyphs
     *                     move closer together. For the last glyph of a run, it can only differ from 0 if it comes from
     *                     {@code GPOS}.
     * @param xPlacement   distance from the pen position to the glyph origin, positive to the right. It only affects
     *                     marks that are attached to the glyph. Only {@code GPOS} can make it differ from 0. This is
     *                     the sum from the kerning, from other features and from the attachment.
     * @param yPlacement   distance from the baseline to the glyph origin, positive up, otherwise like xPlacement
     * @param positioning  adjustment by the features of the requested {@link Substitutions} in {@code GPOS}, and by
     *                     any adjustments in the {@code mark} feature. Its advance is not a part of the kerning, while
     *                     its placement is already included above.
     * @param isZeroWidthMark whether the glyph is a mark that takes up no space, regardless of its advance width. This
     *                     needs {@link MarkPositioning}, but the mark is not necessarily attached. It has neither
     *                     kerning nor any other adjustment of its advance.
     * @param attachment   attachment to a base glyph, a component of a ligature or an earlier mark, or empty if there
     *                     is none
     * @param fit          place in whole pixels, present if and only if the run is hinted
     * @param spacing      letter spacing in pixels around the glyph, which none of the other values include
     */
    record LineGlyph(
            Run run, List<ResolvedGlyph> characters, boolean isExpanded, int glyphId, FaceOutline outline,
            long x, int advanceWidth, int kerning, int xPlacement, int yPlacement, ValueRecord positioning,
            boolean isZeroWidthMark, Optional<MarkAttachment> attachment, Optional<GridFit> fit,
            LetterSpacing spacing) {

        LineGlyph with(Run run, Optional<GridFit> fit) {
            return new LineGlyph(run, characters, isExpanded, glyphId, outline, x, advanceWidth, kerning, xPlacement,
                    yPlacement, positioning, isZeroWidthMark, attachment, fit, spacing);
        }

        LineGlyph with(LetterSpacing spacing) {
            return new LineGlyph(run, characters, isExpanded, glyphId, outline, x, advanceWidth, kerning, xPlacement,
                    yPlacement, positioning, isZeroWidthMark, attachment, fit, spacing);
        }

        /** Returns the first code point from the text, or the value of an unpaired surrogate. */
        int codePoint() {
            return characters.getFirst().codePoint();
        }

        /** Returns the variation selector after the first code point, or empty if there is none. */
        Optional<Variation> variation() {
            return characters.getFirst().variation();
        }

        /** Returns the index of the first UTF-16 code unit of the first code point in the text. */
        int textIndex() {
            return characters.getFirst().textIndex();
        }

        /**
         * Returns the index of the segment in {@link SegmentedText#segments()} that all characters of the glyph belong
         * to, or 0 if the text is a single string. It has no effect on the outline, the metrics or any key of a cache.
         */
        int segmentIndex() {
            return characters.getFirst().segmentIndex();
        }

        /**
         * Tells whether the glyph stands for several characters. If a ligature was expanded into several glyphs, this
         * applies to each of them, see {@link #isExpanded()}.
         */
        boolean isLigature() {
            return characters.size() > 1;
        }

        /**
         * Tells whether the glyph is a ligature, does not stand for its character alone, or differs from the one that
         * the font has for the character.
         */
        boolean isSubstituted() {
            return isLigature() || isExpanded || glyphId != characters.getFirst().glyphId();
        }

        /** Returns the font that the glyph comes from. All measurements of the glyph are in its units. */
        ScaledFont font() {
            return run.font();
        }

        /**
         * Returns the distance to the next pen position or the end of the run, without any letter spacing. Adjustments
         * can make it negative. It is 0 for a {@link #isZeroWidthMark}.
         */
        long advance() {
            return isZeroWidthMark ? 0 : (long) advanceWidth + kerning + positioning.xAdvance();
        }

        /** Returns the distance from the start of the run to the origin that the outline is relative to. */
        long originX() {
            return x + xPlacement;
        }

        /** Returns the hinted outline in pixels that replaces the one of the font, or empty if there is none. */
        Optional<HintedGlyph> hinted() {
            return fit.flatMap(GridFit::hinted);
        }

        /** Converts an adjustment of this glyph to pixels. In a hinted run, every one is rounded on its own. */
        double toPixels(long units) {
            double scale = font().scale();
            return fit.isPresent() ? LineHinter.round(scale, units) : scale * units;
        }

        /** Returns the horizontal pen position on the canvas in pixels. */
        double canvasPenX(double lineX) {
            return lineX + (run.x() + (fit.isPresent() ? fit.get().x() : font().scale() * x) + spacing.before());
        }

        /**
         * Returns the ideal horizontal position of the glyph origin on the canvas in pixels, before positioning.
         *
         * @param lineX start of the line on the canvas
         */
        double canvasX(double lineX) {
            return lineX + (run.x() + (fit.isPresent() ? fit.get().originX() : font().scale() * originX())
                    + spacing.before());
        }

        /** Returns the ideal vertical position of the glyph origin on the canvas in pixels, before positioning. */
        double canvasY(double baselineY) {
            // The y-axis of the font points up.
            return baselineY - (fit.isPresent() ? fit.get().originY() : font().scale() * yPlacement);
        }

        /** Returns the bounds of what is drawn without colors, in units of {@link #outlineScale}. */
        Optional<OutlineBounds> outlineBounds() {
            return hinted().isPresent() ? hinted().get().bounds() : outline.bounds();
        }

        /** Returns a box around all pixels that a rasterizer draws without colors, in the same units. */
        Optional<OutlineBounds> drawnBounds(Rasterizer rasterizer) {
            return hinted().isPresent() ? rasterizer.hintedBounds(hinted().get()) : outline.bounds();
        }

        /** Returns the pixels per unit of the outline that is drawn without colors. A hinted one is in pixels. */
        double outlineScale() {
            return hinted().isPresent() ? 1 : font().scale();
        }

        /** Renders the glyph in one color. */
        PlacedMask rasterizeAt(GlyphPosition position, Rasterizer rasterizer) {
            return hinted().isPresent() ? position.place(rasterizer.rasterizeHinted(hinted().get()))
                    : rasterizer.rasterizeAt(outline, font().scale(), position);
        }

        /**
         * Takes the mask of the glyph in one color from a cache.
         *
         * @param position resolved origin on the canvas
         * @return null if there is nothing to draw
         * @throws IllegalArgumentException if the rasterizer rejects a glyph that is not in the cache
         */
        <T> CachedMask<T> cachedMask(GlyphPosition position, Rasterizer rasterizer, GlyphCache<T> cache) {
            double scale = font().scale();
            Optional<HintedGlyph> hinted = hinted();
            T entry = hinted.isPresent()
                    ? cache.getOrCreate(GlyphKey.ofHinted(font().instance(), glyphId, scale, rasterizer),
                            () -> rasterizer.rasterizeHinted(hinted.get()))
                    : cache.getOrCreate(GlyphKey.of(font().instance(), glyphId, scale, position, rasterizer),
                            () -> rasterizer.rasterize(outline, scale, position.fractionX(), position.fractionY()));
            return entry == null ? null : new CachedMask<>(position.x(), position.baselineY(), entry);
        }

        /**
         * Describes the same mask in one color as {@link #cachedMask} without rasterizing it.
         *
         * @param position resolved origin on the canvas
         */
        DeferredMask deferredMask(GlyphPosition position, Rasterizer rasterizer) {
            double scale = font().scale();
            Optional<HintedGlyph> hinted = hinted();
            return hinted.isPresent()
                    ? new DeferredMask(position, GlyphKey.ofHinted(font().instance(), glyphId, scale, rasterizer),
                            hinted::get, rasterizer)
                    : new DeferredMask(position, GlyphKey.of(font().instance(), glyphId, scale, position, rasterizer),
                            () -> outline, rasterizer);
        }

        /**
         * Tells whether the text requests a glyph without its own colors, with selector U+FE0E after the character. For
         * a ligature, one of its characters is enough.
         */
        boolean isText() {
            for (ResolvedGlyph character : characters) {
                if (character.variation().isPresent() && character.variation().get().isText()) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Returns the layers for drawing the glyph in color. Glyphs with the same ID can differ in {@link #isText()},
         * and only those where it is false use the color layers of the font.
         */
        ColorGlyph colorGlyph() {
            FontInstance instance = font().instance();
            return isText() ? instance.textGlyph(glyphId, outline) : instance.colorGlyph(glyphId, outline);
        }
    }

    /** Tag of the Latin script, whose kerning and substitutions apply unless another script is requested. */
    static final String DEFAULT_SCRIPT = "latn";

    private static final SubpixelPositioning WHOLE_PIXELS = new SubpixelPositioning(1, 1);
    private static final BitSet NO_EXCLUSIONS = new BitSet(0); // read-only, shared by both kerning paths

    private final ScaledFont font;
    private final Kerning kerning;
    private final List<Run> runs;
    private final List<LineGlyph> glyphs;
    private final double advanceWidth;
    private final LineRendering rendering;
    private final boolean isHinted;
    // Filled on request, possibly by several threads that draw the same line.
    private final Map<ColorKey, ColorGlyph> colorGlyphs = new ConcurrentHashMap<>();

    /** Glyphs with the same ID can occur with and without their layers. */
    private record ColorKey(FontInstance instance, int glyphId, boolean isText) {}

    TextLine(
            ScaledFont font, Kerning kerning, List<Run> runs, List<LineGlyph> glyphs, double advanceWidth,
            LineRendering rendering) {
        this.font = font;
        this.kerning = kerning;
        this.runs = runs;
        this.glyphs = glyphs;
        this.advanceWidth = advanceWidth;
        this.rendering = rendering;
        isHinted = runs.stream().anyMatch(run -> run.hinting().filter(RunHinting::isHinted).isPresent());
    }

    /** Lays out a text without kerning, see {@link #layOut(ScaledFont, String, Kerning)}. */
    static TextLine layOut(ScaledFont font, String text) throws FontFormatException {
        return layOut(font, text, Kerning.NONE);
    }

    /**
     * Lays out a text with the kerning for the Latin script and its default language, see
     * {@link #layOut(ScaledFont, String, Kerning, String, String)}.
     */
    static TextLine layOut(ScaledFont font, String text, Kerning kerning) throws FontFormatException {
        return layOut(font, text, kerning, DEFAULT_SCRIPT, LayoutTable.DEFAULT_LANGUAGE);
    }

    /**
     * Lays out a text with the substitutions and kerning for the Latin script and its default language, see
     * {@link #layOut(ScaledFont, FontFallback, String, Kerning, Substitutions, String, String, Consumer)}.
     */
    static TextLine layOut(ScaledFont font, String text, Kerning kerning, Substitutions substitutions)
            throws FontFormatException {
        return layOut(font, FontFallback.NONE, text, kerning, substitutions);
    }

    /**
     * Lays out a text with the substitutions, kerning and positions of marks for the Latin script and its default
     * language, see {@link #layOut(ScaledFont, FontFallback, String, Kerning, Substitutions, MarkPositioning, String,
     * String, Consumer)}.
     */
    static TextLine layOut(
            ScaledFont font, String text, Kerning kerning, Substitutions substitutions, MarkPositioning marks)
            throws FontFormatException {
        return layOut(font, FontFallback.NONE, text, kerning, substitutions, marks,
                DEFAULT_SCRIPT, LayoutTable.DEFAULT_LANGUAGE, PairAdjustment.NO_TRACE);
    }

    /**
     * Lays out a text like {@link #layOut(ScaledFont, String, Kerning, Substitutions, MarkPositioning)}, but only reads
     * glyphs that are not in the cache. For fallback fonts and other options, see {@link #layOut(ScaledFont,
     * FontFallback, String, Kerning, Substitutions, MarkPositioning, String, String, Consumer, OutlineCache)}.
     */
    static TextLine layOut(
            ScaledFont font, String text, Kerning kerning, Substitutions substitutions, MarkPositioning marks,
            OutlineCache cache) throws FontFormatException {
        return layOut(font, FontFallback.NONE, text, kerning, substitutions, marks,
                DEFAULT_SCRIPT, LayoutTable.DEFAULT_LANGUAGE, PairAdjustment.NO_TRACE, cache);
    }

    /**
     * Lays out a text and reads the outlines of its glyphs. The text can be empty.
     *
     * <p>Every different glyph of a font that remains after substitutions is read once, no matter how often it occurs.
     * The line keeps these outlines, but the next layout reads them again unless an {@link OutlineCache} has them.
     *
     * <p>Line breaks and other control characters, including tabs, are not accepted. Split or expand them first.
     * Characters missing from the font and unpaired surrogates are shown as glyph 0 (.notdef). Variation selectors
     * never have a glyph of their own.
     *
     * @param script   OpenType tag of the script of the whole text, such as {@code "latn"}. It only selects the
     *                 features in {@code GPOS} and {@code GSUB}, and is not derived from the text.
     * @param language OpenType language system tag padded with spaces, such as {@code "DEU "}, or
     *                 {@link LayoutTable#DEFAULT_LANGUAGE}
     * @throws IllegalArgumentException if the text contains a control character, or a line or paragraph separator,
     *                                  if the line is too wide to be measured, or if a tag is not valid
     * @throws FontFormatException      if the text is not empty and the font has no usable horizontal metrics or no
     *                                  supported outlines, or if a glyph is malformed
     */
    static TextLine layOut(ScaledFont font, String text, Kerning kerning, String script, String language)
            throws FontFormatException {
        return layOut(font, text, kerning, script, language, PairAdjustment.NO_TRACE);
    }

    /**
     * Lays out a text like {@link #layOut(ScaledFont, String, Kerning, String, String)}, and explains the kerning.
     *
     * @param trace receives the pairs that the kerning comes from, including those with zero values. For each glyph,
     *              they add up to the kerning in {@link LineGlyph}, except that a legacy override replaces the
     *              earlier values of its pair, and that single adjustments of the {@code kern} feature are not
     *              reported. Neither are other features. Pairs in {@code GPOS} are reported lookup by lookup, and
     *              legacy ones from left to right. If the layout fails, some pairs may already have been reported.
     */
    static TextLine layOut(
            ScaledFont font, String text, Kerning kerning, String script, String language,
            Consumer<PairAdjustment> trace) throws FontFormatException {
        return layOut(font, FontFallback.NONE, text, kerning, script, language, trace);
    }

    /**
     * Lays out a text with fonts for missing characters and the kerning for the Latin script and its default language,
     * see {@link #layOut(ScaledFont, FontFallback, String, Kerning, String, String, Consumer)}.
     */
    static TextLine layOut(ScaledFont font, FontFallback fallback, String text, Kerning kerning)
            throws FontFormatException {
        return layOut(font, fallback, text, kerning, Substitutions.NONE);
    }

    /**
     * Lays out a text with fonts for missing characters and with the substitutions and kerning for the Latin script and
     * its default language, see
     * {@link #layOut(ScaledFont, FontFallback, String, Kerning, Substitutions, String, String, Consumer)}.
     */
    static TextLine layOut(
            ScaledFont font, FontFallback fallback, String text, Kerning kerning, Substitutions substitutions)
            throws FontFormatException {
        return layOut(font, fallback, text, kerning, substitutions,
                DEFAULT_SCRIPT, LayoutTable.DEFAULT_LANGUAGE, PairAdjustment.NO_TRACE);
    }

    /**
     * Lays out a text like {@link #layOut(ScaledFont, String, Kerning, String, String, Consumer)}, but takes characters
     * that the font does not have from others. Only characters that none of them has appear as glyph 0 (.notdef) of the
     * primary font. If a character is followed by a variation selector, the first font that supports the sequence is
     * preferred, see {@link FontFallback}. This also describes how to keep combining marks in the same font as their
     * base character. The text is checked for control characters before the fallback is used.
     *
     * <p>All fonts use the same script and language, but each one selects its own source for {@link Kerning#AUTO}.
     *
     * @param font     primary font, which also supplies the line metrics
     * @param fallback fonts to try for each character that is missing and each variation sequence that is not
     *                 supported, together with their {@linkplain FontFallback#instance instances}
     * @param trace    receives the pairs of one run after the other, with the indices of the glyphs in the whole line
     * @throws IllegalArgumentException also if the size is not suitable for a fallback font, see {@link ScaledFont}
     */
    static TextLine layOut(
            ScaledFont font, FontFallback fallback, String text, Kerning kerning, String script, String language,
            Consumer<PairAdjustment> trace) throws FontFormatException {
        return layOut(font, fallback, text, kerning, Substitutions.NONE, script, language, trace);
    }

    /**
     * Lays out a text like {@link #layOut(ScaledFont, FontFallback, String, Kerning, String, String, Consumer)}, and
     * optionally applies substitutions of the font.
     *
     * <p>They follow the selection of fonts and glyphs, including that of variation sequences, and precede kerning.
     * Every run is substituted on its own. The script and language apply to {@code GSUB} as well. Malformed or
     * excessive data in this table does not cause an error, but leaves the runs of its font unchanged.
     *
     * <p>The same features also adjust the result with {@code GPOS}, in addition to any kerning. They do so even if the
     * font has no substitutions for them, or if those exceed a limit, see {@link LineGlyph#positioning()}.
     *
     * @param trace receives the pairs with the indices of the glyphs after substitutions
     */
    static TextLine layOut(
            ScaledFont font, FontFallback fallback, String text, Kerning kerning, Substitutions substitutions,
            String script, String language, Consumer<PairAdjustment> trace) throws FontFormatException {
        return layOut(font, fallback, text, kerning, substitutions, MarkPositioning.NONE, script, language, trace);
    }

    /**
     * Lays out a text like
     * {@link #layOut(ScaledFont, FontFallback, String, Kerning, Substitutions, String, String, Consumer)}, and
     * optionally attaches marks to their base glyphs, and to each other.
     *
     * <p>This applies to the glyphs after substitutions. The base glyph of a mark is the closest one before it in the
     * same run that is not a mark itself. If the font has no anchors for both of them, the mark is not attached. Its
     * origin then stays at the pen position, which is behind the base glyph. An attached mark follows all horizontal
     * adjustments of its base glyph, but only those vertical ones that come before the attachment, as in HarfBuzz.
     *
     * <p>A ligature can have anchors for each of its components. A mark that was between its characters belongs to the
     * component that it followed, and a mark behind it to the last one, see {@link MarkAttachment.Component}. This also
     * applies to a ligature that is a single character in the text. If the font has anchors for the ligature as a base
     * glyph as well, the later lookup decides.
     *
     * <p>With {@link MarkPositioning#GPOS_STACKED}, a mark can also be attached to the mark before it, except for those
     * that the lookup skips. If the font has anchors for both kinds of attachments, the later lookup decides, which is
     * usually the one for marks. A mark follows the other one like a base glyph. If this one is not attached itself,
     * both stay behind the base glyph.
     *
     * <p>If the font has any usable anchors for marks, none of its marks has a width, and the legacy kerning skips them
     * so that it applies to the glyphs around them. In {@code GPOS}, the font itself decides this.
     *
     * @param trace receives no advances for marks without a width. If a mark is attached after a pair moved it, the
     *              placement from this pair no longer counts.
     * @throws IllegalArgumentException also if a mark is too far away from its pen position to be represented
     */
    static TextLine layOut(
            ScaledFont font, FontFallback fallback, String text, Kerning kerning, Substitutions substitutions,
            MarkPositioning marks, String script, String language, Consumer<PairAdjustment> trace)
            throws FontFormatException {
        return layOut(font, fallback, text, new LayoutSettings(kerning, substitutions, marks, script, language),
                trace, new LayoutPlanCache(0), Optional.empty());
    }

    /**
     * Lays out a text like {@link #layOut(ScaledFont, FontFallback, String, Kerning, Substitutions, MarkPositioning,
     * String, String, Consumer)}, but takes the outlines and unadjusted advance widths from a cache. The result is the
     * same, and so are all exceptions. Glyphs that are not in the cache are read and added, also if the layout fails
     * later because of another one.
     *
     * <p>Fonts, glyphs, kerning and positions are determined again for every line. Even if the cache cannot keep
     * anything, a line reads every different glyph only once.
     *
     * @param cache belongs to the caller. The line does not refer to it, and keeps its outlines after they are evicted.
     */
    static TextLine layOut(
            ScaledFont font, FontFallback fallback, String text, Kerning kerning, Substitutions substitutions,
            MarkPositioning marks, String script, String language, Consumer<PairAdjustment> trace, OutlineCache cache)
            throws FontFormatException {
        return layOut(font, fallback, text, new LayoutSettings(kerning, substitutions, marks, script, language),
                trace, new LayoutPlanCache(0), Optional.of(cache));
    }

    /**
     * Lays out a text without fallback fonts, see {@link #layOut(ScaledFont, FontFallback, String, LayoutSettings,
     * Consumer, LayoutPlanCache, Optional)}.
     */
    static TextLine layOut(
            ScaledFont font, String text, LayoutSettings settings, LayoutPlanCache plans,
            Optional<OutlineCache> outlines) throws FontFormatException {
        return layOut(font, FontFallback.NONE, text, settings, PairAdjustment.NO_TRACE, plans, outlines);
    }

    /**
     * Lays out a text like {@link #layOut(ScaledFont, FontFallback, String, Kerning, Substitutions, MarkPositioning,
     * String, String, Consumer)}, but takes the lookups in {@code GSUB} and {@code GPOS} from a cache. The result is the
     * same, and so are all exceptions, calls of the fallback and traces.
     *
     * <p>Only the lookups that a font needs are read and added. Fonts and glyphs are still selected for every line, and
     * the lookups are applied to them again. Even if the cache cannot keep anything, a line reads the lookups of each
     * face only once.
     *
     * @param plans    belongs to the caller. The line does not refer to it.
     * @param outlines has outlines and advance widths of earlier lines, if present. Both caches are independent.
     */
    static TextLine layOut(
            ScaledFont font, FontFallback fallback, String text, LayoutSettings settings,
            Consumer<PairAdjustment> trace, LayoutPlanCache plans, Optional<OutlineCache> outlines)
            throws FontFormatException {
        return layOut(font, fallback, SegmentedText.of(text), settings, trace, plans, outlines);
    }

    /**
     * Lays out a text of several segments without fallback fonts and caches, see {@link #layOut(ScaledFont,
     * FontFallback, SegmentedText, LayoutSettings, Consumer, LayoutPlanCache, Optional)}.
     */
    static TextLine layOut(ScaledFont font, SegmentedText text, LayoutSettings settings) throws FontFormatException {
        return layOut(font, FontFallback.NONE, text, settings, PairAdjustment.NO_TRACE, new LayoutPlanCache(0),
                Optional.empty());
    }

    /**
     * Lays out a text of several segments as one line. Every glyph has the {@linkplain LineGlyph#segmentIndex() index}
     * of its segment, and text indices are those of the {@linkplain SegmentedText#text() joined text}.
     *
     * <p>Boundaries only affect substitutions, which are applied as if every segment was alone, see
     * {@link GsubSubstitution}. If the font has nothing to combine or replace there, the line is the same as that of
     * the joined text. Fonts are selected for the joined text, and segments do not start a new {@link Run}. Kerning,
     * other positioning and marks do not take segments into account, so there is also kerning between two of them. The
     * same applies to {@linkplain LayoutSettings#letterSpacing() letter spacing}.
     */
    static TextLine layOut(
            ScaledFont font, FontFallback fallback, SegmentedText text, LayoutSettings settings,
            Consumer<PairAdjustment> trace, LayoutPlanCache plans, Optional<OutlineCache> outlines)
            throws FontFormatException {
        Objects.requireNonNull(fallback, "fallback");
        LayoutGlyphs glyphs = outlines.isPresent() ? new LayoutGlyphs(outlines.get()) : new LayoutGlyphs();
        List<ResolvedRun> resolvedRuns = ResolvedRun.resolve(font.instance(), fallback, text, settings, plans);
        return layOutResolved(font, text.text(), resolvedRuns, glyphs, settings, trace, plans);
    }

    /**
     * Lays out the exact runs that a caller has already resolved, without selecting or substituting glyphs again.
     *
     * @param requested the same as for the runs, which do not tell what was requested if a font has no substitutions
     */
    static TextLine layOutResolved(
            ScaledFont font, List<ResolvedRun> resolvedRuns, Kerning kerning, Substitutions requested,
            MarkPositioning marks, String script, String language, Consumer<PairAdjustment> trace)
            throws FontFormatException {
        // These runs can come from glyph IDs alone. Without spacing we need no source text.
        return layOutResolved(font, "", resolvedRuns, new LayoutGlyphs(),
                new LayoutSettings(kerning, requested, marks, script, language), trace, new LayoutPlanCache(0));
    }

    /**
     * Lays out the same line as the method above, without reading the glyphs again that the caller has already checked.
     *
     * @param text     original text for letter spacing, unused when spacing is zero
     * @param shared   glyphs of this line that are already known. The others are added.
     * @param settings the same as for the runs
     * @param plans    has lookups of earlier lines, and receives those that are missing
     */
    static TextLine layOutResolved(
            ScaledFont font, String text, List<ResolvedRun> resolvedRuns, LayoutGlyphs shared, LayoutSettings settings,
            Consumer<PairAdjustment> trace, LayoutPlanCache plans) throws FontFormatException {
        // The plans are requested only once for each instance, no matter how many runs it has or what the cache keeps.
        FontPositioning primary = FontPositioning.select(font, plans.plan(font.face(), settings));
        Map<FontInstance, FontPositioning> others = new HashMap<>();
        int glyphCount = 0;
        for (ResolvedRun resolved : resolvedRuns) {
            glyphCount += resolved.glyphs().size();
        }
        Run[] runs = new Run[resolvedRuns.size()];
        LineGlyph[] glyphs = new LineGlyph[glyphCount];
        int start = 0;
        double runX = 0;
        for (int runIndex = 0; runIndex < runs.length; runIndex++) {
            ResolvedRun resolved = resolvedRuns.get(runIndex);
            FontInstance instance = resolved.instance();
            FontPositioning source = instance == font.instance() ? primary : others.computeIfAbsent(
                    instance, _ -> FontPositioning.select(
                            new ScaledFont(instance, font.pixelsPerEm()), plans.plan(instance.face(), settings)));

            // GPOS can change either glyph of a pair, so resolve adjustments before assigning pen positions.
            int[] glyphIds = new int[resolved.glyphs().size()];
            for (int i = 0; i < glyphIds.length; i++) {
                glyphIds[i] = resolved.glyphs().get(i).glyphId();
            }
            MarkPositioning mode = source.marks();
            BitSet parts = mode == MarkPositioning.NONE ? new BitSet() : continuations(resolved.glyphs());
            List<LigaturePart> ligatureParts = mode == MarkPositioning.NONE
                    ? Collections.nCopies(glyphIds.length, LigaturePart.NONE) : ligatureParts(resolved.glyphs());
            BitSet unkerned = settings.excludesDigits() && source.kerning() != Kerning.NONE
                    ? digits(resolved.glyphs()) : NO_EXCLUSIONS;
            GposPositioning.Adjustments adjustments = source.adjustments(
                    glyphIds, parts, ligatureParts, unkerned, shift(trace, start));
            Run run = new Run(source.font(), resolved.substitutions(), source.kerning(),
                    start, start + glyphIds.length, runX, resolved.substitutionLimitReached(),
                    source.gpos().map(GposPositioning::features).orElse(Set.of()), adjustments.effectiveFeatures(),
                    mode);
            runs[runIndex] = run;
            long x = 0;
            for (int i = 0; i < glyphIds.length; i++) {
                LayoutGlyphs.Entry entry = shared.get(instance, glyphIds[i]);
                int advanceWidth = entry.advanceWidth();
                ValueRecord positioning = adjustments.positioning()[i];
                ValueRecord kern = adjustments.kerning()[i];
                SubstitutedGlyph substituted = resolved.glyphs().get(i);
                int xPlacement = kern.xPlacement() + positioning.xPlacement();
                int yPlacement = kern.yPlacement() + positioning.yPlacement();
                Optional<MarkAttachment> attachment = Optional.empty();
                if (adjustments.attachments()[i] != null) {
                    // The other glyph comes first, so all of its adjustments and attachments are already known.
                    MarkAttachment attached = attach(adjustments.attachments()[i], glyphs, start, x);
                    attachment = Optional.of(attached);
                    xPlacement = checkedPlacement((long) xPlacement + attached.xPlacement());
                    yPlacement = checkedPlacement((long) yPlacement + attached.yPlacement());
                }
                glyphs[start + i] = new LineGlyph(
                        run, substituted.characters(), substituted.isExpanded(), glyphIds[i], entry.outline(), x,
                        advanceWidth, kern.xAdvance(), xPlacement, yPlacement, positioning, adjustments.marks().get(i),
                        attachment, Optional.empty(), LetterSpacing.NONE);
                x += glyphs[start + i].advance();
            }
            start += glyphIds.length;
            runX += run.font().scale() * x;
        }
        LetterSpacing.apply(text, glyphs, settings.letterSpacing());
        List<LineGlyph> spaced = List.of(glyphs);
        double width = runX + LetterSpacing.total(spaced);
        if (!Double.isFinite(width)) {
            throw new IllegalArgumentException("Cannot represent the width of the line");
        }
        return new TextLine(font, primary.kerning(), List.of(runs), spaced, width, LineRendering.DEFAULT);
    }

    /** Converts the indices of a run to those of the line. */
    private static Consumer<PairAdjustment> shift(Consumer<PairAdjustment> trace, int start) {
        return start == 0 || trace == PairAdjustment.NO_TRACE ? trace : pair -> trace.accept(pair.shift(start));
    }

    private static List<LigaturePart> ligatureParts(List<SubstitutedGlyph> glyphs) {
        for (SubstitutedGlyph glyph : glyphs) {
            if (!glyph.ligaturePart().equals(LigaturePart.NONE)) {
                return glyphs.stream().map(SubstitutedGlyph::ligaturePart).toList();
            }
        }
        return Collections.nCopies(glyphs.size(), LigaturePart.NONE); // the usual case
    }

    /**
     * Finds the glyphs that come from the same character as the one before them, because it was expanded. The parts of
     * an expanded ligature do not count, because a mark can belong to any of its characters. HarfBuzz does the same.
     */
    private static BitSet continuations(List<SubstitutedGlyph> glyphs) {
        BitSet continuations = new BitSet();
        for (int i = 1; i < glyphs.size(); i++) {
            SubstitutedGlyph glyph = glyphs.get(i);
            continuations.set(i, glyph.isExpanded() && glyph.characters().size() == 1
                    && glyph.characters().equals(glyphs.get(i - 1).characters()));
        }
        return continuations;
    }

    /**
     * Finds the glyphs that stand for any decimal digit, no matter which glyph the font has for it or whether the glyph
     * stands for other characters as well.
     */
    private static BitSet digits(List<SubstitutedGlyph> glyphs) {
        BitSet digits = NO_EXCLUSIONS;
        for (int i = 0; i < glyphs.size(); i++) {
            for (ResolvedGlyph character : glyphs.get(i).characters()) {
                if (Character.isDigit(character.codePoint())) {
                    if (digits == NO_EXCLUSIONS) {
                        digits = new BitSet(glyphs.size());
                    }
                    digits.set(i);
                    break;
                }
            }
        }
        return digits;
    }

    /**
     * Moves the anchor of a mark to that of its base glyph, or of the mark that it is attached to.
     *
     * @param glyphs all glyphs of the line before the mark
     * @param start  index of the first glyph of the run
     * @param x      pen position of the mark
     */
    private static MarkAttachment attach(
            GposPositioning.Attachment attachment, LineGlyph[] glyphs, int start, long x) {
        LineGlyph base = glyphs[start + attachment.base()];
        MarkAttachment.Anchors anchors = attachment.anchors();
        return new MarkAttachment(start + attachment.base(), anchors,
                checkedPlacement(base.originX() + anchors.xOffset() - x),
                checkedPlacement(attachment.yPlacement()));
    }

    /** Only malicious fonts can exceed the range, with extreme advances or by long chains of attached glyphs. */
    private static int checkedPlacement(long placement) {
        if (placement != (int) placement) {
            throw new IllegalArgumentException("Cannot represent the position of a mark");
        }
        return (int) placement;
    }

    /**
     * Kerning and other positioning selected for one font of the line.
     *
     * @param kerning source that is used, never {@link Kerning#AUTO}
     * @param gpos    lookups of the {@link LayoutPlan} with their values in the instance
     */
    private record FontPositioning(ScaledFont font, Kerning kerning, Optional<GposPositioning> gpos) {

        static FontPositioning select(ScaledFont font, LayoutPlan plan) {
            LayoutPlan.Positioning positioning = plan.positioning();
            return new FontPositioning(font, positioning.kerning(), font.instance().vary(positioning.gpos()));
        }

        MarkPositioning marks() {
            if (gpos.isEmpty() || !gpos.get().attachesMarks()) {
                return MarkPositioning.NONE;
            }
            return gpos.get().stacksMarks() ? MarkPositioning.GPOS_STACKED : MarkPositioning.GPOS;
        }

        /**
         * Returns the adjustments of a run, which are all zero if there is nothing to apply.
         *
         * @param unkerned glyphs that no pair of the kerning can contain or cross
         */
        GposPositioning.Adjustments adjustments(
                int[] glyphIds, BitSet continuations, List<LigaturePart> ligatureParts, BitSet unkerned,
                Consumer<PairAdjustment> trace) throws FontFormatException {
            GposPositioning.Adjustments adjustments = gpos.isPresent()
                    ? gpos.get().adjustments(glyphIds, continuations, ligatureParts, unkerned, trace)
                    : GposPositioning.Adjustments.none(glyphIds.length);
            if (kerning == Kerning.LEGACY) {
                addLegacyKerning(font.face(), glyphIds, unkerned, adjustments, trace);
            }
            return adjustments;
        }
    }

    /**
     * Marks without a width do not separate the glyphs around them. The table cannot tell whether to skip them.
     *
     * @param unkerned    glyphs that no pair can contain or cross, even if they are marks without a width
     * @param adjustments receives the values as kerning, which is zero without that of {@code GPOS}
     */
    private static void addLegacyKerning(
            FontFace face, int[] glyphIds, BitSet unkerned, GposPositioning.Adjustments adjustments,
            Consumer<PairAdjustment> trace) {
        BitSet marks = adjustments.marks();
        int barrier = unkerned.nextSetBit(0);
        int next;
        for (int i = marks.nextClearBit(0); i < glyphIds.length; i = next) {
            next = marks.nextClearBit(i + 1);
            if (barrier >= 0 && barrier < i) {
                barrier = unkerned.nextSetBit(i);
            }
            if (next < glyphIds.length && (barrier < 0 || barrier > next)) {
                int left = i;
                int right = next;
                int kerning = trace == PairAdjustment.NO_TRACE
                        ? face.legacyKerning(glyphIds[left], glyphIds[right])
                        : face.legacyKerning(glyphIds[left], glyphIds[right], (source, value) -> trace.accept(
                                new PairAdjustment(left, right, new ValueRecord(0, 0, value), Optional.empty(), source)));
                if (kerning != 0) {
                    adjustments.kerning()[left] = new ValueRecord(0, 0, kerning);
                }
            }
        }
    }

    /**
     * Returns the same line with hinted glyphs. Characters, glyphs, substitutions, kerning and attachments are those of
     * this one, and nothing is laid out again. In every run whose font can be hinted:
     *
     * <ul>
     * <li>Glyphs have the outline and the advance width after their instructions, see {@link HintedSize#glyph}.
     * <li>Kerning and each other adjustment is rounded to whole pixels on its own, so the pen always moves by whole
     *     pixels. Small ones can disappear. A mark keeps its rounded distance to the glyph that it is attached to.
     * <li>If a glyph cannot be hinted, only this one has the outline of the font. It has a rounded advance width and is
     *     at a whole pixel as well, see {@link GridFit#problem}.
     * <li>Glyphs are always drawn at whole pixels, regardless of any {@link GlyphPositioning}.
     * <li>{@link LetterSpacing} keeps its fraction. All of it before a glyph is added up before the glyph is moved to a
     *     whole pixel, so single gaps can differ by a pixel, but the line has the requested spacing on average.
     * </ul>
     *
     * <p>All other runs stay as they are. This applies to fonts with CFF outlines, to variable fonts that are not at
     * their default coordinates, to sizes with a fraction, and if {@code fpgm} or {@code prep} fails, see
     * {@link Run#hinting}. They only move if a hinted run before them has another width, and their baseline is rounded
     * like that of the others. A line without any hinted run looks the same as this one.
     *
     * <p>Color layers are not hinted either. As without hinting, they do not affect the layout, so their glyphs have
     * the same advance width and place as if they were drawn without colors.
     *
     * @param cache belongs to the caller. The line does not refer to it, and each program runs at most once for the
     *              line even if the cache cannot keep anything.
     */
    TextLine hinted(HintCache cache) {
        return new LineHinter(this, cache).hint();
    }

    /** Returns the same line, but the methods without a positioning and a rasterizer use these ones. */
    TextLine with(LineRendering rendering) {
        return rendering.equals(this.rendering) ? this
                : new TextLine(font, kerning, runs, glyphs, advanceWidth, rendering);
    }

    /** Returns what the public methods for drawing use. A {@link #hinted} line has the same. */
    LineRendering rendering() {
        return rendering;
    }

    /** Tells whether at least one run is hinted, so that all runs share a baseline at a whole pixel. */
    boolean isHinted() {
        return isHinted;
    }

    /** Returns the baseline that glyphs are drawn at, before the positioning of those that are not hinted. */
    double drawnBaseline(double baselineY) {
        return isHinted ? WHOLE_PIXELS.resolve(0, baselineY).baselineY() : baselineY;
    }

    /**
     * Decides where a glyph is drawn.
     *
     * @param baseline    result of {@link #drawnBaseline}
     * @param positioning only for glyphs in runs that are not hinted
     */
    GlyphPosition resolve(LineGlyph glyph, double x, double baseline, GlyphPositioning positioning) {
        if (glyph.fit().isEmpty()) {
            return positioning.resolve(glyph.canvasX(x), glyph.canvasY(baseline));
        }
        // Only the start of the run and the letter spacing have fractions. Rounding their sum keeps the distances exact
        // between glyphs without a gap, such as a letter and its marks, and does not accumulate errors along the line.
        GlyphPosition start = WHOLE_PIXELS.resolve(x + (glyph.run().x() + glyph.spacing().before()), baseline);
        long originX = start.x() + glyph.fit().get().originX();
        long originY = start.baselineY() - glyph.fit().get().originY();
        return WHOLE_PIXELS.resolve(originX, originY);
    }

    /**
     * Returns where a glyph would be drawn if a kerning pair did not move it, for explaining the pair.
     *
     * @param advance adjustment by the pair of the advance before the glyph
     * @param value   adjustment by the pair of the glyph itself, of which only the placement matters
     * @throws IllegalArgumentException if this is out of range
     */
    GlyphPosition positionWithout(
            LineGlyph glyph, int advance, ValueRecord value, double x, double baselineY,
            GlyphPositioning positioning) {
        // In a hinted run, all of them were rounded on their own. Otherwise, only the sum is scaled.
        Optional<GridFit> moved = glyph.fit().map(fit -> new GridFit(
                fit.x(), fit.advanceWidth(), fit.kerning(), fit.positioning(),
                fit.originX() - (long) (glyph.toPixels(advance) + glyph.toPixels(value.xPlacement())),
                fit.originY() - (long) glyph.toPixels(value.yPlacement()), fit.hinted(), fit.problem()));
        LineGlyph original = new LineGlyph(glyph.run(), glyph.characters(), glyph.isExpanded(), glyph.glyphId(),
                glyph.outline(), glyph.x() - advance, glyph.advanceWidth(), glyph.kerning(),
                glyph.xPlacement() - value.xPlacement(), glyph.yPlacement() - value.yPlacement(), glyph.positioning(),
                glyph.isZeroWidthMark(), glyph.attachment(), moved, glyph.spacing());
        return resolve(original, x, drawnBaseline(baselineY), positioning);
    }

    /** {@return the primary font, which the line was created with} Glyphs can also come from fallback fonts. */
    public ScaledFont font() {
        return font;
    }

    /**
     * Returns the source of the kerning that was used for the primary font, which is never {@link Kerning#AUTO}. If the
     * font has nothing usable in the requested source, it is {@link Kerning#NONE}. It does not depend on the text, so
     * it does not tell whether anything was adjusted. Runs in other fonts have their own, see {@link Run#kerning()}.
     */
    Kerning kerning() {
        return kerning;
    }

    /** Returns the runs in the order of the text, which contain every glyph once. The list is unmodifiable. */
    List<Run> runs() {
        return runs;
    }

    /** Returns the glyphs in the order of the text, including those that draw nothing. The list is unmodifiable. */
    List<LineGlyph> glyphs() {
        return glyphs;
    }

    /**
     * Returns the same as {@link LineGlyph#colorGlyph()}, but always the same object for all occurrences of a glyph.
     * It remembers that its layers are usable, so that they do not have to be read again for a cached draw.
     *
     * @param glyph one of the {@link #glyphs()}
     */
    ColorGlyph colorGlyph(LineGlyph glyph) {
        return colorGlyphs.computeIfAbsent(
                new ColorKey(glyph.font().instance(), glyph.glyphId(), glyph.isText()), _ -> glyph.colorGlyph());
    }

    /**
     * {@return the width in pixels for layout, which is the distance from the start of the line to where text after it
     * would start} This is the sum of all advance widths, kerning, other adjustments and letter spacing, not rounded.
     * Combining marks that are attached to letters take up no space. Everything but the letter spacing is in whole
     * pixels for fonts that are {@linkplain TextOptions#withHinting hinted}.
     *
     * <p>It does not depend on where the line is placed. Glyphs can extend beyond it on both sides, see
     * {@link PlacedTextLine#bounds()}. Extreme adjustments can make it negative.
     */
    public double advanceWidth() {
        return advanceWidth;
    }

    /**
     * Places the line on a canvas with y pointing down. Glyphs are drawn at the nearest positions that
     * {@link TextOptions#withSubpixelSteps} allows, or at whole pixels if their font is hinted, and always at a
     * whole-pixel baseline.
     *
     * @param x         horizontal position of the start of the line in pixels, not necessarily whole
     * @param baselineY vertical position of the baseline in pixels, not necessarily whole
     * @return the line positioned for measurement or drawing
     * @throws IllegalArgumentException if the start of the line or any glyph is more than 2<sup>30</sup> pixels away
     *                                  from 0 on either axis
     */
    public PlacedTextLine place(double x, double baselineY) {
        return place(x, baselineY, rendering.positioning());
    }

    /**
     * Draws the line into a new transparent image, with the start of the text at x = 0 and its baseline at y = 0. The
     * image covers {@link PlacedTextLine#bounds()} extended to whole pixels, so nothing is cut off.
     *
     * <p>An empty line has an image without width, but with the height of a line. Spaces give a transparent image.
     *
     * @param argb color of the text as {@code 0xAARRGGBB}, so an opaque one needs {@code 0xFF} in the highest byte.
     *             Glyphs with colors of their own keep them.
     * @return a new image including spaces and overhangs
     * @throws FontFormatException      if a color glyph is malformed or too complex
     * @throws IllegalArgumentException if a glyph is larger than 8192 pixels on either axis, or if the image would have
     *                                  more than 2<sup>26</sup> pixels
     */
    public ColorImage toImage(int argb) throws FontFormatException {
        PlacedTextLine placed = place(0, 0);
        ColorImage image = ColorImage.covering(placed.bounds());
        placed.drawTo(image, argb);
        return image;
    }

    /**
     * Passes on what {@link PlacedTextLine#drawTo(ColorImage, int)} would draw at the same place, but leaves the pixels
     * to the target. Nothing is rasterized here. The target receives the key, place and color of every mask, and
     * decides when and on which thread to create the missing ones, for example to put them into a texture.
     *
     * {@snippet :
     * line.drawDeferred(x, baselineY, glyph -> {
     *     for (DeferredLayer layer : glyph.layers()) {
     *         CoverageMask mask = masks.computeIfAbsent(layer.key(), _ -> layer.request().rasterize());
     *         draw(mask, layer.x() + mask.left(), layer.y() + mask.top(), layer.color(textColor));
     *     }
     * });
     * }
     *
     * <p>Glyphs come in the order of the text, and can overlap. They include those that draw nothing, such as spaces,
     * because this only shows when they are rasterized. The places of glyphs do not depend on any mask, so if one of
     * them is not ready, skip it and draw the others.
     *
     * <p>If this fails, the target has already received the glyphs before the problem, but never a part of a glyph.
     * After a successful {@link PlacedTextLine#colorInkBounds()} for this line, no color glyph is malformed. Exceptions
     * of the target are passed on.
     *
     * @param x         horizontal position of the start of the line in pixels, not necessarily whole
     * @param baselineY vertical position of the baseline in pixels, pointing down and not necessarily whole
     * @param target    receives one glyph after the other on the current thread, and must not keep them
     * @throws FontFormatException      if a color glyph is malformed or too complex
     * @throws IllegalArgumentException if the start of the line or a glyph is more than 2<sup>30</sup> pixels away from
     *                                  0 on either axis
     */
    public void drawDeferred(double x, double baselineY, Consumer<DeferredGlyph> target) throws FontFormatException {
        Objects.requireNonNull(target, "target"); // also for a line without glyphs
        drawDeferred(x, baselineY, rendering.positioning(), rendering.rasterizer(), rendering.colors(),
                (glyph, layers) -> target.accept(new DeferredGlyph(glyph, layers)));
    }

    /**
     * Places the line on a canvas with another positioning than {@link #place(double, double)}.
     *
     * @param x         horizontal position of the start of the line in pixels, not necessarily whole
     * @param baselineY vertical position of the baseline in pixels, pointing down and not necessarily whole
     * @throws IllegalArgumentException if the start of the line or any glyph origin is more than
     *                                  {@link Rasterizer#MAX_DISTANCE} away from 0 on either axis
     */
    PlacedTextLine place(double x, double baselineY, GlyphPositioning positioning) {
        return PlacedTextLine.create(this, x, baselineY, positioning);
    }

    /**
     * Draws the line in one color with masks from a cache, without placing it first. The masks, their places and their
     * order are the same as for {@link #place} followed by {@link PlacedTextLine#draw(Rasterizer, GlyphCache,
     * BiConsumer)}. Use this for a line that moves with every draw, and {@link #place} to measure it on the canvas, to
     * draw it several times at the same place, or if the target needs the positions of the glyphs.
     *
     * <p>Every glyph is positioned, taken from the cache and passed to the target before the next one. If any of these
     * steps fails, the exception is passed on, and the target has already received the glyphs before it. This includes
     * a glyph that is out of range, which {@link #place} finds before anything is drawn. Only the start of the line is
     * checked in advance, also if the line is empty.
     *
     * @param x           horizontal position of the start of the line in pixels, not necessarily whole
     * @param baselineY   vertical position of the baseline in pixels, pointing down and not necessarily whole
     * @param positioning called once for each glyph in the order of the text, including those that draw nothing, except
     *                    for {@linkplain #hinted hinted} runs
     * @param rasterizer  only renders masks that the cache does not have
     * @param target      receives each glyph together with its entry and the place where it belongs
     * @throws IllegalArgumentException if the start of the line or a glyph origin is more than
     *                                  {@link Rasterizer#MAX_DISTANCE} away from 0 on either axis, or if the rasterizer
     *                                  rejects a glyph
     */
    <T> void draw(double x, double baselineY, GlyphPositioning positioning, Rasterizer rasterizer, GlyphCache<T> cache,
            BiConsumer<LineGlyph, CachedMask<T>> target) {
        GlyphPosition.checkRange(x, baselineY); // also for a line without glyphs
        double baseline = drawnBaseline(baselineY);
        for (LineGlyph glyph : glyphs) {
            GlyphPosition position = resolve(glyph, x, baseline, positioning);
            CachedMask<T> mask = glyph.cachedMask(position, rasterizer, cache);
            if (mask != null) {
                target.accept(glyph, mask);
            }
        }
    }

    /**
     * Draws the line in color with masks from a cache, without placing it first. The layers, their places, colors and
     * order are the same as for {@link #place} followed by {@link PlacedTextLine#draw(Rasterizer, GlyphColors,
     * GlyphCache, BiConsumer)}, which also describes when layers are read.
     *
     * <p>Glyphs are positioned and drawn one at a time as in {@link #draw(double, double, GlyphPositioning, Rasterizer,
     * GlyphCache, BiConsumer)}, so the target can have received some of them, and also some layers of the last one, if
     * this fails.
     *
     * @param target receives each layer together with its glyph, its place and its color
     * @throws FontFormatException      if a layer is malformed, or if a glyph is too complex, see {@link ColorGlyph}
     * @throws IllegalArgumentException if the start of the line or a glyph origin is out of range, if the rasterizer
     *                                  rejects a layer, or if a selected palette does not exist
     */
    <T> void draw(double x, double baselineY, GlyphPositioning positioning, Rasterizer rasterizer, GlyphColors colors,
            GlyphCache<T> cache, BiConsumer<LineGlyph, CachedLayer<T>> target) throws FontFormatException {
        GlyphPosition.checkRange(x, baselineY); // also for a line without glyphs
        double baseline = drawnBaseline(baselineY);
        for (LineGlyph glyph : glyphs) {
            GlyphPosition position = resolve(glyph, x, baseline, positioning);
            draw(glyph, position, rasterizer, colors, cache, layer -> target.accept(glyph, layer));
        }
    }

    /** Draws one glyph of the line in color. Only a glyph without color layers can be hinted. */
    <T> void draw(LineGlyph glyph, GlyphPosition position, Rasterizer rasterizer, GlyphColors colors,
            GlyphCache<T> cache, Consumer<CachedLayer<T>> target) throws FontFormatException {
        ColorGlyph color = colorGlyph(glyph);
        if (color.isColored() || glyph.hinted().isEmpty()) {
            color.draw(rasterizer, glyph.font().scale(), position, colors, cache, target);
            return;
        }
        CachedMask<T> mask = glyph.cachedMask(position, rasterizer, cache);
        if (mask != null) {
            ColorLayer layer = color.layers().getFirst();
            target.accept(new CachedLayer<>(layer, mask, color.color(layer, colors)));
        }
    }

    /**
     * Passes on what {@link #draw(double, double, GlyphPositioning, Rasterizer, GlyphCache, BiConsumer)} would draw,
     * but leaves the masks to the target, which can have them rasterized on another thread. Nothing is rasterized here,
     * and glyphs whose masks are not ready can be skipped without any effect on the places of the others.
     *
     * <p>Keys, places and their order are the same. The target also receives glyphs without any pixels, because this
     * only shows when they are rasterized. All problems other than those of the rasterizer occur in the same way.
     *
     * @param rasterizer has to be suitable for several threads if requests are passed on to others
     * @param target     receives each glyph together with its key and the place where it belongs
     * @throws IllegalArgumentException if the start of the line or a glyph origin is more than
     *                                  {@link Rasterizer#MAX_DISTANCE} away from 0 on either axis
     */
    void drawDeferred(double x, double baselineY, GlyphPositioning positioning, Rasterizer rasterizer,
            BiConsumer<LineGlyph, DeferredMask> target) {
        GlyphPosition.checkRange(x, baselineY); // also for a line without glyphs
        double baseline = drawnBaseline(baselineY);
        for (LineGlyph glyph : glyphs) {
            target.accept(glyph, glyph.deferredMask(resolve(glyph, x, baseline, positioning), rasterizer));
        }
    }

    /**
     * Passes on what {@link #draw(double, double, GlyphPositioning, Rasterizer, GlyphColors, GlyphCache, BiConsumer)}
     * would draw, but leaves the masks to the target like {@link #drawDeferred(double, double, GlyphPositioning,
     * Rasterizer, BiConsumer)}.
     *
     * <p>The target receives all layers of a glyph at once, so it can wait until all of them are ready. If one of them
     * is malformed, it does not receive any. As for a cached draw, the first one of a line reads the layers of every
     * different glyph to find this out, and further ones only read those that are requested.
     *
     * @param target receives each glyph together with its layers from bottom to top, of which there is at least one.
     *               The list is unmodifiable.
     * @throws FontFormatException      if a layer is malformed, or if a glyph is too complex, see {@link ColorGlyph}
     * @throws IllegalArgumentException if the start of the line or a glyph origin is out of range, or if a selected
     *                                  palette does not exist
     */
    void drawDeferred(double x, double baselineY, GlyphPositioning positioning, Rasterizer rasterizer,
            GlyphColors colors, BiConsumer<LineGlyph, List<DeferredLayer>> target) throws FontFormatException {
        GlyphPosition.checkRange(x, baselineY); // also for a line without glyphs
        double baseline = drawnBaseline(baselineY);
        for (LineGlyph glyph : glyphs) {
            GlyphPosition position = resolve(glyph, x, baseline, positioning);
            target.accept(glyph, deferredLayers(glyph, position, rasterizer, colors));
        }
    }

    /** Returns the layers of one glyph of the line. Only a glyph without color layers can be hinted. */
    List<DeferredLayer> deferredLayers(
            LineGlyph glyph, GlyphPosition position, Rasterizer rasterizer, GlyphColors colors)
            throws FontFormatException {
        ColorGlyph color = colorGlyph(glyph);
        if (color.isColored()) {
            return color.defer(rasterizer, glyph.font().scale(), position, colors);
        }
        ColorLayer layer = color.layers().getFirst();
        return List.of(new DeferredLayer(
                layer, glyph.deferredMask(position, rasterizer), color.color(layer, colors)));
    }
}
