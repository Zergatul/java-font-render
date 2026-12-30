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

/** Instructions that measure and move points, with all coordinates in units of 1/64 of a pixel. */
class HintPointTest {

    private static final int X = HintZone.TOUCHED_X;
    private static final int Y = HintZone.TOUCHED_Y;
    private static final int XY = X | Y;
    private static final short[] CONTROL_VALUES = { 0, 100, -100, 1000 };
    private static final int PPEM = 12;

    /** Selects the twilight zone for everything. */
    private static final String TWILIGHT = "PUSHB 0 SZPS ";

    // Zones

    @Test
    void createsZones() {
        HintZone zone = HintZone.of(1, 2, 3, 4);
        assertEquals(2, zone.count());
        assertArrayEquals(new int[] { 1, 2, 3, 4 }, zone.current());
        assertArrayEquals(new int[] { 1, 2, 3, 4 }, zone.original());
        assertArrayEquals(new byte[2], zone.touched);
        // Ties go away from zero.
        assertArrayEquals(new int[] { 1, -1, 1, 50 }, HintZone.scaled(Fixed.ONE / 2, 1, -1, 2, 100).current());
        assertArrayEquals(new int[4], HintZone.twilight(2).current());
        assertEquals(HintZone.MAX_POINTS, HintZone.of(new int[2 * HintZone.MAX_POINTS]).count());
        assertThrows(IllegalArgumentException.class, () -> HintZone.of(new int[2 * HintZone.MAX_POINTS + 2]));
        assertThrows(IllegalArgumentException.class, () -> HintZone.of(1, 2, 3));
    }

    @Test
    void doesNotModifyItsInput() throws FontFormatException {
        HintZone points = HintZone.of(10, 20);
        HintState size = size("");
        for (int i = 0; i < 2; i++) {
            Result result = HintInterpreter.runGlyph(HintAssembler.program("PUSHB 0 77 SCFS"), size, points);
            assertPoints("77 20", X + "", result);
            assertArrayEquals(new int[] { 10, 20 }, result.points().original());
        }
        assertArrayEquals(new int[] { 10, 20 }, points.current());
        assertArrayEquals(new byte[1], points.touched);
    }

    @Test
    void otherProgramsHaveNoGlyph() throws FontFormatException {
        assertEquals(0, HintInterpreter.run(Kind.PREP, HintAssembler.program(""), size("")).points().count());
        String message = "point 0 does not exist, the glyph has 0 points";
        assertFails(message, () -> size("PUSHB 0 MDAP"));
        assertFails(message, () -> HintInterpreter.run(Kind.GLYPH, HintAssembler.program("PUSHB 0 MDAP"), size("")));
        for (String program : new String[] { "PUSHB 0 SZPS PUSHB 0 GC", "PUSHB 0 0 SCFS", "PUSHB 0 0 IP",
                "PUSHB 0 DELTAP1", "PUSHB 0 MDRP" }) {
            HintState font = HintState.initial(limits(16));
            assertFails("points are unavailable in fpgm",
                    () -> HintInterpreter.run(Kind.FPGM, HintAssembler.program(program), font));
        }
    }

    // Absolute positions

    @Test
    void writesAndReadsCoordinates() throws FontFormatException {
        Result result = glyph("""
                PUSHW 0 -7 SCFS SVTCA[0] PUSHB 1 99 SCFS
                PUSHB 0 GC[0] PUSHB 1 GC[0] PUSHB 1 GC[1] SVTCA[1] PUSHB 0 GC[0] PUSHB 0 GC[1]""", 10, 20, 30, 40);
        assertPoints("-7 20 30 99", X + " " + Y, result);
        assertArrayEquals(new int[] { 20, 99, 40, -7, 10 }, result.stack());
        assertArrayEquals(new int[] { 10, 20, 30, 40 }, result.points().original()); // only for the twilight zone
    }

    @ParameterizedTest
    @CsvSource({
            "MDAP[0], 90, 90", "MDAP[1], 90, 64", "MDAP[1], 96, 128", "MDAP[1], -90, -64",
            "RTHG MDAP[1], 90, 96", "RDTG MDAP[1], -90, -64", "ROFF MDAP[1], 90, 90",
    })
    void roundsPositions(String program, int before, int after) throws FontFormatException {
        String instruction = program.substring(program.lastIndexOf(' ') + 1);
        String mode = program.substring(0, program.length() - instruction.length());
        Result result = glyph(mode + "PUSHB 1 " + instruction, 0, 0, before, 5);
        assertPoints("0 0 " + after + " 5", "0 " + X, result); // touched in any case
        assertReferencePoints(1, 1, 0, result);
    }

    /** The control value is 100, and the cut-in 68 unless the program changes it. */
    @ParameterizedTest
    @CsvSource({
            "MIAP[0], 5000, 100", // neither the cut-in nor rounding
            "MIAP[1], 100, 128", "MIAP[1], 168, 128", "MIAP[1], 32, 128", // The difference is 68.
            "MIAP[1], 169, 192", "MIAP[1], 31, 0", // too far from the control value
            "PUSHB 0 SCVTCI MIAP[1], 97, 128", "PUSHB 0 SCVTCI MIAP[1], 95, 64", "PUSHB 5 SCVTCI MIAP[1], 95, 128",
            "RDTG MIAP[1], 100, 64", "ROFF MIAP[1], 100, 100", "ROFF MIAP[1], 169, 169",
    })
    void movesPointsToControlValues(String program, int before, int after) throws FontFormatException {
        String instruction = program.substring(program.lastIndexOf(' ') + 1);
        String start = program.substring(0, program.length() - instruction.length());
        Result result = glyph(start + "PUSHB 1 1 " + instruction, 0, 0, before, 5);
        assertPoints("0 0 " + after + " 5", "0 " + X, result);
        assertReferencePoints(1, 1, 0, result);
    }

    @Test
    void createsTemporaryPoints() throws FontFormatException {
        // Original positions are not rounded. The cut-in does not matter, because the point is already there.
        Result result = glyph(TWILIGHT + "SVTCA[0] PUSHB 0 1 MIAP[1] PUSHB 1 3 MIAP[1] PUSHB 2 2 MIAP[0]");
        assertTwilight("0 128 0 1024 0 -100", "0 100 0 1000 0 -100", result);
        assertArrayEquals(new byte[] { Y, Y, Y }, Arrays.copyOf(result.state().twilight.touched, 3));
        // The previous position of a point does not matter.
        result = glyph(TWILIGHT + "PUSHB 0 77 SCFS SVTCA[0] PUSHB 0 1 MIAP[0]");
        assertTwilight("0 100", "0 100", result);
        // SCFS also changes the original position, including the other coordinate. MDAP does not.
        result = glyph(TWILIGHT + "PUSHB 0 90 SCFS PUSHB 1 90 SCFS PUSHB 1 MDAP[1] SVTCA[0] PUSHB 1 5 SCFS "
                + "PUSHB 0 MDAP[1]");
        assertTwilight("90 0 64 5", "90 0 64 5", result);
    }

    /** The freedom vector is (0.6, 0.8), and distances are measured along the x axis. */
    @Test
    void movesAlongTheFreedomVector() throws FontFormatException {
        String vectors = "SVTCA[1] PUSHB 3 4 SFVFS ";
        assertPoints("30 40", XY + "", glyph(vectors + "PUSHB 0 30 SCFS", 0, 0));
        assertPoints("64 88", XY + "", glyph(vectors + "PUSHB 0 MDAP[1]", 40, 56));
        // The new point is at (60, 80), and then x moves by 40 to the control value.
        assertTwilight("100 133", "60 80", glyph(vectors + TWILIGHT + "PUSHB 0 1 MIAP[0]"));
        assertTwilight("128 171", "60 80", glyph(vectors + TWILIGHT + "PUSHB 0 1 MIAP[1]"));
        // For 1000, it is 400 away, so that the cut-in rejects the control value.
        assertTwilight("576 768", "600 800", glyph(vectors + TWILIGHT + "PUSHB 0 3 MIAP[1]"));
        assertTwilight("1000 1333", "600 800", glyph(vectors + TWILIGHT + "PUSHB 0 3 MIAP[0]"));
    }

    @Test
    void perpendicularVectorsDoNotMovePoints() throws FontFormatException {
        String vectors = "SPVTCA[1] SFVTCA[0] ";
        assertPoints("10 20", "0", glyph(vectors + "PUSHB 0 99 SCFS PUSHB 0 1 MIAP[1] PUSHB 0 MDAP[1]", 10, 20));
        // MIAP still creates temporary points along the freedom vector.
        assertTwilight("0 100", "0 100", glyph(vectors + TWILIGHT + "PUSHB 0 1 MIAP[1]"));
    }

    // Vectors and distances

    @ParameterizedTest
    @CsvSource({
            // From the point for zp2, which is on top, to the one for zp1. The first bit rotates counter-clockwise.
            "PUSHB 1 0 SPVTL[0] GPV, 9830 13107", "PUSHB 1 0 SPVTL[1] GPV, -13107 9830",
            "PUSHB 0 1 SFVTL[0] GFV, -9830 -13107", "PUSHB 0 1 SFVTL[1] GFV, 13107 -9830",
            "PUSHB 1 1 SPVTL[0] GPV, 16384 0", "PUSHB 1 1 SPVTL[1] GPV, 16384 0", // always the x axis
            "SVTCA[0] PUSHB 1 1 SFVTL[1] GFV, 16384 0",
    })
    void setsVectorsToLines(String program, String expected) throws FontFormatException {
        assertEquals(expected, join(glyph(program, 10, 10, 40, 50).stack()));
    }

    @Test
    void dualVectorBelongsToOriginalPositions() throws FontFormatException {
        // Point 1 moves from (30, 40) to (30, 0).
        String move = "SVTCA[0] PUSHB 1 0 SCFS ";
        HintGraphics graphics = glyph(move + "PUSHB 1 0 SDPVTL[0]", 0, 0, 30, 40).state().graphics;
        assertEquals(HintVector.X_AXIS, graphics.projection);
        assertEquals(new HintVector(9830, 13107), graphics.dual);
        assertEquals(HintVector.Y_AXIS, graphics.freedom);
        graphics = glyph(move + "PUSHB 1 0 SDPVTL[1]", 0, 0, 30, 40).state().graphics;
        assertEquals(HintVector.Y_AXIS, graphics.projection);
        assertEquals(new HintVector(-13107, 9830), graphics.dual);
        // The original position is measured with the dual vector: 0.6 * 30 + 0.8 * 40.
        Result result = glyph(move + "PUSHB 1 0 SDPVTL[0] PUSHB 1 GC[0] PUSHB 1 GC[1]", 0, 0, 30, 40);
        assertEquals("30 50", join(result.stack()));
        // The same original position disables the rotation of both vectors.
        graphics = glyph(move + "PUSHB 1 0 SDPVTL[1]", 30, 40, 30, 40).state().graphics;
        assertEquals(new HintVector(0, -HintVector.ONE), graphics.projection);
        assertEquals(HintVector.X_AXIS, graphics.dual);
        // All other instructions set both.
        graphics = glyph(move + "PUSHB 1 0 SDPVTL[0] PUSHB 1 0 SPVTL[0]", 0, 0, 30, 40).state().graphics;
        assertEquals(HintVector.X_AXIS, graphics.dual);
    }

    @Test
    void measuresDistances() throws FontFormatException {
        String move = "PUSHB 1 100 SCFS ";
        assertEquals("90 20 -20", join(glyph(move + "PUSHB 1 0 MD[0] PUSHB 1 0 MD[1] PUSHB 0 1 MD[1]", 10, 0, 30, 0)
                .stack()));
        // Unscaled positions are only rounded once. Here, both of them are 1 after scaling.
        HintZone points = HintZone.scaled(Fixed.ONE / 2, 1, 0, 2, 0);
        assertArrayEquals(new int[] { 0, 1, 0 }, HintInterpreter.runGlyph(HintAssembler.program(
                "PUSHB 1 0 MD[0] PUSHB 1 0 MD[1] PUSHB 1 GC[1] PUSHB 0 GC[1] SUB"), size(""), points).stack());
        // The twilight zone does not have any.
        assertArrayEquals(new int[] { 1 }, HintInterpreter.runGlyph(
                HintAssembler.program("PUSHB 0 SZP1 PUSHB 1 0 MD[1]"), size(""), points).stack());
    }

    // Zones and references

    @Test
    void usesZonePointers() throws FontFormatException {
        String twilight = "PUSHB 0 SZP%d ";
        // MDAP, MIAP, UTP and DELTAP use zp0, and SCFS, GC and SHPIX use zp2.
        assertX("10", "0", glyph(twilight.formatted(0) + "PUSHB 0 MDAP[1] PUSHB 0 1 MIAP[0]", 10, 0));
        assertX("99", "1", glyph(twilight.formatted(0) + "PUSHB 0 99 SCFS PUSHB 0 UTP", 10, 0));
        assertX("10", "0", glyph(twilight.formatted(2) + "PUSHB 0 99 SCFS PUSHB 0 99 SHPIX", 10, 0));
        assertX("64", "1", glyph(twilight.formatted(2) + "PUSHB 0 MDAP[1]", 50, 0));
        assertEquals("0", join(glyph(twilight.formatted(2) + "PUSHB 0 GC[0]", 10, 0).stack()));
        // MD measures from zp1 to zp0.
        assertEquals("10", join(glyph(twilight.formatted(1) + "PUSHB 0 0 MD[0]", 10, 0).stack()));
        assertEquals("-10", join(glyph(twilight.formatted(0) + "PUSHB 0 0 MD[0]", 10, 0).stack()));
    }

    @Test
    void movesPointsRelativeToAReference() throws FontFormatException {
        Result result = glyph("PUSHB 0 SRP0 PUSHB 1 5 MSIRP[0]", 100, 0, 7, 7);
        assertPoints("100 0 105 7", "0 " + X, result);
        assertReferencePoints(0, 0, 1, result);
        assertReferencePoints(1, 0, 1, glyph("PUSHB 0 SRP0 PUSHB 1 5 MSIRP[1]", 100, 0, 7, 7));
        // A temporary point starts at the original position of the reference point.
        result = glyph("SVTCA[0] PUSHB 0 MDAP[1] PUSHB 0 SZP1 PUSHB 2 5 MSIRP[0]", 30, 40);
        assertTwilight("0 0 0 0 30 69", "0 0 0 0 30 45", result);
    }

    // Relative distances

    /**
     * All variants with a distance type of 0. The original distance is 40 and the minimum 64. The control value is 100,
     * and the original distance is within its cut-in.
     */
    @ParameterizedTest
    @CsvSource({
            "MDRP[00000], 40, 0", "MDRP[00100], 64, 0", "MDRP[01000], 64, 0", "MDRP[01100], 64, 0",
            "MDRP[10000], 40, 1", "MDRP[10100], 64, 1", "MDRP[11000], 64, 1", "MDRP[11100], 64, 1",
            "MIRP[00000], 100, 0", "MIRP[00100], 128, 0", "MIRP[01000], 100, 0", "MIRP[01100], 128, 0",
            "MIRP[10000], 100, 1", "MIRP[10100], 128, 1", "MIRP[11000], 100, 1", "MIRP[11100], 128, 1",
    })
    void movesPointsToRelativeDistances(String instruction, int distance, int rp0) throws FontFormatException {
        String operands = instruction.startsWith("MDRP") ? "PUSHB 1 " : "PUSHB 1 1 ";
        for (int type = 0; type < 4; type++) { // They have no effect.
            String bits = Integer.toBinaryString(4 | type).substring(1);
            // The reference point has moved from 0 to 1000.
            Result result = glyph("PUSHW 0 1000 SCFS PUSHB 2 SRP1 " + operands + instruction.replace("00]", bits + "]"),
                    0, 0, 40, 7, 0, 0);
            assertPoints("1000 0 " + (1000 + distance) + " 7 0 0", "1 1 0", result);
            assertArrayEquals(new int[] { 0, 0, 40, 7, 0, 0 }, result.points().original());
            assertReferencePoints(rp0, 0, 1, result);
            assertEquals(0, result.stack().length);
        }
    }

    /** When both flags are set, rounding happens before the minimum distance is applied. */
    @ParameterizedTest
    @CsvSource({
            "MDRP[01000], '', 10, 64", "MDRP[01000], '', -10, -64", "MDRP[01000], '', 0, 64", // 0 is positive.
            "MDRP[01000], '', 65, 65", "MDRP[01000], '', -65, -65",
            "MDRP[01100], '', 95, 64", "MDRP[01100], '', 96, 128", "MDRP[01100], '', -96, -128",
            "MDRP[01100], PUSHB 100 SMD, 40, 100", // The minimum distance is not rounded.
            "MDRP[01100], PUSHB 0 SMD, -10, 0", "MDRP[00100], '', 10, 0",
            "MDRP[01000], PUSHW -50 SMD, 10, 10", "MDRP[01000], PUSHW -50 SMD, -10, -10",
            "MDRP[00100], RTHG, 0, 32", "MDRP[00100], RTHG, -1, -32", "MDRP[00100], RUTG, 1, 64",
            "MDRP[00100], RDTG, -127, -64", "MDRP[00100], RTDG, 50, 64", "MDRP[00100], ROFF, 50, 50",
            "MDRP[00000], RTHG, 50, 50",
    })
    void roundsRelativeDistances(String instruction, String state, int original, int expected)
            throws FontFormatException {
        assertDistance(expected, state + " PUSHB 1 " + instruction, original);
    }

    /** The single width is 100 or -100. It only replaces distances that are closer than the cut-in. */
    @ParameterizedTest
    @CsvSource({
            "MDRP[00000], 100, 20, 81, 100", "MDRP[00000], 100, 20, 80, 80", "MDRP[00000], 100, 20, 119, 100",
            "MDRP[00000], 100, 20, 120, 120", "MDRP[00000], 100, 0, 100, 100",
            "MDRP[00000], 100, 20, -100, -100", // too far away, because the signs are different
            "MDRP[00000], 100, 150, -49, -100", "MDRP[00000], 100, 150, -50, -50",
            "MDRP[00000], -100, 20, -95, 100", // The sign of the distance decides about negating the width.
            "MDRP[01000], -100, 150, 10, -100", // This changes the sign of the minimum distance too.
            "MDRP[00000], 100, -20, 95, 95", "MDRP[00100], 100, 20, 81, 128", "MDRP[00100], 100, 20, 80, 64",
    })
    void prefersTheSingleWidth(String instruction, int width, int cutIn, int original, int expected)
            throws FontFormatException {
        String state = "PUSHW " + width + " SSW PUSHW " + cutIn + " SSWCI ";
        assertDistance(expected, state + "PUSHB 1 " + instruction, original);
    }

    /** The control values are 100, -100 and 1000. */
    @ParameterizedTest
    @CsvSource({
            "90, 20, 1, 100, 90", "80, 20, 1, 100, 100", "120, 20, 1, 100, 100", "119, 20, 1, 100, 119",
            "90, 200, 2, -100, -90", // The control value is negative.
            "-90, 20, 2, -100, 90", // as for MDRP
            "90, 0, 1, 100, 100", "90, -1, 1, 100, 100", "90, 20, 3, 100, 1000",
    })
    void comparesControlValuesWithTheSingleWidth(int width, int cutIn, int index, int original, int expected)
            throws FontFormatException {
        assertDistance(expected, "FLIPOFF PUSHW " + width + " SSW PUSHW " + cutIn + " SSWCI PUSHB 1 " + index
                + " MIRP[00000]", original);
    }

    /** The control value 1 is 100, 2 is -100, and the cut-in 68. */
    @ParameterizedTest
    @CsvSource({
            "1, 32, 128", "1, 31, 0", "1, 168, 128", "1, 169, 192", // A difference of 68 is still accepted.
            "2, 32, 128", "1, -168, -128", "1, -169, -192", "2, -32, -128", // after auto flip
            "0, 68, 0", "0, 69, 64", "3, 100, 128",
    })
    void comparesTheCutInWithTheOriginalDistance(int index, int original, int expected) throws FontFormatException {
        assertDistance(expected, "PUSHB 1 " + index + " MIRP[00100]", original);
    }

    @Test
    void flipsControlValues() throws FontFormatException {
        assertDistance(100, "PUSHB 1 2 MIRP[00000]", 5);
        assertDistance(100, "PUSHB 1 2 MIRP[00000]", 0); // 0 is positive.
        assertDistance(-100, "PUSHB 1 1 MIRP[00000]", -5);
        assertDistance(-100, "FLIPOFF PUSHB 1 2 MIRP[00000]", 5);
        assertDistance(100, "FLIPOFF PUSHB 1 1 MIRP[00000]", -5);
        assertDistance(-100, "FLIPOFF FLIPON PUSHB 1 1 MIRP[00000]", -5);
        // Without it, the difference is 105 and exceeds the cut-in.
        assertDistance(0, "FLIPOFF PUSHB 1 2 MIRP[00100]", 5);
        // The minimum distance always has the sign of the original one.
        assertDistance(64, "FLIPOFF PUSHB 1 2 MIRP[01000]", 5);
        assertDistance(-64, "FLIPOFF PUSHB 1 1 MIRP[01000]", -5);
    }

    @Test
    void controlValueBeforeTheFirstOneIsZero() throws FontFormatException {
        assertDistance(0, "PUSHW 1 -1 MIRP[00000]", 50);
        assertDistance(0, "PUSHW 1 -1 MIRP[00100]", 50);
        assertDistance(128, "PUSHW 1 -1 MIRP[00100]", 100); // The cut-in rejects it like any other.
        assertDistance(-64, "PUSHW 1 -1 MIRP[01000]", -50);
        // Single width counts too.
        assertDistance(15, "PUSHB 15 SSW PUSHB 16 SSWCI PUSHW 1 -1 MIRP[00000]", 50);
        // Even without any control values
        Result result = HintInterpreter.runGlyph(HintAssembler.program("PUSHW 1 -1 MIRP[00000]"), state(0, 0),
                HintZone.of(3, 0, 50, 0));
        assertX("3 3", "0 1", result);
        assertFails("cvt index 4294967294 is out of range, there are 4 values", () -> glyph("PUSHW 0 -2 MIRP", 1, 2));
    }

    /** {@code MDRP} rounds a distance in font units once, but {@code MIRP} measures positions after rounding them. */
    @Test
    void measuresRelativeDistancesInFontUnits() throws FontFormatException {
        HintZone points = HintZone.scaled(Fixed.ONE / 2, 1, 0, 2, 0); // Both are 1 after scaling.
        assertX("1 2", "0 1", run(points, "PUSHB 1 MDRP[00000]"));
        // The twilight zone has no font units, and its point is at 0.
        assertX("1 1", "0 1", run(points, "PUSHB 0 SZP0 PUSHB 1 MDRP[00000]"));
        // The original distance is 0, so -100 becomes positive.
        assertX("-49 51", "1 1", run(HintZone.scaled(Fixed.ONE / 2, 2, 0, 1, 0),
                "PUSHW 0 -49 SCFS PUSHB 1 2 MIRP[00000]"));
        assertX("-49 -50", "1 1", run(HintZone.scaled(Fixed.ONE / 2, 2, 0, 1, 0),
                "PUSHW 0 -49 SCFS PUSHB 1 MDRP[00000]"));
    }

    @Test
    void movesTemporaryPointsRelativeToAReference() throws FontFormatException {
        // MDRP uses the original positions of the points, which do not change.
        String points = TWILIGHT + "PUSHB 0 30 SCFS PUSHB 1 80 SCFS PUSHB 0 MDAP[1] ";
        assertTwilight("0 0 50 0", "30 0 80 0", glyph(points + "PUSHB 1 MDRP[00000]"));
        // MIRP creates the point next to the original position of the reference point, and then moves it.
        assertTwilight("0 0 100 0", "30 0 130 0", glyph(points + "PUSHB 1 1 MIRP[00000]"));
        assertTwilight("0 0 128 0", "30 0 130 0", glyph(points + "PUSHB 1 1 MIRP[00100]"));
        // Auto flip has nothing to do then, and the single width counts for the original position too.
        assertTwilight("0 0 -100 0", "30 0 -70 0", glyph(points + "PUSHB 1 2 MIRP[00000]"));
        assertTwilight("0 0 90 0", "30 0 120 0",
                glyph(points + "PUSHB 90 SSW PUSHB 20 SSWCI PUSHB 1 1 MIRP[00000]"));
        // A point can be its own reference.
        Result result = glyph(points + "PUSHB 0 1 MIRP[10000]");
        assertTwilight("230 0", "130 0", result);
        assertReferencePoints(0, 0, 0, result);
    }

    @Test
    void relativeDistancesUseTheFirstTwoZonePointers() throws FontFormatException {
        // From a temporary point at 200 to one of the glyph at 230, which is rounded to 192 before.
        String start = "PUSHB 0 SZP0 PUSHB 0 SZP2 PUSHB 3 200 SCFS PUSHB 3 MDAP[1] ";
        assertX("222", "1", glyph(start + "PUSHB 0 MDRP[00000]", 230, 0));
        assertX("292", "1", glyph(start + "PUSHB 0 1 MIRP[00000]", 230, 0));
        // There is no cut-in between zones. In the glyph, 1000 is too far away.
        assertX("1216", "1", glyph(start + "PUSHB 0 3 MIRP[00100]", 230, 0));
        assertX("0 64", "0 1", glyph("PUSHB 1 3 MIRP[00100]", 0, 0, 40, 0));
        // From a point of the glyph to a temporary one
        String reverse = "PUSHB 0 MDAP[1] PUSHB 0 SZP1 ";
        Result result = glyph(reverse + "PUSHB 2 1 MIRP[10000]", 40, 9);
        assertPoints("64 9", "1", result);
        assertTwilight("0 0 0 0 164 9", "0 0 0 0 140 9", result);
        assertReferencePoints(2, 0, 2, result);
        result = glyph(reverse + "PUSHB 2 MDRP[00000]", 40, 9);
        assertTwilight("0 0 0 0 24 0", "0 0 0 0 0 0", result);
    }

    @Test
    void relativeDistancesUseAllVectors() throws FontFormatException {
        // The original line is (30, 40) and the current one (30, 0), so the dual distance is 50 along the x axis.
        String dual = "SVTCA[0] PUSHB 1 0 SCFS PUSHB 1 0 SDPVTL[0] SFVTCA[1] ";
        assertPoints("0 0 50 0", "0 3", glyph(dual + "PUSHB 1 MDRP[00000]", 0, 0, 30, 40));
        // The original distance is 50 for the cut-in as well, so that 1000 is replaced.
        assertPoints("0 0 64 0", "0 3", glyph(dual + "PUSHB 1 3 MIRP[00100]", 0, 0, 30, 40));
        assertPoints("0 0 100 0", "0 3", glyph(dual + "PUSHB 1 1 MIRP[00000]", 0, 0, 30, 40));
        // Along (0.6, 0.8), while distances are measured along the x axis
        String freedom = "PUSHB 3 4 SFVFS ";
        assertPoints("0 0 64 57", "0 3", glyph(freedom + "PUSHB 1 MDRP[00100]", 0, 0, 40, 25));
        // The new point is at (60, 80), and then x moves by 40 to the control value.
        assertTwilight("0 0 100 133", "0 0 60 80", glyph(freedom + TWILIGHT + "PUSHB 1 1 MIRP[00000]"));
        // Almost perpendicular vectors move and touch nothing, but the reference points change.
        String perpendicular = "SPVTCA[1] SFVTCA[0] ";
        Result result = glyph(perpendicular + "PUSHB 1 MDRP[11100]", 0, 0, 40, 25);
        assertPoints("0 0 40 25", "0 0", result);
        assertReferencePoints(1, 0, 1, result);
        assertTwilight("0 0 0 100", "0 0 0 100", glyph(perpendicular + TWILIGHT + "PUSHB 1 1 MIRP[11100]"));
    }

    /** The largest cut-in would accept every distance if the sum with the single width did not overflow. */
    @Test
    void overflowsAffectSingleWidth() throws FontFormatException {
        String state = "PUSHB 100 SSW PUSHW 32767 DUP PUSHW 4096 MUL MUL DUP ADD"
                + " PUSHW 32767 DUP ADD DUP ADD ADD PUSHB 1 ADD DUP SSWCI PUSHB 1 ";
        assertEquals(Integer.MAX_VALUE, glyph(state, 0, 0).stack()[0]);
        assertDistance(50, state + "MDRP[00000]", 50);
        assertDistance(100, state + "3 MIRP[00000]", 50); // It compares the difference instead.
    }

    @Test
    void prepSetsLimitsForRelativeDistances() throws FontFormatException {
        HintState size = size("PUSHB 20 SMD PUSHB 5 SCVTCI PUSHB 90 SSW PUSHB 11 SSWCI FLIPOFF");
        for (int i = 0; i < 2; i++) { // The glyph does not change them for the next one.
            assertX("0 20", "0 1", run(size, "PUSHB 1 MDRP[01000] PUSHB 200 SMD", 0, 0, 10, 0));
            assertX("0 90", "0 1", run(size, "PUSHB 1 MDRP[00000] PUSHB 0 SSWCI", 0, 0, 100, 0));
            assertX("0 90", "0 1", run(size, "PUSHB 1 1 MIRP[00000] PUSHB 0 SSW", 0, 0, 10, 0));
            assertX("0 128", "0 1", run(size, "PUSHB 1 1 MIRP[00100] PUSHB 99 SCVTCI", 0, 0, 97, 0));
            assertX("0 90", "0 1", run(size, "PUSHB 1 1 MIRP[00000] FLIPON", 0, 0, -10, 0));
        }
    }

    @Test
    void alignsAndShiftsPoints() throws FontFormatException {
        Result result = glyph("PUSHB 0 SRP0 PUSHB 1 2 2 SLOOP ALIGNRP PUSHB 3 ALIGNRP", 100, 0, 1, 1, 2, 2, 3, 3);
        assertPoints("100 0 100 1 100 2 100 3", "0 1 1 1", result);
        assertEquals(1, result.state().graphics.loop);
        // SHPIX uses the freedom vector alone, even if it is perpendicular.
        assertPoints("10 30 5 5", Y + " 0", glyph("SPVTCA[1] SFVTCA[0] PUSHB 0 20 SHPIX", 10, 10, 5, 5));
        assertPoints("40 50 35 45", "3 3", glyph("PUSHB 3 4 SFVFS PUSHB 0 1 2 SLOOP PUSHB 50 SHPIX", 10, 10, 5, 5));
        // Nothing happens without points.
        assertPoints("10 10", "0", glyph("PUSHB 0 0 SLOOP PUSHB 50 SHPIX", 10, 10));
    }

    @Test
    void adjustsPointsAtCertainSizes() throws FontFormatException {
        // The size is 12, so with a delta base of 9, the upper half of an exception has to be 3. A step is 1/8 pixel.
        assertX("8 -64 0 0", "1 1 0 0",
                glyph("NPUSHB 56 0 48 1 24 2 72 3 4 DELTAP1", 0, 0, 0, 0, 0, 0, 0, 0));
        assertX("16 0", "1 0", glyph("PUSHB 2 SDS PUSHB 56 0 1 DELTAP1", 0, 0, 0, 0));
        assertX("8 0", "1 0", glyph("PUSHB 0 SDB NPUSHB 200 0 1 DELTAP1", 0, 0, 0, 0));
        // The other two are for sizes from 25 and 41. Then nobody checks the points.
        assertX("0", "0", glyph("PUSHB 56 99 1 DELTAP2 PUSHB 56 99 1 DELTAP3", 0, 0));
        assertFails("point 99 does not exist", () -> glyph("PUSHB 24 99 1 DELTAP1", 0, 0));
    }

    @Test
    void interpolatesPoints() throws FontFormatException {
        String references = "PUSHB 0 SRP1 PUSHB 1 SRP2 ";
        // The distance of the reference points grows from 100 to 200. Points outside follow the same line.
        Result result = glyph("PUSHB 1 200 SCFS " + references + "PUSHB 2 3 4 3 SLOOP IP",
                0, 0, 100, 0, 25, 1, 150, 2, -10, 3);
        assertPoints("0 0 200 0 50 1 300 2 -20 3", "0 1 1 1 1", result);
        // Without an original distance or a second point, it keeps its original distance from the first one.
        for (String second : new String[] { "PUSHB 0 SRP2 ", "PUSHB 99 SRP2 " }) {
            assertPoints("50 0 100 0 75 1", "1 0 1",
                    glyph("PUSHB 0 50 SCFS " + references + second + "PUSHB 2 IP", 0, 0, 100, 0, 25, 1));
        }
        // Temporary points, as in the prep of several fonts: 100, 1000 and 550 become 128, 1024 and 576.
        result = glyph(TWILIGHT + "SVTCA[0] PUSHW 2 550 SCFS PUSHB 0 1 MIAP[1] PUSHB 1 3 MIAP[1] " + references
                + "PUSHB 2 IP PUSHB 2 GC[0]");
        assertTwilight("0 128 0 1024 0 576", "0 100 0 1000 0 550", result);
        assertEquals("576", join(result.stack()));
    }

    @Test
    void removesTouches() throws FontFormatException {
        String touch = "SVTCA[0] PUSHB 0 MDAP[0] SVTCA[1] PUSHB 0 MDAP[0] ";
        assertPoints("7 8", XY + "", glyph(touch, 7, 8));
        assertPoints("7 8", Y + "", glyph(touch + "PUSHB 0 UTP", 7, 8));
        assertPoints("7 8", X + "", glyph(touch + "SFVTCA[0] PUSHB 0 UTP", 7, 8)); // Only the freedom vector counts.
        assertPoints("7 8", "0", glyph(touch + "PUSHB 1 1 SFVFS PUSHB 0 UTP", 7, 8));
    }

    // Twilight zone of a size

    @Test
    void glyphsStartWithTheTemporaryPointsOfPrep() throws FontFormatException {
        HintState size = size(TWILIGHT + "SVTCA[0] PUSHB 0 1 MIAP[1]");
        String before = "0 128 0 0";
        assertEquals(before, join(Arrays.copyOf(size.twilight.current(), 4)));
        for (int i = 0; i < 2; i++) { // A glyph does not affect the next one.
            Result result = run(size, "PUSHB 0 GC[0] PUSHB 0 SZP2 SVTCA[0] PUSHB 0 GC[0] PUSHB 0 GC[1] PUSHB 0 7 SCFS",
                    10, 20);
            assertEquals("10 128 100", join(result.stack()));
            assertTwilight("0 7 0 0", "0 7 0 0", result);
            assertEquals(before, join(Arrays.copyOf(size.twilight.current(), 4)));
            assertEquals("0 100", join(Arrays.copyOf(size.twilight.original(), 2)));
        }
        // Not even if it fails
        assertThrows(FontFormatException.class, () -> run(size, TWILIGHT + "PUSHB 0 7 SCFS POP"));
        assertEquals(before, join(Arrays.copyOf(size.twilight.current(), 4)));
        // Programs that only read share the points.
        assertSame(size.twilight, run(size, TWILIGHT + "PUSHB 0 GC[0]").state().twilight);
    }

    @Test
    void keepsReferencesToChangedTemporaryPoints() throws FontFormatException {
        HintState size = size(TWILIGHT + "PUSHB 0 64 SCFS PUSHB 1 128 SCFS PUSHB 2 100 SCFS");
        // The first movement copies the zone that the reference points are in too.
        assertTwilight("64 0 64 0 64 0", "64 0 128 0 100 0",
                run(size, TWILIGHT + "PUSHB 0 SRP0 PUSHB 1 2 2 SLOOP ALIGNRP"));
        assertTwilight("64 0 128 0 69 0", "64 0 128 0 69 0", run(size, TWILIGHT + "PUSHB 0 SRP0 PUSHB 2 5 MSIRP"));
        assertTwilight("64 0 128 0 100 0", "64 0 128 0 100 0", run(size, TWILIGHT + "PUSHB 2 MDRP"));
        assertTwilight("64 0 128 0 164 0", "64 0 128 0 164 0", run(size, TWILIGHT + "PUSHB 2 1 MIRP"));
        assertEquals("64 0 128 0 100 0", join(Arrays.copyOf(size.twilight.current(), 6)));
        assertTwilight("64 0 128 0 100 0", "64 0 128 0 100 0",
                run(size, TWILIGHT + "PUSHB 0 SRP1 PUSHB 1 SRP2 PUSHB 0 1 2 3 SLOOP IP"));
    }

    /** The number depends on the declaration, the points of the glyph and the control values. */
    @Test
    void limitsTemporaryPoints() throws FontFormatException {
        assertEquals(4, state(0, 0).maxTwilightPoints(0));
        assertEquals(20, state(16, 0).maxTwilightPoints(1000));
        assertEquals(30, state(65535, 0).maxTwilightPoints(0));
        assertEquals(30, state(65535, 10).maxTwilightPoints(5));
        assertEquals(32, state(65535, 10).maxTwilightPoints(6));
        assertEquals(65535, state(65535, 10).maxTwilightPoints(65535));

        assertFails("prep, byte 5 (MDAP[0]): point 20 does not exist, the twilight zone has 20 points",
                () -> size(TWILIGHT + "PUSHB 20 MDAP"));
        assertEquals(20, size("").twilight.count());
        // A glyph can have more of them than prep. The additional ones start at the origin.
        HintState prepared = HintInterpreter.run(Kind.PREP, HintAssembler.program(TWILIGHT + "PUSHB 29 7 SCFS"),
                state(100, 10)).state();
        assertEquals(30, prepared.twilight.count());
        HintZone twilight = run(prepared, TWILIGHT + "PUSHB 33 8 SCFS", new int[14]).state().twilight;
        assertEquals(34, twilight.count());
        assertArrayEquals(new int[] { 7, 0, 0, 0, 8 }, Arrays.copyOfRange(twilight.currentX, 29, 34));
    }

    // Errors

    @ParameterizedTest
    @ValueSource(strings = {
            "PUSHB 2 GC", "PUSHB 2 1 SCFS", "PUSHB 2 MDAP", "PUSHB 2 1 MIAP", "PUSHB 2 0 MD", "PUSHB 0 2 MD",
            "PUSHB 2 0 SPVTL", "PUSHB 0 2 SPVTL", "PUSHB 2 0 SFVTL", "PUSHB 0 2 SFVTL", "PUSHB 2 0 SDPVTL",
            "PUSHB 0 2 SDPVTL", "PUSHB 2 UTP", "PUSHB 2 1 MSIRP", "PUSHB 2 SRP0 PUSHB 0 1 MSIRP", "PUSHB 2 1 SHPIX",
            "PUSHB 2 ALIGNRP", "PUSHB 2 SRP0 PUSHB 0 ALIGNRP", "PUSHB 2 IP", "PUSHB 2 SRP1 PUSHB 0 IP",
            "PUSHB 0 2 1 DELTAP1", "PUSHB 2 MDRP", "PUSHB 2 SRP0 PUSHB 0 MDRP", "PUSHB 2 1 MIRP",
            "PUSHB 2 SRP0 PUSHB 0 1 MIRP",
    })
    void rejectsPointsThatDoNotExist(String program) {
        // Not even with a delta base for this size
        assertFails("point 2 does not exist, the glyph has 2 points",
                () -> glyph("PUSHB 9 SDB " + program, 1, 2, 3, 4));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "GC", "SCFS", "PUSHB 0 SCFS", "MD", "PUSHB 0 MD", "MDAP", "MIAP", "PUSHB 0 MIAP", "UTP", "SPVTL",
            "PUSHB 0 SPVTL", "SFVTL", "SDPVTL", "MSIRP", "PUSHB 0 MSIRP", "SHPIX", "PUSHB 0 SHPIX", "ALIGNRP", "IP",
            "PUSHB 0 0 3 SLOOP ALIGNRP", "PUSHB 0 0 3 SLOOP IP", "PUSHB 0 0 3 SLOOP PUSHB 1 SHPIX", "DELTAP1",
            "PUSHB 0 1 DELTAP2", "PUSHW 0 0 -1 DELTAP3", "MDRP", "MIRP", "PUSHB 0 MIRP", "PUSHW -1 MIRP",
    })
    void rejectsTooFewOperands(String program) {
        assertFails("too few elements", () -> glyph(program, 1, 2, 3, 4));
    }

    @Test
    void rejectsControlValuesOutOfRange() {
        assertFails("cvt index 4 is out of range, there are 4 values", () -> glyph("PUSHB 0 4 MIAP", 1, 2));
        assertFails("cvt index 4294967295 is out of range", () -> glyph("PUSHW 0 -1 MIAP", 1, 2));
        assertFails("cvt index 4 is out of range, there are 4 values", () -> glyph("PUSHB 0 4 MIRP", 1, 2));
    }

    @Test
    void pointNumbersHave16Bits() throws FontFormatException {
        // 65536 + 1, which FreeType only rejects for GC and IP.
        String point = "PUSHW 16384 256 MUL PUSHB 1 ADD ";
        assertPoints("0 0 64 0", "0 1", glyph(point + "MDAP[1]", 0, 0, 60, 0));
        assertPoints("0 0 64 0", "0 1", glyph(point + "MDRP[00100]", 0, 0, 60, 0));
        assertPoints("0 0 100 0", "0 1", glyph(point + "PUSHB 1 MIRP[00000]", 0, 0, 60, 0));
        assertFails("point 65537 does not exist", () -> glyph(point + "GC", 0, 0, 60, 0));
        assertFails("point 65537 does not exist", () -> glyph(point + "IP", 0, 0, 60, 0));
        assertFails("point 4294967295 does not exist", () -> glyph("PUSHW -1 GC", 0, 0));
    }

    @Test
    void repeatedPointsCountAsSteps() throws FontFormatException {
        int start = glyph("PUSHB 0 0 0 3 SLOOP", 0, 0).steps();
        assertEquals(start + 1 + 3, glyph("PUSHB 0 0 0 3 SLOOP ALIGNRP", 0, 0).steps());
        assertEquals(start + 1 + 3, glyph("PUSHB 0 0 0 3 SLOOP IP", 0, 0).steps());
    }

    /** Runs a program for a glyph at 12 pixels per em, whose points are given by x and y in turn. */
    private static Result glyph(String program, int... coordinates) throws FontFormatException {
        return run(size(""), program, coordinates);
    }

    private static Result run(HintState size, String program, int... coordinates) throws FontFormatException {
        return HintInterpreter.runGlyph(HintAssembler.program(program), size, HintZone.of(coordinates));
    }

    private static Result run(HintZone points, String program) throws FontFormatException {
        return HintInterpreter.runGlyph(HintAssembler.program(program), size(""), points);
    }

    private static HintState size(String prep) throws FontFormatException {
        HintState state = HintState.initial(limits(16)).withControlValues(CONTROL_VALUES, Fixed.ONE, PPEM);
        return HintInterpreter.run(Kind.PREP, HintAssembler.program(prep), state).state();
    }

    private static HintState state(int twilightPoints, int controlValues) throws FontFormatException {
        return HintState.initial(limits(twilightPoints))
                .withControlValues(new short[controlValues], Fixed.ONE, PPEM);
    }

    private static HintLimits limits(int twilightPoints) {
        return new HintLimits(2, twilightPoints, 0, 0, 0, 10, 0);
    }

    /** Runs a program that moves point 1 relative to point 0, which stays at 0. */
    private static void assertDistance(int expected, String program, int original) throws FontFormatException {
        assertX("0 " + expected, "0 1", glyph(program, 0, 0, original, 0));
    }

    private static void assertPoints(String coordinates, String touched, Result result) {
        assertEquals(coordinates, join(result.points().current()));
        assertTouched(touched, result);
    }

    private static void assertX(String x, String touched, Result result) {
        assertEquals(x, join(result.points().currentX));
        assertTouched(touched, result);
    }

    private static void assertTouched(String touched, Result result) {
        byte[] flags = result.points().touched;
        int[] values = new int[flags.length];
        Arrays.setAll(values, i -> flags[i]);
        assertEquals(touched, join(values));
    }

    /** Compares the first temporary points. */
    private static void assertTwilight(String current, String original, Result result) {
        HintZone zone = result.state().twilight;
        int count = current.split(" ").length;
        assertEquals(current, join(Arrays.copyOf(zone.current(), count)));
        assertEquals(original, join(Arrays.copyOf(zone.original(), count)));
    }

    private static void assertReferencePoints(int rp0, int rp1, int rp2, Result result) {
        HintGraphics graphics = result.state().graphics;
        assertEquals(rp0 + " " + rp1 + " " + rp2, graphics.rp0 + " " + graphics.rp1 + " " + graphics.rp2);
    }

    private static void assertFails(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage();
        assertTrue(actual.contains(message), actual);
    }

    private static String join(int[] values) {
        return String.join(" ", Arrays.stream(values).mapToObj(Integer::toString).toList());
    }
}
