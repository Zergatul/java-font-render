package com.zergatul.font.ttf;

import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Horizontal metrics of a glyph in a {@link FontInstance}, in font units. What the font cannot adjust to the instance
 * has the value of the default instance and a reason, so that it does not have to fit the outline.
 *
 * @param values                 metrics to use
 * @param advanceProblem         why the advance width is that of the default instance, or empty if it is the right one
 * @param leftSideBearingProblem the same for the left side bearing
 * @param rightSideBearingDelta  difference to the right side bearing of the default instance, which is not rounded.
 *                               Fonts do not store this bearing, but it follows from the metrics and bounds of the
 *                               default instance. It is empty if the font has no usable difference.
 */
record InstanceMetrics(
        GlyphMetrics values, Optional<String> advanceProblem, Optional<String> leftSideBearingProblem,
        OptionalDouble rightSideBearingDelta) {

    /** Returns the metrics of a glyph in the default instance. */
    static InstanceMetrics ofDefault(GlyphMetrics values) {
        return new InstanceMetrics(values, Optional.empty(), Optional.empty(), OptionalDouble.of(0));
    }

    int advanceWidth() {
        return values.advanceWidth();
    }

    int leftSideBearing() {
        return values.leftSideBearing();
    }
}
