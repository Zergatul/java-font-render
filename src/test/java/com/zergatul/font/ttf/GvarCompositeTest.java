package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.GvarBuilder.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

import static com.zergatul.font.ttf.CompositeGlyphTest.*;
import static com.zergatul.font.ttf.GvarBuilder.INTERMEDIATE;
import static com.zergatul.font.ttf.GvarBuilder.PRIVATE_POINTS;
import static com.zergatul.font.ttf.GvarBuilder.bytes;
import static com.zergatul.font.ttf.GvarOutlineTest.*;
import static com.zergatul.font.ttf.ItemVariationStoreTest.coordinates;
import static com.zergatul.font.ttf.OutlineResolverTest.composite;
import static com.zergatul.font.ttf.OutlineResolverTest.points;
import static com.zergatul.font.ttf.OutlineResolverTest.reference;
import static org.junit.jupiter.api.Assertions.*;

/** Tests the outlines of composite glyphs at a position in the design space. */
class GvarCompositeTest {

    private static final int ONE = 0x4000; // 1.0 as F2Dot14
    private static final int HALF = 0x2000;

    private static final Data EMPTY = new Data();
    private static final byte[] FIXED = new byte[0]; // no variations
    private static final byte[] MALFORMED = { 0 };

    // Placement

    /** Only the innermost glyph has variations. The others have none, or are not even covered by the table. */
    @Test
    void nestedComponentsVaryOnTheirOwn() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(0, 0, 10, 20),
                composite().int16(XY | MORE).int16(0).int8(1, 2).int16(XY | SCALE).int16(0).int8(3, 4).int16(HALF),
                composite().int16(XY).int16(1).int8(100, 0));
        byte[] point = variations(explicit(1, 8, -4));
        for (int glyphCount = 1; glyphCount <= 3; glyphCount++) {
            byte[][] glyphs = new byte[glyphCount][];
            Arrays.fill(glyphs, FIXED);
            glyphs[0] = point;
            GvarTable gvar = GvarTable.read(new FontReader(
                    GvarBuilder.table(1, true, new double[0][], glyphs)), 1, 3);
            // A single point moves its whole contour.
            assertPoints("105,0 115,20 105,3 110,13", gvar, glyf, 2, 0.5);
            assertPoints("5,0 15,20 5,3 10,13", gvar, glyf, 1, 0.5);
            assertPoints("4,-2 14,18", gvar, glyf, 0, 0.5);
            assertPoints("101,2 111,22 103,4 108,14", gvar, glyf, 2, -1);
        }
    }

    /** The numbers are those of components, no matter how many points these have. Omitted ones are not inferred. */
    @Test
    void deltasOfACompositeGlyphMoveItsComponents() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(0, 0, 10, 0, 10, 10), EMPTY,
                composite().int16(XY | MORE).int16(0).int8(0, 0).int16(XY | MORE).int16(1).int8(0, 0)
                        .int16(XY | MORE).int16(0).int8(20, 0).int16(XY).int16(0).int8(40, 0));
        GvarTable gvar = table(1, FIXED, FIXED, variations(
                bytes(3, 2, 0, 2, 3, 2, 5, 7, 99, 2, 0xFF, 1, 99))); // the last point is a phantom point
        assertPoints("5,-1 15,-1 15,9 27,1 37,1 37,11 40,0 50,0 50,10", gvar, glyf, 2, 1);
        gvar = table(1, FIXED, FIXED, variations(bytes(3, 2, 0, 3, 1, 2, 4, 6, 100, 2, 0, 2, 100)));
        assertPoints("2,0 12,0 12,10 20,0 30,0 30,10 43,1 53,1 53,11", gvar, glyf, 2, 0.5);
    }

    /** The matrix applies to the moved points, and to the moved offset only if the font requests it. */
    @ParameterizedTest
    @CsvSource({
            "0, '128.5,46.5'",
            UNSCALED_OFFSET + ", '128.5,46.5'",
            SCALED_OFFSET + ", '119.75,42.125'",
            (SCALED_OFFSET | UNSCALED_OFFSET) + ", '128.5,46.5'",
    })
    void movedOffsetsCanBeScaled(int flags, String expected) throws FontFormatException {
        // x' = x - 0.5y, y' = 0.25x + 0.5y
        GlyfTable glyf = GlyfTableTest.table(points(100, 0), composite().int16(XY | TWO_BY_TWO | flags).int16(0)
                .int8(10, 20).int16(ONE).int16(HALF / 2).int16(-HALF).int16(HALF));
        GvarTable gvar = table(1, variations(explicit(0, 24, 4)), variations(explicit(0, 15, -5)));
        // The point moves to 112,2 and becomes 111,29. The offset is 17.5,17.5, which can become 8.75,13.125.
        assertPoints(expected, gvar, glyf, 1, 0.5);
    }

    @Test
    void nothingIsRounded() throws FontFormatException {
        // The flag for rounding only matters for grid-fitted glyphs.
        GlyfTable glyf = GlyfTableTest.table(points(1, 1),
                composite().int16(XY | ROUND | SCALE | SCALED_OFFSET).int16(0).int8(1, 3).int16(HALF));
        GvarTable gvar = table(1, variations(explicit(0, 1, 0)), variations(explicit(0, 0, 1)));
        GlyphOutline outline = gvar.outline(glyf, 1, coordinates(0.00006103515625));
        assertEquals(1 + 0.5 / 16384, outline.x(0));
        assertEquals(2 + 0.5 / 16384, outline.y(0));
    }

    /** Points are matched after the variations and the matrix of the component. */
    @Test
    void componentsFollowVaryingPoints() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(0, 0, 100, 100), points(10, 0, 20, 40),
                composite().int16(XY | MORE).int16(0).int8(5, 5).int16(SCALE | MORE).int16(1).int8(1, 1).int16(HALF)
                        .int16(XY).int16(1).int8(0, 0));
        byte[] parent = variations(bytes(2, 1, 0, 1, 1, 4, 6, 1, 0, 0));
        byte[] child = variations(bytes(2, 1, 0, 1, 1, 0, 8, 1, 0, 16));
        // The parent point becomes 106,100 and moves to 111,105. The child point becomes 28,56 and is scaled to 14,28.
        assertPoints("9,5 111,105 102,77 111,105 10,0 28,56",
                table(1, parent, child, FIXED), glyf, 2, 1);
        // The attached component only follows the first one, no matter how large its own deltas are.
        byte[] offsets = variations(bytes(3, 2, 0, 1, 1, 2, 2, 120, 3, 2, 4, 120, 5));
        assertPoints("11,9 113,109 104,81 113,109 13,5 31,61",
                table(1, parent, child, offsets), glyf, 2, 1);
        assertPoints("8,7 109,107 102,83 109,107 11.5,2.5 25.5,50.5",
                table(1, parent, child, offsets), glyf, 2, 0.5);
    }

    /** The deltas of an attached component have no effect, but they are still a part of the data. */
    @Test
    void deltasOfAttachedComponentsAreIgnored() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(1, 2, 3, 4), composite()
                .int16(XY | MORE).int16(0).int8(0, 0).int16(0).int16(0).int8(1, 0));
        for (byte[] data : new byte[][] { FIXED, variations(explicit(1, 100, 50)), variations(bytes(2, 1, 1, 1,
                1, 100, 100, 1, 50, 50)) }) {
            assertPoints("1,2 3,4 3,4 5,6", table(1, FIXED, data), glyf, 1, 1);
        }
        GvarTable malformed = table(1, FIXED, variations(bytes(1, 0, 1, 0xC0, 0xC0)));
        assertError("run of deltas has conflicting flags", () -> malformed.outline(glyf, 1, coordinates(1)));
    }

    /** Numbers refer to the points of the nested glyph after its own components have been placed. */
    @Test
    void componentsCanBeAttachedToPointsOfNestedGlyphs() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(0, 0, 10, 0),
                composite().int16(XY | MORE).int16(0).int8(0, 0).int16(0).int16(0).int8(1, 0),
                composite().int16(XY | MORE).int16(0).int8(50, 0).int16(0).int16(1).int8(1, 3));
        GvarTable gvar = table(1, variations(bytes(2, 1, 0, 1, 1, 0, 20, 0x81)), variations(explicit(0, 5, 7)),
                variations(explicit(0, 0, 10)));
        assertPoints("5,7 35,7 35,7 65,7", gvar, glyf, 1, 1);
        assertPoints("50,10 80,10 20,10 50,10 50,10 80,10", gvar, glyf, 2, 1);
        assertPoints("50,5 70,5 30,5 50,5 50,5 70,5", gvar, glyf, 2, 0.5);
    }

    @Test
    void everyReferenceUsesTheSamePosition() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(0, 0), composite().int16(XY | MORE).int16(0).int8(1, 0)
                .int16(XY | XY_SCALE | MORE).int16(0).int8(2, 0).int16(-ONE).int16(ONE).int16(XY).int16(0).int8(3, 0));
        GvarTable gvar = table(2, GvarBuilder.glyph(null,
                new Tuple(OWN, new double[] { 1, 0 }, explicit(0, 20, 0)),
                new Tuple(OWN, new double[] { 0, 1 }, explicit(0, 0, 16))), FIXED);
        assertPoints("11,4 -8,4 13,4", gvar, glyf, 1, 0.5, 0.25);
        assertPoints("1,4 2,4 3,4", gvar, glyf, 1, -1, 0.25);
    }

    /** Bakes integer deltas into the glyphs of a static font, whose outlines have to be the same. */
    @Test
    void outlinesMatchAStaticFontWithTheSameShapes() throws FontFormatException {
        Random random = new Random(47);
        int attached = 0;
        int nested = 0;
        for (int i = 0; i < 1000; i++) {
            int count = 3 + random.nextInt(8);
            Data[] fixed = new Data[count];
            Data[] moved = new Data[count];
            byte[][] variations = new byte[count][];
            int[] pointCounts = new int[count];
            for (int glyphId = 0; glyphId < count; glyphId++) {
                if (glyphId < 2 || random.nextInt(3) == 0) {
                    int points = pointCounts[glyphId] = 1 + random.nextInt(5);
                    int[] coordinates = random.ints(2 * points, -99, 100).toArray();
                    int[] deltas = random.ints(2 * points, -99, 100).toArray();
                    fixed[glyphId] = points(coordinates);
                    moved[glyphId] = points(add(coordinates, deltas));
                    variations[glyphId] = variations(pack(deltas));
                    continue;
                }
                int components = 1 + random.nextInt(4);
                fixed[glyphId] = composite();
                moved[glyphId] = composite();
                int[] deltas = random.ints(2 * components, -20, 21).toArray();
                for (int j = 0; j < components; j++) {
                    int child = random.nextInt(glyphId);
                    boolean isAttached = j > 0 && random.nextInt(3) == 0;
                    int flags = (isAttached ? 0 : XY) | (j < components - 1 ? MORE : 0)
                            | (random.nextBoolean() ? TWO_BY_TWO : 0) | (random.nextBoolean() ? SCALED_OFFSET : 0);
                    int x = isAttached ? random.nextInt(Math.min(256, pointCounts[glyphId])) : random.nextInt(-99, 100);
                    int y = isAttached ? random.nextInt(Math.min(256, pointCounts[child])) : random.nextInt(-99, 100);
                    int[] matrix = random.ints((flags & TWO_BY_TWO) == 0 ? 0 : 4, -4, 5).map(v -> v * 0x1000).toArray();
                    for (Data data : new Data[] { fixed[glyphId], moved[glyphId] }) {
                        boolean adjusts = data == moved[glyphId] && !isAttached;
                        data.int16(flags).int16(child).int8(
                                adjusts ? x + deltas[2 * j] : x, adjusts ? y + deltas[2 * j + 1] : y);
                        IntStream.of(matrix).forEach(data::int16);
                    }
                    pointCounts[glyphId] += pointCounts[child];
                    attached += isAttached ? 1 : 0;
                    nested += pointCounts[child] > 5 ? 1 : 0;
                }
                variations[glyphId] = variations(pack(deltas));
            }
            GlyfTable glyf = GlyfTableTest.table(fixed);
            GlyfTable expected = GlyfTableTest.table(moved);
            GvarTable gvar = table(1, variations);
            for (int glyphId = 0; glyphId < count; glyphId++) {
                assertSame(expected.outline(glyphId), gvar.outline(glyf, glyphId, coordinates(1)));
                assertSame(glyf.outline(glyphId), gvar.outline(glyf, glyphId, coordinates(-1)));
            }
        }
        assertTrue(attached > 1000 && nested > 500, attached + " attached and " + nested + " nested components");
    }

    // Everything else in an outline

    @Test
    void onlyCoordinatesChange() throws FontFormatException {
        // The glyphs 1 and 2 declare overlaps, one of them only in the flag of its first point.
        GlyfTable glyf = GlyfTableTest.table(points(0, 0),
                new Data().header(1).int16(1).int16(0).int8(0x41, 0).int16(0).int16(5).int16(0).int16(0),
                composite().int16(XY | OVERLAP).int16(0).int8(0, 0),
                composite().int16(XY | MORE).int16(1).int8(0, 0).int16(XY | USE_MY_METRICS).int16(4).int8(0, 0),
                composite().int16(XY | USE_MY_METRICS | MORE).int16(1).int8(0, 0)
                        .int16(XY | USE_MY_METRICS).int16(5).int8(0, 0),
                EMPTY,
                composite().int16(XY).int16(0).int8(0, 0),
                composite().int16(XY).int16(2).int8(0, 0));
        byte[] point = variations(explicit(0, 10, 10));
        GvarTable gvar = table(1, point, point, point, point, point, point, point, point);
        int[] metrics = { 0, 1, 2, 5, 5, 5, 6, 7 };
        boolean[] overlaps = { false, true, true, true, true, false, false, true };
        for (int glyphId = 0; glyphId < metrics.length; glyphId++) {
            GlyphOutline expected = glyf.outline(glyphId);
            GlyphOutline actual = gvar.outline(glyf, glyphId, coordinates(0.5));
            assertEquals(metrics[glyphId], actual.metricsGlyphId());
            assertEquals(overlaps[glyphId], actual.overlap());
            assertSameStructure(expected, actual);
            assertEquals(glyphId == 5, format(expected).equals(format(actual)));
        }
        assertPoints("10,10 15,10 10,10 15,10", gvar, glyf, 3, 0.5);
        assertEquals(4, gvar.outline(glyf, 3, coordinates(0.5)).componentCount());
    }

    @Test
    void theDefaultInstanceNeverChanges() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(1, 2),
                composite().int16(XY | SCALE).int16(0).int8(3, 4).int16(HALF), EMPTY);
        GvarTable malformed = table(1, MALFORMED, MALFORMED, MALFORMED);
        // The region has no peak on any axis, so its scalar is 1 everywhere.
        byte[] everywhere = GvarBuilder.glyph(null, new Tuple(OWN, new double[] { 0 }, explicit(0, 10, 10)));
        GvarTable regions = table(1, everywhere, everywhere, everywhere);
        for (int glyphId = 0; glyphId < 3; glyphId++) {
            for (GvarTable gvar : new GvarTable[] { malformed, regions }) {
                assertSame(glyf.outline(glyphId), gvar.outline(glyf, glyphId, coordinates(0)));
            }
        }
        assertPoints("18.5,20", regions, glyf, 1, 0.1);
    }

    /** Glyphs without components behave in the same way as with their own description. */
    @Test
    void otherGlyphsUseTheirOwnVariations() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(1, 2, 3, 4), EMPTY, new Data().header(0));
        GvarTable gvar = table(1, variations(explicit(1, 8, 0)), MALFORMED, MALFORMED);
        for (int glyphId = 0; glyphId < 3; glyphId++) {
            for (double coordinate : new double[] { -1, 0, 0.5 }) {
                assertSame(gvar.outline(glyphId, glyf.glyph(glyphId), coordinates(coordinate)),
                        gvar.outline(glyf, glyphId, coordinates(coordinate)));
            }
        }
        assertPoints("5,2 7,4", gvar, glyf, 0, 0.5);
    }

    // Malformed data

    @Test
    void malformedVariationsOnlyMatterWhereTheyApply() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(1, 2), EMPTY, new Data().header(0),
                reference(0), reference(1), reference(2), reference(3));
        byte[] invalid = bytes(1, 0, 6, 0x80, 0x80); // no such point
        byte[] simple = GvarBuilder.glyph(null, new Tuple(OWN, new double[] { 1 }, explicit(0, 4, 4)),
                new Tuple(OWN | INTERMEDIATE, new double[] { 0.75, 0.5, 1 }, invalid));
        byte[] parent = GvarBuilder.glyph(null, new Tuple(OWN, new double[] { -1 }, invalid));
        GvarTable gvar = table(1, simple, MALFORMED, MALFORMED, parent, FIXED, FIXED, FIXED);
        for (int glyphId : new int[] { 3, 6 }) {
            assertPoints("3,4", gvar, glyf, glyphId, 0.5);
            assertPoints("5,6", gvar, glyf, glyphId, 1);
            assertPoints("1,2", gvar, glyf, glyphId, 0);
            assertError("variations of glyph 0, tuple variation 1, offset 2: point 6 does not exist",
                    () -> gvar.outline(glyf, glyphId, coordinates(0.75)));
            assertError("variations of glyph 3, tuple variation 0, offset 2: point 6 does not exist",
                    () -> gvar.outline(glyf, glyphId, coordinates(-0.5)));
        }
        // Components without contours are never affected by their variations, but by those of the composite glyph.
        for (int glyphId : new int[] { 4, 5 }) {
            assertPoints("", gvar, glyf, glyphId, 0.75);
        }
        GvarTable all = table(1, FIXED, FIXED, FIXED, FIXED, MALFORMED, FIXED, FIXED);
        assertError("variations of glyph 4", () -> all.outline(glyf, 4, coordinates(0.75)));
    }

    @Test
    void malformedGlyphsAreStillRejected() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(1, 2), new Data().int8(0), reference(1), reference(3),
                reference(5), reference(4),
                composite().int16(XY | MORE).int16(0).int8(0, 0).int16(0).int16(0).int8(1, 0),
                composite().int16(XY | MORE).int16(0).int8(0, 0).int16(0).int16(0).int8(0, 1));
        // The variations of glyphs on the path are fine, so they are not what fails.
        byte[] point = variations(explicit(0, 1, 1));
        GvarTable gvar = table(1, point, point, point, point, point, point, point, point);
        String[] errors = { null, "unexpected end of data", "glyph 1, offset 0",
                "glyph 3: glyph is a component of itself",
                "glyph 4: glyph is a component of itself", "glyph 5: glyph is a component of itself",
                "glyph 6: component 1 is attached by preceding point 1, but there are only 1 such points and phantom"
                        + " points are not supported",
                "glyph 7: component 1 is attached by its own point 1, but there are only 1 such points and phantom"
                        + " points are not supported" };
        for (int glyphId = 1; glyphId < errors.length; glyphId++) {
            int id = glyphId;
            for (double coordinate : new double[] { 0, 0.5 }) {
                assertError(errors[glyphId], () -> gvar.outline(glyf, id, coordinates(coordinate)));
            }
        }
    }

    @Test
    void argumentsNeedToBelongToTheFont() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(1, 2), reference(0));
        GvarTable gvar = table(1, FIXED, FIXED);
        for (double coordinate : new double[] { 0, 1 }) {
            for (int glyphId : new int[] { -1, 2 }) {
                assertThrows(IndexOutOfBoundsException.class,
                        () -> gvar.outline(glyf, glyphId, coordinates(coordinate)));
            }
            GvarTable other = table(1, FIXED, FIXED, FIXED);
            assertEquals("There are outlines of 2 glyphs, but the variations are for a font with 3",
                    assertThrows(IllegalArgumentException.class,
                            () -> other.outline(glyf, 1, coordinates(coordinate))).getMessage());
            assertEquals("There are coordinates for 2 axes, but the font has 1",
                    assertThrows(IllegalArgumentException.class,
                            () -> gvar.outline(glyf, 1, coordinates(coordinate, coordinate))).getMessage());
        }
    }

    @Test
    void damagedDataCausesNoOtherExceptions() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(points(0, 0, 10, 5, 20, 20),
                composite().int16(XY | MORE).int16(0).int8(0, 0).int16(SCALE).int16(0).int8(1, 2).int16(HALF),
                composite().int16(XY | MORE).int16(1).int8(0, 0).int16(XY | SCALE | SCALED_OFFSET).int16(1)
                        .int8(9, 9).int16(HALF));
        byte[] glyph = GvarBuilder.glyph(bytes(2, 1, 0, 1), new Tuple(0, new double[0], bytes(1, 5, 9, 1, 1, 2)),
                new Tuple(PRIVATE_POINTS | INTERMEDIATE, new double[] { 0.25, 1 }, explicit(1, 7, 7)),
                new Tuple(OWN, new double[] { 0.5 }, explicit(0, 3, 4)),
                new Tuple(1, new double[0], bytes(0x81, 0x81)));
        byte[] data = GvarBuilder.table(1, false, new double[][] { { 1 }, { -1 } }, glyph, glyph, glyph);
        Random random = new Random(47);
        int accepted = 0;
        for (int i = 0; i < 50_000; i++) {
            byte[] damaged = data.clone();
            for (int j = random.nextInt(3); j >= 0; j--) {
                damaged[random.nextInt(damaged.length)] = (byte) random.nextInt(256);
            }
            try {
                GlyphOutline outline = GvarTable.read(new FontReader(damaged), 1, 3)
                        .outline(glyf, 2, coordinates(random.nextInt(-4, 5) / 4.0));
                assertEquals(12, outline.pointCount());
                for (int point = 0; point < 12; point++) {
                    assertTrue(Double.isFinite(outline.x(point)) && Double.isFinite(outline.y(point)));
                }
                accepted++;
            } catch (FontFormatException _) {
                // expected for many of them
            }
        }
        assertTrue(accepted > 1000 && accepted < 50_000, accepted + " were accepted");
    }

    // Limits

    @Test
    void limitsOfOutlinesStillApply() throws FontFormatException {
        Data[] chain = new Data[66];
        for (int i = 0; i < 65; i++) {
            chain[i] = reference(i + 1);
        }
        chain[65] = points(1, 2);
        byte[][] offsets = new byte[66][];
        Arrays.fill(offsets, variations(explicit(0, 1, -1)));
        GlyfTable deep = GlyfTableTest.table(chain);
        assertPoints("66,-63", table(1, offsets), deep, 1, 1); // 64 offsets and the point itself
        assertError("glyph 64: composite glyphs are nested more than 64 levels deep",
                () -> table(1, offsets).outline(deep, 0, coordinates(1)));

        // Every glyph doubles the number of references, although the outline stays empty.
        Data[] glyphs = new Data[17];
        for (int i = 0; i < 16; i++) {
            glyphs[i] = composite().int16(XY | MORE).int16(i + 1).int8(0, 0).int16(XY).int16(i + 1).int8(0, 0);
        }
        glyphs[16] = EMPTY;
        byte[][] fixed = new byte[17][];
        Arrays.fill(fixed, variations(explicit(0, 1, 1)));
        GlyfTable wide = GlyfTableTest.table(glyphs);
        assertPoints("", table(1, fixed), wide, 1, 1);
        assertError("outline exceeds 65535 components in total",
                () -> table(1, fixed).outline(wide, 0, coordinates(1)));

        // The limits are checked before the variations of the glyph that exceeds them.
        GlyfTable large = GlyfTableTest.table(largest(), points(0, 0),
                composite().int16(XY | MORE).int16(0).int8(0, 0).int16(XY).int16(1).int8(0, 0), reference(0));
        GvarTable gvar = table(1, variations(explicit(0, 1, 1)), MALFORMED, FIXED, FIXED);
        assertError("glyph 1: outline exceeds 65536 points", () -> gvar.outline(large, 2, coordinates(1)));
        GlyphOutline outline = gvar.outline(large, 3, coordinates(1));
        assertEquals(65536, outline.pointCount());
        assertEquals(1, outline.x(65535));
    }

    /**
     * Repeated components with little data and few points or none, whose variations take much time. They fail with an
     * error instead, while a single reference is no problem.
     */
    @ParameterizedTest
    @ValueSource(strings = { "inactive", "active", "repeated points", "unused points", "nested", "empty", "axes" })
    void limitsTheTotalWork(String type) throws FontFormatException {
        int axisCount = type.equals("axes") ? 1000 : 1;
        double[][] peaks = new double[2][axisCount]; // Only the first one applies.
        peaks[0][0] = 1;
        peaks[1][0] = -1;
        int peak = type.equals("inactive") || type.equals("unused points") ? 1 : 0;
        byte[] points = type.endsWith("points") ? manyPoints() : bytes(1, 0, 0);
        int[] zeros = new int[type.equals("repeated points") ? 1024 : 2]; // two axes with up to 512 runs
        Arrays.fill(zeros, type.equals("repeated points") ? 0xBF : 0x80);
        if (zeros.length == 1024) {
            zeros[511] = zeros[1023] = 0xBE; // There are only 32,767 deltas.
        }
        Tuple[] tuples = new Tuple[type.equals("unused points") ? 1 : 4095];
        Arrays.fill(tuples, new Tuple(peak, new double[0], bytes(zeros)));

        Data repeated = composite();
        int references = 32767;
        for (int i = 0; i < references; i++) {
            repeated.int16(i < references - 1 ? XY | MORE : XY).int16(0).int8(0, 0);
        }
        GlyfTable glyf = GlyfTableTest.table(type.equals("nested") ? reference(2) : type.equals("empty")
                ? reference(3) : points(0, 0), repeated, points(0, 0), EMPTY);
        GvarTable gvar = GvarTable.read(new FontReader(GvarBuilder.table(axisCount, true, peaks,
                GvarBuilder.glyph(points, tuples), FIXED, FIXED, FIXED)), axisCount, 4);
        double[] position = new double[axisCount];
        position[0] = 1;
        int pointCount = type.equals("empty") ? 0 : 1;
        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            assertEquals(pointCount, gvar.outline(glyf, 0, coordinates(position)).pointCount());
            assertError("glyph 1: variations of all components need more than 268435456 steps",
                    () -> gvar.outline(glyf, 1, coordinates(position)));
        });
        assertEquals(references * pointCount,
                gvar.outline(glyf, 1, coordinates(new double[axisCount])).pointCount());
    }

    /** Thousands of times more than in real fonts. A glyph without components has no limit except for the format. */
    @Test
    void largeGlyphsStayWithinTheLimit() throws FontFormatException {
        Tuple[] tuples = new Tuple[4095];
        Arrays.fill(tuples, new Tuple(PRIVATE_POINTS, new double[0], bytes(1, 0, 0, 0, 127, 0, 0x80)));
        GlyfTable glyf = GlyfTableTest.table(largest(), reference(0), reference(1));
        for (int count : new int[] { 4000, 4095 }) {
            GvarTable gvar = GvarTable.read(new FontReader(GvarBuilder.table(1, true, new double[][] { { 1 } },
                    GvarBuilder.glyph(null, Arrays.copyOf(tuples, count)))), 1, 3);
            GlyphOutline simple = gvar.outline(glyf, 0, coordinates(0.5));
            assertEquals(count * 63.5, simple.x(65535));
            Executable nested = () -> assertEquals(count * 63.5, gvar.outline(glyf, 2, coordinates(0.5)).x(65535));
            if (count == 4000) {
                assertDoesNotThrow(nested);
            } else {
                assertError("glyph 2: variations of all components need more than", nested);
            }
        }
    }

    /** Every request has its own budget. */
    @Test
    void requestsDoNotAffectEachOther() throws FontFormatException {
        Tuple[] tuples = new Tuple[4095];
        Arrays.fill(tuples, new Tuple(PRIVATE_POINTS, new double[0], bytes(1, 0, 0, 0, 1, 0, 0)));
        Data wide = composite();
        for (int i = 0; i < 1000; i++) {
            wide.int16(i < 999 ? XY | MORE : XY).int16(0).int8(0, 0);
        }
        GlyfTable glyf = GlyfTableTest.table(points(0, 0), wide);
        GvarTable gvar = GvarTable.read(new FontReader(GvarBuilder.table(
                1, true, new double[][] { { 1 } }, GvarBuilder.glyph(null, tuples))), 1, 2);
        for (int i = 0; i < 3; i++) { // Each one takes more than half of the budget.
            assertEquals(4095, gvar.outline(glyf, 1, coordinates(1)).x(999));
        }
    }

    // Helpers

    /** Returns variations with a single region, which reaches from 0 to 1. */
    private static byte[] variations(byte[] deltas) {
        return GvarBuilder.glyph(null, new Tuple(OWN, new double[] { 1 }, deltas));
    }

    /** Packs deltas for the first points in pairs of x and y, and none for the phantom points. */
    private static byte[] pack(int[] deltas) {
        int count = deltas.length / 2;
        List<Integer> data = new ArrayList<>(List.of(count, count - 1, 0));
        IntStream.range(1, count).forEach(_ -> data.add(1));
        for (int axis = 0; axis < 2; axis++) {
            data.add(count - 1);
            for (int i = axis; i < deltas.length; i += 2) {
                data.add(deltas[i]);
            }
        }
        return bytes(data.stream().mapToInt(Integer::intValue).toArray());
    }

    private static int[] add(int[] a, int[] b) {
        return IntStream.range(0, a.length).map(i -> a[i] + b[i]).toArray();
    }

    /** Builds a contour with the largest possible number of points, all of them at 0,0. */
    private static Data largest() {
        Data data = new Data().header(1).int16(65535).int16(0);
        for (int i = 0; i < 256; i++) {
            data.int8(0x39, 255);
        }
        return data;
    }

    /** Packs the largest possible number of points, all of which are the first one. */
    private static byte[] manyPoints() {
        Data data = new Data().int16(0xFFFF);
        for (int i = 0; i < 32767; i++) {
            if (i % 128 == 0) {
                data.int8(Math.min(32767 - i, 128) - 1);
            }
            data.int8(0);
        }
        return data.toArray();
    }

    private static void assertPoints(String expected, GvarTable gvar, GlyfTable glyf, int glyphId, double... position)
            throws FontFormatException {
        assertEquals(expected, format(gvar.outline(glyf, glyphId, coordinates(position))));
    }

    private static void assertSame(GlyphOutline expected, GlyphOutline actual) {
        assertEquals(format(expected), format(actual));
        assertSameStructure(expected, actual);
    }

    private static void assertSameStructure(GlyphOutline expected, GlyphOutline actual) {
        assertEquals(expected.pointCount(), actual.pointCount());
        assertEquals(expected.contourCount(), actual.contourCount());
        for (int i = 0; i < expected.contourCount(); i++) {
            assertEquals(expected.contourEnd(i), actual.contourEnd(i));
        }
        for (int i = 0; i < expected.pointCount(); i++) {
            assertEquals(expected.onCurve(i), actual.onCurve(i));
        }
        assertEquals(expected.overlap(), actual.overlap());
        assertEquals(expected.metricsGlyphId(), actual.metricsGlyphId());
        assertEquals(expected.componentCount(), actual.componentCount());
    }
}
