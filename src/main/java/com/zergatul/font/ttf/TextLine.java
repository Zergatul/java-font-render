package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * A single line of text laid out from left to right, not yet placed on a canvas.
 *
 * <p>Every character becomes one glyph at first, in the order of the text. A variation selector after it can only
 * change which glyph this is, see {@link ResolvedGlyph}. If {@link Substitutions} are enabled, the font can then
 * replace glyphs, combine several of them into a ligature, or expand one into several. Each glyph starts where the
 * advance width of the previous one ends, moved by kerning if it is enabled. There is no complete shaping or
 * bidirectional reordering, so scripts that need them are not displayed properly. Combining marks and invisible format
 * characters are treated like any others. They also separate the glyphs around them for substitutions and kerning,
 * except where a lookup of the font skips them.
 *
 * <p>Characters that the primary font does not have can come from other fonts, see {@link FontFallback}. These have the
 * same size in pixels per em and share the baseline. Consecutive glyphs of the same font form a {@link Run}. Every run
 * is substituted and kerned on its own, so there are neither ligatures nor kerning between different fonts.
 *
 * <p>Within a run, the pen is tracked in whole font units, which are scaled only once for each position. Neither
 * rounding errors nor positioning on the pixel grid accumulate along it.
 */
final class TextLine {

    /**
     * Consecutive glyphs of the same font. A line in a single font has one run, or none if it is empty.
     *
     * @param font          the primary font of the line or one from its fallback, at the same size in pixels per em
     * @param substitutions the ones that were applied, whether they changed anything or not. If the font has nothing
     *                      usable, or if applying them would take too long, this is {@link Substitutions#NONE}.
     *                      Some of the features can still be missing, see {@link GsubSubstitution#features()}.
     * @param kerning       source of the kerning that was used. It depends only on the font, see
     *                      {@link TextLine#kerning()}.
     * @param start         index of the first glyph in the line, after substitutions
     * @param end           index after the last glyph
     * @param x             distance in pixels from the start of the line to the start of the run, not rounded
     * @param substitutionLimitReached whether the run was left unchanged because substitutions exceeded a limit, see
     *                      {@link GsubSubstitution}
     */
    record Run(ScaledFont font, Substitutions substitutions, Kerning kerning, int start, int end, double x,
               boolean substitutionLimitReached) {

        /** Creates a run without substitutions. */
        Run(ScaledFont font, Kerning kerning, int start, int end, double x) {
            this(font, Substitutions.NONE, kerning, start, end, x, false);
        }
    }

    /**
     * One glyph of the line in units of its own font.
     *
     * @param run          run that the glyph belongs to
     * @param characters   characters that the glyph stands for, see {@link SubstitutedGlyph}. There is exactly one
     *                     unless the glyph is a ligature, or comes from one.
     * @param isExpanded   whether other glyphs of the line stand for any of these characters as well
     * @param glyphId      glyph after substitutions, or 0 (.notdef) of the primary font if no font has the character
     * @param outline      outline relative to the glyph origin, which already includes the left side bearing
     * @param x            distance from the start of the run to the pen position of the glyph, negative if kerning
     *                     moves it there
     * @param advanceWidth advance width from the font without any adjustments, can be 0
     * @param kerning      adjustment of the distance to the next pen position, negative if the glyphs move closer
     *                     together. For the last glyph of a run, it can only differ from 0 if it comes from
     *                     {@code GPOS}.
     * @param xPlacement   distance from the pen position to the glyph origin, positive to the right. It does not affect
     *                     other glyphs. Only {@code GPOS} can make it differ from 0.
     * @param yPlacement   distance from the baseline to the glyph origin, positive up, otherwise like xPlacement
     */
    record LineGlyph(
            Run run, List<ResolvedGlyph> characters, boolean isExpanded, int glyphId, GlyphOutline outline,
            long x, int advanceWidth, int kerning, int xPlacement, int yPlacement) {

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

        /** Returns the distance to the next pen position or the end of the run. Kerning can make it negative. */
        long advance() {
            return (long) advanceWidth + kerning;
        }

        /** Returns the distance from the start of the run to the origin that the outline is relative to. */
        long originX() {
            return x + xPlacement;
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
            FontFace face = font().face();
            return isText() ? face.textGlyph(glyphId, outline) : face.colorGlyph(glyphId, outline);
        }
    }

    /** Tag of the Latin script, whose kerning and substitutions apply unless another script is requested. */
    static final String DEFAULT_SCRIPT = "latn";

    private final ScaledFont font;
    private final Kerning kerning;
    private final List<Run> runs;
    private final List<LineGlyph> glyphs;
    private final double advanceWidth;

    private TextLine(
            ScaledFont font, Kerning kerning, List<Run> runs, List<LineGlyph> glyphs, double advanceWidth) {
        this.font = font;
        this.kerning = kerning;
        this.runs = runs;
        this.glyphs = glyphs;
        this.advanceWidth = advanceWidth;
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
     * Lays out a text and reads the outlines of its glyphs. The text can be empty.
     *
     * <p>Line breaks and other control characters, including tabs, are not accepted. Split or expand them first.
     * Characters missing from the font and unpaired surrogates are shown as glyph 0 (.notdef). Variation selectors
     * never have a glyph of their own.
     *
     * @param script   OpenType tag of the script of the whole text, such as {@code "latn"}. It only selects the
     *                 kerning in {@code GPOS}, and is not derived from the text.
     * @param language OpenType language system tag padded with spaces, such as {@code "DEU "}, or
     *                 {@link LayoutTable#DEFAULT_LANGUAGE}
     * @throws IllegalArgumentException if the text contains a control character, or a line or paragraph separator,
     *                                  if the line is too wide to be measured, or if a tag is not valid
     * @throws FontFormatException      if the text is not empty and the font has no usable horizontal metrics or no
     *                                  supported outlines, or if a glyph is malformed
     */
    static TextLine layOut(ScaledFont font, String text, Kerning kerning, String script, String language)
            throws FontFormatException {
        return layOut(font, text, kerning, script, language, _ -> {});
    }

    /**
     * Lays out a text like {@link #layOut(ScaledFont, String, Kerning, String, String)}, and explains the kerning.
     *
     * @param trace receives the pairs that the kerning comes from, including those with zero values. For each glyph,
     *              they add up to the adjustments in {@link LineGlyph}, except that a legacy override replaces the
     *              earlier values of its pair. Pairs in {@code GPOS} are reported lookup by lookup, and legacy ones
     *              from left to right. If the layout fails, some pairs may already have been reported.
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
                DEFAULT_SCRIPT, LayoutTable.DEFAULT_LANGUAGE, _ -> {});
    }

    /**
     * Lays out a text like {@link #layOut(ScaledFont, String, Kerning, String, String, Consumer)}, but takes characters
     * that the font does not have from others. Only characters that none of them has appear as glyph 0 (.notdef) of the
     * primary font. If a character is followed by a variation selector, the first font that supports the sequence is
     * preferred, see {@link FontFallback}. The text is checked for control characters before the fallback is used.
     *
     * <p>All fonts use the same script and language, but each one selects its own source for {@link Kerning#AUTO}.
     *
     * @param font     primary font, which also supplies the line metrics
     * @param fallback fonts to try for each character that is missing and each variation sequence that is not supported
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
     * @param trace receives the pairs with the indices of the glyphs after substitutions
     */
    static TextLine layOut(
            ScaledFont font, FontFallback fallback, String text, Kerning kerning, Substitutions substitutions,
            String script, String language, Consumer<PairAdjustment> trace) throws FontFormatException {
        Objects.requireNonNull(kerning, "kerning");
        Objects.requireNonNull(substitutions, "substitutions");
        Objects.requireNonNull(fallback, "fallback");
        LayoutTable.parseTag(script); // also if they are not needed
        LayoutTable.parseTag(language);
        List<ResolvedRun> resolvedRuns = ResolvedRun.resolve(
                font.face(), fallback, text, substitutions, script, language);
        return layOutResolved(font, resolvedRuns, kerning, script, language, trace);
    }

    /** Lays out the exact runs that a caller has already checked, without selecting or substituting glyphs again. */
    static TextLine layOutResolved(
            ScaledFont font, List<ResolvedRun> resolvedRuns, Kerning kerning, String script, String language,
            Consumer<PairAdjustment> trace) throws FontFormatException {
        // The kerning is read only once for each face, no matter how many runs it has.
        Map<FontFace, FontKerning> kerningByFace = new HashMap<>();
        FontKerning primary = FontKerning.select(font, kerning, script, language);
        kerningByFace.put(font.face(), primary);
        List<Run> runs = new ArrayList<>();
        List<LineGlyph> glyphs = new ArrayList<>();
        double runX = 0;
        for (ResolvedRun resolved : resolvedRuns) {
            FontFace face = resolved.face();
            int start = glyphs.size();
            FontKerning source = kerningByFace.computeIfAbsent(face, _ -> FontKerning.select(
                    new ScaledFont(face, font.pixelsPerEm()), kerning, script, language));
            Run run = new Run(source.font(), resolved.substitutions(), source.kerning(),
                    start, start + resolved.glyphs().size(), runX, resolved.substitutionLimitReached());
            runs.add(run);

            // GPOS can change either glyph of a pair, so resolve adjustments before assigning pen positions.
            int[] glyphIds = resolved.glyphs().stream().mapToInt(SubstitutedGlyph::glyphId).toArray();
            ValueRecord[] adjustments = source.adjustments(glyphIds,
                    start == 0 ? trace : pair -> trace.accept(pair.shift(run.start())));
            long x = 0;
            for (int i = 0; i < glyphIds.length; i++) {
                GlyphOutline outline = face.outline(glyphIds[i]);
                int advanceWidth = face.metrics(outline)
                        .orElseThrow(() -> new FontFormatException("Font has no usable horizontal metrics"))
                        .advanceWidth();
                ValueRecord value = adjustments == null ? ValueRecord.ZERO : adjustments[i];
                SubstitutedGlyph substituted = resolved.glyphs().get(i);
                LineGlyph glyph = new LineGlyph(
                        run, substituted.characters(), substituted.isExpanded(), glyphIds[i], outline,
                        x, advanceWidth, value.xAdvance(), value.xPlacement(), value.yPlacement());
                glyphs.add(glyph);
                x += glyph.advance();
            }
            runX += run.font().scale() * x;
        }
        if (!Double.isFinite(runX)) {
            throw new IllegalArgumentException("Cannot represent the width of the line");
        }
        return new TextLine(font, primary.kerning(), List.copyOf(runs), List.copyOf(glyphs), runX);
    }

    /**
     * Kerning selected for one font of the line.
     *
     * @param kerning source that is used, never {@link Kerning#AUTO}
     * @param gpos    only present if it is the source
     */
    private record FontKerning(ScaledFont font, Kerning kerning, Optional<GposKerning> gpos) {

        static FontKerning select(ScaledFont font, Kerning requested, String script, String language) {
            FontFace face = font.face();
            Optional<GposKerning> gpos = requested == Kerning.GPOS || requested == Kerning.AUTO
                    ? face.gposKerning(script, language)
                    : Optional.empty();
            boolean usesLegacy = gpos.isEmpty() && (requested == Kerning.LEGACY || requested == Kerning.AUTO)
                    && face.hasLegacyKerning();
            return new FontKerning(
                    font, gpos.isPresent() ? Kerning.GPOS : usesLegacy ? Kerning.LEGACY : Kerning.NONE, gpos);
        }

        /** Returns the adjustment of each glyph of a run, or null if there is no kerning. */
        ValueRecord[] adjustments(int[] glyphIds, Consumer<PairAdjustment> trace) throws FontFormatException {
            return switch (kerning) {
                case GPOS -> gpos.get().adjustments(glyphIds, trace);
                case LEGACY -> legacyAdjustments(font.face(), glyphIds, trace);
                default -> null;
            };
        }
    }

    private static ValueRecord[] legacyAdjustments(FontFace face, int[] glyphIds, Consumer<PairAdjustment> trace) {
        ValueRecord[] adjustments = new ValueRecord[glyphIds.length];
        Arrays.fill(adjustments, ValueRecord.ZERO);
        for (int i = 0; i + 1 < glyphIds.length; i++) {
            int left = i;
            int kerning = face.legacyKerning(glyphIds[i], glyphIds[i + 1], (source, value) -> trace.accept(
                    new PairAdjustment(left, left + 1, new ValueRecord(0, 0, value), Optional.empty(), source)));
            adjustments[i] = new ValueRecord(0, 0, kerning);
        }
        return adjustments;
    }

    /** Returns the primary font. Glyphs can come from others, see {@link LineGlyph#font()}. */
    ScaledFont font() {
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
     * Returns the sum of all advance widths and their kerning in pixels. It does not depend on where
     * the line is placed. Glyphs can extend beyond it on both sides. Extreme kerning can make it negative.
     */
    double advanceWidth() {
        return advanceWidth;
    }

    /**
     * Places the line on a canvas. The same line can be placed any number of times.
     *
     * @param x         horizontal position of the start of the line in pixels, not necessarily whole
     * @param baselineY vertical position of the baseline in pixels, pointing down and not necessarily whole
     * @throws IllegalArgumentException if the start of the line or any glyph origin is more than
     *                                  {@link Rasterizer#MAX_DISTANCE} away from 0 on either axis
     */
    PlacedTextLine place(double x, double baselineY, GlyphPositioning positioning) {
        return PlacedTextLine.create(this, x, baselineY, positioning);
    }
}
