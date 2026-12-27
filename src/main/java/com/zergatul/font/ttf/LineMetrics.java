package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Default horizontal line metrics of a face in font units, with y pointing up from the baseline.
 *
 * <p>The first usable source in this list supplies all three values.
 * <ol>
 * <li>typographic metrics from {@code OS/2}, if the font asks for them with USE_TYPO_METRICS
 * <li>{@code hhea}
 * <li>typographic metrics from {@code OS/2}, even though the font does not ask for them
 * <li>Windows metrics from {@code OS/2}, which have no line gap
 * <li>one em, with a fifth of it below the baseline
 * </ol>
 *
 * <p>A source is usable if its table can be read, its ascender is not below the baseline, its descender is not above
 * the baseline, and at least one of them is not zero. All values come from the same source and are never mixed.
 * A negative line gap counts as zero, so the line height is at least the distance from the
 * ascender to the descender.
 *
 * @param ascender  distance from the baseline up to the top of the line, at least 0
 * @param descender position of the bottom of the line relative to the baseline, at most 0
 * @param lineGap   additional space between lines, at least 0
 */
record LineMetrics(Source source, int ascender, int descender, int lineGap) {

    enum Source { OS2_TYPOGRAPHIC, HHEA, OS2_WINDOWS, EM_SQUARE }

    /** Applies the policy described above. A table is empty if it is missing or malformed. */
    static LineMetrics select(Optional<Os2Table> os2, Optional<HheaTable> hhea, int unitsPerEm) {
        Optional<LineMetrics> typographic = os2.flatMap(Os2Table::lineMetrics).flatMap(metrics -> usable(
                Source.OS2_TYPOGRAPHIC, metrics.typoAscender(), metrics.typoDescender(), metrics.typoLineGap()));
        if (typographic.isPresent() && os2.get().useTypoMetrics()) {
            return typographic.get();
        }
        return hhea.flatMap(table -> usable(Source.HHEA, table.ascender(), table.descender(), table.lineGap()))
                .or(() -> typographic)
                .or(() -> os2.flatMap(Os2Table::lineMetrics).flatMap(LineMetrics::windows))
                .orElseGet(() -> emSquare(unitsPerEm));
    }

    /** Returns the distance between the baselines of consecutive lines, always positive. */
    int lineHeight() {
        return ascender - descender + lineGap;
    }

    private static Optional<LineMetrics> usable(Source source, int ascender, int descender, int lineGap) {
        return ascender >= 0 && descender <= 0 && ascender > descender
                ? Optional.of(new LineMetrics(source, ascender, descender, Math.max(lineGap, 0)))
                : Optional.empty();
    }

    private static Optional<LineMetrics> windows(Os2Table.LineMetrics metrics) {
        // Both Windows distances are unsigned. Only the descent changes sign in our coordinate system.
        return usable(Source.OS2_WINDOWS, metrics.winAscent(), -metrics.winDescent(), 0);
    }

    private static LineMetrics emSquare(int unitsPerEm) {
        int descent = unitsPerEm / 5;
        return new LineMetrics(Source.EM_SQUARE, unitsPerEm - descent, -descent, 0);
    }
}
