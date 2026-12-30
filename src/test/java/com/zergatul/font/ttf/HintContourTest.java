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
 * Glyphs with contours and phantom points, and the instructions that move many points at once: {@code SHP},
 * {@code SHC}, {@code SHZ} and {@code IUP}. All coordinates are in units of 1/64 of a pixel.
 */
class HintContourTest {

    private static final int X = HintZone.TOUCHED_X;
    private static final int Y = HintZone.TOUCHED_Y;
    private static final int XY = X | Y;

    /** Selects the twilight zone for everything. */
    private static final String TWILIGHT = "PUSHB 0 SZPS ";

    /** Two contours with the points 0 to 2 and 3 to 4, all of them at y = 0. The phantom points are 5 to 8. */
    private static final int[] ENDS = { 2, 4 };
    private static final int[] XS = { 0, 100, 200, 300, 400 };

    // Zones

    @Test
    void createsGlyphs() {
        HintZone zone = HintZone.glyph(Fixed.ONE / 2, new int[] { 0, 2 },
                1, 2, 3, 4, 5, 6, 62, 62, 65, 65, -64, -64, -66, -66);
        assertEquals(7, zone.count());
        assertEquals(2, zone.contourCount());
        assertEquals("0 0 1 2", join(new int[] {
                zone.contourStart(0), zone.contourEnd(0), zone.contourStart(1), zone.contourEnd(1) }));
        assertEquals(3, zone.outlineCount());
        // Ties go away from zero when scaling. Only the current positions of the phantom points are rounded then.
        assertEquals("1 1 2 2 3 3 31 31 33 33 -32 -32 -33 -33", join(zone.original()));
        assertEquals("1 1 2 2 3 3 0 31 64 33 -32 0 -33 -64", join(zone.current())); // Here, ties go up.
        assertEquals("62 65 -64 -66", join(Arrays.copyOfRange(zone.unscaledX, 3, 7)));
        assertArrayEquals(new byte[7], zone.touched);
        // Copies keep the contours.
        assertEquals(3, zone.copy().outlineCount());
    }

    @Test
    void createsGlyphsWithoutContours() {
        HintZone zone = HintZone.glyph(Fixed.ONE, new int[0], 10, 0, 100, 0, 0, 50, 0, -20);
        assertEquals("0 0 128 0 0 64 0 0", join(zone.current()));
        assertEquals(0, zone.outlineCount());
        assertEquals(0, HintZone.of(1, 2, 3, 4).contourCount());
        assertEquals(0, HintZone.twilight(9).outlineCount());
    }

    @Test
    void doesNotKeepTheArrayOfContours() {
        int[] ends = { 0 };
        HintZone zone = HintZone.glyph(Fixed.ONE, ends, new int[10]);
        ends[0] = 7;
        assertEquals(0, zone.contourEnd(0));
    }

    @Test
    void rejectsContoursThatDoNotMatchThePoints() {
        int[] points = new int[2 * 7]; // 3 without phantom points
        for (int[] ends : new int[][] { {}, { 1 }, { 3 }, { 6 }, { -1, 2 }, { 1, 1, 2 }, { 2, 1 }, { 0, 1 },
                { Integer.MAX_VALUE, 2 } }) {
            assertThrows(IllegalArgumentException.class, () -> HintZone.glyph(Fixed.ONE, ends, points), join(ends));
        }
        assertThrows(IllegalArgumentException.class, () -> HintZone.glyph(Fixed.ONE, new int[0], new int[6]));
        assertThrows(IllegalArgumentException.class, () -> HintZone.glyph(Fixed.ONE, new int[] { 2 }, new int[15]));
        int max = HintZone.MAX_POINTS;
        assertEquals(max, HintZone.glyph(Fixed.ONE, new int[] { max - 5 }, new int[2 * max]).count());
        assertThrows(IllegalArgumentException.class,
                () -> HintZone.glyph(Fixed.ONE, new int[] { max - 4 }, new int[2 * max + 2]));
    }

    // Shifting points

    @Test
    void shiftsPointsByReference() throws FontFormatException {
        // Point 1 moves by 30, and point 3 by -7.
        String start = "PUSHB 1 130 SCFS PUSHW 3 293 SCFS PUSHB 1 SRP1 PUSHB 3 SRP2 ";
        Result result = glyph(start + "PUSHB 0 4 2 SLOOP SHP[1]");
        assertX("30 130 200 293 430", "1 1 0 1 1", result);
        assertEquals(1, result.state().graphics.loop);
        assertEquals("0 1 3", references(result)); // They do not change.
        assertX("-7 130 200 293 400", "1 1 0 1 0", glyph(start + "PUSHB 0 SHP[0]"));
        // A point counts every time, and the distance is measured once before the reference point itself moves.
        assertX("60 160 200 293 400", "1 1 0 1 0", glyph(start + "PUSHB 0 1 0 3 SLOOP SHP[1]"));
        // Without points, only the reference point has to exist.
        assertX("0 130 200 293 400", "0 1 0 1 0", glyph(start + "PUSHB 0 SLOOP SHP[1]"));
    }

    @Test
    void shiftsContours() throws FontFormatException {
        String start = "PUSHB 1 130 SCFS PUSHB 1 SRP1 PUSHB 1 SRP2 ";
        assertX("30 130 230 300 400", "1 1 1 0 0", glyph(start + "PUSHB 0 SHC[0]")); // not the reference point again
        assertX("0 130 200 330 430", "0 1 0 1 1", glyph(start + "PUSHB 1 SHC[1]"));
        // A reference point that has not moved still touches the others, but is not touched itself.
        assertX("0 100 200 300 400", "1 0 1 0 0", glyph("PUSHB 1 SRP1 PUSHB 0 SHC[1]"));
    }

    @Test
    void shiftsZonesWithoutTouchingThem() throws FontFormatException {
        String start = "PUSHB 1 130 SCFS PUSHB 1 SRP1 ";
        for (int zone = 0; zone < 2; zone++) { // The zone pointer counts instead.
            Result result = glyph(start + "PUSHB " + zone + " SHZ[1]");
            assertX("30 130 230 330 430", "0 1 0 0 0", result);
            assertEquals("0 640 0 0", join(Arrays.copyOfRange(result.points().currentX, 5, 9)));
            assertEquals(0, result.state().twilight.currentX[0]);
        }
    }

    @Test
    void measuresAlongTheProjectionVectorAndMovesAlongTheFreedomVector() throws FontFormatException {
        // Point 1 moves by (30, 40), which is 50 along (0.6, 0.8).
        String move = "PUSHB 1 130 SCFS SVTCA[0] PUSHB 1 40 SCFS PUSHB 1 SRP1 ";
        Result result = glyph(move + "PUSHB 3 4 SPVFS SFVTPV PUSHB 0 SHP[1]");
        assertEquals("30 40", point(result.points(), 0));
        assertEquals(XY, result.points().touched[0]);
        // The distance along the x axis is 30, so that y moves by 40 to follow the freedom vector.
        assertEquals("30 40", point(glyph(move + "SPVTCA[1] PUSHB 3 4 SFVFS PUSHB 0 SHC[1]").points(), 0));
        assertEquals("230 40", point(glyph(move + "SPVTCA[1] PUSHB 3 4 SFVFS PUSHB 0 SHZ[1]").points(), 2));
        // Perpendicular vectors do not move points, but unlike other instructions, these touch them.
        result = glyph(move + "SPVTCA[1] SFVTCA[0] PUSHB 0 SHC[1]");
        assertEquals("0 0", point(result.points(), 0));
        assertEquals(Y, result.points().touched[0]);
        // The dual vector does not matter, although original positions do. Here, it is the x axis, but the current line
        // from point 0 to 1 is vertical.
        result = glyph("PUSHB 1 0 SCFS SVTCA[0] PUSHB 1 50 SCFS PUSHB 1 0 SDPVTL[0] PUSHB 1 SRP1 PUSHB 2 SHP[1]");
        assertEquals(HintVector.X_AXIS, result.state().graphics.dual);
        assertEquals("200 50", point(result.points(), 2));
    }

    /** Rounding makes this vector (16384, 69). Other movements keep the y coordinate, see {@link HintMovementTest}. */
    @Test
    void followsVectorsNextToAnAxis() throws FontFormatException {
        Result result = glyph("PUSHW 1 20100 SCFS PUSHW 236 1 SFVFS PUSHB 1 SRP1 PUSHB 0 SHP[1] PUSHB 2 9 SCFS");
        assertEquals("20000 84", point(result.points(), 0));
        assertEquals("9 0", point(result.points(), 2));
        assertEquals(XY, result.points().touched[0]);
        assertEquals(X, result.points().touched[2]);
    }

    // Zone pointers and the twilight zone

    @Test
    void selectsReferencesAndPointsInDifferentZones() throws FontFormatException {
        // The temporary point 1 moves from 100 to 128, and point 1 of the glyph from 100 to 107.
        String start = TWILIGHT + "PUSHB 1 100 SCFS PUSHB 1 MDAP[1] PUSHB 1 SZPS PUSHB 1 107 SCFS PUSHB 1 SRP1 "
                + "PUSHB 1 SRP2 ";
        String twilight = "PUSHB 0 SZP%d ";
        // The number of the reference point is only excluded in its own zone.
        assertX("28 135 228 300 400", "1 1 1 0 0", glyph(start + twilight.formatted(0) + "PUSHB 0 SHC[1]"));
        assertX("28 135 228 328 428", "0 1 0 0 0", glyph(start + twilight.formatted(1) + "PUSHB 1 SHZ[0]"));
        assertX("7 107 207 300 400", "1 1 1 0 0", glyph(start + twilight.formatted(0) + "PUSHB 0 SHC[0]"));
        assertX("28 107 200 300 400", "1 1 0 0 0", glyph(start + twilight.formatted(1) + "PUSHB 0 SHP[0]"));
        Result result = glyph(start + twilight.formatted(2) + "PUSHB 0 SHC[1]");
        assertTwilight("7 135 7 7", "1 1 1 1", result);
        assertX("0 107 200 300 400", "0 1 0 0 0", result);
    }

    @Test
    void shiftsTheWholeTwilightZone() throws FontFormatException {
        String start = TWILIGHT + "PUSHB 1 100 SCFS PUSHB 1 MDAP[1] PUSHB 1 SRP1 ";
        Result result = glyph(start + "PUSHB 0 SHC[1]");
        assertTwilight("28 128 28 28", "1 1 1 1", result);
        assertEquals(28, result.state().twilight.currentX[19]);
        assertEquals("0 100 0 0", join(Arrays.copyOf(result.state().twilight.originalX, 4))); // unlike for SCFS
        assertTwilight("28 128 28 28", "0 1 0 0", glyph(start + "PUSHB 1 SHZ[1]"));
        assertTwilight("28 156 0 0", "1 1 0 0", glyph(start + "PUSHB 0 1 2 SLOOP SHP[1]"));
        assertX("0 100 200 300 400", "0 0 0 0 0", result);
    }

    @Test
    void doesNotAffectTheSize() throws FontFormatException {
        HintState size = size(TWILIGHT + "PUSHB 1 100 SCFS PUSHB 1 MDAP[1]");
        HintZone points = points();
        for (String shift : new String[] { "PUSHB 0 SHC[1]", "PUSHB 0 SHZ[1]", "PUSHB 0 SHP[1]" }) {
            for (int i = 0; i < 2; i++) {
                Result result = run(size, points, TWILIGHT + "PUSHB 1 SRP1 " + shift + " PUSHB 1 SZPS PUSHB 0 9 SCFS "
                        + "IUP[1]");
                assertEquals(28, result.state().twilight.currentX[0]);
                assertX("9 109 209 300 400", "1 0 0 0 0", result);
            }
            assertEquals("0 128 0 0", join(Arrays.copyOf(size.twilight.currentX, 4)));
            assertFails("too few elements", () -> run(size, points, TWILIGHT + "PUSHB 1 SRP1 " + shift + " POP"));
            assertEquals("0 128 0 0", join(Arrays.copyOf(size.twilight.currentX, 4)));
        }
        assertEquals("0 100 200 300 400", join(Arrays.copyOf(points.currentX, 5)));
        assertArrayEquals(new byte[9], points.touched);
        // Neither the interpolation nor a reference point copies anything.
        assertSame(size.twilight, run(size, points, TWILIGHT + "PUSHB 1 SRP1 PUSHB 1 SZP2 PUSHB 0 SHC[1] IUP[1]")
                .state().twilight);
    }

    @Test
    void prepHasNoContours() throws FontFormatException {
        HintState size = size(TWILIGHT + "PUSHB 1 100 SCFS PUSHB 1 MDAP[1] PUSHB 1 SRP1 PUSHB 0 SHC[1] IUP[0] IUP[1] "
                + "PUSHB 1 SZP2 PUSHB 1 SHZ[1]"); // Both do nothing for a missing glyph.
        assertEquals("28 128 28 28", join(Arrays.copyOf(size.twilight.currentX, 4)));
        assertFails("prep, byte 2 (SHC[0]): contour 0 does not exist, the glyph has 0 contours",
                () -> size("PUSHB 0 SHC"));
        assertFails("point 0 does not exist, the glyph has 0 points", () -> size("PUSHB 0 SHZ"));
        assertFails("point 0 does not exist, the glyph has 0 points", () -> size("PUSHB 0 SHP"));
        HintState font = HintState.initial(limits());
        HintInterpreter.run(Kind.FPGM, HintAssembler.program("IUP[0] IUP[1]"), font);
        for (String program : new String[] { "PUSHB 0 SHP", "PUSHB 0 SHC", "PUSHB 0 SHZ", TWILIGHT + "PUSHB 0 SHC" }) {
            assertFails("points are unavailable in fpgm",
                    () -> HintInterpreter.run(Kind.FPGM, HintAssembler.program(program), font));
        }
    }

    // Phantom points

    @Test
    void onlyExplicitNumbersMovePhantomPoints() throws FontFormatException {
        // The advance width is 620, which is rounded to 640. So this point has already moved by 20.
        String start = "PUSHB 6 SRP1 ";
        assertX("20 100 200 300 400", "1 0 0 0 0", glyph(start + "PUSHB 0 SHP[1]"));
        assertX("0 100 200 320 420", "0 0 0 1 1", glyph(start + "PUSHB 1 SHC[1]"));
        Result result = glyph("PUSHB 1 130 SCFS PUSHB 1 SRP1 PUSHB 6 SHP[1] PUSHB 1 SHC[1] PUSHB 1 SHZ[1] IUP[1]");
        assertEquals("0 670 0 0", join(Arrays.copyOfRange(result.points().currentX, 5, 9)));
        assertEquals("0 1 0 0", join(ints(Arrays.copyOfRange(result.points().touched, 5, 9))));
        // Touched phantom points do not count for the last contour.
        assertX("0 100 200 300 400", "0 0 0 0 0", glyph("PUSHB 5 99 SCFS PUSHB 6 99 SCFS IUP[1]"));
    }

    // Interpolating untouched points

    @Test
    void contoursWithoutTouchedPointsStay() throws FontFormatException {
        assertX("0 100 200 300 400", "0 0 0 0 0", glyph("IUP[1]"));
        // Neither those that are touched along the other axis, nor points that have moved without a touch
        assertX("0 100 200 300 400", "2 0 0 0 0", glyph("SVTCA[0] PUSHB 0 MDAP[0] IUP[1]"));
        assertX("50 100 200 300 400", "0 0 0 0 0", glyph("PUSHB 0 50 SCFS PUSHB 0 UTP IUP[1]"));
    }

    @Test
    void oneTouchedPointMovesItsContour() throws FontFormatException {
        assertX("30 130 230 300 400", "0 1 0 0 0", glyph("PUSHB 1 130 SCFS IUP[1]"));
        assertX("0 100 200 293 393", "0 0 0 0 1", glyph("PUSHW 4 393 SCFS IUP[1]"));
        // Unlike an interpolation, this adds to earlier movements.
        assertX("60 130 260 330 430", "0 1 0 0 0",
                glyph("PUSHB 1 130 SCFS PUSHB 1 SRP1 PUSHB 1 SHZ[1] IUP[1]"));
        assertX("60 130 260 300 400", "0 1 0 0 0", glyph("PUSHB 1 130 SCFS IUP[1] IUP[1]"));
        assertEquals("0 30", point(glyph("SVTCA[0] PUSHB 1 30 SCFS IUP[0]").points(), 0));
    }

    /** The touched points are the first ones, at 0 and 100, whose new positions vary. */
    @ParameterizedTest
    @CsvSource({
            "0, 200, 50, 100", "0, 200, 1, 2", "0, 200, 99, 198", // between them
            "10, 200, -20, -10", "10, 200, 120, 220", "10, 200, 0, 10", "10, 200, 100, 200", // Outside, they shift.
            "0, 33, 50, 17", "0, -33, 50, -17", // Ties go away from zero.
            "200, 0, 25, 150", "200, 0, -5, 195", "200, 0, 105, 5", // in the opposite order
            "70, 70, 50, 70", "70, 70, -5, 65", "70, 70, 110, 80", // at the same position
    })
    void interpolatesBetweenTouchedPoints(int first, int second, int original, int expected)
            throws FontFormatException {
        String program = "PUSHW 0 " + first + " SCFS PUSHW 1 " + second + " SCFS IUP[1]";
        HintZone points = HintZone.glyph(Fixed.ONE, new int[] { 2 }, xs(0, 100, original));
        assertX(first + " " + second + " " + expected, "1 1 0", run(size(""), points, program));
        // The order of the touched points in the contour does not matter, nor does the direction.
        points = HintZone.glyph(Fixed.ONE, new int[] { 2 }, xs(100, original, 0));
        program = "PUSHW 2 " + first + " SCFS PUSHW 0 " + second + " SCFS IUP[1]";
        assertX(second + " " + expected + " " + first, "1 0 1", run(size(""), points, program));
    }

    /** The touched points are 2 and 4, so the other span consists of 5, 0 and 1. */
    @Test
    void spansContinueAtTheStartOfTheContour() throws FontFormatException {
        HintZone points = HintZone.glyph(Fixed.ONE, new int[] { 0, 6, 7 }, xs(1000, 20, 40, 0, 50, 100, 70, 1000));
        Result result = run(size(""), points, "PUSHB 3 0 SCFS PUSHB 5 200 SCFS IUP[1]");
        assertX("1000 40 80 0 100 200 140 1000", "0 0 0 1 0 1 0 0", result);
        // With all of them touched, or only those at both ends
        assertX("1000 0 27 -40 40 107 160 1000", "0 1 0 0 0 0 1 0",
                run(size(""), HintZone.glyph(Fixed.ONE, new int[] { 0, 6, 7 }, xs(1000, 20, 30, -20, 35, 60, 80, 1000)),
                        "PUSHB 1 0 SCFS PUSHB 6 160 SCFS IUP[1]"));
        result = glyph("PUSHB 0 1 2 3 SLOOP PUSHB 9 SHPIX IUP[1]");
        assertX("9 109 209 300 400", "1 1 1 0 0", result);
    }

    @Test
    void ignoresCurrentPositionsOfUntouchedPoints() throws FontFormatException {
        String moves = "PUSHW 1 999 SCFS PUSHB 1 UTP PUSHB 2 MDAP[0] PUSHB 0 MDAP[0] ";
        assertX("0 100 200 300 400", "1 0 1 0 0", glyph(moves + "IUP[1]"));
        // Another run gives the same result, until more points are touched.
        String program = "PUSHB 0 MDAP[0] PUSHW 2 400 SCFS IUP[1] IUP[1]";
        assertX("0 200 400 300 400", "1 0 1 0 0", glyph(program));
        assertX("0 192 400 300 400", "1 1 1 0 0", glyph(program + " PUSHB 1 MDAP[1] IUP[1]"));
    }

    /** All points have the same original position. Then the reference before the untouched points decides. */
    @Test
    void keepsPointsAtTheSamePositionTogether() throws FontFormatException {
        HintZone points = HintZone.glyph(Fixed.ONE, new int[] { 3 }, xs(50, 50, 50, 50));
        assertX("60 60 90 90", "1 0 1 0", run(size(""), points, "PUSHB 0 60 SCFS PUSHB 2 90 SCFS IUP[1]"));
        // These are only equal after scaling, so the lower one in font units decides about all others.
        points = HintZone.glyph(Fixed.ONE / 100, new int[] { 3 }, xs(5010, 5000, 4990, 5005));
        assertX("60 90 90 90", "1 0 1 0", run(size(""), points, "PUSHB 0 60 SCFS PUSHB 2 90 SCFS IUP[1]"));
    }

    /** The font units are 1.5 times as large as the positions, which are 0, 1 and 2 after rounding. */
    @Test
    void interpolatesUnscaledPositions() throws FontFormatException {
        int scale = Fixed.ONE * 2 / 3;
        HintZone points = HintZone.glyph(scale, new int[] { 2 }, xs(0, 1, 3));
        assertEquals("0 1 2", join(Arrays.copyOf(points.originalX, 3)));
        assertX("0 100 300", "1 0 1", run(size(""), points, "PUSHB 0 MDAP[0] PUSHW 2 300 SCFS IUP[1]"));
        // For a composite glyph, the scaled positions are all that is left.
        points = HintZone.glyph(Fixed.ONE, new int[] { 2 }, xs(0, 1, 2));
        assertX("0 150 300", "1 0 1", run(size(""), points, "PUSHB 0 MDAP[0] PUSHW 2 300 SCFS IUP[1]"));
    }

    @Test
    void alwaysInterpolatesTheGlyph() throws FontFormatException {
        Result result = glyph("PUSHB 1 130 SCFS " + TWILIGHT + "PUSHB 1 99 SCFS IUP[1]");
        assertX("30 130 230 300 400", "0 1 0 0 0", result);
        assertTwilight("0 99 0 0", "0 1 0 0", result);
        // Points without contours stay where they are.
        assertEquals("7 0 5 0", join(run(size(""), HintZone.of(1, 0, 5, 0), "PUSHB 0 7 SCFS IUP[1]").points()
                .current()));
    }

    @Test
    void overflowsKeepTheLowestBits() throws FontFormatException {
        int max = Integer.MAX_VALUE;
        HintZone points = HintZone.glyph(Fixed.ONE, new int[] { 2 }, xs(max, 0, max - 10));
        assertX((max + 10) + " 10 " + max, "0 0 1",
                run(size(""), points, "PUSHB 2 DUP GC[0] PUSHB 10 ADD SCFS IUP[1]"));
    }

    // Limits and errors

    @Test
    void countsPointsAsSteps() throws FontFormatException {
        assertEquals(1 + 5, glyph("IUP[0]").steps()); // The phantom points do not count.
        assertEquals(2 + 1 + 3, glyph("PUSHB 0 SHC").steps());
        assertEquals(2 + 1 + 2, glyph("PUSHB 1 SHC").steps());
        assertEquals(2 + 1 + 5, glyph("PUSHB 1 SHZ").steps());
        assertEquals(3 + 1 + 1 + 20, glyph("PUSHB 0 0 SZP2 SHC").steps());
        assertEquals(5 + 1 + 1 + 3, glyph("PUSHB 0 0 0 3 SLOOP SHP").steps());
    }

    @ParameterizedTest
    @ValueSource(strings = { "IUP[0]", "PUSHB 0 SHC", "PUSHB 0 SHZ" })
    void limitsTheWorkForLargeGlyphs(String program) throws FontFormatException {
        int count = 60_000;
        HintZone points = HintZone.glyph(Fixed.ONE, new int[] { count - 1 }, new int[2 * (count + 4)]);
        HintState size = size("");
        run(size, points, (program + " ").repeat(69));
        assertFails("the program needs more than 4194304 steps", () -> run(size, points, (program + " ").repeat(70)));
    }

    @ParameterizedTest
    @CsvSource({
            "PUSHB 9 SHP, 'point 9 does not exist, the glyph has 9 points'",
            "PUSHB 9 SRP1 PUSHB 0 SHP[1], point 9", "PUSHB 9 SRP2 PUSHB 0 SHP[0], point 9",
            "PUSHB 9 SRP1 PUSHB 0 SLOOP SHP[1], point 9",
            "PUSHB 9 SRP1 PUSHB 0 SHC[1], point 9", "PUSHB 9 SRP2 PUSHB 0 SHC[0], point 9",
            "PUSHB 9 SRP1 PUSHB 0 SHZ[1], point 9", "PUSHB 9 SRP2 PUSHB 0 SHZ[0], point 9",
            "PUSHB 0 SZP0 PUSHB 20 SRP1 PUSHB 0 SHZ[1], 'point 20 does not exist, the twilight zone has 20 points'",
            "PUSHB 0 SZP1 PUSHB 20 SRP2 PUSHB 0 SHZ[0], point 20", "PUSHB 0 SZP2 PUSHB 20 SHP, point 20",
            "PUSHB 2 SHC, 'contour 2 does not exist, the glyph has 2 contours'", "PUSHW -1 SHC, contour 65535",
            "PUSHB 0 SZP2 PUSHB 1 SHC, 'contour 1 does not exist, the twilight zone has 1 contour'",
            "PUSHB 2 SHZ, zone 2 does not exist", "PUSHW -1 SHZ, zone 4294967295 does not exist",
            "SHP, too few elements", "PUSHB 0 0 3 SLOOP SHP, too few elements", "SHC, too few elements",
            "SHZ, too few elements",
    })
    void rejectsInvalidOperands(String program, String message) {
        assertFails(message, () -> glyph(program));
    }

    @Test
    void contourNumbersHave16Bits() throws FontFormatException {
        String large = "PUSHW 16384 256 MUL PUSHB 1 ADD "; // 65536 + 1
        assertX("0 100 200 300 400", "0 0 0 1 1", glyph(large + "SHC"));
        assertX("0 100 200 300 400", "0 1 0 0 0", glyph(large + "SHP"));
        assertFails("zone 65537 does not exist", () -> glyph(large + "SHZ"));
    }

    /** The glyph has an advance width of 620. */
    private static HintZone points() {
        return HintZone.glyph(Fixed.ONE, ENDS, xs(XS));
    }

    /** Returns coordinates of points on the baseline and the phantom points. */
    private static int[] xs(int... xs) {
        int[] coordinates = new int[2 * (xs.length + 4)];
        for (int i = 0; i < xs.length; i++) {
            coordinates[2 * i] = xs[i];
        }
        coordinates[2 * xs.length + 2] = 620;
        return coordinates;
    }

    private static Result glyph(String program) throws FontFormatException {
        return run(size(""), points(), program);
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

    /** Compares all points except for the phantom points. */
    private static void assertX(String x, String touched, Result result) {
        int count = x.split(" ").length;
        assertEquals(x, join(Arrays.copyOf(result.points().currentX, count)));
        assertEquals(touched, join(ints(Arrays.copyOf(result.points().touched, count))));
    }

    /** Compares the first temporary points. */
    private static void assertTwilight(String x, String touched, Result result) {
        HintZone zone = result.state().twilight;
        int count = x.split(" ").length;
        assertEquals(x, join(Arrays.copyOf(zone.currentX, count)));
        assertEquals(touched, join(ints(Arrays.copyOf(zone.touched, count))));
    }

    private static String point(HintZone zone, int point) {
        return zone.currentX[point] + " " + zone.currentY[point];
    }

    private static String references(Result result) {
        HintGraphics graphics = result.state().graphics;
        return graphics.rp0 + " " + graphics.rp1 + " " + graphics.rp2;
    }

    private static void assertFails(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage();
        assertTrue(actual.contains(message), actual);
    }

    private static int[] ints(byte[] values) {
        int[] result = new int[values.length];
        Arrays.setAll(result, i -> values[i]);
        return result;
    }

    private static String join(int[] values) {
        return String.join(" ", Arrays.stream(values).mapToObj(Integer::toString).toList());
    }
}
