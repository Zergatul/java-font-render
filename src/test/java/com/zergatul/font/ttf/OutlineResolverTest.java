package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

import static com.zergatul.font.ttf.CompositeGlyphTest.*;
import static org.junit.jupiter.api.Assertions.*;

class OutlineResolverTest {

    private static final int ONE = 0x4000; // 1.0 as F2Dot14
    private static final int HALF = 0x2000;

    private static final Data EMPTY = new Data();

    @Test
    void simpleGlyphIsUnchanged() throws IOException {
        GlyphOutline outline = outline(1, EMPTY, triangle());
        assertArrayEquals(new int[] { 2 }, contourEnds(outline));
        assertPoints(outline, "10.0,20.0 on", "50.0,20.0 off", "30.0,-60.0 on");
        assertFalse(outline.overlap());
        assertEquals(1, outline.metricsGlyphId());
    }

    @Test
    void glyphsWithoutContoursHaveEmptyOutlines() throws IOException {
        Data[] glyphs = { EMPTY, new Data().header(0), composite().int16(XY | MORE).int16(0).int8(1, 2)
                .int16(XY | SCALE).int16(1).int8(1, 2).int16(HALF) };
        for (int i = 0; i < glyphs.length; i++) {
            GlyphOutline outline = outline(i, glyphs);
            assertEquals(0, outline.contourCount());
            assertEquals(0, outline.pointCount());
            assertEquals(i, outline.metricsGlyphId());
        }
    }

    @Test
    void componentsAreAppendedInOrder() throws IOException {
        GlyphOutline outline = outline(0,
                composite().int16(XY | MORE).int16(2).int8(1, -1)
                        .int16(XY | MORE).int16(3).int8(5, 5)
                        .int16(XY | WORDS).int16(1).int16(1000).int16(-1000),
                triangle(), points(1, 2, 3, 4), EMPTY);
        assertArrayEquals(new int[] { 1, 4 }, contourEnds(outline));
        assertPoints(outline, "2.0,1.0 on", "4.0,3.0 on",
                "1010.0,-980.0 on", "1050.0,-980.0 off", "1030.0,-1060.0 on");
    }

    @Test
    void appliesUniformScale() throws IOException {
        assertPoints(outline(0, composite().int16(XY | SCALE).int16(1).int8(10, 20).int16(HALF), points(3, -5)),
                "11.5,17.5 on");
    }

    @Test
    void appliesSeparateScales() throws IOException {
        assertPoints(outline(0,
                composite().int16(XY | XY_SCALE).int16(1).int8(10, 20).int16(-ONE).int16(1), points(3, 1)),
                "7.0,20.00006103515625 on");
    }

    @Test
    void appliesMatrix() throws IOException {
        // x' = x - 0.5y, y' = 0.25x + 0.5y
        assertPoints(outline(0, composite().int16(XY | TWO_BY_TWO).int16(1).int8(10, 20)
                        .int16(ONE).int16(HALF / 2).int16(-HALF).int16(HALF), points(100, 0, 0, 100)),
                "110.0,45.0 on", "-40.0,70.0 on");
    }

    @ParameterizedTest
    @CsvSource({
            "0, '110.0,45.0 on'",
            UNSCALED_OFFSET + ", '110.0,45.0 on'",
            SCALED_OFFSET + ", '100.0,37.5 on'",
            (SCALED_OFFSET | UNSCALED_OFFSET) + ", '110.0,45.0 on'"
    })
    void appliesMatrixToOffsetOnRequest(int flags, String expected) throws IOException {
        assertPoints(outline(0, composite().int16(XY | TWO_BY_TWO | flags).int16(1).int8(10, 20)
                .int16(ONE).int16(HALF / 2).int16(-HALF).int16(HALF), points(100, 0)), expected);
    }

    @Test
    void doesNotRoundToGrid() throws IOException {
        assertPoints(outline(0, composite().int16(XY | ROUND | SCALE | SCALED_OFFSET).int16(1).int8(1, 3).int16(HALF),
                points(0, 0)), "0.5,1.5 on");
    }

    @Test
    void attachesTransformedPoint() throws IOException {
        // The second point of the last component becomes 15,20 and has to move to 3,4.
        assertPoints(outline(0,
                composite().int16(XY | MORE).int16(1).int8(0, 0)
                        .int16(XY | MORE).int16(1).int8(100, 100)
                        .int16(SCALE).int16(2).int8(1, 1).int16(HALF),
                points(1, 2, 3, 4), points(10, 20, 30, 40)),
                "1.0,2.0 on", "3.0,4.0 on", "101.0,102.0 on", "103.0,104.0 on", "-7.0,-6.0 on", "3.0,4.0 on");
    }

    @Test
    void pointNumbersAreRelativeToTheNestedGlyph() throws IOException {
        Data nested = composite().int16(XY | MORE).int16(2).int8(0, 0).int16(0).int16(2).int8(1, 0);
        assertPoints(outline(0,
                composite().int16(XY | MORE).int16(2).int8(50, 50)
                        .int16(WORDS).int16(1).int16(0).int16(3),
                nested, points(1, 2, 3, 4)),
                "51.0,52.0 on", "53.0,54.0 on",
                // Points 1,2 3,4 3,4 5,6 of the nested glyph, moved by 46,46.
                "47.0,48.0 on", "49.0,50.0 on", "49.0,50.0 on", "51.0,52.0 on");
    }

    @Test
    void nestedTransformsApplyFromTheInside() throws IOException {
        assertPoints(outline(0,
                composite().int16(XY | XY_SCALE).int16(1).int8(1, 1).int16(HALF).int16(ONE),
                composite().int16(XY | TWO_BY_TWO).int16(2).int8(10, 0).int16(0).int16(ONE).int16(-ONE).int16(0),
                points(4, 6)), "3.0,5.0 on");
    }

    @Test
    void sharedGlyphsAreNotCycles() throws IOException {
        Data nested = composite().int16(XY | MORE).int16(2).int8(1, 0).int16(XY).int16(2).int8(2, 0);
        assertPoints(outline(0,
                composite().int16(XY | MORE).int16(1).int8(10, 0)
                        .int16(XY | MORE).int16(2).int8(20, 0)
                        .int16(XY).int16(1).int8(30, 0),
                nested, points(0, 0)), "11.0,0.0 on", "12.0,0.0 on", "20.0,0.0 on", "31.0,0.0 on", "32.0,0.0 on");
    }

    @Test
    void metricsComeFromTheInnermostGlyph() throws IOException {
        Data[] glyphs = {
                composite().int16(XY | USE_MY_METRICS | MORE).int16(1).int8(0, 0).int16(XY).int16(3).int8(0, 0),
                composite().int16(XY | MORE).int16(3).int8(0, 0).int16(XY | USE_MY_METRICS).int16(2).int8(0, 0),
                EMPTY,
                composite().int16(XY).int16(4).int8(0, 0),
                points(0, 0),
                composite().int16(XY | USE_MY_METRICS).int16(3).int8(0, 0),
                composite().int16(XY | USE_MY_METRICS | MORE).int16(2).int8(0, 0)
                        .int16(XY | USE_MY_METRICS).int16(4).int8(0, 0)
        };
        assertEquals(2, outline(0, glyphs).metricsGlyphId());
        assertEquals(2, outline(1, glyphs).metricsGlyphId());
        assertEquals(3, outline(3, glyphs).metricsGlyphId());
        assertEquals(3, outline(5, glyphs).metricsGlyphId());
        assertEquals(4, outline(6, glyphs).metricsGlyphId());
    }

    @Test
    void overlapIsInherited() throws IOException {
        Data[] glyphs = {
                new Data().header(1).int16(0).int16(0).int8(0x71),
                composite().int16(XY).int16(0).int8(0, 0),
                composite().int16(XY | OVERLAP).int16(3).int8(0, 0),
                points(0, 0),
                composite().int16(XY).int16(2).int8(0, 0),
                composite().int16(XY).int16(3).int8(0, 0)
        };
        assertTrue(outline(0, glyphs).overlap());
        assertTrue(outline(1, glyphs).overlap());
        assertTrue(outline(2, glyphs).overlap());
        assertTrue(outline(4, glyphs).overlap());
        assertFalse(outline(5, glyphs).overlap());
    }

    @Test
    void rejectsUnavailablePoints() {
        Data points = points(1, 2, 3, 4);
        assertError("glyph 0: component 1 is attached by preceding point 2, but there are only 2 such points"
                        + " and phantom points are not supported",
                composite().int16(XY | MORE).int16(1).int8(0, 0).int16(0).int16(1).int8(2, 0), points);
        assertError("glyph 0: component 1 is attached by its own point 65535, but there are only 2 such points"
                        + " and phantom points are not supported",
                composite().int16(XY | MORE).int16(1).int8(0, 0).int16(WORDS).int16(1).int16(0).int16(65535), points);
        assertError("glyph 0: component 1 is attached by preceding point 0, but there are only 0 such points"
                        + " and phantom points are not supported",
                composite().int16(XY | MORE).int16(2).int8(0, 0).int16(0).int16(1).int8(0, 0), points, EMPTY);
    }

    @Test
    void nestedGlyphCannotBeAttachedToPointsOfItsParent() {
        assertError("glyph 2: component 1 is attached by preceding point 0, but there are only 0 such points"
                        + " and phantom points are not supported",
                composite().int16(XY | MORE).int16(1).int8(0, 0).int16(XY).int16(2).int8(0, 0),
                points(1, 2),
                composite().int16(XY | MORE).int16(3).int8(0, 0).int16(0).int16(1).int8(0, 0),
                EMPTY);
    }

    @Test
    void rejectsCycles() {
        assertError("glyph 0: glyph is a component of itself", reference(0));
        assertError("glyph 1: glyph is a component of itself", reference(1), reference(2), reference(1));
    }

    @Test
    void reportsMalformedComponent() throws IOException {
        Data[] glyphs = { reference(1), new Data().int8(0), points(1, 2) };
        assertError("glyph 1, offset 0 (file offset 16): unexpected end of data, need 2 bytes, 1 remaining", glyphs);
        assertPoints(outline(2, glyphs), "1.0,2.0 on");
    }

    @Test
    void limitsDepth() throws IOException {
        Data[] glyphs = new Data[66];
        for (int i = 0; i < 65; i++) {
            glyphs[i] = reference(i + 1);
        }
        glyphs[65] = points(1, 2);
        assertPoints(outline(1, glyphs), "1.0,2.0 on");
        assertError("glyph 64: composite glyphs are nested more than 64 levels deep", glyphs);
    }

    @Test
    void countsAllParsedComponentsBeforeDescendingFurther() {
        // Each list is legal on its own. Together they already exceed the limit, even before
        // following the first reference in the second list.
        Data outer = composite().int16(XY | MORE).int16(1).int8(0, 0);
        Data inner = composite().int16(XY | MORE).int16(2).int8(0, 0);
        for (Data glyph : List.of(outer, inner)) {
            for (int i = 1; i < 32767; i++) {
                glyph.int16(XY | MORE).int16(3).int8(0, 0);
            }
            glyph.int16(XY).int16(3).int8(0, 0);
        }
        assertError("glyph 1: outline exceeds 65535 components in total", outer, inner, reference(3), EMPTY);
    }

    @Test
    void limitsExpansionOfEmptyComponents() throws IOException {
        // Every glyph doubles the number of references, although the outline stays empty.
        Data[] glyphs = new Data[17];
        for (int i = 0; i < 16; i++) {
            glyphs[i] = composite()
                    .int16(XY | MORE).int16(i + 1).int8(0, 0)
                    .int16(XY).int16(i + 1).int8(0, 0);
        }
        glyphs[16] = EMPTY;
        assertEquals(0, outline(1, glyphs).pointCount()); // 65534 components
        FontFormatException e = assertThrows(FontFormatException.class, () -> outline(0, glyphs));
        assertTrue(e.getMessage().endsWith("outline exceeds 65535 components in total"), e.getMessage());
    }

    @Test
    void limitsPointCount() throws IOException {
        Data half = new Data().header(1).int16(32767).int16(0);
        for (int i = 0; i < 128; i++) {
            half.int8(0x39, 255); // points at 0,0 without any coordinate data
        }
        Data twice = composite().int16(XY | MORE).int16(1).int8(0, 0).int16(XY).int16(1).int8(1, 0);
        GlyphOutline outline = outline(0, twice, half);
        assertEquals(65536, outline.pointCount());
        assertArrayEquals(new int[] { 32767, 65535 }, contourEnds(outline));
        assertEquals(1, outline.x(65535));
        assertError("glyph 1: outline exceeds 65536 points",
                composite().int16(XY | MORE).int16(1).int8(0, 0)
                        .int16(XY | MORE).int16(2).int8(0, 0)
                        .int16(XY).int16(1).int8(0, 0),
                half, points(0, 0));
    }

    @ParameterizedTest
    @ValueSource(ints = { -1, 1, 65535 })
    void rejectsUnknownGlyph(int glyphId) {
        assertThrows(IndexOutOfBoundsException.class, () -> outline(glyphId, EMPTY));
    }

    private static Data composite() {
        return new Data().header(-1);
    }

    /** Builds a 16-byte composite glyph with a single component. */
    private static Data reference(int glyphId) {
        return composite().int16(XY).int16(glyphId).int8(0, 0);
    }

    private static Data triangle() {
        return new Data().header(1).int16(2).int16(0)
                .int8(1, 0, 1)
                .int16(10).int16(40).int16(-20)
                .int16(20).int16(0).int16(-80);
    }

    /** Builds a single contour of on-curve points from pairs of absolute coordinates. */
    private static Data points(int... coordinates) {
        int count = coordinates.length / 2;
        Data data = new Data().header(1).int16(count - 1).int16(0);
        for (int i = 0; i < count; i++) {
            data.int8(1);
        }
        for (int axis = 0; axis < 2; axis++) {
            int previous = 0;
            for (int i = axis; i < coordinates.length; i += 2) {
                data.int16(coordinates[i] - previous);
                previous = coordinates[i];
            }
        }
        return data;
    }

    private static GlyphOutline outline(int glyphId, Data... glyphs) throws FontFormatException {
        return GlyfTableTest.table(glyphs).outline(glyphId);
    }

    /** Checks the error of the first glyph. */
    private static void assertError(String expected, Data... glyphs) {
        FontFormatException e = assertThrows(FontFormatException.class, () -> outline(0, glyphs));
        assertEquals(expected, e.getMessage());
    }

    private static int[] contourEnds(GlyphOutline outline) {
        int[] ends = new int[outline.contourCount()];
        Arrays.setAll(ends, outline::contourEnd);
        return ends;
    }

    private static void assertPoints(GlyphOutline outline, String... expected) {
        String[] actual = new String[outline.pointCount()];
        Arrays.setAll(actual, i -> outline.x(i) + "," + outline.y(i) + (outline.onCurve(i) ? " on" : " off"));
        assertArrayEquals(expected, actual);
    }
}
