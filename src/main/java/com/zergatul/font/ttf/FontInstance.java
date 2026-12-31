package com.zergatul.font.ttf;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A face with certain settings of its axes, such as a variable font at a weight of 600. It does not depend on a size.
 * Create a {@link ScaledFont} to use it for text, or select it for a fallback font with
 * {@link FallbackProvider#instance}.
 *
 * {@snippet :
 * FontInstance semiBold = face.instance(VariationSettings.DEFAULT.with("wght", 600));
 * ScaledFont font = new ScaledFont(semiBold, 32);
 * }
 *
 * <p>Instances come from {@link FontFace#instance(VariationSettings)} and {@link FontFace#namedInstance(int)}. Creating
 * one takes some effort, so keep it for all sizes and lines. They compare by identity. Two instances of the same face
 * with equal settings still look the same, and share {@linkplain GlyphKey masks} and the outlines in a
 * {@link LayoutCache}.
 *
 * <p>The outlines, advance widths, kerning and positions of marks follow the settings, as far as the font has data for
 * them. Characters, ligatures and the height of a line are the same in all instances of a face.
 *
 * <p>An instance is immutable, and several threads can use it at the same time. It keeps its face in memory, but the
 * face does not keep the instances that were created from it.
 */
public final class FontInstance {

    // An instance is a position in the design space of the face. Everything that does not depend on the glyph is
    // calculated once.

    private final FontFace face;
    private final NormalizedCoordinates coordinates;
    // At most one of them is present, and none if the outlines are those of the face itself.
    private final Optional<CharStringTable> charStrings;
    private final Optional<GvarMetrics> trueType;
    private final Optional<MetricVariations> metricVariations; // unless the metrics are those of the face itself
    private final GposVariations gposVariations;

    private FontInstance(FontFace face, NormalizedCoordinates coordinates, Optional<CharStringTable> charStrings,
                         Optional<GvarMetrics> trueType, Optional<MetricVariations> metricVariations,
                         GposVariations gposVariations) {
        this.face = face;
        this.coordinates = coordinates;
        this.charStrings = charStrings;
        this.trueType = trueType;
        this.metricVariations = metricVariations;
        this.gposVariations = gposVariations;
    }

    /** Creates the default instance, where everything comes from the face. */
    static FontInstance ofDefault(FontFace face, NormalizedCoordinates coordinates) {
        return new FontInstance(
                face, coordinates, Optional.empty(), Optional.empty(), Optional.empty(), GposVariations.NONE);
    }

    /**
     * Creates another instance.
     *
     * @param charStrings      CFF2 outlines at this position, or empty if they do not vary
     * @param trueType         TrueType outlines at this position, or empty if they do not vary
     * @param metricVariations metrics at this position, which derive missing ones from the same TrueType outlines
     * @param gposVariations   adjustments of the values in {@code GPOS} at this position
     */
    static FontInstance of(FontFace face, NormalizedCoordinates coordinates, Optional<CharStringTable> charStrings,
                           Optional<GvarMetrics> trueType, MetricVariations metricVariations,
                           GposVariations gposVariations) {
        return new FontInstance(
                face, coordinates, charStrings, trueType, Optional.of(metricVariations), gposVariations);
    }

    /** {@return the face that this instance belongs to} */
    public FontFace face() {
        return face;
    }

    /** Returns the position in the design space, which has no axes if the font is not variable. */
    NormalizedCoordinates coordinates() {
        return coordinates;
    }

    /**
     * Returns the outline of a glyph in font units. It is of the same kind as that of {@link FontFace#outline}, and is
     * created on every request. An {@link OutlineCache} avoids this for glyphs that are needed again.
     *
     * <p>The coordinates are relative to the origin of the glyph. If variations of a TrueType glyph move this origin,
     * the outline is already corrected, see {@link GvarMetrics}.
     *
     * @throws FontFormatException       if the glyph or its variations are malformed, which can depend on the position
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    FaceOutline outline(int glyphId) throws FontFormatException {
        return outline(glyphId, Optional.empty());
    }

    /**
     * Returns the same as {@link #outline(int)}.
     *
     * @param budget limits the work for TrueType variations of several outlines together, or empty for the usual limit
     */
    FaceOutline outline(int glyphId, Optional<VariationBudget> budget) throws FontFormatException {
        if (trueType.isPresent()) {
            return trueType.get().outline(glyphId, budget);
        }
        return charStrings.isPresent()
                ? CffGlyphOutline.read(charStrings.get(), glyphId, face.unitsPerEm()) : face.outline(glyphId);
    }

    /**
     * Returns an outline that was read by another instance of the same face at an equal position, as if it came from
     * this one. {@link #metrics(FaceOutline)} then finds the metrics that are already known instead of deriving them
     * again. The points are the same, and are not copied. Only {@link OutlineCache} needs this, whose keys make sure
     * that both instances are equivalent.
     */
    FaceOutline adopt(FaceOutline outline) {
        return trueType.isPresent() && outline instanceof GlyphOutline glyph
                ? glyph.withInstance(trueType.get()) : outline;
    }

    /** Returns the same layers as {@link FontFace#colorGlyph(int)} with their outlines in this instance. */
    ColorGlyph colorGlyph(int glyphId) {
        return colorGlyph(glyphId, null);
    }

    /** Returns the same as {@link #colorGlyph(int)}, given the outline of the glyph itself if it is already known. */
    ColorGlyph colorGlyph(int glyphId, FaceOutline outline) {
        return new ColorGlyph(this, glyphId, face.colorLayers(glyphId), outline);
    }

    /** Returns the same as {@link FontFace#textGlyph} with the outline in this instance. */
    ColorGlyph textGlyph(int glyphId, FaceOutline outline) {
        Objects.checkIndex(glyphId, face.numGlyphs());
        return new ColorGlyph(this, glyphId, List.of(), outline);
    }

    /**
     * Returns the horizontal metrics of a glyph, or empty if the font has no usable ones. As for
     * {@link FontFace#metrics(int)}, a component of a composite glyph can provide them, while CFF outlines are not
     * read.
     *
     * <p>Values are rounded to whole units, where a tie goes to the greater number, and are limited to the range that
     * {@code hmtx} can have. If the font cannot adjust one of them, or if its data for this glyph is malformed, the
     * result has the value of the default instance and the reason. See {@link InstanceMetrics} and
     * {@link MetricVariations}.
     *
     * @throws FontFormatException       if the font has metrics, but the TrueType glyph is malformed
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    Optional<InstanceMetrics> metrics(int glyphId) throws FontFormatException {
        Objects.checkIndex(glyphId, face.numGlyphs());
        if (!face.hasMetrics()) {
            return Optional.empty();
        }
        int metricsGlyphId = face.metricsGlyphId(glyphId); // the same at every position
        return face.ownMetrics(metricsGlyphId).map(defaults -> metricVariations.isPresent()
                ? metricVariations.get().metrics(defaults, metricsGlyphId) : InstanceMetrics.ofDefault(defaults));
    }

    /**
     * Returns the same as {@link #metrics(int)} for an outline of this instance that is already known. This avoids
     * reading a TrueType glyph again to derive its metrics.
     */
    Optional<InstanceMetrics> metrics(FaceOutline outline) {
        return face.ownMetrics(outline.metricsGlyphId()).map(defaults -> metricVariations.isPresent()
                ? metricVariations.get().metrics(defaults, outline) : InstanceMetrics.ofDefault(defaults));
    }

    /**
     * Returns the same lookups as {@link FontFace#gposKerning}, with their values at this position.
     *
     * <p>Adjustments are rounded to whole units, with ties toward positive infinity. For marks the distance
     * between anchors is rounded once. Malformed variation data leaves the affected value at its default.
     * See {@link FontFace#gposVariationProblem} for the font as a whole.
     *
     * <p>The results of this method and the following ones can be {@linkplain GposPositioning#combine combined} with
     * each other, but not with those of the face or another instance.
     */
    Optional<GposPositioning> gposKerning(String script, String language) {
        return vary(face.gposKerning(script, language));
    }

    /** Returns the same lookups as {@link FontFace#gposPositioning}, see {@link #gposKerning}. */
    Optional<GposPositioning> gposPositioning(String script, String language, Substitutions requested) {
        return vary(face.gposPositioning(script, language, requested));
    }

    /** Returns the same lookups as {@link FontFace#gposMarks} with their anchors, see {@link #gposKerning}. */
    Optional<GposPositioning> gposMarks(String script, String language) {
        return vary(face.gposMarks(script, language));
    }

    /** Returns the same lookups as {@link FontFace#gposStackedMarks} with their anchors, see {@link #gposKerning}. */
    Optional<GposPositioning> gposStackedMarks(String script, String language) {
        return vary(face.gposStackedMarks(script, language));
    }

    /**
     * Returns lookups that were read from the face, for example by a {@link LayoutPlan}, with their values at this
     * position. Nothing is read again.
     */
    Optional<GposPositioning> vary(Optional<GposPositioning> positioning) {
        return positioning.map(lookups -> lookups.at(gposVariations));
    }
}
