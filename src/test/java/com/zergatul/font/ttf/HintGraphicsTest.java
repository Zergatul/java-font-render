package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintInterpreter.Kind;
import com.zergatul.font.ttf.HintInterpreter.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/** Instructions for the graphics state, see {@link HintAssembler} for the notation. */
class HintGraphicsTest {

    private static final HintLimits LIMITS = new HintLimits(2, 0, 0, 0, 0, 20, 0);
    private static final int PPEM = 12;
    private static final short[] CONTROL_VALUES = { 100, 200, -300, 400 };

    /** Changes every value that {@code prep} can pass on to glyphs, and all others. */
    private static final String CHANGES = """
            PUSHB 10 SMD PUSHB 11 SCVTCI PUSHB 12 SSWCI PUSHB 26 SSW PUSHB 14 SDB PUSHB 5 SDS FLIPOFF
            PUSHW 511 SCANCTRL PUSHB 5 SCANTYPE
            SVTCA PUSHB 1 SRP0 PUSHB 2 SRP1 PUSHB 3 SRP2 PUSHB 0 SZPS PUSHB 4 SLOOP RTHG\s""";

    @Test
    void hasDefaults() throws FontFormatException {
        for (Kind kind : Kind.values()) {
            HintGraphics graphics = run(kind, size(), "").state().graphics;
            assertPassedOn(graphics, 64, 68, 0, 0, 9, 3, true, false, 0);
            assertReset(graphics);
            assertEquals(0, graphics.instructControl);
        }
    }

    // Vectors

    @Test
    void setsVectorsToAxes() throws FontFormatException {
        assertVectors("SVTCA[0]", HintVector.Y_AXIS, HintVector.Y_AXIS);
        assertVectors("SVTCA[0] SVTCA[1]", HintVector.X_AXIS, HintVector.X_AXIS);
        assertVectors("SPVTCA[0]", HintVector.Y_AXIS, HintVector.X_AXIS);
        assertVectors("SVTCA[0] SPVTCA[1]", HintVector.X_AXIS, HintVector.Y_AXIS);
        assertVectors("SFVTCA[0]", HintVector.X_AXIS, HintVector.Y_AXIS);
        assertVectors("SVTCA[0] SFVTCA[1]", HintVector.Y_AXIS, HintVector.X_AXIS);
        assertVectors("SPVTCA[0] SFVTPV", HintVector.Y_AXIS, HintVector.Y_AXIS);
        assertVectors("SFVTCA[0] SFVTPV", HintVector.X_AXIS, HintVector.X_AXIS);
    }

    @Test
    void setsVectorsFromTheStack() throws FontFormatException {
        HintVector vector = new HintVector(-9830, 13107);
        assertVectors("PUSHW -300 400 SPVFS", vector, HintVector.X_AXIS);
        assertVectors("PUSHW -300 400 SFVFS", HintVector.X_AXIS, vector);
        assertStack("-9830 13107 16384 0", "PUSHW -300 400 SPVFS GPV GFV");
        assertStack("-9830 13107", "PUSHW -300 400 SFVFS GFV");
        // Only the lowest 16 bits count: 32767 * 64 is -64 then.
        assertStack("-11585 11585", "PUSHW 32767 4096 MUL PUSHB 64 SPVFS GPV");
        // A vector without length changes nothing.
        assertVectors("SVTCA[0] PUSHB 0 0 SPVFS PUSHB 0 0 SFVFS", HintVector.Y_AXIS, HintVector.Y_AXIS);
    }

    // Points, zones and loop

    @Test
    void setsReferencePointsAndZones() throws FontFormatException {
        HintGraphics graphics = glyph("""
                PUSHB 7 SRP0 PUSHW -1 SRP1 PUSHB 9 SRP2 PUSHB 0 SZP0 PUSHB 0 SZP2 PUSHB 3 SLOOP""").state().graphics;
        assertArrayEquals(new int[] { 7, 65535, 9 }, new int[] { graphics.rp0, graphics.rp1, graphics.rp2 });
        assertArrayEquals(new int[] { 0, 1, 0 }, new int[] { graphics.zp0, graphics.zp1, graphics.zp2 });
        assertEquals(3, graphics.loop);

        graphics = glyph("PUSHB 0 SZPS PUSHB 1 SZP1").state().graphics;
        assertArrayEquals(new int[] { 0, 1, 0 }, new int[] { graphics.zp0, graphics.zp1, graphics.zp2 });
        assertEquals(0, glyph("PUSHB 0 SLOOP").state().graphics.loop);
        assertEquals(65535, glyph("PUSHW 32767 256 MUL SLOOP").state().graphics.loop);
    }

    @Test
    void rejectsInvalidZonesAndLoops() {
        for (String instruction : new String[] { "SZP0", "SZP1", "SZP2", "SZPS" }) {
            assertFails(Kind.GLYPH, "(" + instruction + "): zone 2 does not exist", "PUSHB 2 " + instruction);
            assertFails(Kind.GLYPH, "zone 4294967295 does not exist", "PUSHW -1 " + instruction);
        }
        assertFails(Kind.GLYPH, "the loop count -1 is negative", "PUSHW -1 SLOOP");
    }

    // Distances and deltas

    @Test
    void setsDistances() throws FontFormatException {
        HintGraphics graphics = glyph("PUSHW -1 SMD PUSHB 70 SCVTCI PUSHB 80 SSWCI PUSHW -33 SSW PUSHW -2 SDB")
                .state().graphics;
        assertPassedOn(graphics, -1, 70, 80, -17, 65534, 3, true, false, 0); // scaled by half
        assertEquals(6, glyph("PUSHB 6 SDS").state().graphics.deltaShift);
        assertTrue(glyph("FLIPOFF FLIPON").state().graphics.autoFlip);
        assertFails(Kind.GLYPH, "the delta shift 7 exceeds the limit of 6", "PUSHB 7 SDS");
        assertFails(Kind.GLYPH, "the delta shift 4294967295 exceeds", "PUSHW -1 SDS");
    }

    @ParameterizedTest
    @CsvSource({ // At 12 ppem, which is 3 more than the base. A step is 1/8 of a pixel.
            "DELTAC1, 56, 58", "DELTAC1, 63, 114", "DELTAC1, 55, 42", "DELTAC1, 48, -14", // 0x38, 0x3F, 0x37, 0x30
            "DELTAC1, 72, 50", "DELTAC1, 312, 58", "DELTAC2, 56, 50", "DELTAC3, 56, 50",
    })
    void adjustsControlValues(String instruction, int exception, int expected) throws FontFormatException {
        HintState state = glyph("PUSHW " + exception + " 0 1 " + instruction).state();
        assertArrayEquals(new int[] { expected, 100, -150, 200 }, state.controlValues);
    }

    @Test
    void selectsSizesOfDeltas() throws FontFormatException {
        for (int ppem = 1; ppem <= 60; ppem++) {
            HintState size = HintState.initial(LIMITS).withControlValues(new short[4], 0, ppem);
            // The first and last size of each instruction, for a base of 9
            int[] stack = run(Kind.PREP, size, """
                    PUSHB 15 0 255 1 2 DELTAC1 PUSHB 15 0 255 1 2 DELTAC2 PUSHB 15 0 255 1 2 DELTAC3
                    PUSHB 0 RCVT PUSHB 1 RCVT""").stack();
            assertEquals(ppem == 9 || ppem == 25 || ppem == 41 ? 64 : 0, stack[0], "" + ppem);
            assertEquals(ppem == 24 || ppem == 40 || ppem == 56 ? 64 : 0, stack[1], "" + ppem);
        }
        // Several exceptions for the same value, with another base and shift
        assertArrayEquals(new int[] { 50 + 3 - 1, 100 + 8, -150, 200 }, glyph("""
                PUSHB 12 SDB PUSHB 6 SDS PUSHB 7 0 15 1 10 0 3 DELTAC1""").state().controlValues);
        assertStack("5", "PUSHB 5 0 DELTAC1");
    }

    @Test
    void rejectsInvalidDeltas() throws FontFormatException {
        assertFails(Kind.GLYPH, "too few elements on the stack for 2 pairs", "PUSHB 1 1 1 2 DELTAC1");
        assertFails(Kind.GLYPH, "for 4294967295 pairs", "PUSHW 1 1 1 -1 DELTAC1");
        assertFails(Kind.GLYPH, "cvt index 4 is out of range", "PUSHB 0 4 1 DELTAC1");
        assertStack("9", "PUSHB 9 0 4 1 DELTAC2"); // This one is for larger sizes only.
    }

    // Rounding

    @Test
    void roundsWithTheRoundState() throws FontFormatException {
        assertStack("64 -64 0", "PUSHB 32 ROUND PUSHW -32 ROUND[01] PUSHW -31 ROUND[10]");
        assertStack("32 -96", "RTHG PUSHB 1 ROUND PUSHW -65 ROUND");
        assertStack("32 -64", "RTDG PUSHB 16 ROUND PUSHW -48 ROUND");
        assertStack("0 -64", "RDTG PUSHB 63 ROUND PUSHW -127 ROUND");
        assertStack("64 -128", "RUTG PUSHB 1 ROUND PUSHW -65 ROUND");
        assertStack("33 -33", "ROFF PUSHB 33 ROUND PUSHW -33 ROUND");
        assertStack("16 -80", "PUSHB 88 SROUND PUSHB 0 ROUND PUSHW -48 ROUND");
        assertStack("45", "PUSHB 72 S45ROUND PUSHB 23 ROUND");
        assertStack("64", "RTHG RTG PUSHB 40 ROUND");
        // There is no compensation.
        assertStack("33 -33 1 -1", """
                PUSHW 33 NROUND PUSHW -33 NROUND[01] PUSHW 1 NROUND[10] PUSHW -1 NROUND[11]""");
    }

    @ParameterizedTest
    @CsvSource({ "31, 0", "32, 1", "95, 1", "96, 0", "-32, 1", "-95, 1", "-96, 0", "0, 0" })
    void testsRoundedParity(int value, int odd) throws FontFormatException {
        assertStack(odd + " " + (1 - odd), "PUSHW " + value + " ODD PUSHW " + value + " EVEN");
    }

    @Test
    void parityDependsOnTheRoundState() throws FontFormatException {
        assertStack("0 1", "RDTG PUSHB 63 ODD RUTG PUSHB 1 ODD");
        assertStack("1 0", "ROFF PUSHB 127 ODD PUSHB 64 EVEN"); // Fractions are ignored.
    }

    // Size, interpreter and scan converter

    @Test
    void reportsMonochromeTarget() throws FontFormatException {
        assertStack("12 12", "MPPEM MPS");
        assertStack("12", "SVTCA[0] MPPEM");
        assertStack("35 35 0 0 0", """
                PUSHB 1 GETINFO PUSHW -1 GETINFO PUSHW 8190 GETINFO PUSHB 0 GETINFO PUSHB 32 GETINFO""");
    }

    @Test
    void sizeIsUnavailableInFontProgram() throws FontFormatException {
        for (String program : new String[] { "MPPEM", "MPS", "PUSHB 1 SSW", "PUSHW 266 SCANCTRL" }) {
            assertFails(Kind.FPGM, "the size is unavailable in fpgm", program);
        }
        assertFails(Kind.FPGM, "control values are unavailable in fpgm", "PUSHB 0 DELTAC1");
        assertFails(Kind.FPGM, "the flags are unavailable in fpgm", "PUSHB 1 1 INSTCTRL");
        // Other parts of the state can be used, but do not affect prep.
        HintState font = run(Kind.FPGM, HintState.initial(LIMITS), "SVTCA RTHG PUSHB 1 SMD PUSHB 1 ROUND").state();
        HintGraphics graphics = run(Kind.PREP, font.withControlValues(CONTROL_VALUES, Fixed.ONE, PPEM), "")
                .state().graphics;
        assertReset(graphics);
        assertEquals(64, graphics.minimumDistance);
    }

    @ParameterizedTest
    @CsvSource({
            "0, true, false", "511, false, true", "255, false, true", // never and always
            "268, false, true", "267, false, false", "267, true, true", // on up to 12 or 11 ppem
            "2059, true, false", "2060, true, true", "2060, false, false", // off above 11 or 12 ppem
            "2816, true, false", "2571, true, false",
            "13835, true, true", "13835, false, false", // conditions about rotation and stretching only
    })
    void setsScanControl(int value, boolean before, boolean after) throws FontFormatException {
        String program = "PUSHW " + (before ? 511 : 0) + " SCANCTRL PUSHW " + value + " SCANCTRL";
        assertEquals(after, glyph(program).state().graphics.scanControl);
    }

    @Test
    void setsScanType() throws FontFormatException {
        assertEquals(5, glyph("PUSHB 5 SCANTYPE").state().graphics.scanType);
        assertEquals(5, glyph("PUSHB 5 SCANTYPE PUSHW -1 SCANTYPE").state().graphics.scanType);
        assertFalse(glyph("PUSHB 5 SCANTYPE").state().graphics.scanControl); // It does not turn it on.
    }

    @ParameterizedTest
    @CsvSource({ "0, SIMPLE_WITH_STUBS", "1, SIMPLE", "2, DISABLED", "3, DISABLED", "4, SMART_WITH_STUBS", "5, SMART",
            "6, DISABLED", "7, DISABLED", "8, DISABLED", "261, DISABLED" })
    void selectsDropOutControl(int type, DropOutControl expected) throws FontFormatException {
        String program = "PUSHW " + type + " SCANTYPE PUSHW ";
        assertEquals(expected, DropOutControl.of(glyph(program + "511 SCANCTRL").state().graphics));
        assertEquals(DropOutControl.DISABLED, DropOutControl.of(glyph(program + "0 SCANCTRL").state().graphics));
    }

    @Test
    void obsoleteInstructionsOnlyPop() throws FontFormatException {
        assertStack("1", "PUSHB 1 2 3 SANGW AA");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "SPVFS", "SFVFS", "SRP0", "SRP1", "SRP2", "SZP0", "SZP1", "SZP2", "SZPS", "SLOOP", "SMD", "SCVTCI",
            "SSWCI", "SSW", "SDB", "SDS", "SROUND", "S45ROUND", "ROUND", "NROUND", "ODD", "EVEN", "GETINFO", "SCANCTRL",
            "SCANTYPE", "SANGW", "AA", "DELTAC1", "PUSHB 1 SPVFS", "PUSHB 1 SFVFS", "PUSHB 1 INSTCTRL", "INSTCTRL",
    })
    void rejectsTooFewOperands(String program) {
        assertFails(Kind.PREP, "too few elements", program);
    }

    // From prep to glyphs

    @Test
    void passesSomeValuesOnToGlyphs() throws FontFormatException {
        HintState prepared = run(Kind.PREP, size(), CHANGES).state();
        assertEquals(HintVector.Y_AXIS, prepared.graphics.projection); // It is still there for inspection.
        for (int i = 0; i < 2; i++) { // A glyph does not affect the next one.
            HintGraphics graphics = run(Kind.GLYPH, prepared, "").state().graphics;
            assertPassedOn(graphics, 10, 11, 12, 13, 14, 5, false, true, 5);
            assertReset(graphics);
            run(Kind.GLYPH, prepared, "PUSHB 1 SMD PUSHB 1 SDB FLIPON PUSHB 0 SCANCTRL SVTCA");
        }
        assertEquals(10, prepared.graphics.minimumDistance);
    }

    @Test
    void prepCanRequestDefaultsForGlyphs() throws FontFormatException {
        HintState prepared = run(Kind.PREP, size(), CHANGES + "PUSHB 0 9 WCVTP PUSHB 2 2 INSTCTRL").state();
        assertFalse(prepared.skipsGlyphs());
        Result glyph = run(Kind.GLYPH, prepared, "PUSHB 0 RCVT");
        assertPassedOn(glyph.state().graphics, 64, 68, 0, 0, 9, 3, true, false, 0);
        assertArrayEquals(new int[] { 9 }, glyph.stack()); // Control values are not a part of it.
        HintState reverted = run(Kind.PREP, size(), CHANGES + "PUSHB 2 2 INSTCTRL PUSHB 0 2 INSTCTRL").state();
        assertEquals(10, run(Kind.GLYPH, reverted, "").state().graphics.minimumDistance);
    }

    @Test
    void prepCanDisableGlyphs() throws FontFormatException {
        assertFalse(size().skipsGlyphs());
        assertTrue(run(Kind.PREP, size(), "PUSHB 1 1 INSTCTRL").state().skipsGlyphs());
        assertFalse(run(Kind.PREP, size(), "PUSHB 1 1 INSTCTRL PUSHB 0 1 INSTCTRL").state().skipsGlyphs());
        HintState all = run(Kind.PREP, size(), "PUSHB 1 1 INSTCTRL PUSHB 2 2 INSTCTRL PUSHB 4 3 INSTCTRL").state();
        assertEquals(7, all.graphics.instructControl);
        assertTrue(run(Kind.GLYPH, all, "").state().skipsGlyphs()); // It applies to all glyphs and not just the first.
        // Only the ClearType option is allowed inside a glyph, with no effect in monochrome.
        assertEquals(0, glyph("PUSHB 4 3 INSTCTRL").state().graphics.instructControl);
    }

    @Test
    void rejectsInvalidInstructionControl() {
        assertFails(Kind.PREP, "selector 0 does not exist", "PUSHB 0 0 INSTCTRL");
        assertFails(Kind.PREP, "selector 4 does not exist", "PUSHB 8 4 INSTCTRL");
        assertFails(Kind.PREP, "the value for selector 3 must be 0 or 4, but it is 1", "PUSHB 1 3 INSTCTRL");
        assertFails(Kind.GLYPH, "the value for selector 1 must be 0 or 1, but it is 2", "PUSHB 2 1 INSTCTRL");
        assertFails(Kind.GLYPH, "only available in prep", "PUSHB 1 1 INSTCTRL");
        assertFails(Kind.GLYPH, "only available in prep", "PUSHB 0 2 INSTCTRL");
    }

    private static void assertPassedOn(
            HintGraphics graphics, int minimumDistance, int controlValueCutIn, int singleWidthCutIn, int singleWidth,
            int deltaBase, int deltaShift, boolean autoFlip, boolean scanControl, int scanType) {
        assertArrayEquals(
                new int[] { minimumDistance, controlValueCutIn, singleWidthCutIn, singleWidth, deltaBase, deltaShift,
                        scanType },
                new int[] { graphics.minimumDistance, graphics.controlValueCutIn, graphics.singleWidthCutIn,
                        graphics.singleWidth, graphics.deltaBase, graphics.deltaShift, graphics.scanType });
        assertEquals(autoFlip, graphics.autoFlip);
        assertEquals(scanControl, graphics.scanControl);
    }

    /** Checks the values that every program starts with. */
    private static void assertReset(HintGraphics graphics) {
        assertEquals(HintVector.X_AXIS, graphics.projection);
        assertEquals(HintVector.X_AXIS, graphics.freedom);
        assertEquals(HintVector.X_AXIS, graphics.dual);
        assertEquals(HintRounding.TO_GRID, graphics.rounding);
        assertArrayEquals(new int[] { 0, 0, 0, 1, 1, 1, 1 }, new int[] {
                graphics.rp0, graphics.rp1, graphics.rp2, graphics.zp0, graphics.zp1, graphics.zp2, graphics.loop });
    }

    private static void assertVectors(String program, HintVector projection, HintVector freedom)
            throws FontFormatException {
        HintGraphics graphics = glyph(program).state().graphics;
        assertEquals(projection, graphics.projection);
        assertEquals(projection, graphics.dual);
        assertEquals(freedom, graphics.freedom);
    }

    private static void assertStack(String expected, String program) throws FontFormatException {
        String actual = String.join(" ", Arrays.stream(glyph(program).stack()).mapToObj(Integer::toString).toList());
        assertEquals(expected, actual);
    }

    private static void assertFails(Kind kind, String message, String program) {
        String actual = assertThrows(FontFormatException.class, () -> run(kind, size(), program)).getMessage();
        assertTrue(actual.contains(message), actual);
    }

    private static Result glyph(String program) throws FontFormatException {
        return run(Kind.GLYPH, size(), program);
    }

    private static Result run(Kind kind, HintState state, String program) throws FontFormatException {
        return HintInterpreter.run(kind, HintAssembler.program(program), state);
    }

    /** Returns the state for {@code prep} at 12 ppem, with four control values that are scaled by half. */
    private static HintState size() throws FontFormatException {
        return HintState.initial(LIMITS).withControlValues(CONTROL_VALUES, Fixed.ONE / 2, PPEM);
    }
}
