package com.zergatul.font.ttf;

import com.zergatul.font.ttf.LineMetrics.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

class LineMetricsTest {

    private static final int USE_TYPO_METRICS = 0x0080;

    private static final Os2Table.LineMetrics OS2 = new Os2Table.LineMetrics(750, -250, 200, 1100, 300);
    private static final Os2Table.LineMetrics OS2_WITHOUT_TYPO = new Os2Table.LineMetrics(0, 0, 200, 1100, 300);

    @Test
    void typographicMetricsApplyOnRequest() {
        LineMetrics expected = new LineMetrics(Source.OS2_TYPOGRAPHIC, 750, -250, 200);
        assertEquals(expected, select(os2(4, USE_TYPO_METRICS, OS2), hhea(900, -300, 50)));
        assertEquals(expected, select(os2(4, USE_TYPO_METRICS, OS2), Optional.empty()));
        assertEquals(1200, expected.lineHeight());
    }

    @Test
    void hheaIsTheDefault() {
        LineMetrics expected = new LineMetrics(Source.HHEA, 900, -300, 50);
        assertEquals(expected, select(os2(4, 0, OS2), hhea(900, -300, 50)));
        assertEquals(expected, select(os2(3, USE_TYPO_METRICS, OS2), hhea(900, -300, 50))); // undefined flag
        assertEquals(expected, select(Optional.empty(), hhea(900, -300, 50)));
        assertEquals(expected, select(os2(4, USE_TYPO_METRICS, OS2_WITHOUT_TYPO), hhea(900, -300, 50)));
        assertEquals(1250, expected.lineHeight());
    }

    @Test
    void fallsBackToTheRemainingSources() {
        assertEquals(new LineMetrics(Source.OS2_TYPOGRAPHIC, 750, -250, 200),
                select(os2(4, 0, OS2), hhea(0, 0, 50)));
        assertEquals(new LineMetrics(Source.OS2_TYPOGRAPHIC, 750, -250, 200),
                select(os2(4, 0, OS2), Optional.empty()));
        assertEquals(new LineMetrics(Source.OS2_WINDOWS, 1100, -300, 0),
                select(os2(4, 0, OS2_WITHOUT_TYPO), hhea(0, 0, 50)));
        LineMetrics emSquare = new LineMetrics(Source.EM_SQUARE, 800, -200, 0);
        assertEquals(emSquare, select(Optional.empty(), Optional.empty()));
        assertEquals(emSquare, select(
                os2(4, USE_TYPO_METRICS, new Os2Table.LineMetrics(0, 0, 0, 0, 0)), hhea(0, 0, 0)));
        assertEquals(1000, emSquare.lineHeight());
    }

    @Test
    void shortOs2TableHasNoMetrics() {
        Optional<Os2Table> os2 = Optional.of(new Os2Table(
                0, 400, 5, 0, Optional.empty(), OptionalInt.empty(), OptionalInt.empty()));
        assertEquals(Source.HHEA, select(os2, hhea(900, -300, 50)).source());
        assertEquals(Source.EM_SQUARE, select(os2, Optional.empty()).source());
    }

    @ParameterizedTest
    @CsvSource({
            "900, -300, true", "900, 0, true", "0, -300, true", "32767, -32768, true",
            "0, 0, false", "900, 300, false", "-100, -300, false", "-300, 900, false"
    })
    void usableMetricsReachFromAboveToBelowTheBaseline(int ascender, int descender, boolean usable) {
        assertEquals(usable ? Source.HHEA : Source.EM_SQUARE,
                select(Optional.empty(), hhea(ascender, descender, 0)).source());
        var typographic = new Os2Table.LineMetrics(ascender, descender, 0, 0, 0);
        assertEquals(usable ? Source.OS2_TYPOGRAPHIC : Source.EM_SQUARE,
                select(os2(4, USE_TYPO_METRICS, typographic), Optional.empty()).source());
    }

    @Test
    void windowsDistancesUseTheFullUnsignedRange() {
        var metrics = new Os2Table.LineMetrics(0, 0, 0, 65535, 32768);
        LineMetrics line = select(os2(4, 0, metrics), Optional.empty());
        assertEquals(new LineMetrics(Source.OS2_WINDOWS, 65535, -32768, 0), line);
        assertEquals(98303, line.lineHeight());
    }

    @Test
    void negativeLineGapCountsAsZero() {
        assertEquals(new LineMetrics(Source.HHEA, 900, -300, 0), select(Optional.empty(), hhea(900, -300, -50)));
        assertEquals(new LineMetrics(Source.OS2_TYPOGRAPHIC, 750, -250, 0), select(
                os2(4, USE_TYPO_METRICS, new Os2Table.LineMetrics(750, -250, -1, 0, 0)), Optional.empty()));
    }

    @Test
    void emSquareSplitsExactly() {
        LineMetrics metrics = LineMetrics.select(Optional.empty(), Optional.empty(), 2048);
        assertEquals(new LineMetrics(Source.EM_SQUARE, 1639, -409, 0), metrics);
        assertEquals(2048, metrics.lineHeight());
    }

    private static LineMetrics select(Optional<Os2Table> os2, Optional<HheaTable> hhea) {
        return LineMetrics.select(os2, hhea, 1000);
    }

    private static Optional<Os2Table> os2(int version, int fsSelection, Os2Table.LineMetrics metrics) {
        return Optional.of(new Os2Table(
                version, 400, 5, fsSelection, Optional.of(metrics), OptionalInt.empty(), OptionalInt.empty()));
    }

    private static Optional<HheaTable> hhea(int ascender, int descender, int lineGap) {
        return Optional.of(new HheaTable(ascender, descender, lineGap, 0, 0, 0, 0, 1, 0, 0, 1));
    }
}
