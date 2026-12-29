package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.GvarBuilder.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayOutputStream;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.Random;
import java.util.StringJoiner;
import java.util.stream.IntStream;

import static com.zergatul.font.ttf.GlyphDeltasTest.contour;
import static com.zergatul.font.ttf.GvarBuilder.*;
import static com.zergatul.font.ttf.ItemVariationStoreTest.coordinates;
import static org.junit.jupiter.api.Assertions.*;

/** Tests how variations apply at a position in the design space, from the scalars of regions to the outline. */
class GvarOutlineTest {

    private static final int OWN = EMBEDDED_PEAK | PRIVATE_POINTS;

    // Regions

    /** Without a start and end of its own, a region reaches from 0 to its peak and ends there. */
    @ParameterizedTest
    @CsvSource({
            "1, 0.25, 0.25", "1, 1, 1", "1, -0.5, 0", "1, 0, 0", "-1, -0.75, 0.75", "-1, 0.75, 0",
            "0.5, 0.125, 0.25", "0.5, 0.5, 1", "0.5, 0.50006103515625, 0", "0.5, 1, 0", "-0.5, -1, 0",
            "0.00006103515625, 0.00006103515625, 1", "0.00006103515625, 1, 0",
            // Nothing refers to the axis.
            "0, 0, 1", "0, 0.5, 1", "0, -1, 1",
            // The format can store peaks that no instance reaches.
            "1.5, 0.75, 0.5", "-2, -1, 0.5", "-2, 1, 0",
    })
    void regionsBeginAtZeroUnlessTheyAreIntermediate(double peak, double coordinate, double scalar) {
        assertEquals(scalar, region(peak).scalar(coordinates(coordinate)));
    }

    @ParameterizedTest
    @CsvSource({
            "0.25, 0.5, 1, 0.25, 0", "0.25, 0.5, 1, 0.375, 0.5", "0.25, 0.5, 1, 0.5, 1", "0.25, 0.5, 1, 0.875, 0.25",
            "0.25, 0.5, 1, 1, 0", "0.25, 0.5, 1, 0, 0", "0.25, 0.5, 1, -0.5, 0",
            "-1, -0.75, -0.25, -0.875, 0.5", "-1, -0.75, -0.25, -0.5, 0.5", "-1, -0.75, -0.25, 0, 0",
            // The peak counts even if it is the start, the end or both.
            "0.5, 0.5, 1, 0.5, 1", "0.5, 0.5, 1, 0.75, 0.5", "0.5, 0.5, 1, 0.25, 0", "0, 0.5, 0.5, 0.5, 1",
            "0, 0.5, 0.5, 0.75, 0", "0.5, 0.5, 0.5, 0.5, 1", "0.5, 0.5, 0.5, 0.75, 0",
            // Axes with a peak of 0 are ignored, no matter what the start and end are.
            "0, 0, 0, 0.5, 1", "-1, 0, 1, 0.5, 1", "0.25, 0, 0.75, 1, 1", "1, 0, -1, -1, 1",
            // So are those with values in the wrong order or on both sides of 0.
            "0.75, 0.5, 1, 0.25, 1", "0, 0.5, 0.25, 1, 1", "1, 0.5, 0, 0.5, 1", "-0.5, 0.5, 1, 0.75, 1",
            "-1, -0.5, 0.5, 1, 1",
            // Values beyond the range are used as they are.
            "0, 1, 2, 1, 1", "0.5, 1.5, 1.75, 1, 0.5", "-2, -1, 0, -0.5, 0.5",
    })
    void intermediateRegionsUseTheirOwnStartAndEnd(
            double start, double peak, double end, double coordinate, double scalar) {
        assertEquals(scalar, intermediate(start, peak, end).scalar(coordinates(coordinate)));
    }

    @Test
    void scalarsOfAllAxesAreMultiplied() {
        assertEquals(0.125, region(1, -1).scalar(coordinates(0.5, -0.25)));
        assertEquals(0, region(1, -1).scalar(coordinates(0.5, 0.25)));
        assertEquals(0.5, region(1, 0).scalar(coordinates(0.5, 0.25)));
        assertEquals(1, region(0, 0).scalar(coordinates(0.5, 0.25)));
        assertEquals(1 / 3.0, region(0.75).scalar(coordinates(0.25))); // not rounded
        // The invalid first axis does not affect the second one.
        assertEquals(0.5, intermediate(1, 0.5, 1, 0.25, 0.5, 1).scalar(coordinates(0.1, 0.75)));
        for (NormalizedCoordinates other : new NormalizedCoordinates[] { coordinates(1), coordinates(0, 0, 0) }) {
            String message = assertThrows(IllegalArgumentException.class, () -> region(1, 1).scalar(other))
                    .getMessage();
            assertEquals("There are coordinates for " + other.axisCount() + " axes, but the region has 2", message);
        }
    }

    /** Both kinds of regions share the algorithm, but not how they are stored. */
    @Test
    void scalarsAreTheSameAsInItemVariationStores() throws FontFormatException {
        Random random = new Random(46);
        int partial = 0;
        for (int i = 0; i < 20_000; i++) {
            int axisCount = 1 + random.nextInt(3);
            double[] values = random.ints(3 * axisCount, -6, 7).mapToDouble(value -> value / 4.0).toArray();
            double[] peaks = Arrays.copyOf(values, axisCount);
            double[] bounds = Arrays.copyOfRange(values, axisCount, 3 * axisCount);
            double[] region = IntStream.range(0, axisCount).boxed().flatMapToDouble(axis -> Arrays.stream(
                    new double[] { bounds[axis], peaks[axis], bounds[axisCount + axis] })).toArray();
            NormalizedCoordinates position = new NormalizedCoordinates(
                    random.ints(axisCount, -0x4000, 0x4001).toArray());
            double expected = ItemVariationStore.read(new FontReader(
                            Cff2Builder.store(axisCount, new double[][] { region }, new int[] { 0 })))
                    .scalars(position).get(0)[0];
            assertEquals(expected, new TupleRegion(axisCount, fixed(peaks), 0, Optional.of(fixed(bounds)))
                    .scalar(position), Arrays.toString(region) + " at " + position);
            partial += expected > 0 && expected < 1 ? 1 : 0;
        }
        assertTrue(partial > 500, partial + " scalars are between 0 and 1");
    }

    // Combinations

    /** A design with a master at the end of each axis, one for both together, and one halfway along the first. */
    @Test
    void axesAndVariationsInteract() throws FontFormatException {
        Glyph glyph = contour(0, 0, 100, 0, 100, 100);
        GvarTable table = table(2, GvarBuilder.glyph(null,
                new Tuple(OWN, new double[] { 1, 0 }, all(3, 40, 0)),
                new Tuple(OWN, new double[] { 0, 1 }, all(3, 0, 8)),
                new Tuple(OWN, new double[] { 1, 1 }, all(3, -16, 4)),
                new Tuple(OWN | INTERMEDIATE, new double[] { 0.5, 0, 0, 0, 1, 0 }, all(3, 6, 2)),
                new Tuple(OWN, new double[] { -1, 0 }, all(3, -20, 0))));
        assertPoints("0,0 100,0 100,100", table, glyph, 0, 0);
        assertPoints("40,0 140,0 140,100", table, glyph, 1, 0);
        assertPoints("0,8 100,8 100,108", table, glyph, 0, 1);
        assertPoints("24,12 124,12 124,112", table, glyph, 1, 1);
        assertPoints("26,2 126,2 126,102", table, glyph, 0.5, 0);
        // 0.75 of the first, 0.5 of the second, 0.375 of both and 0.5 of the intermediate one
        assertPoints("27,6.5 127,6.5 127,106.5", table, glyph, 0.75, 0.5);
        assertPoints("-5,2 95,2 95,102", table, glyph, -0.25, 0.25);
        assertPoints("0,0 100,0 100,100", table, glyph, 0, -1);
    }

    /** Points that an earlier variation has moved are still between the same references as in the font. */
    @Test
    void deltasAreInferredFromTheDefaultOutline() throws FontFormatException {
        Glyph glyph = contour(0, 0, 50, 0, 100, 0);
        Tuple moves = new Tuple(OWN, new double[] { 1 }, explicit(1, 40, 0));
        Tuple stretches = new Tuple(OWN, new double[] { 1 }, bytes(2, 1, 0, 2, 1, 0, 100, 0x81));
        // A single point moves the whole contour. Then the middle is halfway between the others.
        for (Tuple[] tuples : new Tuple[][] { { moves, stretches }, { stretches, moves } }) {
            GvarTable table = table(1, GvarBuilder.glyph(null, tuples));
            assertPoints("40,0 140,0 240,0", table, glyph, 1);
            assertPoints("20,0 95,0 170,0", table, glyph, 0.5);
        }
        // This one crosses the others, which would change what comes later if it were not for the default outline.
        Tuple crosses = new Tuple(OWN, new double[] { 1 }, bytes(3, 2, 0, 1, 1, 2, 0, 90, 0, 0x82));
        for (Tuple[] tuples : new Tuple[][] { { crosses, stretches }, { stretches, crosses } }) {
            assertPoints("0,0 190,0 200,0", table(1, GvarBuilder.glyph(null, tuples)), glyph, 1);
        }
    }

    /** References with the same coordinate have no effect if their deltas differ, even if the scaled ones are close. */
    @Test
    void scalarsApplyAfterDeltasAreInferred() throws FontFormatException {
        Glyph glyph = contour(10, 0, 20, 0, 10, 0, 0, 0);
        GvarTable table = table(1, GvarBuilder.glyph(null,
                new Tuple(OWN, new double[] { 1 }, bytes(2, 1, 0, 2, 1, 4, 5, 0x81))));
        assertPoints("11,0 20,0 11.25,0 0,0", table, glyph, 0.25);
    }

    @Test
    void coordinatesStayFractional() throws FontFormatException {
        Glyph glyph = contour(0, 0, 1, -1, 3, -3);
        GvarTable table = table(1, GvarBuilder.glyph(null,
                new Tuple(OWN, new double[] { 1 }, bytes(2, 1, 0, 2, 1, 0, 1, 1, 0, 0xFF))));
        GlyphOutline outline = table.outline(0, glyph, coordinates(0.00006103515625));
        assertEquals(1 + 1 / 3.0 / 16384, outline.x(1));
        assertEquals(-1 - 1 / 3.0 / 16384, outline.y(1));
        assertEquals(3 + 1 / 16384.0, outline.x(2));
    }

    /** Uses the variations one by one, which is what the sum avoids. */
    @Test
    void sumsMatchSeparateVariations() throws FontFormatException {
        Random random = new Random(47);
        int fractions = 0;
        for (int i = 0; i < 2000; i++) {
            int count = 1 + random.nextInt(12);
            int first = random.nextInt(count);
            Glyph glyph = GlyphDeltasTest.glyph(random.nextBoolean(),
                    first == count - 1 ? new int[] { first } : new int[] { first, count - 1 },
                    random.ints(2 * count, -5, 6).toArray());
            Tuple[] tuples = new Tuple[random.nextInt(6)];
            Arrays.setAll(tuples, _ -> new Tuple(OWN, new double[] {
                    random.nextInt(-2, 3) / 2.0, random.nextInt(-2, 3) / 2.0 }, random.nextInt(3) == 0
                    ? all(count, random.nextInt(-99, 99), 1)
                    : bytes(2, 1, random.nextInt(count), random.nextInt(4), 1, random.nextInt(256),
                            random.nextInt(256), 1, random.nextInt(256), random.nextInt(256))));
            GvarTable table = table(2, GvarBuilder.glyph(null, tuples));
            NormalizedCoordinates position = coordinates(random.nextInt(-8, 9) / 8.0, random.nextInt(1, 9) / 8.0);
            double[] xs = new double[count + 4];
            double[] ys = new double[count + 4];
            for (TupleVariation tuple : table.glyph(0, glyph).tuples()) {
                GlyphDeltas deltas = GlyphDeltas.infer(glyph, tuple.deltas());
                double scalar = tuple.region().scalar(position);
                for (int point = 0; point < xs.length; point++) {
                    xs[point] += scalar * deltas.x(point);
                    ys[point] += scalar * deltas.y(point);
                }
            }
            GlyphDeltas sum = table.deltas(0, glyph, position);
            GlyphOutline outline = table.outline(0, glyph, position);
            assertEquals(xs.length, sum.pointCount());
            for (int point = 0; point < xs.length; point++) {
                assertEquals(xs[point], sum.x(point));
                assertEquals(ys[point], sum.y(point));
                if (point < count) {
                    assertEquals(((SimpleGlyph) glyph).x(point) + xs[point], outline.x(point));
                    assertEquals(((SimpleGlyph) glyph).y(point) + ys[point], outline.y(point));
                }
                fractions += xs[point] != Math.rint(xs[point]) ? 1 : 0;
            }
        }
        assertTrue(fractions > 1000, fractions + " fractions");
    }

    // Outlines

    @Test
    void onlyCoordinatesChange() throws FontFormatException {
        // A square, and a curve with the control point 50,200. The first flag also declares overlaps.
        Data data = new Data().header(2).int16(3).int16(6).int16(0).int8(0x41, 1, 1, 1, 1, 0, 1);
        for (int delta : new int[] { 0, 100, 0, -100, 100, 0, -100, 0, 0, 100, 0, 0, 100, -100 }) {
            data.int16(delta);
        }
        GlyfTable glyf = GlyfTableTest.table(new Data(), new Data(), data);
        SimpleGlyph glyph = (SimpleGlyph) glyf.glyph(2);
        // Lifts the control point, and moves the phantom points.
        GvarTable table = table(1, new byte[0], new byte[0], GvarBuilder.glyph(null,
                new Tuple(OWN, new double[] { 1 }, bytes(3, 2, 4, 1, 1, 0x82, 2, 0, 100, 0)),
                new Tuple(OWN, new double[] { 1 }, bytes(2, 1, 7, 1, 1, 50, 60, 0x81))));
        String before = format(glyph);
        GlyphOutline outline = table.outline(2, glyph, coordinates(0.5));
        assertEquals("0,0 100,0 100,100 0,100 100,100 100,250 0,100", format(outline));
        assertEquals(before, format(glyph));
        assertEquals(2, outline.contourCount());
        assertEquals(3, outline.contourEnd(0));
        assertEquals(6, outline.contourEnd(1));
        for (int i = 0; i < 7; i++) {
            assertEquals(i != 5, outline.onCurve(i));
        }
        assertTrue(outline.overlap());
        assertEquals(2, outline.metricsGlyphId());
        assertEquals(0, outline.componentCount());
        // The curve reaches half as high as its control point, which is not the box declared by the font.
        assertEquals(new OutlineBounds(0, 0, 100, 175), outline.bounds().orElseThrow());
        assertEquals(new OutlineBounds(0, 0, 100, 150), glyf.outline(2).bounds().orElseThrow());
        assertEquals("0,0 0,0 0,0 0,0 0,0 0,50 0,0 25,0 30,0 0,0 0,0",
                format(table.deltas(2, glyph, coordinates(0.5))));
    }

    @Test
    void outlinesCanBeRendered() throws FontFormatException {
        Glyph glyph = contour(0, 0, 1, 0, 1, 1, 0, 1);
        // Moves the right edge.
        GvarTable table = table(1, GvarBuilder.glyph(null,
                new Tuple(OWN, new double[] { 1 }, bytes(4, 3, 0, 1, 1, 1, 3, 0, 2, 2, 0, 0x83))));
        Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(8);
        for (int step = 0; step <= 8; step++) { // The whole range is two pixels wide.
            GlyphOutline outline = table.outline(0, glyph, coordinates(step / 8.0));
            assertEquals(new OutlineBounds(0, 0, 1 + step / 4.0, 1), outline.bounds().orElseThrow());
            CoverageMask mask = rasterizer.rasterize(outline, 1, 0, 0);
            double coverage = 0;
            for (byte value : mask.coverage()) {
                coverage += (value & 0xFF) / 255.0;
            }
            assertEquals(1 + step / 4.0, coverage, 0.01);
        }
    }

    @Test
    void theDefaultInstanceNeverChanges() throws FontFormatException {
        GlyfTable glyf = GlyfTableTest.table(new Data().header(1).int16(1).int16(0).int8(0x41, 0)
                .int16(3).int16(7).int16(-4).int16(9));
        Glyph glyph = glyf.glyph(0);
        // The region has no peak on any axis, so its scalar is 1 everywhere.
        byte[] everywhere = GvarBuilder.glyph(null, new Tuple(OWN, new double[] { 0, 0 }, all(2, 5, 6)));
        String fixed = format(glyf.outline(0));
        assertPoints(fixed, table(2, everywhere), glyph, 0, 0);
        assertEquals("0,0 0,0 0,0 0,0 0,0 0,0", format(table(2, everywhere).deltas(0, glyph, coordinates(0, 0))));
        assertPoints("8,2 15,11", table(2, everywhere), glyph, 0, 0.1);
        // Its variations are not even read.
        GvarTable malformed = table(2, new byte[] { 0 });
        assertPoints(fixed, malformed, glyph, 0, 0);
        assertThrows(FontFormatException.class, () -> malformed.outline(0, glyph, coordinates(0, 0.1)));
        GlyphOutline outline = malformed.outline(0, glyph, coordinates(0, 0));
        assertEquals(glyf.outline(0).bounds(), outline.bounds());
        assertTrue(outline.overlap() && outline.onCurve(0) && !outline.onCurve(1));
    }

    @Test
    void glyphsWithoutVariationsStayTheSame() throws FontFormatException {
        Glyph glyph = contour(3, -4, 10, 9);
        GvarTable table = GvarTable.read(new FontReader(GvarBuilder.table(1, true, new double[0][], new byte[0],
                new byte[4], GvarBuilder.glyph(null, new Tuple(OWN, new double[] { -1 }, all(2, 5, 6))))), 1, 4);
        // No data, no variations, none that applies, and more glyphs than the table has
        for (int glyphId = 0; glyphId < 4; glyphId++) {
            GlyphOutline outline = table.outline(glyphId, glyph, coordinates(1));
            assertEquals("3,-4 10,9", format(outline));
            assertEquals(glyphId, outline.metricsGlyphId());
        }
        for (int glyphId : new int[] { -1, 4 }) {
            for (double coordinate : new double[] { 0, 1 }) {
                for (Glyph any : new Glyph[] { glyph, new Glyph.Empty() }) {
                    assertThrows(IndexOutOfBoundsException.class,
                            () -> table.outline(glyphId, any, coordinates(coordinate)));
                }
                assertThrows(IndexOutOfBoundsException.class,
                        () -> table.deltas(glyphId, glyph, coordinates(coordinate)));
            }
        }
    }

    @Test
    void glyphsWithoutContoursStayEmpty() throws FontFormatException {
        Glyph headerOnly = GlyfTableTest.table(new Data().header(0)).glyph(0);
        GvarTable table = table(1, GvarBuilder.glyph(null, new Tuple(OWN, new double[] { 1 }, explicit(1, 60, 0))),
                new byte[1]);
        for (Glyph glyph : new Glyph[] { new Glyph.Empty(), headerOnly }) {
            assertEquals("0,0 30,0 0,0 0,0", format(table.deltas(0, glyph, coordinates(0.5))));
            assertThrows(FontFormatException.class, () -> table.deltas(1, glyph, coordinates(0.5)));
            for (int glyphId = 0; glyphId < 2; glyphId++) { // There is nothing that malformed variations could affect.
                GlyphOutline outline = table.outline(glyphId, glyph, coordinates(0.5));
                assertEquals(0, outline.contourCount());
                assertEquals(0, outline.pointCount());
                assertEquals(Optional.empty(), outline.bounds());
                assertEquals(glyphId, outline.metricsGlyphId());
            }
        }
    }

    /** Their deltas are available, but nothing can resolve the components yet. */
    @Test
    void compositeGlyphsOnlyHaveDeltas() throws FontFormatException {
        Glyph glyph = GlyfTableTest.table(new Data(), new Data().header(-1).int16(0x0022).int16(0).int8(1, 2)
                .int16(0x0002).int16(0).int8(3, 4)).glyph(1);
        GvarTable table = table(1, new byte[0], GvarBuilder.glyph(null,
                new Tuple(OWN, new double[] { 1 }, explicit(1, 10, 20)),
                new Tuple(OWN, new double[] { 0.5 }, all(2, 1, 1)),
                new Tuple(OWN, new double[] { 0.25 }, all(2, 9, 9))));
        assertEquals("1,1 6,11 1,1 1,1 1,1 1,1", format(table.deltas(1, glyph, coordinates(0.5))));
        for (double coordinate : new double[] { 0, 0.5 }) {
            assertError("glyph 1: variations of composite glyphs are not supported",
                    () -> table.outline(1, glyph, coordinates(coordinate)));
        }
    }

    // Malformed data and limits

    @Test
    void malformedVariationsOnlyMatterWhereTheyApply() throws FontFormatException {
        Glyph glyph = contour(0, 0, 10, 10);
        GvarTable table = table(1, GvarBuilder.glyph(null,
                new Tuple(OWN, new double[] { 1 }, all(2, 4, 8)),
                new Tuple(OWN, new double[] { -1 }, bytes(1, 0, 6, 0x80, 0x80)), // no such point
                new Tuple(OWN | INTERMEDIATE, new double[] { 0.75, 0.5, 1 }, bytes(0, 0x85, 0xC5)))); // invalid flags
        assertPoints("1,2 11,12", table, glyph, 0.25);
        assertPoints("2,4 12,14", table, glyph, 0.5); // The start itself is not inside the region.
        assertPoints("4,8 14,18", table, glyph, 1); // Neither is the end.
        assertError("tuple variation 1, offset 2: point 6 does not exist",
                () -> table.outline(0, glyph, coordinates(-0.00006103515625)));
        assertError("tuple variation 2, offset 2: run of deltas has conflicting flags",
                () -> table.outline(0, glyph, coordinates(0.75)));
        assertPoints("0,0 10,10", table, glyph, 0);
    }

    @Test
    void coordinatesNeedTheAxesOfTheFont() throws FontFormatException {
        Glyph glyph = contour(0, 0, 10, 10);
        GvarTable table = table(2, new byte[0]); // There is no region that could notice it.
        for (NormalizedCoordinates other : new NormalizedCoordinates[] {
                coordinates(), coordinates(0), coordinates(1), coordinates(0, 0, 1) }) {
            for (Executable executable : new Executable[] { () -> table.outline(0, glyph, other),
                    () -> table.outline(0, new Glyph.Empty(), other), () -> table.deltas(0, glyph, other) }) {
                assertEquals("There are coordinates for " + other.axisCount() + " axes, but the font has 2",
                        assertThrows(IllegalArgumentException.class, executable).getMessage());
            }
        }
    }

    @Test
    void variationsNeedTheirOwnGlyph() throws FontFormatException {
        Glyph glyph = contour(0, 0, 10, 10);
        GlyphVariations variations = table(1, GvarBuilder.glyph(null,
                new Tuple(OWN, new double[] { 1 }, all(2, 4, 8)))).glyph(0, glyph);
        assertEquals("2,4 2,4 2,4 2,4 2,4 2,4", format(GlyphDeltas.sum(glyph, variations, coordinates(0.5))));
        for (double coordinate : new double[] { 0.5, -1 }) { // even if no variation applies
            String message = assertThrows(IllegalArgumentException.class, () -> GlyphDeltas.sum(
                    contour(0, 0, 5, 5, 10, 10), variations, coordinates(coordinate))).getMessage();
            assertEquals("The deltas are for 6 points, but the glyph has 7 including the phantom points", message);
        }
    }

    @Test
    void phantomDeltasCannotBeUsedAsContourPoints() throws FontFormatException {
        SimpleGlyph glyph = (SimpleGlyph) contour(0, 0, 5, 5, 10, 10);
        GlyphDeltas shorter = GlyphDeltas.zero(contour(0, 0, 10, 10));
        assertThrows(IllegalArgumentException.class, () -> glyph.outline(0, shorter));
    }

    /** The largest number of variations, each of which moves the largest possible contour with a few bytes. */
    @Test
    void memoryDoesNotDependOnTheNumberOfVariations() throws FontFormatException {
        int[] points = new int[2 * 65536];
        for (int i = 0; i < points.length; i++) {
            points[i] = i % 7;
        }
        Glyph glyph = contour(points);
        Tuple[] tuples = new Tuple[4095];
        Arrays.fill(tuples, new Tuple(PRIVATE_POINTS, new double[0], bytes(1, 0, 0, 0, 127, 0, 0x80)));
        GvarTable table = GvarTable.read(new FontReader(
                GvarBuilder.table(1, true, new double[][] { { 1 } }, GvarBuilder.glyph(null, tuples))), 1, 1);
        // Keeping the deltas of all variations would take 4 GB.
        GlyphOutline outline = assertTimeoutPreemptively(
                Duration.ofSeconds(60), () -> table.outline(0, glyph, coordinates(0.5)));
        assertEquals(65535, outline.contourEnd(0));
        assertEquals(points[2 * 65535] + 4095 * 63.5, outline.x(65535));
        assertEquals(points[2 * 65535 + 1] - 4095 * 64, outline.y(65535));
    }

    @Test
    void damagedDataCausesNoOtherExceptions() throws FontFormatException {
        Glyph glyph = contour(0, 0, 10, 5, 20, 20);
        byte[] data = GvarBuilder.table(1, false, new double[][] { { 1 }, { -1 } }, GvarBuilder.glyph(bytes(2, 1, 0, 2),
                new Tuple(0, new double[0], bytes(1, 5, 9, 0x41, 1, 0, 2, 0)),
                new Tuple(PRIVATE_POINTS | INTERMEDIATE, new double[] { 0.25, 1 }, all(3, 7, 7)),
                new Tuple(OWN, new double[] { 0.5 }, explicit(1, 3, 4)),
                new Tuple(1, new double[0], bytes(0x81, 0x81))));
        Random random = new Random(46);
        int accepted = 0;
        for (int i = 0; i < 50_000; i++) {
            byte[] damaged = data.clone();
            for (int j = random.nextInt(3); j >= 0; j--) {
                damaged[random.nextInt(damaged.length)] = (byte) random.nextInt(256);
            }
            try {
                GlyphOutline outline = GvarTable.read(new FontReader(damaged), 1, 1)
                        .outline(0, glyph, coordinates(random.nextInt(-4, 5) / 4.0));
                assertEquals(3, outline.pointCount());
                for (int point = 0; point < 3; point++) {
                    assertTrue(Double.isFinite(outline.x(point)) && Double.isFinite(outline.y(point)));
                }
                accepted++;
            } catch (FontFormatException _) {
                // expected for many of them
            }
        }
        assertTrue(accepted > 1000 && accepted < 50_000, accepted + " were accepted");
    }

    // Helpers

    private static TupleRegion region(double... peaks) {
        return new TupleRegion(peaks.length, fixed(peaks), 0, Optional.empty());
    }

    /** @param values start, peak and end for each axis */
    private static TupleRegion intermediate(double... values) {
        int axisCount = values.length / 3;
        double[] peaks = new double[axisCount];
        double[] bounds = new double[2 * axisCount];
        for (int i = 0; i < axisCount; i++) {
            bounds[i] = values[3 * i];
            peaks[i] = values[3 * i + 1];
            bounds[axisCount + i] = values[3 * i + 2];
        }
        return new TupleRegion(axisCount, fixed(peaks), 0, Optional.of(fixed(bounds)));
    }

    private static short[] fixed(double... values) {
        short[] fixed = new short[values.length];
        for (int i = 0; i < fixed.length; i++) {
            fixed[i] = (short) Math.max(-0x8000, Math.min(0x7FFF, Math.round(values[i] * 0x4000)));
        }
        return fixed;
    }

    private static GvarTable table(int axisCount, byte[]... glyphs) throws FontFormatException {
        return GvarTable.read(new FontReader(GvarBuilder.table(axisCount, true, new double[0][], glyphs)), axisCount,
                glyphs.length);
    }

    /** Packs the same deltas for all points of a glyph, including the phantom points. */
    private static byte[] all(int count, int x, int y) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(0);
        for (int delta : new int[] { x, y }) {
            data.write(count + GlyphVariations.PHANTOM_POINTS - 1); // The tests do not need more than one run.
            for (int i = 0; i < count + GlyphVariations.PHANTOM_POINTS; i++) {
                data.write(delta);
            }
        }
        return data.toByteArray();
    }

    /** Packs the deltas of a single point. */
    private static byte[] explicit(int point, int x, int y) {
        return bytes(1, 0, point, 0, x, 0, y);
    }

    private static void assertPoints(String expected, GvarTable table, Glyph glyph, double... position)
            throws FontFormatException {
        assertEquals(expected, format(table.outline(0, glyph, coordinates(position))));
    }

    private static String format(GlyphDeltas deltas) {
        return GlyphDeltasTest.format(deltas);
    }

    private static String format(GlyphOutline outline) {
        StringJoiner points = new StringJoiner(" ");
        for (int i = 0; i < outline.pointCount(); i++) {
            points.add(number(outline.x(i)) + "," + number(outline.y(i)));
        }
        return points.toString();
    }

    private static String format(SimpleGlyph glyph) {
        StringJoiner points = new StringJoiner(" ");
        for (int i = 0; i < glyph.pointCount(); i++) {
            points.add(glyph.x(i) + "," + glyph.y(i));
        }
        return points.toString();
    }

    private static String number(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : Double.toString(value);
    }

    private static void assertError(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage()
                .replaceAll(" \\(file offset \\d+\\)", "");
        assertTrue(actual.contains(message), actual);
    }
}
