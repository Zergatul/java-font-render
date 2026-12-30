package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintInterpreter.Kind;
import com.zergatul.font.ttf.HintInterpreter.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/** Stack, calculations, control flow and functions, see {@link HintGraphicsTest} for the graphics state. */
class HintInterpreterTest {

    private static final HintLimits LIMITS = new HintLimits(2, 0, 4, 2, 2, 10, 0);
    private static final int MIN = Integer.MIN_VALUE;
    private static final int MAX = Integer.MAX_VALUE;
    private static final int HALF = 0x8000; // scale of half a unit per font unit

    // Stack

    @Test
    void pushesBytesAndWords() throws FontFormatException {
        assertStack("", "");
        assertStack("0 255", "PUSHB 0 255");
        assertStack("-1 -32768 32767", "PUSHW -1 -32768 32767");
        assertStack("1 2 3 4 5 6 7 128", "PUSHB 1 2 3 4 5 6 7 128");
        assertStack("1 2 3 4 5 6 7 -8", "PUSHW 1 2 3 4 5 6 7 -8");
        assertStack("200 7", "NPUSHB 200 NPUSHB NPUSHB 7"); // The second one pushes nothing.
        assertStack("-200 9", "NPUSHW -200 NPUSHW PUSHB 9");
    }

    @Test
    void pushesTheLargestCount() throws FontFormatException {
        int[] values = IntStream.range(0, 255).toArray();
        HintState state = HintState.initial(new HintLimits(2, 0, 0, 0, 0, 170, 0)); // allows 298
        String words = "NPUSHW " + join(values);
        assertArrayEquals(values, run(Kind.GLYPH, state, words).stack());
        assertArrayEquals(values, run(Kind.GLYPH, state, words.replace('W', 'B')).stack());
    }

    @ParameterizedTest
    @CsvSource({
            "DUP, 1 2, 1 2 2",
            "POP, 1 2, 1",
            "CLEAR, 1 2 3, ''",
            "CLEAR, '', ''",
            "SWAP, 1 2 3, 1 3 2",
            "DEPTH, '', 0",
            "DEPTH, 7 7 7, 7 7 7 3",
            "CINDEX, 5 6 7 1, 5 6 7 7",
            "CINDEX, 5 6 7 3, 5 6 7 5",
            "MINDEX, 5 6 7 1, 5 6 7",
            "MINDEX, 5 6 7 2, 5 7 6",
            "MINDEX, 4 5 6 7 3, 4 6 7 5",
            "ROLL, 0 1 2 3, 0 2 3 1",
    })
    void manipulatesStack(String instruction, String before, String after) throws FontFormatException {
        assertStack(after, "NPUSHW " + before + " " + instruction);
    }

    @ParameterizedTest
    @CsvSource({
            "CINDEX, 5 6 0", "CINDEX, 5 6 3", "CINDEX, 5 6 -1", "MINDEX, 5 6 0", "MINDEX, 5 6 3", "MINDEX, 5 6 -32768",
            "SWAP, 5", "ROLL, 5 6", "DUP, ''"
    })
    void rejectsElementsThatDoNotExist(String instruction, String stack) {
        assertFails("there is no element", "NPUSHW " + stack + " " + instruction);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "POP", "CINDEX", "MINDEX", "NOT", "ABS", "NEG", "FLOOR", "CEILING", "RS", "RCVT", "IF", "JMPR", "FDEF",
            "CALL", "PUSHB 1 ADD", "PUSHB 1 LT", "PUSHB 1 AND", "PUSHB 1 MAX", "PUSHB 1 WS", "PUSHB 1 WCVTP",
            "PUSHB 1 WCVTF", "PUSHB 1 JROT", "PUSHB 0 JROT", "PUSHB 1 LOOPCALL"
    })
    void rejectsTooFewOperands(String program) {
        assertFails("too few elements", program);
    }

    @Test
    void limitsStack() throws FontFormatException {
        HintState state = HintState.initial(LIMITS); // 10 elements, and 128 to spare
        String full = "NPUSHB " + join(new int[138]);
        assertEquals(138, run(Kind.GLYPH, state, full).stack().length);
        for (String next : new String[] { " DUP", " DEPTH", " PUSHB 1", " NPUSHW 1" }) {
            assertFails("more than 138 elements", full + next);
        }
        assertFails("more than 138 elements", "NPUSHB " + join(new int[139]));
        assertEquals(138, run(Kind.GLYPH, state, full + " NPUSHB").stack().length);

        assertEquals(1500, HintState.initial(new HintLimits(0, 0, 0, 0, 0, 1000, 0)).maxStackElements());
        assertEquals(98302, HintState.initial(new HintLimits(0, 0, 0, 0, 0, 65535, 0)).maxStackElements());
    }

    // Comparisons, logic and arithmetic

    @ParameterizedTest
    @CsvSource({
            // -1 1, 1 -1, 5 5
            "LT, 1, 0, 0", "LTEQ, 1, 0, 1", "GT, 0, 1, 0", "GTEQ, 0, 1, 1", "EQ, 0, 0, 1", "NEQ, 1, 1, 0",
            "MAX, 1, 1, 5", "MIN, -1, -1, 5",
    })
    void comparesSignedValues(String instruction, int ascending, int descending, int equal)
            throws FontFormatException {
        assertStack("" + ascending, "PUSHW -1 1 " + instruction);
        assertStack("" + descending, "PUSHW 1 -1 " + instruction);
        assertStack("" + equal, "PUSHW 5 5 " + instruction);
    }

    @Test
    void logicTreatsEveryOtherValueAsTrue() throws FontFormatException {
        assertStack("0 0 0 1", "PUSHB 0 0 AND PUSHB 0 2 AND PUSHB 2 0 AND PUSHB 1 2 AND"); // not a bitwise operation
        assertStack("0 1 1 1", "PUSHB 0 0 OR PUSHB 0 2 OR PUSHB 2 0 OR PUSHW -1 4 OR");
        assertStack("1 0 0", "PUSHB 0 NOT PUSHB 2 NOT PUSHW -1 NOT");
    }

    @ParameterizedTest
    @CsvSource({
            "ADD, 100 -30, 70", "SUB, 100 -30, 130", "SUB, 30 100, -70",
            "MUL, 128 96, 192", "MUL, 1 31, 0", "MUL, 1 32, 1", "MUL, -1 32, -1", "MUL, -1 31, 0", "MUL, -3 -32, 2",
            "DIV, 192 128, 96", "DIV, 1 128, 0", "DIV, -1 65, 0", "DIV, 64 96, 42", "DIV, -64 96, -42",
            "DIV, 64 -96, -42", "DIV, -64 -96, 42",
            "ABS, -5, 5", "ABS, 5, 5", "NEG, 5, -5", "NEG, 0, 0",
            "FLOOR, 63, 0", "FLOOR, 64, 64", "FLOOR, -1, -64", "FLOOR, -64, -64",
            "CEILING, 1, 64", "CEILING, 64, 64", "CEILING, -1, 0", "CEILING, -65, -64",
    })
    void calculatesWithFixedPointNumbers(String instruction, String operands, String result)
            throws FontFormatException {
        assertStack(result, "NPUSHW " + operands + " " + instruction);
    }

    @Test
    void overflowsKeepTheLowestBits() throws FontFormatException {
        String max = "PUSHB 0 RS ";
        String min = "PUSHB 1 RS ";
        HintState state = extremes();
        assertArrayEquals(new int[] { MIN }, run(Kind.GLYPH, state, max + "PUSHB 1 ADD").stack());
        assertArrayEquals(new int[] { MAX }, run(Kind.GLYPH, state, min + "PUSHB 1 SUB").stack());
        assertArrayEquals(new int[] { MIN, MIN }, run(Kind.GLYPH, state, min + "NEG " + min + "ABS").stack());
        assertArrayEquals(new int[] { MIN }, run(Kind.GLYPH, state, max + "CEILING").stack());
        assertArrayEquals(new int[] { MAX - 63 }, run(Kind.GLYPH, state, max + "FLOOR").stack());
        assertArrayEquals(new int[] { 1 }, run(Kind.GLYPH, state, min + max + "LT").stack());
        // Intermediate results have 64 bits.
        assertArrayEquals(new int[] { MAX }, run(Kind.GLYPH, state, max + "PUSHB 64 MUL").stack());
        assertArrayEquals(new int[] { 64, -64 }, run(Kind.GLYPH, state,
                max + "DUP DIV " + max + "DUP NEG DIV").stack());
        assertArrayEquals(new int[] { -64 }, run(Kind.GLYPH, state, max + "PUSHB 1 DIV").stack());
        assertArrayEquals(new int[] { 0 }, run(Kind.GLYPH, state, min + "PUSHW -1 DIV").stack());
        assertArrayEquals(new int[] { 0 }, run(Kind.GLYPH, state, min + "DUP MUL").stack()); // 2^56
    }

    @Test
    void rejectsDivisionByZero() {
        assertFails("byte 3 (DIV): division by zero", "PUSHB 1 0 DIV");
    }

    // Storage area and control values

    @Test
    void readsAndWritesStorage() throws FontFormatException {
        Result result = run(Kind.GLYPH, HintState.initial(LIMITS), "PUSHB 3 RS PUSHW 3 -7 WS PUSHB 3 RS");
        assertArrayEquals(new int[] { 0, -7 }, result.stack());
        assertArrayEquals(new int[] { 0, 0, 0, -7 }, result.state().storage);
    }

    @ParameterizedTest
    @CsvSource({ "4, 4", "-1, 4294967295" })
    void rejectsIndicesOutOfRange(int index, String name) {
        String storage = "storage index " + name + " is out of range, there are 4 values";
        assertFails(storage, "PUSHW " + index + " RS");
        assertFails(storage, "PUSHW " + index + " 0 WS");
        String cvt = "cvt index " + name + " is out of range, there are 4 values";
        assertFails(cvt, "PUSHW " + index + " RCVT");
        assertFails(cvt, "PUSHW " + index + " 0 WCVTP");
        assertFails(cvt, "PUSHW " + index + " 0 WCVTF");
    }

    @Test
    void scalesControlValues() throws FontFormatException {
        HintState state = HintState.initial(LIMITS).withControlValues(new short[] { 100, 1, -1, -32768 }, HALF, 12);
        assertArrayEquals(new int[] { 50, 1, -1, -16384 }, state.controlValues); // Ties go away from zero.
        Result result = run(Kind.GLYPH, state, "PUSHB 0 RCVT PUSHB 0 33 WCVTP PUSHW 1 -33 WCVTF PUSHB 1 RCVT");
        assertArrayEquals(new int[] { 50, -17 }, result.stack());
        assertArrayEquals(new int[] { 33, -17, -1, -16384 }, result.state().controlValues);
    }

    @Test
    void controlValuesDependOnTheCallingProgram() throws FontFormatException {
        String definition = "PUSHB 0 FDEF PUSHB 0 RCVT ENDF ";
        assertFails(Kind.FPGM, "unavailable in fpgm", definition + "PUSHB 0 CALL");
        assertFails(Kind.FPGM, "unavailable in fpgm", "PUSHB 0 7 WCVTP");
        assertFails(Kind.FPGM, "unavailable in fpgm", "PUSHB 0 7 WCVTF");
        HintState font = run(Kind.FPGM, HintState.initial(LIMITS), definition).state();
        HintState size = font.withControlValues(new short[] { 42 }, HALF, 12);
        assertArrayEquals(new int[] { 21 }, run(Kind.PREP, size, "PUSHB 0 CALL").stack());
        assertArrayEquals(new int[] { 21 }, run(Kind.GLYPH, size, "PUSHB 0 CALL").stack());
    }

    @Test
    void limitsControlValues() throws FontFormatException {
        HintState state = HintState.initial(LIMITS);
        assertEquals(65536, state.withControlValues(new short[65536], HALF, 12).controlValues.length);
        assertThrows(FontFormatException.class, () -> state.withControlValues(new short[65537], HALF, 12));
    }

    // Separation of state

    @Test
    void programsDoNotModifyTheStateBefore() throws FontFormatException {
        HintState font = run(Kind.FPGM, HintState.initial(LIMITS), "PUSHB 0 FDEF PUSHB 1 ENDF PUSHB 0 9 WS").state();
        assertEquals(9, font.storage[0]);
        HintState size = font.withControlValues(new short[] { 10, 20 }, Fixed.ONE, 12);
        assertEquals(0, size.storage[0]); // Only functions remain.
        HintState prepared = run(Kind.PREP, size, """
                PUSHB 0 FDEF PUSHB 2 ENDF PUSHB 1 FDEF PUSHB 3 ENDF PUSHB 0 5 WS PUSHB 0 6 WCVTP PUSHB 8""").state();
        assertArrayEquals(new int[] { 10, 20 }, size.controlValues);
        assertEquals(0, size.storage[0]);
        assertEquals(1, size.functionCount);
        assertArrayEquals(new int[] { 1 }, run(Kind.GLYPH, size, "PUSHB 0 CALL").stack());

        String glyph = "PUSHB 0 RS PUSHB 0 RCVT PUSHB 0 77 WS PUSHB 0 78 WCVTP PUSHB 0 CALL PUSHB 1 CALL";
        for (int i = 0; i < 2; i++) { // The second glyph does not see what the first one has written.
            Result result = run(Kind.GLYPH, prepared, glyph);
            assertArrayEquals(new int[] { 5, 6, 2, 3 }, result.stack());
            assertEquals(77, result.state().storage[0]);
            assertEquals(78, result.state().controlValues[0]);
        }
        // Another size does not see anything of the first one.
        assertArrayEquals(new int[] { 0, 5, 1 }, run(Kind.PREP, font.withControlValues(new short[] { 10 }, HALF, 12),
                "PUSHB 0 RS PUSHB 0 RCVT PUSHB 0 CALL").stack());
    }

    @Test
    void errorsDoNotModifyTheState() throws FontFormatException {
        HintState state = HintState.initial(LIMITS).withControlValues(new short[] { 10 }, Fixed.ONE, 12);
        assertThrows(FontFormatException.class, () -> run(Kind.PREP, state,
                "PUSHB 0 1 WS PUSHB 0 1 WCVTP PUSHB 0 FDEF ENDF POP"));
        assertArrayEquals(new int[4], state.storage);
        assertArrayEquals(new int[] { 10 }, state.controlValues);
        assertEquals(0, state.functionCount);
    }

    @Test
    void unmodifiedPartsAreShared() throws FontFormatException {
        HintState state = run(Kind.FPGM, HintState.initial(LIMITS), "PUSHB 0 FDEF ENDF").state()
                .withControlValues(new short[] { 10 }, Fixed.ONE, 12);
        HintState result = run(Kind.GLYPH, state, "PUSHB 0 RS PUSHB 0 RCVT PUSHB 0 CALL").state();
        assertSame(state.storage, result.storage);
        assertSame(state.controlValues, result.controlValues);
        assertSame(state.functions, result.functions);
    }

    // Conditions

    @Test
    void executesOneBranch() throws FontFormatException {
        for (int condition : new int[] { 1, -1, 0 }) {
            String expected = condition == 0 ? "2 3" : "1 3";
            assertStack(expected, "PUSHW " + condition + " IF PUSHB 1 ELSE PUSHB 2 EIF PUSHB 3");
        }
        assertStack("3", "PUSHB 0 IF PUSHB 1 EIF PUSHB 3");
        assertStack("1 3", "PUSHB 1 IF PUSHB 1 EIF PUSHB 3");
        assertStack("", "EIF"); // does nothing on its own, as in FreeType
    }

    @Test
    void skipsNestedConditions() throws FontFormatException {
        String nested = "IF PUSHB 1 ELSE PUSHB 2 EIF ";
        assertStack("4", "PUSHB 0 IF " + nested + "ELSE PUSHB 4 EIF");
        assertStack("2", "PUSHB 1 IF PUSHB 0 " + nested + "ELSE " + nested + nested + "EIF");
        assertStack("1", "PUSHB 0 IF " + nested + nested + "ELSE PUSHB 1 " + nested + "EIF");
    }

    @Test
    void skipsUnsupportedInstructionsAndData() throws FontFormatException {
        // The data of the pushes looks like ELSE, EIF, IF and ENDF.
        String skipped = """
                MDAP ROUND x7B x28 GETINFO IDEF FDEF ENDF PUSHB 27 89 88 PUSHW 6939 22872 NPUSHB 89 27 45
                NPUSHW 22873 NPUSHB NPUSHW MIRP\s""";
        assertStack("5", "PUSHB 0 IF " + skipped + "ELSE PUSHB 5 EIF");
        assertStack("5", "PUSHB 5 1 IF ELSE " + skipped + "EIF");
        assertStack("5", "PUSHB 8 JMPR PUSHB 1 PUSHB 1 PUSHB 1 MDAP PUSHB 5");
        assertEquals(1, run(Kind.FPGM, HintState.initial(LIMITS),
                "PUSHB 0 FDEF " + skipped.replace("IDEF FDEF ENDF", "") + "ENDF").state().functionCount);
    }

    @Test
    void rejectsConditionsWithoutEnd() {
        assertFails("glyph program, byte 2 (IF): there is no matching EIF", "PUSHB 0 IF PUSHB 1");
        assertFails("byte 2 (IF): there is no matching EIF", "PUSHB 0 IF IF EIF");
        assertFails("byte 5 (ELSE): there is no matching EIF", "PUSHB 1 IF PUSHB 1 ELSE ELSE");
        assertFails("byte 0 (ELSE): there is no matching EIF", "ELSE");
        // It does not continue in the next function.
        assertFails("fpgm, byte 5 (IF), called by glyph program: there is no matching EIF",
                "PUSHB 0 FDEF PUSHB 0 IF ENDF PUSHB 1 FDEF EIF ENDF", "PUSHB 0 CALL");
    }

    // Jumps

    @Test
    void jumpsRelativeToTheInstruction() throws FontFormatException {
        assertStack("2", "PUSHB 3 JMPR PUSHB 1 PUSHB 2");
        assertStack("2", "PUSHB 3 1 JROT PUSHB 1 PUSHB 2");
        assertStack("1 2", "PUSHB 3 0 JROT PUSHB 1 PUSHB 2");
        assertStack("2", "PUSHB 3 0 JROF PUSHB 1 PUSHB 2");
        assertStack("1 2", "PUSHB 3 1 JROF PUSHB 1 PUSHB 2");
        assertStack("1", "PUSHB 1 PUSHB 1 JMPR"); // The end is a valid target.
        // Counts down from 3 and pushes the number each time.
        assertStack("3 2 1 0", "PUSHB 3 DUP PUSHB 1 SUB DUP PUSHW -9 SWAP JROT");
    }

    @Test
    void jumpsCanLeaveConditions() throws FontFormatException {
        assertStack("7", "PUSHB 1 IF PUSHB 4 JMPR PUSHB 1 EIF PUSHB 7");
    }

    @Test
    void rejectsJumpsOutOfTheProgram() throws FontFormatException {
        assertFails("byte 2 (JMPR): the target 4 of the jump is outside of the program, which is from 0 to 3",
                "PUSHB 2 JMPR");
        assertFails("the target -1 of the jump", "PUSHW -4 JMPR");
        assertFails("the target -32765 of the jump", "PUSHW -32768 JMPR");
        assertFails("too few elements", "PUSHB 0 0 JMPR"); // jumps to itself as long as there are elements
        assertStack("", "PUSHB 200 0 JROT"); // not taken
        HintState state = extremes();
        for (int i = 0; i < 2; i++) { // The sum would overflow.
            String program = "PUSHB " + i + " RS JMPR";
            assertThrows(FontFormatException.class, () -> run(Kind.GLYPH, state, program));
        }
    }

    @Test
    void jumpsStayWithinTheFunction() throws FontFormatException {
        String other = "PUSHB 0 FDEF PUSHB 9 ENDF ";
        // It can jump to its ENDF.
        assertArrayEquals(new int[] { 1 }, runBoth("PUSHB 0 FDEF PUSHB 1 PUSHB 3 JMPR PUSHB 2 ENDF",
                "PUSHB 0 CALL").stack());
        assertFails("the target 14 of the jump is outside of the function, which is from 9 to 13",
                other + "PUSHB 1 FDEF PUSHB 3 JMPR NOT ENDF", "PUSHB 1 CALL");
        assertFails("the target 8 of the jump is outside of the function",
                other + "PUSHB 1 FDEF PUSHW -4 JMPR ENDF", "PUSHB 1 CALL");
    }

    @Test
    void dataCannotHideTheEndOfAFunction() {
        // Jumps into its own data, where NPUSHB would push 3 bytes including ENDF.
        assertFails("fpgm, byte 7 (NPUSHB), called by glyph program: the function ends within its data",
                "PUSHB 0 FDEF PUSHB 2 JMPR PUSHB 64 3 ENDF EIF EIF", "PUSHB 0 CALL");
    }

    // Functions

    @Test
    void callsFunctionsOfEarlierPrograms() throws FontFormatException {
        assertArrayEquals(new int[] { 5, 25 }, runBoth("PUSHB 7 FDEF DUP DUP PUSHW 4096 MUL MUL ENDF",
                "PUSHB 5 PUSHB 7 CALL").stack());
        // The stack is shared, and the caller continues after the call.
        assertArrayEquals(new int[] { 3, 1 }, runBoth("""
                PUSHB 0 FDEF PUSHB 1 CALL PUSHB 1 ENDF
                PUSHB 1 FDEF ADD ENDF""", "PUSHB 1 2 0 CALL").stack());
        assertStack(Kind.PREP, "4", "PUSHB 0 FDEF PUSHB 4 ENDF PUSHB 0 CALL");
    }

    @Test
    void repeatsCalls() throws FontFormatException {
        String function = "PUSHB 0 FDEF PUSHB 1 ADD ENDF ";
        assertArrayEquals(new int[] { 100 }, runBoth(function, "PUSHB 0 100 0 LOOPCALL").stack());
        assertArrayEquals(new int[] { 5 }, runBoth(function, "PUSHB 5 0 0 LOOPCALL").stack());
        assertArrayEquals(new int[] { 5 }, runBoth(function, "PUSHW 5 -1 0 LOOPCALL").stack());
        assertArrayEquals(new int[] { 12 }, runBoth(function + "PUSHB 1 FDEF PUSHB 3 0 LOOPCALL ENDF",
                "PUSHB 0 4 1 LOOPCALL").stack());
        assertFails("function 1 is not defined", function, "PUSHB 0 1 LOOPCALL"); // also without any repetitions
    }

    @Test
    void rejectsUnknownFunctions() throws FontFormatException {
        for (int number : new int[] { 0, 2, 4, 32767 }) {
            assertFails("byte 3 (CALL): function " + number + " is not defined", "PUSHB 1 FDEF ENDF PUSHB 3 FDEF ENDF",
                    "PUSHW " + number + " CALL");
        }
        assertFails("function 4294967295 is not defined", "PUSHW -1 CALL");
    }

    @Test
    void functionsCanBeReplaced() throws FontFormatException {
        Result result = run(Kind.FPGM, HintState.initial(LIMITS),
                "PUSHB 0 FDEF PUSHB 1 ENDF PUSHB 0 CALL PUSHB 0 FDEF PUSHB 2 ENDF PUSHB 0 CALL");
        assertArrayEquals(new int[] { 1, 2 }, result.stack());
        assertEquals(1, result.state().functionCount);
    }

    @Test
    void conditionsCanSelectDefinitions() throws FontFormatException {
        assertArrayEquals(new int[] { 2 }, runBoth("""
                PUSHB 0 IF PUSHB 0 FDEF PUSHB 1 IF PUSHB 1 EIF ENDF
                ELSE PUSHB 0 FDEF PUSHB 2 ENDF EIF""", "PUSHB 0 CALL").stack());
    }

    @Test
    void rejectsMalformedDefinitions() {
        assertFails(Kind.FPGM, "fpgm, byte 2 (FDEF): there is no ENDF", "PUSHB 0 FDEF PUSHB 45");
        assertFails(Kind.FPGM, "byte 5 (FDEF): a function cannot contain", "PUSHB 0 FDEF PUSHB 1 FDEF ENDF ENDF");
        assertFails(Kind.FPGM, "byte 3 (IDEF): a function cannot contain", "PUSHB 0 FDEF IDEF ENDF ENDF");
        assertFails(Kind.FPGM, "function number 4294967295 exceeds the limit", "PUSHW -1 FDEF ENDF");
        assertFails(Kind.PREP, "prep, byte 0 (ENDF): there is no function to end", "ENDF");
        assertFails(Kind.GLYPH, "byte 2 (FDEF): a glyph cannot define functions or instructions", "PUSHB 0 FDEF ENDF");
        // A jump into data can still reach a definition.
        assertFails(Kind.FPGM, "a function cannot define another one",
                "PUSHB 0 FDEF PUSHB 0 PUSHB 2 JMPR PUSHB 44 ENDF PUSHB 0 CALL");
    }

    @Test
    void limitsFunctions() throws FontFormatException {
        // 64 are always possible. Numbers do not have to be consecutive.
        String definitions = "PUSHW 32767 FDEF ENDF " + definitions(63);
        assertEquals(64, run(Kind.FPGM, HintState.initial(LIMITS), definitions).state().functionCount);
        assertEquals(64, run(Kind.FPGM, HintState.initial(LIMITS), definitions + "PUSHB 5 FDEF ENDF")
                .state().functionCount);
        assertFails(Kind.FPGM, "more than 64 functions", definitions + "PUSHB 63 FDEF ENDF");
        assertEquals(100, HintState.initial(new HintLimits(0, 0, 0, 100, 0, 0, 0)).maxFunctions());
        assertFails(Kind.FPGM, "function number 65536 exceeds the limit", "PUSHW 16384 256 MUL FDEF ENDF");
        assertEquals(1, run(Kind.FPGM, HintState.initial(LIMITS), "PUSHW 16384 256 MUL PUSHB 1 SUB FDEF ENDF")
                .state().functionCount);
    }

    @Test
    void functionsCanCallThemselves() throws FontFormatException {
        // Counts down to 0, which needs a call for each number.
        String function = "PUSHB 0 FDEF PUSHB 1 SUB DUP IF PUSHB 0 CALL EIF ENDF";
        assertArrayEquals(new int[] { 0 }, runBoth(function, "PUSHB 32 0 CALL").stack());
        assertFails("more than 32 nested calls", function, "PUSHB 33 0 CALL");
        assertFails("more than 32 nested calls", "PUSHB 0 FDEF PUSHB 0 CALL ENDF", "PUSHB 0 CALL");
        assertFails("more than 32 nested calls",
                "PUSHB 0 FDEF PUSHB 1 CALL ENDF PUSHB 1 FDEF PUSHB 0 CALL ENDF", "PUSHB 0 CALL");
    }

    // Instructions of the font

    @Test
    void fontsDefineInstructions() throws FontFormatException {
        String definition = "PUSHB 123 IDEF PUSHB 3 ADD ENDF ";
        assertArrayEquals(new int[] { 8, 6 }, runBoth(definition, "PUSHB 5 x7B PUSHB 3 x7B").stack());
        assertStack(Kind.PREP, "4", definition + "PUSHB 1 x7B");
        // The last definition counts. It replaces the first one, and there can be only two.
        HintState state = run(Kind.FPGM, HintState.initial(LIMITS),
                definition + "PUSHB 146 IDEF ENDF PUSHB 123 IDEF PUSHB 9 ENDF").state();
        assertEquals(2, state.instructionCount);
        assertArrayEquals(new int[] { 9 }, run(Kind.GLYPH, state, "x92 x7B").stack());
        assertFails(Kind.FPGM, "byte 10 (IDEF): there are more than 2 instruction definitions",
                "PUSHB 123 IDEF ENDF PUSHB 146 IDEF ENDF PUSHB 131 IDEF ENDF");
        // Both use the same limits for calls.
        assertFails("more than 32 nested calls", "PUSHB 123 IDEF x7B ENDF", "x7B");
        assertFails("fpgm, byte 3 (POP), called by glyph program: there are too few", "PUSHB 123 IDEF POP ENDF", "x7B");
        assertFails("the opcode is not defined", definition, "x92");
    }

    @Test
    void definitionsDoNotReplaceInstructions() throws FontFormatException {
        assertArrayEquals(new int[] { 3 }, runBoth("PUSHB 96 IDEF PUSHB 99 ENDF", "PUSHB 1 2 ADD").stack());
        assertFails("byte 0 (IUP[0]): the instruction is not supported", "PUSHB 48 IDEF ENDF", "IUP");
        // This one belongs to interpreters for variable fonts. Fonts have to define it for all others.
        assertArrayEquals(new int[] { 0, 0 },
                runBoth("PUSHB 145 IDEF PUSHB 0 0 ENDF", "GETVARIATION").stack());
    }

    @Test
    void rejectsMalformedInstructionDefinitions() {
        assertFails(Kind.GLYPH, "byte 2 (IDEF): a glyph cannot define", "PUSHB 123 IDEF ENDF");
        assertFails(Kind.FPGM, "fpgm, byte 2 (IDEF): there is no ENDF", "PUSHB 123 IDEF POP");
        assertFails(Kind.FPGM, "byte 3 (FDEF): a function cannot contain", "PUSHB 123 IDEF FDEF ENDF");
        assertFails(Kind.FPGM, "opcode 256 does not fit into a byte", "PUSHW 256 IDEF ENDF");
        assertFails(Kind.FPGM, "opcode 4294967295 does not fit", "PUSHW -1 IDEF ENDF");
        assertFails(Kind.FPGM, "too few elements", "IDEF ENDF");
    }

    @Test
    void instructionsOfPrepAreOnlyVisibleToItsSize() throws FontFormatException {
        HintState font = run(Kind.FPGM, HintState.initial(LIMITS), "PUSHB 123 IDEF PUSHB 1 ENDF").state();
        HintState size = font.withControlValues(new short[0], HALF, 12);
        HintState prepared = run(Kind.PREP, size, "PUSHB 123 IDEF PUSHB 2 ENDF").state();
        assertArrayEquals(new int[] { 2 }, run(Kind.GLYPH, prepared, "x7B").stack());
        assertArrayEquals(new int[] { 1 }, run(Kind.GLYPH, size, "x7B").stack());
    }

    // Limits of execution

    @Test
    void countsSteps() throws FontFormatException {
        assertEquals(0, run(Kind.GLYPH, HintState.initial(LIMITS), "").steps());
        // Values and skipped instructions count too.
        assertEquals(2 + 1 + 3 + 1 + 3, run(Kind.GLYPH, HintState.initial(LIMITS),
                "PUSHB 0 IF PUSHB 1 1 EIF PUSHB 1 1").steps());
        assertEquals(5 + 1 + 2, run(Kind.GLYPH, HintState.initial(LIMITS), "PUSHB 7 8 9 3 MINDEX").steps());
        assertEquals(3 + 1 + 3, runBoth("PUSHB 0 FDEF ENDF", "PUSHB 3 0 LOOPCALL").steps());
    }

    @Test
    void limitsLoops() {
        String limit = "needs more than " + HintInterpreter.MAX_STEPS + " steps";
        assertFails(limit, "PUSHW -3 JMPR");
        // 2^30 empty calls, and nested loops
        String count = "PUSHW 32767 PUSHW 32767 MUL PUSHW 4096 MUL ";
        assertFails(limit, "PUSHB 0 FDEF ENDF", count + "PUSHB 0 LOOPCALL");
        assertFails(limit, "PUSHB 0 FDEF ENDF PUSHB 1 FDEF PUSHW 32767 0 LOOPCALL ENDF",
                "PUSHW 32767 1 LOOPCALL");
        assertFails(limit, "PUSHB 0 FDEF " + "PUSHB 0 IF " + "NOT ".repeat(60000) + "EIF ENDF",
                count + "PUSHB 0 LOOPCALL");
        assertFails(limit, "NPUSHB " + join(new int[130]) + " PUSHB 130 MINDEX PUSHW -6 JMPR");
        assertFails(limit, "NPUSHB " + join(new int[130]) + " CLEAR PUSHW -136 JMPR");
        assertFails(Kind.FPGM, limit, "PUSHB 0 FDEF " + "NOT ".repeat(1000) + "ENDF PUSHW -1007 JMPR");
    }

    @Test
    void limitsAreUnsignedNumbers() {
        HintState.initial(new HintLimits(65535, 65535, 65535, 65535, 65535, 65535, 65535));
        assertThrows(IllegalArgumentException.class, () -> new HintLimits(0, 0, 65536, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new HintLimits(0, 0, 0, 0, 0, -1, 0));
    }

    // Unsupported and incomplete instructions

    @Test
    void doesNotSupportInstructionsForPoints() throws FontFormatException {
        List<String> unsupported = List.of("""
                SPVTL SFVTL SDPVTL ISECT ALIGNPTS UTP MDAP IUP SHP SHC SHZ SHPIX IP MSIRP ALIGNRP MIAP GC SCFS MD FLIPPT
                FLIPRGON FLIPRGOFF DELTAP1 DELTAP2 DELTAP3 MDRP MIRP DEBUG GETVARIATION""".split("\\s+"));
        for (int opcode = 0; opcode < InstructionReader.OPCODE_COUNT; opcode++) {
            String name = InstructionReader.mnemonic(opcode);
            HintProgram program = new HintProgram(0, new byte[] { (byte) opcode });
            String expected = "glyph program, byte 0 (" + name + "): ";
            if (!InstructionReader.isDefined(opcode)) {
                expected += "the opcode is not defined";
            } else if (unsupported.contains(name.replaceAll("\\[.*", ""))) {
                expected += "the instruction is not supported";
            } else {
                expected = ""; // Most of the others need operands.
            }
            String actual = "";
            try {
                HintInterpreter.run(Kind.GLYPH, program, HintState.initial(LIMITS));
            } catch (FontFormatException e) {
                actual = e.getMessage();
            }
            if (expected.isEmpty()) {
                assertFalse(actual.contains("not supported") || actual.contains("not defined"), actual);
            } else {
                assertEquals(expected, actual);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "x40", "x41", "x40 x02 x01", "x41 x01 x00", "xB0", "xB1 x01", "xB8 x01", "xBF" })
    void rejectsTruncatedPushes(String push) {
        assertFails("the program ends within its data", push);
        assertFails("the program ends within its data", "PUSHB 0 IF " + push); // also when they are skipped
        assertFails(Kind.FPGM, "the program ends within its data", "PUSHB 0 FDEF " + push);
    }

    @Test
    void runsProgramsOfAFont() throws FontFormatException {
        byte[] file = new HintFontBuilder().box(0, 100, 100, HintAssembler.bytes("PUSHB 1 RCVT PUSHB 0 CALL"))
                .table("cvt ", 0, 10, 0, 20).table("fpgm", HintAssembler.bytes("PUSHB 0 FDEF PUSHB 2 RS ADD ENDF"))
                .table("prep", HintAssembler.bytes("PUSHB 2 7 WS")).build();
        TrueTypeHints hints = TrueTypeHints.open(new FontFile(new FontReader(file)).directory(0));
        HintState font = HintInterpreter.run(
                Kind.FPGM, hints.fontProgram().orElseThrow(), HintState.initial(hints.limits())).state();
        HintState size = HintInterpreter.run(Kind.PREP, hints.controlValueProgram().orElseThrow(),
                font.withControlValues(hints.controlValues().orElseThrow().values(), 2 * Fixed.ONE, 12)).state();
        assertArrayEquals(new int[] { 47 }, HintInterpreter.run(
                Kind.GLYPH, hints.glyph(0).program().orElseThrow(), size).stack());
    }

    /** Runs a program for a glyph without any functions. */
    private static void assertStack(String expected, String program) throws FontFormatException {
        assertStack(Kind.GLYPH, expected, program);
    }

    private static void assertStack(Kind kind, String expected, String program) throws FontFormatException {
        assertEquals(expected, join(run(kind, HintState.initial(LIMITS), program).stack()));
    }

    /** Runs a program for a glyph, with 4 elements in the storage area and 4 control values. */
    private static void assertFails(String message, String program) {
        assertFails(Kind.GLYPH, message, program);
    }

    private static void assertFails(Kind kind, String message, String program) {
        assertMessage(message,
                () -> run(kind, HintState.initial(LIMITS).withControlValues(new short[4], 0, 12), program));
    }

    private static void assertFails(String message, String fontProgram, String glyphProgram) {
        assertMessage(message, () -> runBoth(fontProgram, glyphProgram));
    }

    private static void assertMessage(String message, Executable executable) {
        String actual = assertThrows(FontFormatException.class, executable).getMessage();
        assertTrue(actual.contains(message), actual);
    }

    /** Returns a state whose storage area has the greatest and the least value at the start. */
    private static HintState extremes() {
        HintState state = HintState.initial(LIMITS);
        state.storage[0] = MAX;
        state.storage[1] = MIN;
        return state;
    }

    private static Result runBoth(String fontProgram, String glyphProgram) throws FontFormatException {
        HintState state = run(Kind.FPGM, HintState.initial(LIMITS), fontProgram).state();
        return run(Kind.GLYPH, state, glyphProgram);
    }

    private static Result run(Kind kind, HintState state, String program) throws FontFormatException {
        return HintInterpreter.run(kind, HintAssembler.program(program), state);
    }

    private static String definitions(int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) {
            text.append("PUSHB ").append(i).append(" FDEF ENDF ");
        }
        return text.toString();
    }

    private static String join(int[] values) {
        return String.join(" ", Arrays.stream(values).mapToObj(Integer::toString).toList());
    }
}
