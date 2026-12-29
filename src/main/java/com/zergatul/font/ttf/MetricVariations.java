package com.zergatul.font.ttf;

import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Horizontal metrics of glyphs at one position in the design space. Everything that does not depend on the glyph is
 * calculated once.
 *
 * <p>Each metric has a single source, so nothing is adjusted twice. This is the {@code HVAR} table if it has usable
 * data for this metric of the glyph. Otherwise, the metric is derived from the outline and its variations in
 * {@code gvar}, if there are any. When the tables disagree, a usable {@code HVAR} adjustment takes precedence.
 * If neither source is usable, the value of the default instance remains.
 */
final class MetricVariations {

    /** Provides an adjustment that is not rounded, or empty if there is none for this kind of metric. */
    @FunctionalInterface
    private interface Source {
        OptionalDouble delta() throws FontFormatException;
    }

    /** @param problem why the value is that of the default instance, or empty if it is adjusted */
    private record Adjusted(int value, Optional<String> problem) {}

    private final NormalizedCoordinates coordinates;
    private final Optional<HvarTable> hvar;
    private final Optional<RegionScalars> scalars; // for the table
    private final String hvarProblem; // only matters without the table
    private final Optional<GvarMetrics> gvar;

    private MetricVariations(NormalizedCoordinates coordinates, Optional<HvarTable> hvar,
                             Optional<RegionScalars> scalars, String hvarProblem, Optional<GvarMetrics> gvar) {
        this.coordinates = coordinates;
        this.hvar = hvar;
        this.scalars = scalars;
        this.hvarProblem = hvarProblem;
        this.gvar = gvar;
    }

    /**
     * Creates the metrics at a position.
     *
     * @param hvar        adjustments that the font stores, or empty if it has no usable ones
     * @param hvarProblem why the font has no usable ones
     * @param gvar        adjustments that follow from TrueType outlines at the same position, or empty if the font has
     *                    other outlines or ones that do not vary
     * @throws FontFormatException if the coordinates are for another number of axes than the table
     * @throws IllegalArgumentException if the TrueType metrics are for a different position
     */
    static MetricVariations of(NormalizedCoordinates coordinates, Optional<HvarTable> hvar,
                               Optional<String> hvarProblem, Optional<GvarMetrics> gvar) throws FontFormatException {
        if (gvar.isPresent() && !coordinates.equals(gvar.get().coordinates())) {
            throw new IllegalArgumentException("The HVAR and gvar positions must match");
        }
        return new MetricVariations(coordinates, hvar,
                hvar.isPresent() ? Optional.of(hvar.get().scalars(coordinates)) : Optional.empty(),
                hvarProblem.orElse("the font has no '" + HvarTable.TAG + "' table"), gvar);
    }

    /**
     * Returns the metrics of a glyph. Those at the default position never change.
     *
     * <p>Values are rounded to whole units, where a tie goes to the greater number, and are limited to the range that
     * {@code hmtx} can have.
     *
     * @param defaults metrics that {@code hmtx} has for this glyph
     * @param glyphId  glyph with metrics of its own. If a component provides those of a composite glyph, this is the
     *                 component, see {@link FaceOutline#metricsGlyphId()}.
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    InstanceMetrics metrics(GlyphMetrics defaults, int glyphId) {
        return metrics(defaults, glyphId, gvar.map(metrics -> metrics.glyph(glyphId)));
    }

    /**
     * Returns the same as {@link #metrics(GlyphMetrics, int)} for the glyph that provides the metrics of an outline.
     * Metrics that follow from the outline are not derived again if it comes from the same {@link GvarMetrics}.
     */
    InstanceMetrics metrics(GlyphMetrics defaults, FaceOutline outline) {
        return metrics(defaults, outline.metricsGlyphId(), gvar.map(metrics -> metrics.glyph(outline)));
    }

    private InstanceMetrics metrics(GlyphMetrics defaults, int glyphId, Optional<GvarMetrics.GlyphSource> glyph) {
        if (coordinates.isDefault()) {
            return InstanceMetrics.ofDefault(defaults);
        }
        Adjusted advanceWidth = adjust(defaults.advanceWidth(), 0, 0xFFFF, hvarProblem,
                () -> hvar.isEmpty() ? OptionalDouble.empty()
                        : OptionalDouble.of(hvar.get().advanceWidthDelta(glyphId, scalars.orElseThrow())),
                () -> glyph.isEmpty() ? OptionalDouble.empty()
                        : OptionalDouble.of(glyph.get().advanceWidthDelta()));
        Adjusted leftSideBearing = adjust(defaults.leftSideBearing(), Short.MIN_VALUE, Short.MAX_VALUE,
                hvar.isEmpty() ? hvarProblem : "the font has no variations of left side bearings",
                () -> hvar.isEmpty() ? OptionalDouble.empty()
                        : hvar.get().leftSideBearingDelta(glyphId, scalars.orElseThrow()),
                () -> glyph.isEmpty() ? OptionalDouble.empty()
                        : OptionalDouble.of(glyph.get().leftSideBearingDelta()));
        return new InstanceMetrics(new GlyphMetrics(advanceWidth.value, leftSideBearing.value), advanceWidth.problem,
                leftSideBearing.problem, rightSideBearingDelta(glyphId));
    }

    /**
     * Uses the first source that has an adjustment.
     *
     * @param missing problem if the font does not store any for this kind of metric
     */
    private static Adjusted adjust(int value, int min, int max, String missing, Source stored, Source derived) {
        String problem = missing;
        try {
            OptionalDouble delta = stored.delta();
            if (delta.isPresent()) {
                return new Adjusted(add(value, delta.getAsDouble(), min, max), Optional.empty());
            }
        } catch (FontFormatException e) {
            problem = e.getMessage();
        }
        try {
            OptionalDouble delta = derived.delta();
            if (delta.isPresent()) {
                return new Adjusted(add(value, delta.getAsDouble(), min, max), Optional.empty());
            }
        } catch (FontFormatException e) {
            problem += "; " + e.getMessage(); // Any of them would have been enough.
        }
        return new Adjusted(value, Optional.of(problem));
    }

    /** Only rounds the difference, because the sum could already be rounded to a tie. */
    private static int add(int value, double delta, int min, int max) {
        // Nested component transforms can make Math.round saturate at either end of the long range.
        return value + Math.clamp(Math.round(delta), min - value, max - value);
    }

    private OptionalDouble rightSideBearingDelta(int glyphId) {
        try {
            return hvar.isEmpty() ? OptionalDouble.empty()
                    : hvar.get().rightSideBearingDelta(glyphId, scalars.orElseThrow());
        } catch (FontFormatException _) {
            return OptionalDouble.empty();
        }
    }
}
