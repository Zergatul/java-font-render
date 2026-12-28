package com.zergatul.font.ttf;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Outlines, horizontal metrics and glyph positioning of a face at one position in its design space, see
 * {@link FontFace#instance(VariationSettings)}. It is immutable and does not affect the face or its other instances.
 * Everything that does not depend on the glyph is calculated once, so keep the instance for drawing several of them.
 *
 * <p>Line metrics and lines of text do not vary so far. They come from the face and are those of the default instance.
 * The kerning, marks and other positions are only available for lists of glyphs.
 */
final class FontInstance {

    private final FontFace face;
    private final NormalizedCoordinates coordinates;
    private final Optional<CharStringTable> charStrings; // unless the outlines are those of the face itself
    private final Optional<HvarTable> hvar;
    private final Optional<RegionScalars> metricScalars; // for the table
    private final GposVariations gposVariations;

    private FontInstance(FontFace face, NormalizedCoordinates coordinates, Optional<CharStringTable> charStrings,
                         Optional<HvarTable> hvar, Optional<RegionScalars> metricScalars,
                         GposVariations gposVariations) {
        this.face = face;
        this.coordinates = coordinates;
        this.charStrings = charStrings;
        this.hvar = hvar;
        this.metricScalars = metricScalars;
        this.gposVariations = gposVariations;
    }

    /** Creates the default instance, where everything comes from the face. */
    static FontInstance ofDefault(FontFace face, NormalizedCoordinates coordinates) {
        return new FontInstance(face, coordinates, Optional.empty(), Optional.empty(), Optional.empty(),
                GposVariations.NONE);
    }

    /**
     * Creates another instance.
     *
     * @param charStrings    outlines at this position, or empty if they do not vary
     * @param hvar           adjustments of the metrics, or empty if the font has no usable ones
     * @param gposVariations adjustments of the values in {@code GPOS} at this position
     */
    static FontInstance of(FontFace face, NormalizedCoordinates coordinates, Optional<CharStringTable> charStrings,
                           Optional<HvarTable> hvar, GposVariations gposVariations) throws FontFormatException {
        return new FontInstance(face, coordinates, charStrings, hvar,
                hvar.isPresent() ? Optional.of(hvar.get().scalars(coordinates)) : Optional.empty(),
                gposVariations);
    }

    FontFace face() {
        return face;
    }

    /** Returns the position in the design space, which has no axes if the font is not variable. */
    NormalizedCoordinates coordinates() {
        return coordinates;
    }

    /**
     * Returns the outline of a glyph in font units. It is of the same kind as that of {@link FontFace#outline}, and is
     * created on every request.
     *
     * @throws FontFormatException       if the glyph is malformed, which can depend on the position
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    FaceOutline outline(int glyphId) throws FontFormatException {
        return charStrings.isPresent()
                ? CffGlyphOutline.read(charStrings.get(), glyphId, face.unitsPerEm()) : face.outline(glyphId);
    }

    /**
     * Returns the horizontal metrics of a glyph, or empty if the font has no usable ones. As for
     * {@link FontFace#metrics(int)}, a component of a composite glyph can provide them, while CFF outlines are not
     * read.
     *
     * <p>Values are rounded to whole units, where a tie goes to the greater number, and are limited to the range that
     * {@code hmtx} can have. If the font cannot adjust one of them, or if its data for this glyph is malformed, the
     * result has the value of the default instance and the reason. See {@link InstanceMetrics}.
     *
     * @throws FontFormatException       if the font has metrics, but the TrueType glyph is malformed
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    Optional<InstanceMetrics> metrics(int glyphId) throws FontFormatException {
        Objects.checkIndex(glyphId, face.numGlyphs());
        return face.hasMetrics() ? ownMetrics(face.metricsGlyphId(glyphId)) : Optional.empty();
    }

    /** Returns the same as {@link #metrics(int)} for an outline of this instance that is already known. */
    Optional<InstanceMetrics> metrics(FaceOutline outline) {
        return ownMetrics(outline.metricsGlyphId());
    }

    private Optional<InstanceMetrics> ownMetrics(int glyphId) {
        return face.ownMetrics(glyphId).map(defaults ->
                coordinates.isDefault() ? InstanceMetrics.ofDefault(defaults) : adjust(defaults, glyphId));
    }

    private InstanceMetrics adjust(GlyphMetrics defaults, int glyphId) {
        if (hvar.isEmpty()) {
            Optional<String> problem = face.advanceVariationProblem();
            return new InstanceMetrics(defaults, problem, problem, OptionalDouble.empty());
        }
        HvarTable table = hvar.get();
        RegionScalars scalars = metricScalars.orElseThrow();
        int advanceWidth = defaults.advanceWidth();
        Optional<String> advanceProblem = Optional.empty();
        try {
            advanceWidth = add(advanceWidth, table.advanceWidthDelta(glyphId, scalars), 0, 0xFFFF);
        } catch (FontFormatException e) {
            advanceProblem = Optional.of(e.getMessage());
        }
        int leftSideBearing = defaults.leftSideBearing();
        Optional<String> bearingProblem = Optional.empty();
        try {
            OptionalDouble delta = table.leftSideBearingDelta(glyphId, scalars);
            if (delta.isPresent()) {
                leftSideBearing = add(leftSideBearing, delta.getAsDouble(), Short.MIN_VALUE, Short.MAX_VALUE);
            } else {
                bearingProblem = Optional.of("the font has no variations of left side bearings");
            }
        } catch (FontFormatException e) {
            bearingProblem = Optional.of(e.getMessage());
        }
        OptionalDouble rightSideBearingDelta;
        try {
            rightSideBearingDelta = table.rightSideBearingDelta(glyphId, scalars);
        } catch (FontFormatException _) {
            rightSideBearingDelta = OptionalDouble.empty();
        }
        return new InstanceMetrics(new GlyphMetrics(advanceWidth, leftSideBearing), advanceProblem, bearingProblem,
                rightSideBearingDelta);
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

    private Optional<GposPositioning> vary(Optional<GposPositioning> positioning) {
        return positioning.map(lookups -> lookups.at(gposVariations));
    }

    /** Only rounds the difference, because the sum could already be rounded to a tie. */
    private static int add(int value, double delta, int min, int max) {
        return Math.clamp(value + Math.round(delta), min, max);
    }
}
