package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintInterpreter.Kind;
import com.zergatul.font.ttf.HintInterpreter.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Instructions that find intersections ({@code ISECT}), align two points ({@code ALIGNPTS}) and change which points are
 * on the curve ({@code FLIPPT}, {@code FLIPRGON}, {@code FLIPRGOFF}). All coordinates are in units of 1/64 of a pixel.
 */
class HintGeometryTest {

    private static final int X = HintZone.TOUCHED_X;
    private static final int XY = X | HintZone.TOUCHED_Y;

    /** Selects the twilight zone for everything. */
    private static final String TWILIGHT = "PUSHB 0 SZPS ";

    // Intersections

    @Test
    void movesPointsToIntersections() throws FontFormatException {
        int[] points = { 999, 999, 0, 0, 100, 100, 0, 100, 100, 0 };
        Result result = run("PUSHB 3 SLOOP PUSHB 0 1 2 3 4 ISECT", points);
        assertPoints("50 50 0 0 100 100 0 100 100 0", XY + " 0 0 0 0", result);
        assertArrayEquals(points, result.points().original());
        // Neither the loop nor the reference points matter or change.
        HintGraphics graphics = result.state().graphics;
        assertEquals("3 0 0 0", graphics.loop + " " + graphics.rp0 + " " + graphics.rp1 + " " + graphics.rp2);
        assertEquals(0, result.stack().length);
        // The vectors do not matter either, even if they are perpendicular.
        for (String vectors : new String[] { "SVTCA[0]", "SVTCA[1]", "SPVTCA[0] SFVTCA[1]", "PUSHB 3 4 SFVFS" }) {
            assertPoints("50 50 0 0 100 100 0 100 100 0", XY + " 0 0 0 0",
                    run(vectors + " PUSHB 0 1 2 3 4 ISECT", points));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "0 0 64 0, 640 64 640 128, 640 0", "0 0 64 0, 640 128 640 64, 640 0", // outside of both segments
            "64 0 0 0, 640 64 640 128, 640 0", "0 0 -64 0, -640 -64 -640 -128, -640 0",
            "0 0 3 1000, 0 500 1000 500, 2 500", "0 0 -3 1000, 0 500 1000 500, -2 500", // rounds away from zero
            // The slope of the second line is 1/19, and then a little more.
            "0 0 6400 0, 0 640 1216 704, 1904 336", "0 0 6400 0, 0 640 1215 704, -12150 0",
            "0 0 6400 0, 1216 704 0 640, 1904 336", "0 0 6400 0, 1215 704 0 640, -12150 0",
            "0 0 6400 0, 0 -640 1216 -704, 1904 -336", "0 0 6400 0, 0 -640 1215 -704, -12150 0",
            "0 0 100 0, 0 50 100 50, 50 25", "0 0 100 0, 100 50 0 50, 50 25", // parallel
            "0 0 100 0, 200 0 300 0, 150 0", "7 8 90 9, 7 8 90 9, 48 8", // on the same line
            // Lines from a point to itself. The sum of all points is divided towards zero.
            "10 20 10 20, 31 40 50 61, 25 35", "-10 -20 -10 -20, -31 -40 -50 -61, -25 -35",
            "31 40 50 61, 10 20 10 20, 25 35", "1 2 1 2, 5 6 5 6, 3 4",
            "0 0 5 0, 0 0 0 5, 1 1", "0 0 6 0, 0 0 0 6, 0 0", // The product of 5 and 5 rounds to 0.
    })
    void intersectsLines(String first, String second, String expected) throws FontFormatException {
        int[] points = ints("999 999 " + first + " " + second);
        assertEquals(expected, point(run("PUSHB 0 1 2 3 4 ISECT", points).points(), 0));
    }

    @Test
    void intersectionsCanReplaceAPointOfTheLines() throws FontFormatException {
        int[] points = { 0, 0, 100, 100, 0, 100, 100, 0 };
        for (int point = 0; point < 4; point++) {
            Result result = run("PUSHB " + point + " 0 1 2 3 ISECT", points);
            for (int i = 0; i < 4; i++) {
                assertEquals(i == point ? "50 50" : points[2 * i] + " " + points[2 * i + 1], point(result.points(), i));
            }
        }
        // For parallel lines, the average uses the old position too.
        assertEquals("15 5", point(run("PUSHB 1 0 1 2 3 ISECT", 0, 0, 10, 0, 20, 10, 30, 10).points(), 1));
    }

    /** The first line belongs to the zone of zp1, the second one to that of zp0, and the moved point to that of zp2. */
    @Test
    void intersectsLinesOfDifferentZones() throws FontFormatException {
        int[] points = { 999, 999, 0, 10, 100, 10 };
        // The temporary points 1 and 2 are at (64, 0) and (64, 64).
        String start = "PUSHB 0 SZP2 PUSHB 1 64 SCFS PUSHB 2 64 SCFS SVTCA[0] PUSHB 2 64 SCFS PUSHB 1 SZP2 ";
        String intersection = "PUSHB 0 1 2 1 2 ISECT";
        assertEquals("64 10", point(run(start + "PUSHB 0 SZP0 " + intersection, points).points(), 0));
        assertEquals("64 10", point(run(start + "PUSHB 0 SZP1 " + intersection, points).points(), 0));
        Result result = run(start + "PUSHB 0 SZP0 PUSHB 0 SZP2 " + intersection, points);
        assertEquals("999 999", point(result.points(), 0));
        HintZone twilight = result.state().twilight;
        assertEquals("64 10", point(twilight, 0));
        assertEquals("0 0", twilight.originalX[0] + " " + twilight.originalY[0]);
        assertEquals(XY, twilight.touched[0]);
    }

    @Test
    void overflowsNeverDivideByZero() throws FontFormatException {
        int max = Integer.MAX_VALUE;
        // The lines are parallel, but their dot product is 2^31.
        for (int sign : new int[] { 1, -1 }) {
            int[] points = { 0, 0, 0, 0, 1 << 20, 0, 0, sign, 1 << 17, sign };
            assertEquals(sign * max + " " + sign * max, point(run("PUSHB 0 1 2 3 4 ISECT", points).points(), 0));
        }
        // The sum of 4 coordinates wraps.
        assertEquals("-1 0", point(run("PUSHB 0 1 1 1 1 ISECT", 0, 0, max, 0).points(), 0));
    }

    // Aligning pairs

    @ParameterizedTest
    @CsvSource({ "0, 100, 50, 50", "100, 0, 50, 50", "-7, 7, 0, 0", "0, 101, 50, 51", "101, 0, 51, 50",
            "0, 1, 0, 1", "-100, -201, -150, -151", "5, 5, 5, 5" })
    void alignsPairs(int first, int second, int newFirst, int newSecond) throws FontFormatException {
        Result result = run("PUSHB 3 SLOOP PUSHB 0 1 ALIGNPTS", first, 20, second, 30, 40, 40);
        // They are touched even without a distance.
        assertPoints(newFirst + " 20 " + newSecond + " 30 40 40", X + " " + X + " 0", result);
        assertEquals(3, result.state().graphics.loop);
        result = run("PUSHB 0 1 ALIGNPTS SVTCA[0] PUSHB 0 1 ALIGNPTS", first, 20, second, 30);
        assertPoints(newFirst + " 25 " + newSecond + " 25", XY + " " + XY, result);
    }

    @Test
    void alignsAPointWithItself() throws FontFormatException {
        assertPoints("9 8", X + "", run("PUSHB 0 0 ALIGNPTS", 9, 8));
    }

    @Test
    void alignsAlongTheFreedomVector() throws FontFormatException {
        // The distance along the x axis is 60.
        assertPoints("30 40 30 -40", XY + " " + XY, run("PUSHB 3 4 SFVFS PUSHB 0 1 ALIGNPTS", 0, 0, 60, 0));
        // It is 50 along (0.6, 0.8).
        assertPoints("15 20 15 20", XY + " " + XY,
                run("PUSHB 3 4 SPVFS SFVTPV PUSHB 0 1 ALIGNPTS", 0, 0, 30, 40));
        // Perpendicular vectors neither move nor touch the points.
        assertPoints("0 0 60 0", "0 0", run("SFVTCA[0] PUSHB 0 1 ALIGNPTS", 0, 0, 60, 0));
    }

    /** The first operand is in the zone of zp1, and the second one in that of zp0. */
    @Test
    void alignsPairsOfDifferentZones() throws FontFormatException {
        String start = "PUSHB 0 SZP2 PUSHB 1 90 SCFS ";
        Result result = run(start + "PUSHB 0 SZP0 PUSHB 0 1 ALIGNPTS", 10, 0, 500, 0);
        assertPoints("50 0 500 0", X + " 0", result);
        assertEquals("50 0", point(result.state().twilight, 1));
        assertEquals(90, result.state().twilight.originalX[1]);
        result = run(start + "PUSHB 0 SZP1 PUSHB 1 0 ALIGNPTS", 10, 0, 500, 0);
        assertPoints("50 0 500 0", X + " 0", result);
        assertEquals("50 0", point(result.state().twilight, 1));
        result = run(start + TWILIGHT + "PUSHB 0 1 ALIGNPTS", 10, 0, 500, 0);
        assertPoints("10 0 500 0", "0 0", result);
        assertEquals("45 45", result.state().twilight.currentX[0] + " " + result.state().twilight.currentX[1]);
    }

    @Test
    void doesNotAffectTheSizeOrTheInput() throws FontFormatException {
        HintState size = size(TWILIGHT + "PUSHB 1 90 SCFS PUSHB 2 40 SCFS");
        HintZone points = HintZone.glyph(Fixed.ONE, new int[] { 2 }, new boolean[] { true, false, true },
                0, 0, 100, 0, 0, 100, 0, 0, 0, 0, 0, 0, 0, 0);
        int[] twilight = size.twilight.current();
        byte[] touched = size.twilight.touched.clone();
        for (int i = 0; i < 2; i++) {
            Result result = run(size, points, TWILIGHT + "PUSHB 1 2 ALIGNPTS PUSHB 0 1 1 2 2 ISECT PUSHB 1 SZPS "
                    + "PUSHB 0 1 ALIGNPTS PUSHB 2 0 0 1 1 ISECT PUSHB 0 FLIPPT PUSHB 1 1 FLIPRGON PUSHB 2 2 FLIPRGOFF");
            assertEquals("65 65", result.state().twilight.currentX[0] + " " + result.state().twilight.currentX[1]);
            assertEquals("50 50 50", join(Arrays.copyOf(result.points().currentX, 3)));
            assertOnCurve("010 0000", result);
            assertArrayEquals(twilight, size.twilight.current());
            assertArrayEquals(touched, size.twilight.touched);
            assertEquals("0 100 0", join(Arrays.copyOf(points.currentX, 3)));
            assertArrayEquals(new byte[7], points.touched);
            assertArrayEquals(new boolean[] { true, false, true, false, false, false, false }, points.onCurve);
        }
        // Reading temporary points alone does not copy them.
        assertSame(size.twilight, run(size, points, "PUSHB 0 SZP0 PUSHB 0 SZP1 PUSHB 0 1 2 1 2 ISECT")
                .state().twilight);
    }

    // Points on the curve

    @Test
    void createsZonesWithPointTypes() {
        boolean[] onCurve = { true, false, false };
        int[] coordinates = new int[2 * 7];
        HintZone zone = HintZone.glyph(Fixed.ONE, new int[] { 0, 2 }, onCurve, coordinates);
        onCurve[0] = false;
        assertArrayEquals(new boolean[] { true, false, false, false, false, false, false }, zone.onCurve);
        assertArrayEquals(zone.onCurve, zone.copy().onCurve);
        assertNotSame(zone.onCurve, zone.copy().onCurve);
        // Without flags, all points of the outline are on the curve.
        assertArrayEquals(new boolean[] { true, true, true, false, false, false, false },
                HintZone.glyph(Fixed.ONE, new int[] { 2 }, coordinates).onCurve);
        assertArrayEquals(new boolean[] { true, true }, HintZone.of(1, 2, 3, 4).onCurve);
        assertArrayEquals(new boolean[2], HintZone.twilight(2).onCurve);
        assertEquals(4, HintZone.glyph(Fixed.ONE, new int[0], new boolean[0], new int[8]).count());
        for (int count : new int[] { 0, 2, 4, 7 }) {
            assertThrows(IllegalArgumentException.class,
                    () -> HintZone.glyph(Fixed.ONE, new int[] { 2 }, new boolean[count], coordinates));
        }
        assertThrows(IllegalArgumentException.class,
                () -> HintZone.glyph(Fixed.ONE, new int[] { 1 }, new boolean[3], coordinates));
    }

    /** The points are 0 to 5, and only 1, 2 and 4 are control points at first. The phantom points are 6 to 9. */
    @ParameterizedTest
    @CsvSource({
            "'', 100101 0000",
            "PUSHB 0 FLIPPT, 000101 0000", "PUSHB 1 FLIPPT, 110101 0000",
            "PUSHB 0 1 5 3 SLOOP FLIPPT, 010100 0000",
            "PUSHB 1 1 2 1 4 SLOOP FLIPPT, 111101 0000", // Each time counts.
            "PUSHB 0 SLOOP FLIPPT, 100101 0000",
            "PUSHB 0 1 2 SLOOP FLIPPT PUSHB 4 FLIPPT, 010111 0000", // The loop is 1 again.
            "PUSHB 1 4 FLIPRGON, 111111 0000", "PUSHB 0 3 FLIPRGOFF, 000001 0000",
            "PUSHB 2 2 FLIPRGON, 101101 0000", "PUSHB 3 3 FLIPRGOFF, 100001 0000",
            "PUSHB 4 1 FLIPRGON, 100101 0000", "PUSHB 5 0 FLIPRGOFF, 100101 0000", // the wrong order
            "PUSHB 0 9 FLIPRGON, 111111 1111", "PUSHB 5 6 FLIPRGON PUSHB 9 FLIPPT, 100101 1001",
            "PUSHB 0 SZPS PUSHB 1 FLIPPT PUSHB 4 5 FLIPRGON, 110111 0000", // always the glyph
            "PUSHB 2 SLOOP PUSHB 1 2 FLIPRGON PUSHB 0 5 FLIPPT, 011100 0000", // Ranges keep the loop.
    })
    void changesPointTypes(String program, String expected) throws FontFormatException {
        HintZone points = curve();
        Result result = run(size(""), points, program);
        assertOnCurve(expected, result);
        assertArrayEquals(points.current(), result.points().current());
        assertArrayEquals(new byte[10], result.points().touched);
        assertEquals("100101 0000", flags(points));
    }

    // Limits and errors

    @Test
    void countsPointsAsSteps() throws FontFormatException {
        assertEquals(5 + 1 + 1 + 3, run(size(""), curve(), "PUSHB 0 1 2 3 SLOOP FLIPPT").steps());
        assertEquals(3 + 1 + 4, run(size(""), curve(), "PUSHB 1 4 FLIPRGON").steps());
        assertEquals(3 + 1 + 10, run(size(""), curve(), "PUSHB 0 9 FLIPRGOFF").steps());
        assertEquals(3 + 1, run(size(""), curve(), "PUSHB 4 1 FLIPRGON").steps());
        assertEquals(3 + 1, run(size(""), curve(), "PUSHB 0 1 ALIGNPTS").steps());
        assertEquals(6 + 1, run(size(""), curve(), "PUSHB 0 1 2 3 4 ISECT").steps());
    }

    @ParameterizedTest
    @ValueSource(strings = { "FLIPRGON", "FLIPRGOFF" })
    void limitsTheWorkForLargeRanges(String instruction) throws FontFormatException {
        int count = 60_000;
        HintZone points = HintZone.glyph(Fixed.ONE, new int[] { count - 1 }, new int[2 * (count + 4)]);
        HintState size = size("");
        String program = "PUSHB 0 PUSHW " + (short) (count - 1) + " " + instruction + " ";
        run(size, points, program.repeat(69));
        assertFails("the program needs more than 4194304 steps", () -> run(size, points, program.repeat(70)));
    }

    @ParameterizedTest
    @CsvSource({
            "PUSHB 10 1 2 3 4 ISECT, 'point 10 does not exist, the glyph has 10 points'",
            "PUSHB 0 10 2 3 4 ISECT, point 10", "PUSHB 0 1 10 3 4 ISECT, point 10",
            "PUSHB 0 1 2 10 4 ISECT, point 10", "PUSHB 0 1 2 3 10 ISECT, point 10",
            "PUSHB 0 SZP2 PUSHB 20 1 2 3 4 ISECT, 'point 20 does not exist, the twilight zone has 20 points'",
            "PUSHB 0 SZP1 PUSHB 0 20 2 3 4 ISECT, point 20", "PUSHB 0 SZP1 PUSHB 0 1 20 3 4 ISECT, point 20",
            "PUSHB 0 SZP0 PUSHB 0 1 2 20 4 ISECT, point 20", "PUSHB 0 SZP0 PUSHB 0 1 2 3 20 ISECT, point 20",
            "PUSHB 1 2 3 4 ISECT, too few elements",
            "PUSHB 10 0 ALIGNPTS, point 10", "PUSHB 0 10 ALIGNPTS, point 10", "PUSHB 0 ALIGNPTS, too few elements",
            "PUSHB 0 SZP1 PUSHB 20 0 ALIGNPTS, point 20", "PUSHB 0 SZP0 PUSHB 0 20 ALIGNPTS, point 20",
            "PUSHB 10 FLIPPT, point 10", "PUSHW -1 FLIPPT, point 65535", "FLIPPT, too few elements",
            "PUSHB 0 0 3 SLOOP FLIPPT, too few elements", "PUSHB 0 SZPS PUSHB 10 FLIPPT, the glyph has 10 points",
            "PUSHB 10 0 FLIPRGON, point 10", "PUSHB 0 10 FLIPRGON, point 10", "PUSHB 0 FLIPRGON, too few elements",
            "PUSHB 10 0 FLIPRGOFF, point 10", "PUSHB 0 10 FLIPRGOFF, point 10", "PUSHB 0 FLIPRGOFF, too few elements",
    })
    void rejectsInvalidOperands(String program, String message) {
        assertFails(message, () -> run(size(""), curve(), program));
    }

    @Test
    void pointNumbersHave16Bits() throws FontFormatException {
        String large = " PUSHW 16384 256 MUL ADD "; // adds 65536
        assertOnCurve("110101 0000", run(size(""), curve(), "PUSHB 1" + large + "FLIPPT"));
        assertOnCurve("111111 0000", run(size(""), curve(), "PUSHB 1" + large + "PUSHB 4" + large + "FLIPRGON"));
        assertEquals("50 0", point(run("PUSHB 0" + large + "PUSHB 1" + large + "ALIGNPTS", 0, 0, 100, 0).points(), 0));
        assertEquals("50 50", point(run("PUSHB 0 1 2 3 4" + large + "ISECT",
                999, 999, 0, 0, 100, 100, 0, 100, 100, 0).points(), 0));
    }

    @Test
    void otherProgramsHaveNoGlyph() throws FontFormatException {
        HintState size = size(TWILIGHT + "PUSHB 1 64 SCFS PUSHB 0 1 ALIGNPTS PUSHB 2 0 0 1 1 ISECT "
                + "PUSHB 0 SLOOP FLIPPT");
        assertEquals("32 32 32", join(Arrays.copyOf(size.twilight.currentX, 3)));
        HintState font = HintState.initial(limits());
        for (String program : new String[] { "PUSHB 0 0 0 0 0 ISECT", "PUSHB 0 0 ALIGNPTS", "PUSHB 0 FLIPPT",
                "PUSHB 0 0 FLIPRGON", "PUSHB 0 0 FLIPRGOFF" }) {
            assertFails("point 0 does not exist, the glyph has 0 points", () -> size(program));
            assertFails("points are unavailable in fpgm",
                    () -> HintInterpreter.run(Kind.FPGM, HintAssembler.program(program), font));
        }
    }

    /** Two contours with 4 and 2 points, and the phantom points. */
    private static HintZone curve() {
        return HintZone.glyph(Fixed.ONE, new int[] { 3, 5 }, new boolean[] { true, false, false, true, false, true },
                0, 0, 50, 90, 90, 50, 100, 0, 200, 200, 300, 300, 0, 0, 640, 0, 0, 0, 0, 0);
    }

    private static Result run(String program, int... coordinates) throws FontFormatException {
        return run(size(""), HintZone.of(coordinates), program);
    }

    private static Result run(HintState size, HintZone points, String program) throws FontFormatException {
        return HintInterpreter.runGlyph(HintAssembler.program(program), size, points);
    }

    private static HintState size(String prep) throws FontFormatException {
        HintState state = HintState.initial(limits()).withControlValues(new short[0], Fixed.ONE, 12);
        return HintInterpreter.run(Kind.PREP, HintAssembler.program(prep), state).state();
    }

    private static HintLimits limits() {
        return new HintLimits(2, 16, 0, 0, 0, 100, 0);
    }

    private static void assertPoints(String coordinates, String touched, Result result) {
        assertEquals(coordinates, join(result.points().current()));
        byte[] flags = result.points().touched;
        int[] actual = new int[flags.length];
        Arrays.setAll(actual, i -> flags[i]);
        assertEquals(touched, join(actual));
    }

    /** Compares the points of the outline and the phantom points, with 1 for those on the curve. */
    private static void assertOnCurve(String expected, Result result) {
        assertEquals(expected, flags(result.points()));
    }

    private static String flags(HintZone zone) {
        StringBuilder flags = new StringBuilder();
        for (int i = 0; i < zone.count(); i++) {
            flags.append(i == zone.outlineCount() ? " " : "").append(zone.onCurve[i] ? 1 : 0);
        }
        return flags.toString();
    }

    private static String point(HintZone zone, int point) {
        return zone.currentX[point] + " " + zone.currentY[point];
    }

    private static void assertFails(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage();
        assertTrue(actual.contains(message), actual);
    }

    private static int[] ints(String values) {
        return Arrays.stream(values.split(" ")).mapToInt(Integer::parseInt).toArray();
    }

    private static String join(int[] values) {
        return String.join(" ", Arrays.stream(values).mapToObj(Integer::toString).toList());
    }
}
