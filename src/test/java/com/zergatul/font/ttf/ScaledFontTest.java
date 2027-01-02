package com.zergatul.font.ttf;

import com.zergatul.font.ttf.ScaledFont.ScaledGlyphMetrics;
import com.zergatul.font.ttf.ScaledFont.ScaledLineMetrics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ScaledFontTest {

    // The face has 2048 units per em, so scales of whole sizes are exact.
    private static final FontFace FACE = createFace();

    @Test
    void scalesGlyphMetricsWithoutRounding() throws FontFormatException {
        ScaledFont font = new ScaledFont(FACE, 16);
        assertEquals(1.0 / 128, font.scale());
        assertEquals(Optional.of(new ScaledGlyphMetrics(5.46875, 0.15625)), font.metrics(2));
        assertEquals(font.metrics(2), font.metrics(FACE.outline(2)));
        assertEquals(3.90625, new ScaledFont(FACE, 13.333333333333334).metrics(1).orElseThrow().advanceWidth(), 1e-12);
    }

    @Test
    void componentsCanProvideMetrics() throws FontFormatException {
        ScaledFont font = new ScaledFont(FACE, 16);
        assertEquals(Optional.of(new ScaledGlyphMetrics(4.6875, -0.078125)), font.metrics(3));
        assertEquals(font.metrics(3), font.metrics(FACE.outline(3)));
    }

    @Test
    void scalesLineMetrics() {
        ScaledLineMetrics metrics = new ScaledFont(FACE, 16).lineMetrics();
        assertEquals(new ScaledLineMetrics(LineMetrics.Source.HHEA, 14.84375, -3.90625, 0), metrics);
        assertEquals(18.75, metrics.lineHeight());
        assertEquals(6, new ScaledLineMetrics(LineMetrics.Source.HHEA, 3.5, -1.25, 1.25).lineHeight());
    }

    @Test
    void pixelHeightUsesHorizontalHeaderEvenWhenLayoutUsesTypographicMetrics() throws FontFormatException {
        assertEquals(16, ScaledFont.forPixelHeight(FACE, 18.75).pixelsPerEm());
        Map<String, byte[]> tables = FontFaceTest.trueType();
        byte[] os2 = new byte[96];
        java.nio.ByteBuffer.wrap(os2).putShort(0, (short) 4).putShort(62, (short) 0x80)
                .putShort(68, (short) 1500).putShort(70, (short) -548);
        tables.put("OS/2", os2);
        ScaledFont font = ScaledFont.forPixelHeight(FontFaceTest.face(tables), 18.75);
        assertEquals(LineMetrics.Source.OS2_TYPOGRAPHIC, font.lineMetrics().source());
        assertEquals(16, font.pixelsPerEm());
        tables.remove("hhea");
        assertEquals(18.75, ScaledFont.forPixelHeight(FontFaceTest.face(tables), 18.75).pixelsPerEm());
    }

    @Test
    void metricsCanBeMissing() throws FontFormatException {
        Map<String, byte[]> tables = FontFaceTest.trueType();
        tables.remove("hhea");
        ScaledFont font = new ScaledFont(FontFaceTest.face(tables), 10);
        assertEquals(Optional.empty(), font.metrics(1));
        assertEquals(LineMetrics.Source.EM_SQUARE, font.lineMetrics().source());
        assertEquals(10, font.lineMetrics().lineHeight(), 1e-12);
    }

    @Test
    void reportsUnusableGlyphs() {
        ScaledFont font = new ScaledFont(FACE, 16);
        assertThrows(FontFormatException.class, () -> font.metrics(4));
        assertThrows(IndexOutOfBoundsException.class, () -> font.metrics(5));
    }

    @ParameterizedTest
    @ValueSource(doubles = { 0, -0.0, -16, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY })
    void rejectsInvalidSizes(double pixelsPerEm) {
        assertThrows(IllegalArgumentException.class, () -> new ScaledFont(FACE, pixelsPerEm));
    }

    @Test
    void rejectsSizesThatWouldLoseTheScaleOrOverflowMeasurements() {
        assertThrows(IllegalArgumentException.class, () -> new ScaledFont(FACE, Double.MIN_VALUE));
        assertThrows(IllegalArgumentException.class, () -> new ScaledFont(FACE, Double.MAX_VALUE));
    }

    @ParameterizedTest
    @ValueSource(doubles = { 0.01, 0.5, 11.25, 100_000 })
    void acceptsFractionalAndUnusualSizes(double pixelsPerEm) {
        assertEquals(pixelsPerEm / 2048, new ScaledFont(FACE, pixelsPerEm).scale());
    }

    private static FontFace createFace() {
        try {
            return FontFaceTest.face(FontFaceTest.trueType());
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }
}
