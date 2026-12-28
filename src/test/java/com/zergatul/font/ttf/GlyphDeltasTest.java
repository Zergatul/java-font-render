package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GlyfTableTest.Data;
import com.zergatul.font.ttf.GvarBuilder.Tuple;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.StringJoiner;
import java.util.TreeMap;

import static com.zergatul.font.ttf.GvarBuilder.PRIVATE_POINTS;
import static com.zergatul.font.ttf.GvarBuilder.bytes;
import static com.zergatul.font.ttf.VariationBuilder.writeInt;
import static org.junit.jupiter.api.Assertions.*;

class GlyphDeltasTest {

    private static final String NO_PHANTOMS = " 0,0 0,0 0,0 0,0";

    /** Explicit deltas of a point. */
    private record Delta(int point, int x, int y) {}

    // Interpolation

    /** The specification only has numbers for the horizontal coordinates. Vertically, the last point is closer. */
    @Test
    void infersTheDeltasOfTheExampleInTheSpecification() throws FontFormatException {
        Glyph glyph = contour(245, 10, 260, 40, 305, 30);
        assertEquals("28,-62 10.5,-57 -42,-57" + NO_PHANTOMS,
                infer(glyph, new Delta(0, 28, -62), new Delta(2, -42, -57)));
    }

    @Test
    void axesAreIndependent() throws FontFormatException {
        // Between the coordinates in one direction, and outside of them in the other one.
        Glyph glyph = contour(0, 0, 50, 200, 100, 100, 200, 25, -100, 50);
        assertEquals("10,20 20,40 30,40 30,25 10,30" + NO_PHANTOMS,
                infer(glyph, new Delta(0, 10, 20), new Delta(2, 30, 40)));
    }

    @Test
    void theOrderOfTheCoordinatesDoesNotMatter() throws FontFormatException {
        Delta first = new Delta(0, 10, -8);
        Delta last = new Delta(4, 20, 8);
        String expected = "10,-8 10,-8 12.5,-4 20,8 20,8";
        assertEquals(expected + NO_PHANTOMS, infer(contour(0, 0, -1, -1, 1, 1, 5, 5, 4, 4), first, last));
        assertEquals(expected + NO_PHANTOMS, infer(contour(0, 0, 1, 1, -1, -1, -5, -5, -4, -4), first, last));
    }

    @Test
    void equalCoordinatesNeedEqualDeltas() throws FontFormatException {
        // The horizontal deltas are the same and apply everywhere. The vertical ones are not, even at the same place.
        Glyph glyph = contour(10, 10, 0, 0, 10, 10, 20, 20, 10, 10);
        assertEquals("3,4 3,0 3,0 3,0 3,5" + NO_PHANTOMS,
                infer(glyph, new Delta(0, 3, 4), new Delta(4, 3, 5)));
    }

    @Test
    void fractionsAreNotRounded() throws FontFormatException {
        Glyph glyph = contour(0, 0, 1, 1, 2, 2, 3, 3);
        GlyphDeltas deltas = GlyphDeltas.infer(glyph, explicit(glyph, new Delta(0, 0, 1), new Delta(3, 1, 0)));
        assertEquals(1 / 3.0, deltas.x(1));
        assertEquals(2 / 3.0, deltas.x(2));
        assertEquals(2 / 3.0, deltas.y(1));
        assertEquals(1 / 3.0, deltas.y(2));

        // Multiplying a rounded slope would not result in a whole number here.
        assertNotEquals(1, 49 * (1 / 49.0));
        Glyph wide = contour(0, 0, 49, -49, 2401, -2401);
        assertEquals("0,0 1,-1 49,-49" + NO_PHANTOMS, infer(wide, new Delta(0, 0, 0), new Delta(2, 49, -49)));
        // There is no negative zero either.
        Glyph symmetric = contour(1, -1, 0, 0, -1, 1);
        GlyphDeltas zero = GlyphDeltas.infer(
                symmetric, explicit(symmetric, new Delta(0, 5, 5), new Delta(2, -5, -5)));
        assertEquals(0.0, zero.x(1));
        assertEquals(0.0, zero.y(1));
    }

    // Contours

    @Test
    void contoursWithoutExplicitDeltasDoNotMove() throws FontFormatException {
        Glyph glyph = glyph(new int[] { 1, 3, 5 }, 0, 0, 10, 10, 0, 0, 10, 10, 0, 0, 10, 10);
        assertEquals("0,0 0,0 0,0 0,0 0,0 0,0" + NO_PHANTOMS, infer(glyph, new Delta(6, 0, 0)));
        assertEquals("0,0 0,0 7,8 7,8 0,0 0,0" + NO_PHANTOMS, infer(glyph, new Delta(3, 7, 8)));
        assertEquals("1,2 1,2 0,0 0,0 3,4 3,4" + NO_PHANTOMS,
                infer(glyph, new Delta(0, 1, 2), new Delta(5, 3, 4)));
    }

    @Test
    void singlePointsMoveTheirContour() throws FontFormatException {
        Glyph glyph = contour(0, 0, 10, 0, 10, 10, 0, 10);
        for (int point = 0; point < 4; point++) {
            assertEquals("-3,9 -3,9 -3,9 -3,9" + NO_PHANTOMS, infer(glyph, new Delta(point, -3, 9)));
        }
        // The contour itself can consist of a single point.
        assertEquals("1,2 0,0" + NO_PHANTOMS, infer(glyph(new int[] { 0, 1 }, 5, 5, 6, 6), new Delta(0, 1, 2)));
    }

    @Test
    void everyContourWrapsAroundOnItsOwn() throws FontFormatException {
        // The first and the last point of each contour lie between the last and the first explicit deltas.
        int[] square = { 5, 5, 0, 0, 10, 10, 5, 5 };
        int[] points = new int[16];
        System.arraycopy(square, 0, points, 0, 8);
        System.arraycopy(square, 0, points, 8, 8);
        Glyph glyph = glyph(new int[] { 3, 7 }, points);
        assertEquals("15,0 10,-10 20,10 15,0 150,0 100,-100 200,100 150,0" + NO_PHANTOMS, infer(glyph,
                new Delta(1, 10, -10), new Delta(2, 20, 10), new Delta(5, 100, -100), new Delta(6, 200, 100)));
    }

    @Test
    void explicitZerosHoldPointsInPlace() throws FontFormatException {
        Glyph glyph = contour(0, 0, 5, 5, 10, 10, 15, 15, 20, 20);
        assertEquals("8,8 8,8 8,8 8,8 8,8" + NO_PHANTOMS, infer(glyph, new Delta(0, 8, 8)));
        assertEquals("8,8 4,4 0,0 0,0 0,0" + NO_PHANTOMS, infer(glyph, new Delta(0, 8, 8), new Delta(2, 0, 0)));
    }

    /** Implied points on the curve have no number, and off-curve points are the same as others here. */
    @Test
    void onlyTheOriginalPointsCount() throws FontFormatException {
        int[] ends = { 3 };
        int[] points = { 0, 0, 10, 0, 30, 10, 40, 0 };
        Glyph offCurve = glyph(false, ends, points);
        assertFalse(((SimpleGlyph) offCurve).onCurve(0));
        Delta[] explicit = { new Delta(0, 0, 0), new Delta(3, 40, 0) };
        assertEquals("0,0 10,0 30,0 40,0" + NO_PHANTOMS, infer(offCurve, explicit));
        assertEquals("0,0 10,0 30,0 40,0" + NO_PHANTOMS, infer(glyph(ends, points), explicit));
    }

    @Test
    void allExplicitDeltasStayAsTheyAre() throws FontFormatException {
        Glyph glyph = contour(0, 0, 5, 5, 10, 10);
        assertEquals("1,2 0,0 -3,4 5,0 0,6 7,8 0,0", infer(glyph, new Delta(0, 1, 2), new Delta(1, 0, 0),
                new Delta(2, -3, 4), new Delta(3, 5, 0), new Delta(4, 0, 6), new Delta(5, 7, 8), new Delta(6, 0, 0)));
    }

    // Other points

    @Test
    void phantomPointsAreNotInferred() throws FontFormatException {
        Glyph glyph = contour(0, 0, 10, 10);
        assertEquals("1,2 1,2 0,0 50,0 0,0 0,60", infer(glyph,
                new Delta(0, 1, 2), new Delta(3, 50, 0), new Delta(5, 0, 60)));
        assertEquals("0,0 0,0 0,0 50,0 0,0 0,0", infer(glyph, new Delta(3, 50, 0)));
    }

    @Test
    void componentsAreNotInferred() throws FontFormatException {
        Data component = new Data().header(1).int16(0).int16(0).int8(0x31);
        Data composite = new Data().header(-1).int16(0x0022).int16(0).int8(1, 2).int16(0x0022).int16(0).int8(3, 4)
                .int16(0x0002).int16(0).int8(5, 6);
        Glyph glyph = GlyfTableTest.table(component, composite).glyph(1);
        assertEquals("1,2 0,0 3,4 0,0 5,6 0,0 0,0", infer(glyph,
                new Delta(0, 1, 2), new Delta(2, 3, 4), new Delta(4, 5, 6)));
        assertEquals("0,0 7,8 0,0" + NO_PHANTOMS, infer(glyph, new Delta(1, 7, 8)));
    }

    @Test
    void glyphsWithoutContoursOnlyHavePhantomPoints() throws FontFormatException {
        Glyph headerOnly = GlyfTableTest.table(new Data().header(0)).glyph(0);
        for (Glyph glyph : new Glyph[] { new Glyph.Empty(), headerOnly }) {
            assertEquals("0,0 9,0 0,0 0,0", infer(glyph, new Delta(1, 9, 0)));
        }
    }

    // Input

    @Test
    void explicitDeltasStaySparse() throws FontFormatException {
        Glyph glyph = contour(0, 0, 5, 5, 10, 10);
        PointDeltas explicit = explicit(glyph, new Delta(0, 0, 0), new Delta(2, 6, 6));
        GlyphDeltas deltas = GlyphDeltas.infer(glyph, explicit);
        assertEquals(7, deltas.pointCount());
        assertEquals(3, deltas.x(1));
        assertEquals(7, explicit.pointCount());
        assertEquals(2, explicit.size());
        assertEquals(0, explicit.indexOf(0)); // still an explicit 0
        assertEquals(-1, explicit.indexOf(1));
        assertEquals(-1, explicit.indexOf(3));
        assertEquals(format(deltas), format(GlyphDeltas.infer(glyph, explicit)));
        for (int point : new int[] { -1, 7 }) {
            assertThrows(IndexOutOfBoundsException.class, () -> deltas.x(point));
            assertThrows(IndexOutOfBoundsException.class, () -> deltas.y(point));
        }
    }

    @Test
    void rejectsDeltasOfOtherGlyphs() throws FontFormatException {
        Glyph glyph = contour(0, 0, 5, 5, 10, 10);
        PointDeltas explicit = explicit(glyph, new Delta(0, 1, 1)); // The point exists in both.
        for (Glyph other : new Glyph[] { contour(0, 0, 5, 5), contour(0, 0, 1, 1, 2, 2, 3, 3), new Glyph.Empty() }) {
            String message = assertThrows(IllegalArgumentException.class, () -> GlyphDeltas.infer(other, explicit))
                    .getMessage();
            assertEquals("The deltas are for 7 points, but the glyph has " + GlyphVariations.pointCount(other)
                    + " including the phantom points", message);
        }
    }

    @Test
    void variationsOfATableAreIndependent() throws FontFormatException {
        Glyph glyph = contour(0, 0, 5, 5, 10, 10);
        GvarTable table = GvarTable.read(new FontReader(GvarBuilder.table(
                1, false, new double[][] { { 1 } }, GvarBuilder.glyph(bytes(2, 1, 0, 2),
                new Tuple(0, new double[0], bytes(1, 0, 4, 1, 0, 6)), // for the shared points
                new Tuple(PRIVATE_POINTS, new double[0], bytes(1, 0, 7, 0, 1, 0, 1)), // no such point
                new Tuple(PRIVATE_POINTS, new double[0], bytes(1, 0, 1, 0, 1, 0, 2))))), 1, 1);
        List<TupleVariation> tuples = table.glyph(0, glyph).tuples();
        assertEquals("0,0 2,3 4,6" + NO_PHANTOMS, format(GlyphDeltas.infer(glyph, tuples.get(0).deltas())));
        assertThrows(FontFormatException.class, () -> tuples.get(1).deltas());
        assertEquals("1,2 1,2 1,2" + NO_PHANTOMS, format(GlyphDeltas.infer(glyph, tuples.get(2).deltas())));
    }

    // Limits

    /** The products of coordinate differences and deltas can exceed the 53 bits of precision of a double. */
    @Test
    void extremeNumbersDoNotOverflow() throws FontFormatException {
        // The coordinates go as far as possible in one direction.
        int count = 65536;
        for (int step : new int[] { -32768, 32767 }) {
            int[] points = new int[2 * count];
            for (int i = 0; i < count; i++) {
                points[2 * i] = step * (i + 1);
                points[2 * i + 1] = -32767 * (i % 2);
            }
            Glyph glyph = contour(points);
            assertEquals(step * 65536L, ((SimpleGlyph) glyph).x(count - 1));
            // Both ends occur as often as possible, so their deltas add up.
            int repeats = 16383;
            Delta[] deltas = new Delta[2 * repeats];
            Arrays.fill(deltas, 0, repeats, new Delta(0, -32768, 32767));
            Arrays.fill(deltas, repeats, 2 * repeats, new Delta(count - 1, 32767, -32768));
            PointDeltas explicit = explicit(glyph, deltas);
            assertEquals(2, explicit.size());
            GlyphDeltas actual = GlyphDeltas.infer(glyph, explicit);
            for (int i = 0; i < count; i++) {
                double expected = -32768.0 * repeats + 65535.0 * repeats * i / (count - 1);
                assertEquals(expected, actual.x(i), 1e-6);
                assertEquals((i % 2 == 0 ? 32767.0 : -32768.0) * repeats, actual.y(i));
            }
        }
    }

    /** Uses a slow, but obvious implementation with another way to find the closest points. */
    @Test
    void randomOutlinesMatchTheDefinition() throws FontFormatException {
        Random random = new Random(45);
        int fractions = 0;
        for (int i = 0; i < 3000; i++) {
            int count = 1 + random.nextInt(20);
            int[] ends = random.ints(0, count).limit(random.nextInt(4)).filter(end -> end < count - 1)
                    .sorted().distinct().toArray();
            ends = Arrays.copyOf(ends, ends.length + 1);
            ends[ends.length - 1] = count - 1;
            int limit = random.nextBoolean() ? 3 : 16000; // The small one leads to equal coordinates.
            int[] points = random.ints(2 * count, -limit, limit + 1).toArray();
            Glyph glyph = glyph(ends, points);
            int deltaLimit = random.nextBoolean() ? 2 : 32767;
            TreeMap<Integer, Delta> deltas = new TreeMap<>();
            for (int j = random.nextInt(count + 4); j >= 0; j--) {
                int point = random.nextInt(count + 4);
                deltas.put(point, new Delta(point, random.nextInt(-deltaLimit, deltaLimit + 1),
                        random.nextInt(-deltaLimit, deltaLimit + 1)));
            }
            GlyphDeltas actual = GlyphDeltas.infer(glyph, explicit(glyph, deltas.values().toArray(Delta[]::new)));
            for (int point = 0; point < count + 4; point++) {
                double[] expected = expected(ends, points, deltas, point);
                assertEquals(expected[0], actual.x(point));
                assertEquals(expected[1], actual.y(point));
                fractions += expected[0] != Math.rint(expected[0]) ? 1 : 0;
            }
        }
        assertTrue(fractions > 1000, fractions + " fractions");
    }

    private static double[] expected(int[] ends, int[] points, TreeMap<Integer, Delta> deltas, int point) {
        Delta explicit = deltas.get(point);
        if (explicit != null) {
            return new double[] { explicit.x, explicit.y };
        }
        int start = 0;
        for (int end : ends) {
            if (point <= end) {
                Delta before = null;
                Delta after = null;
                int length = end - start + 1;
                for (int distance = length - 1; distance > 0; distance--) { // The closest one is the last one.
                    int previous = start + Math.floorMod(point - start - distance, length);
                    int next = start + (point - start + distance) % length;
                    before = deltas.getOrDefault(previous, before);
                    after = deltas.getOrDefault(next, after);
                }
                return before == null ? new double[2] : new double[] {
                        expected(points[2 * point], points[2 * before.point], before.x,
                                points[2 * after.point], after.x),
                        expected(points[2 * point + 1], points[2 * before.point + 1], before.y,
                                points[2 * after.point + 1], after.y) };
            }
            start = end + 1;
        }
        return new double[2]; // a phantom point
    }

    private static double expected(int target, int before, int beforeDelta, int after, int afterDelta) {
        if (before == after) {
            return beforeDelta == afterDelta ? beforeDelta : 0;
        }
        if (target <= Math.min(before, after)) {
            return before < after ? beforeDelta : afterDelta;
        }
        if (target >= Math.max(before, after)) {
            return before > after ? beforeDelta : afterDelta;
        }
        // The formula of the specification with a common denominator, and 34 digits
        BigDecimal distance = BigDecimal.valueOf(after - before);
        BigDecimal part = BigDecimal.valueOf(target - before);
        return distance.subtract(part).multiply(BigDecimal.valueOf(beforeDelta))
                .add(part.multiply(BigDecimal.valueOf(afterDelta)))
                .divide(distance, MathContext.DECIMAL128).doubleValue();
    }

    // Builders

    private static String infer(Glyph glyph, Delta... deltas) throws FontFormatException {
        return format(GlyphDeltas.infer(glyph, explicit(glyph, deltas)));
    }

    /** Formats the deltas of all points, without a fraction if they have none. */
    private static String format(GlyphDeltas deltas) {
        StringJoiner points = new StringJoiner(" ");
        for (int i = 0; i < deltas.pointCount(); i++) {
            points.add(number(deltas.x(i)) + "," + number(deltas.y(i)));
        }
        return points.toString();
    }

    private static String number(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : Double.toString(value);
    }

    /**
     * Packs deltas in ascending order of the points and reads them for the given glyph.
     *
     * @param deltas at least one, because the format uses an empty list for all points
     */
    private static PointDeltas explicit(Glyph glyph, Delta... deltas) throws FontFormatException {
        // Not a whole table, because the size of a variation has 16 bits there, which is not enough for all tests.
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        writeInt(data, deltas.length | 0x8000, 2);
        int previous = 0;
        for (int i = 0; i < deltas.length; i++) {
            if (i % 128 == 0) {
                data.write(0x80 | Math.min(deltas.length - i, 128) - 1);
            }
            writeInt(data, deltas[i].point - previous, 2);
            previous = deltas[i].point;
        }
        writeDeltas(data, Arrays.stream(deltas).mapToInt(Delta::x).toArray());
        writeDeltas(data, Arrays.stream(deltas).mapToInt(Delta::y).toArray());
        FontReader reader = new FontReader(data.toByteArray());
        int pointCount = GlyphVariations.pointCount(glyph);
        return PointDeltas.read(reader, PointNumbers.read(reader, pointCount));
    }

    private static void writeDeltas(ByteArrayOutputStream data, int[] deltas) {
        for (int i = 0; i < deltas.length; i++) {
            if (i % 64 == 0) {
                data.write(0x40 | Math.min(deltas.length - i, 64) - 1);
            }
            writeInt(data, deltas[i], 2);
        }
    }

    private static Glyph contour(int... points) throws FontFormatException {
        return glyph(new int[] { points.length / 2 - 1 }, points);
    }

    private static Glyph glyph(int[] contourEnds, int... points) throws FontFormatException {
        return glyph(true, contourEnds, points);
    }

    /** Creates a simple glyph from pairs of coordinates, which may not be more than 16 bits apart. */
    private static Glyph glyph(boolean onCurve, int[] contourEnds, int... points) throws FontFormatException {
        Data glyph = new Data().header(contourEnds.length);
        for (int end : contourEnds) {
            glyph.int16(end);
        }
        glyph.int16(0); // instructions
        for (int i = 0; i < points.length / 2; i++) {
            glyph.int8(onCurve ? 1 : 0);
        }
        for (int axis = 0; axis < 2; axis++) {
            for (int i = axis; i < points.length; i += 2) {
                glyph.int16(points[i] - (i < 2 ? 0 : points[i - 2]));
            }
        }
        return GlyfTableTest.table(glyph).glyph(0);
    }
}
