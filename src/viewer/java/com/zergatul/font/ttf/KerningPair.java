package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Two glyphs of a line with everything that the kerning does to them as a pair. Their other neighbors can adjust them
 * further.
 *
 * @param left  index of the left glyph in the line
 * @param right index of the right glyph. There can be others in between that the kerning skips.
 * @param steps values from each subtable that applies, in the order of application. There is at least one.
 */
record KerningPair(int left, int right, List<PairAdjustment> steps) {

    /** Groups the steps of a line by their glyphs, and sorts the pairs from left to right. */
    static List<KerningPair> group(List<PairAdjustment> steps) {
        Map<Long, List<PairAdjustment>> byGlyphs = new TreeMap<>();
        for (PairAdjustment step : steps) {
            byGlyphs.computeIfAbsent((long) step.left() << 32 | step.right(), _ -> new ArrayList<>()).add(step);
        }
        return byGlyphs.values().stream()
                .map(pair -> new KerningPair(pair.getFirst().left(), pair.getFirst().right(), List.copyOf(pair)))
                .toList();
    }

    /** Returns the sum for the left glyph. */
    ValueRecord leftValue() {
        return leftValue(steps.size());
    }

    /** Returns the sum for the left glyph after a number of steps. */
    ValueRecord leftValue(int stepCount) {
        ValueRecord sum = ValueRecord.ZERO;
        for (PairAdjustment step : steps.subList(0, stepCount)) {
            sum = isOverride(step) ? step.leftValue() : sum.plus(step.leftValue());
        }
        return sum;
    }

    /** Returns the sum for the right glyph. */
    ValueRecord rightValue() {
        return rightValue(steps.size());
    }

    /** Returns the sum for the right glyph after a number of steps. */
    ValueRecord rightValue(int stepCount) {
        ValueRecord sum = ValueRecord.ZERO; // always zero for legacy pairs, so there is nothing to override
        for (PairAdjustment step : steps.subList(0, stepCount)) {
            sum = sum.plus(step.rightValue().orElse(ValueRecord.ZERO));
        }
        return sum;
    }

    /** Tells whether the pair changes the line. Its steps can all be zero or cancel out. */
    boolean isAdjusted() {
        return !leftValue().equals(ValueRecord.ZERO) || !rightValue().equals(ValueRecord.ZERO);
    }

    static boolean isOverride(PairAdjustment step) {
        return step.source() instanceof PairAdjustment.LegacySource legacy && legacy.isOverride();
    }
}
