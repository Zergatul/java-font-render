package com.zergatul.font.ttf;

import com.zergatul.font.ttf.CffBuilder.Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;

import static com.zergatul.font.ttf.CffIndexTest.bytes;
import static com.zergatul.font.ttf.CharStrings.encode;
import static org.junit.jupiter.api.Assertions.*;

class CharStringInterpreterTest {

    private static final int DEFAULT_WIDTH = 500;
    private static final int NOMINAL_WIDTH = 600;

    // Contours

    @Test
    void contoursEndWhereTheNextOneBegins() throws FontFormatException {
        // The second contour is relative to the last point of the first one, not to the point where that one closes.
        CharStringOutline outline = interpret("10 20 rmoveto 100 hlineto 50 vlineto 1 2 rmoveto 5 5 rlineto endchar");
        assertEquals("M 10 20 L 110 20 L 110 70 Z M 111 72 L 116 77 Z", path(outline));
        assertEquals(2, outline.contourCount());
        assertEquals(5, outline.pointCount());
    }

    @Test
    void glyphsCanBeEmpty() throws FontFormatException {
        CharStringOutline outline = interpret("endchar");
        assertEquals("", path(outline));
        assertEquals(0, outline.contourCount());
        assertEquals(0, outline.pointCount());
    }

    @Test
    void keepsDegenerateContoursAndSegments() throws FontFormatException {
        assertPath("M 5 0 Z M 5 7 L 5 7 L 5 7 Z", "5 hmoveto 7 vmoveto 0 0 rlineto 0 hlineto");
    }

    @Test
    void keepsClosingLinesOfTheCharstring() throws FontFormatException {
        assertPath("M 0 0 L 9 0 L 9 9 L 0 0 Z", "0 0 rmoveto 9 0 0 9 -9 -9 rlineto");
    }

    @ParameterizedTest
    @CsvSource({
            "3 4 rmoveto, M 3 4 Z",
            "3 hmoveto, M 3 0 Z",
            "4 vmoveto, M 0 4 Z",
    })
    void movesTo(String program, String expected) throws FontFormatException {
        assertPath(expected, program);
    }

    @ParameterizedTest
    @CsvSource({
            "1 2 rlineto, L 1 2",
            "1 2 3 4 5 6 rlineto, L 1 2 L 4 6 L 9 12",
            "1 hlineto, L 1 0",
            "1 2 3 hlineto, L 1 0 L 1 2 L 4 2",
            "1 2 3 4 vlineto, L 0 1 L 2 1 L 2 4 L 6 4",
    })
    void drawsLines(String program, String expected) throws FontFormatException {
        assertPath("M 0 0 " + expected + " Z", "0 hmoveto " + program);
    }

    @ParameterizedTest
    @CsvSource({
            "1 2 3 4 5 6 rrcurveto, C 1 2 4 6 9 12",
            "1 2 3 4 5 6 1 2 3 4 5 6 rrcurveto, C 1 2 4 6 9 12 C 10 14 13 18 18 24",
            "1 2 3 4 5 6 7 8 rcurveline, C 1 2 4 6 9 12 L 16 20",
            "1 2 3 4 5 6 1 2 3 4 5 6 7 8 rcurveline, C 1 2 4 6 9 12 C 10 14 13 18 18 24 L 25 32",
            "7 8 1 2 3 4 5 6 rlinecurve, L 7 8 C 8 10 11 14 16 20",
            "7 8 9 10 1 2 3 4 5 6 rlinecurve, L 7 8 L 16 18 C 17 20 20 24 25 30",
            "1 2 3 4 hhcurveto, C 1 0 3 3 7 3",
            "9 1 2 3 4 hhcurveto, C 1 9 3 12 7 12",
            "9 1 2 3 4 5 6 7 8 hhcurveto, C 1 9 3 12 7 12 C 12 12 18 19 26 19",
            "1 2 3 4 vvcurveto, C 0 1 2 4 2 8",
            "9 1 2 3 4 vvcurveto, C 9 1 11 4 11 8",
            "9 1 2 3 4 5 6 7 8 vvcurveto, C 9 1 11 4 11 8 C 11 13 17 20 17 28",
            "1 2 3 4 hvcurveto, C 1 0 3 3 3 7",
            "1 2 3 4 5 hvcurveto, C 1 0 3 3 8 7",
            "1 2 3 4 5 6 7 8 hvcurveto, C 1 0 3 3 3 7 C 3 12 9 19 17 19",
            "1 2 3 4 5 6 7 8 9 hvcurveto, C 1 0 3 3 3 7 C 3 12 9 19 17 28",
            "1 2 3 4 5 6 7 8 1 2 3 4 5 hvcurveto, C 1 0 3 3 3 7 C 3 12 9 19 17 19 C 18 19 20 22 25 26",
            "1 2 3 4 vhcurveto, C 0 1 2 4 6 4",
            "1 2 3 4 5 vhcurveto, C 0 1 2 4 6 9",
            "1 2 3 4 5 6 7 8 vhcurveto, C 0 1 2 4 6 4 C 11 4 17 11 17 19",
            "1 2 3 4 5 6 7 8 9 vhcurveto, C 0 1 2 4 6 4 C 11 4 17 11 26 19",
    })
    void drawsCurves(String program, String expected) throws FontFormatException {
        assertPath("M 0 0 " + expected + " Z", "0 hmoveto " + program);
    }

    @ParameterizedTest
    @CsvSource({
            "1 2 3 4 5 6 7 8 9 10 11 12 50 flex, C 11 22 14 26 19 32 C 26 40 35 50 46 62",
            "1 2 3 4 5 6 7 hflex, C 11 20 13 23 17 23 C 22 23 28 20 35 20",
            "1 2 3 4 5 6 7 8 9 hflex1, C 11 22 14 26 19 26 C 25 26 32 34 41 20",
            "9 1 9 1 9 1 9 1 9 1 5 flex1, C 19 21 28 22 37 23 C 46 24 55 25 60 20",
            "1 9 1 9 1 9 1 9 1 9 5 flex1, C 11 29 12 38 13 47 C 14 56 15 65 10 70",
            // The vertical direction counts if both are equal, regardless of the sign.
            "-1 2 -1 2 -1 2 -1 2 -1 -3 7 flex1, C 9 22 8 24 7 26 C 6 28 5 25 10 32",
            "-9 1 -9 1 -9 1 -9 1 -9 1 5 flex1, C 1 21 -8 22 -17 23 C -26 24 -35 25 -30 20",
    })
    void drawsBothCurvesOfFlexes(String program, String expected) throws FontFormatException {
        assertPath("M 10 20 " + expected + " Z", "10 20 rmoveto " + program);
    }

    @Test
    void flex1DirectionIsIndependentOfTheOrigin() throws FontFormatException {
        // (10 + 1/3) - 10 rounds up. Equal displacements must still select the vertical direction.
        CharStringOutline outline = interpret("10 hmoveto 1 3 div 1 3 div 0 0 0 0 0 0 0 0 5 flex1 endchar");
        List<Double> coordinates = CharStrings.Path.of(outline).coordinates();
        assertEquals(10.0, coordinates.get(12));
        assertEquals(5 + 1 / 3.0, coordinates.get(13));
    }

    @Test
    void flexesEndExactlyLevelWithTheirStart() throws FontFormatException {
        // The sum of these thirds depends on the order of the additions.
        String third = " 1 3 div";
        CharStringOutline outline = interpret("0" + third + " rmoveto 1 1 0.1 1 1 1 1 hflex 1 1 1" + third
                + " 1 1 1 -7 3 div 1 hflex1 9 1 9" + third + " 9 1 9 1 9 1 5 flex1 endchar");
        List<Double> coordinates = CharStrings.Path.of(outline).coordinates();
        for (int curve = 2; curve <= 6; curve += 2) {
            assertEquals(1 / 3.0, coordinates.get(1 + 6 * curve));
        }
    }

    @Test
    void pathsHaveToBeginWithMove() {
        assertError("path does not begin with a moveto operator", "1 2 rlineto endchar");
        assertError("path does not begin with a moveto operator", "1 2 3 4 hhcurveto endchar");
        assertError("path does not begin with a moveto operator", "1 1 hstem 1 2 3 4 5 6 7 hflex endchar");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "rlineto", "1 rlineto", "1 2 3 rlineto", "hlineto", "vlineto", "rrcurveto", "1 2 3 4 5 rrcurveto",
            "1 2 3 4 5 6 7 rrcurveto", "1 2 rcurveline", "1 2 3 4 5 6 rcurveline", "1 2 3 4 5 6 7 rcurveline",
            "1 2 3 4 5 6 7 8 9 10 rcurveline", "1 2 3 4 5 6 rlinecurve", "1 2 3 4 5 6 7 rlinecurve", "hhcurveto",
            "1 hhcurveto", "1 2 3 4 5 6 hhcurveto", "vvcurveto", "1 2 3 vvcurveto", "1 2 3 4 5 6 7 vvcurveto",
            "hvcurveto", "1 hvcurveto", "1 2 3 4 5 6 hvcurveto", "vhcurveto", "1 2 3 vhcurveto",
            "1 2 3 4 5 6 7 vhcurveto", "1 2 3 4 5 6 hflex", "1 2 3 4 5 6 7 8 hflex", "1 2 3 4 5 6 7 8 9 10 11 12 flex",
            "1 2 3 4 5 6 7 8 9 10 11 12 13 14 flex", "1 2 3 4 5 6 7 8 hflex1", "1 2 3 4 5 6 7 8 9 10 hflex1",
            "1 2 3 4 5 6 7 8 9 10 flex1", "1 2 3 4 5 6 7 8 9 10 11 12 flex1", "rmoveto", "1 rmoveto", "1 2 3 rmoveto",
            "hmoveto", "1 2 hmoveto", "vmoveto", "1 2 vmoveto", "1 hstem", "1 2 3 vstemhm", "1 hintmask", "1 endchar",
            "1 2 endchar", "1 2 3 endchar", "1 2 3 4 5 endchar",
    })
    void rejectsWrongNumbersOfOperands(String program) {
        assertError("invalid number of operands", "0 hmoveto " + program + " endchar");
    }

    // Widths

    @ParameterizedTest
    @ValueSource(strings = {
            "endchar", "1 2 rmoveto endchar", "1 hmoveto endchar", "1 vmoveto endchar", "1 2 hstem endchar",
            "1 2 3 4 vstem endchar", "1 2 hstemhm hintmask #ff endchar", "1 2 vstemhm endchar",
            "1 2 cntrmask #ff endchar", "hintmask endchar",
    })
    void widthIsTheFirstOperandOfTheFirstOperator(String program) throws FontFormatException {
        CharStringOutline without = interpret(program);
        assertEquals(DEFAULT_WIDTH, without.width());
        for (String width : new String[] { "-55 ", "50 -105 add " }) {
            CharStringOutline with = interpret(width + program);
            assertEquals(NOMINAL_WIDTH - 55, with.width());
            assertEquals(path(without), path(with));
        }
        assertEquals(NOMINAL_WIDTH + 0.5, interpret("0.5 " + program).width());
    }

    @Test
    void onlyTheFirstOperatorCanHaveWidth() {
        assertError("operator 22: invalid number of operands, there are 2", "1 2 hstem 7 1 hmoveto endchar");
        assertError("operator 22: invalid number of operands, there are 2", "7 1 2 hstem 7 1 hmoveto endchar");
        assertError("operator 3: invalid number of operands, there are 3", "1 2 hstem 1 2 3 vstem endchar");
        assertError("operator 14: invalid number of operands, there are 1", "1 hmoveto 7 endchar");
        assertError("operator 21: invalid number of operands, there are 3", "1 2 3 4 rmoveto endchar");
    }

    @Test
    void widthCanBeInSubroutine() throws FontFormatException {
        CharStringOutline outline = interpret("-107 callsubr -106 callsubr endchar", "33 1 return", "2 rmoveto return");
        assertOutline("M 1 2 Z", NOMINAL_WIDTH + 33, outline);
    }

    // Hints

    @Test
    void masksHaveOneBitForEachStem() throws FontFormatException {
        // The masks contain endchar, so the path would be missing if their length was wrong.
        for (int stems : new int[] { 0, 1, 7, 8, 9, 16, 17, 96 }) {
            String mask = " #" + "0e".repeat((stems + 7) / 8);
            String drawing = " 5 hmoveto 6 hlineto hintmask" + mask + " 7 vlineto endchar";
            int horizontal = Math.min(stems, 24);
            StringBuilder program = new StringBuilder("1 1 ".repeat(horizontal)).append("hstemhm ");
            for (int rest = stems - horizontal; rest > 0; rest -= 24) {
                program.append("1 1 ".repeat(Math.min(rest, 24))).append("vstemhm ");
            }
            for (String mask1 : new String[] { "hintmask", "cntrmask", "cntrmask" + mask + " hintmask" }) {
                assertEquals("M 5 0 L 11 0 L 11 7 Z", path(interpret(program + mask1 + mask + drawing)));
            }
        }
    }

    @Test
    void verticalStemsCanPrecedeMasksWithoutOperator() throws FontFormatException {
        String horizontal = "1 1 1 1 1 1 1 1 hstemhm "; // 4 stems
        String vertical = "1 1 1 1 1 1 1 1 1 1 "; // 5 stems, which adds up to 2 bytes
        for (String mask : new String[] { "hintmask", "cntrmask" }) {
            assertPath("M 5 0 Z", horizontal + vertical + mask + " #0e0e 5 hmoveto");
            assertPath("M 5 0 Z", vertical + mask + " #0e 5 hmoveto");
        }
    }

    @Test
    void masksAndStemsCanBeInSubroutines() throws FontFormatException {
        // The number of stems depends on the caller, and the bytes of the mask follow its operator.
        String[] subrs = { "hintmask #0e0e 5 hmoveto return", "1 1 1 1 1 1 1 1 1 1 return", "vstemhm return" };
        assertEquals("M 5 0 Z", path(interpret(
                "-106 callsubr -105 callsubr -106 callsubr -107 callsubr endchar", subrs)));
        assertError("cannot skip 2 bytes",
                "-107 callsubr #0e0e endchar", "1 1 1 1 1 1 1 1 1 1 1 1 1 1 1 1 1 1 hintmask");
    }

    @Test
    void numberOfStemsIsFinalAfterFirstMask() {
        assertError("stem hints after the first hint mask", "1 1 hintmask #00 1 1 vstem endchar");
        assertError("stem hints after the first hint mask", "1 1 cntrmask #00 1 1 hintmask #00 endchar");
    }

    @Test
    void numberOfStemsIsLimited() throws FontFormatException {
        String stems = "1 1 ".repeat(24) + "hstemhm ";
        assertPath("", stems.repeat(4));
        assertError("more than 96 stem hints", stems.repeat(4) + "1 1 hintmask #" + "00".repeat(13) + " endchar");
    }

    @Test
    void ignoresDotsection() throws FontFormatException {
        assertPath("M 1 2 L 4 6 Z", "1 2 rmoveto dotsection 3 dotsection 4 rlineto dotsection");
    }

    // Numbers

    @ParameterizedTest
    @CsvSource({
            "#20, -107", "#8b, 0", "#f6, 107", "#f700, 108", "#faff, 1131", "#fb00, -108", "#feff, -1131",
            "#1c0000, 0", "#1c7fff, 32767", "#1c8000, -32768", "#1cffff, -1", "#ff00010000, 1", "#ffffffffff, "
            + "-0.0000152587890625", "#ff00008000, 0.5", "#ffffff8000, -0.5", "#ff80000000, -32768",
            "#ff7fffffff, 32767.9999847412109375",
    })
    void decodesNumbers(String data, double expected) throws FontFormatException {
        assertEquals(expected, evaluate(data));
    }

    @ParameterizedTest
    @CsvSource({
            "3 -4 add, -1", "3 -4 sub, 7", "3 -4 mul, -12", "7 2 div, 3.5", "-7 2 div, -3.5", "-5 abs, 5", "5 abs, 5",
            "5 neg, -5", "0 neg, 0", "9 sqrt, 3", "0 sqrt, 0", "0.25 sqrt, 0.5",
            "0 0 and, 0", "0 2 and, 0", "2 0 and, 0", "2 -1 and, 1", "0 0 or, 0", "0 2 or, 1", "2 0 or, 1", "2 2 or, 1",
            "0 not, 1", "5 not, 0", "3 3 eq, 1", "3 4 eq, 0", "0.5 1 2 div eq, 1",
            "10 20 1 2 ifelse, 10", "10 20 2 2 ifelse, 10", "10 20 3 2 ifelse, 20",
            "5 6 drop, 5", "5 dup mul, 25", "2 8 exch div, 4",
            "7 8 9 0 index 100 mul add add add, 924", "7 8 9 2 index 100 mul add add add, 724",
            "7 8 9 -3 index 100 mul add add add, 924",
            "5 3 put 6 31 put 3 get 10 mul 31 get add, 56", "5 3 put 6 3 put 3 get, 6", "17 get, 0",
    })
    void calculates(String expression, double expected) throws FontFormatException {
        assertEquals(expected, evaluate(expression));
    }

    @Test
    void randomSequenceRestartsWithTheSeedOfTheGlyphsFontDictionary() throws FontFormatException {
        byte[] glyph = encode("random random rmoveto endchar");
        CffTable table = read(new CffBuilder(glyph, glyph).cid(bytes(0, 0, 1),
                new Font(), new Font().value(CffBuilder.INITIAL_RANDOM_SEED, 42)));
        var first = CharStrings.Path.of(table.outline(0));
        var second = CharStrings.Path.of(table.outline(1));
        assertNotEquals(first, second);
        assertEquals(first, CharStrings.Path.of(table.outline(0)));
        assertNotEquals(first.coordinates().get(0), first.coordinates().get(1));
        assertTrue(first.coordinates().stream().allMatch(v -> v > 0 && v <= 1));
    }

    /** Uses the results of calculations as the only operand of an operator. */
    private static double evaluate(String expression) throws FontFormatException {
        CharStringOutline outline = interpret("0 hmoveto " + expression + " hlineto endchar");
        CharStrings.Path path = CharStrings.Path.of(outline);
        assertEquals("MLZ", path.commands());
        return path.coordinates().get(2);
    }

    @ParameterizedTest
    @CsvSource({
            "4 1, L 4 1 L 6 4", "4 -1, L 2 3 L 6 4", "4 0, L 1 2 L 4 6", "4 4, L 1 2 L 4 6", "4 -5, L 2 3 L 6 4",
            "3 1, L 1 4 L 3 7", "3 32767, L 1 4 L 3 7", "3 -32768, L 1 4 L 3 7", "1 5, L 1 2 L 4 6", "0 5, L 1 2 L 4 6",
    })
    void rollsOperands(String arguments, String expected) throws FontFormatException {
        // Rolling 1 2 3 4 by one position results in 4 1 2 3.
        assertPath("M 0 0 " + expected + " Z", "0 hmoveto 1 2 3 4 " + arguments + " roll rlineto");
    }

    @Test
    void calculationsAreNotRounded() throws FontFormatException {
        assertEquals(1 / 3.0, evaluate("1 3 div"));
        assertEquals(Math.sqrt(2), evaluate("2 sqrt"));
    }

    @ParameterizedTest
    @CsvSource({
            "1 0 div, division by zero", "-1 sqrt, square root of -1.0",
            "32767 1 add, result 32768.0 is out of range", "-32768 1 sub, result -32769.0 is out of range",
            "-32768 abs, result 32768.0 is out of range", "-32768 neg, result 32768.0 is out of range",
            "200 200 mul, result 40000.0 is out of range", "1 #ff00000001 div, result 65536.0 is out of range",
            "5 -1 put, invalid index -1", "5 32 put, invalid index 32", "-1 get, invalid index -1",
            "32 get, invalid index 32", "0.5 get, operand must be an integer",
            "5 1 index, operand 1 from the top does not exist", "5 0.5 index, operand must be an integer",
            "0 index, operand 0 from the top does not exist", "5 2 1 roll, cannot roll 2 operands",
            "5 -1 1 roll, cannot roll -1 operands", "5 1 0.5 roll, operand must be an integer",
            "5 0.5 1 roll, operand must be an integer", "0.5 callsubr, operand must be an integer",
            "0.5 callgsubr, operand must be an integer",
    })
    void rejectsInvalidCalculations(String program, String message) {
        assertError(message, "0 hmoveto " + program + " endchar");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "1 and", "1 or", "not", "1 eq", "abs", "neg", "1 add", "1 sub", "1 mul", "1 div", "sqrt", "drop", "dup",
            "1 exch", "index", "1 roll", "1 put", "get", "1 2 3 ifelse", "callsubr", "callgsubr",
    })
    void rejectsMissingOperands(String program) {
        assertError("invalid number of operands, there are 0", "0 hmoveto " + program + " endchar");
    }

    @Test
    void numberOfOperandsIsLimited() throws FontFormatException {
        assertEquals(25, interpret("0 hmoveto " + "1 ".repeat(48) + "rlineto endchar").pointCount());
        assertError("more than 48 operands", "0 hmoveto " + "1 ".repeat(49) + "drop rlineto endchar");
        assertError("more than 48 operands", "0 hmoveto " + "1 ".repeat(48) + "dup endchar");
        assertError("more than 48 operands", "0 hmoveto " + "1 ".repeat(48) + "random endchar");
        assertError("more than 48 operands", "0 hmoveto -107 callsubr -107 callsubr endchar",
                "1 ".repeat(25) + "return");
    }

    // Subroutines

    @Test
    void subroutinesShareOperandsAndPosition() throws FontFormatException {
        assertEquals("M 1 2 L 4 6 L 9 12 Z", path(interpret(
                "1 -107 callsubr 3 4 -106 callsubr 5 6 -106 callsubr endchar",
                "2 rmoveto return", "rlineto return")));
        // The number can come from the caller or from a calculation.
        assertEquals("M 1 0 Z", path(interpret("1 -106 -107 callsubr endchar", "callsubr return", "hmoveto return")));
        assertEquals("M 1 0 Z", path(interpret("1 -100 6 sub callsubr endchar", "return", "hmoveto return")));
    }

    @Test
    void endcharInSubroutineEndsTheGlyph() throws FontFormatException {
        assertEquals("M 1 0 Z", path(interpret(
                "1 hmoveto -107 callsubr 5 hmoveto", "-106 callsubr return", "endchar")));
        assertEquals(NOMINAL_WIDTH + 7, interpret("7 -107 callsubr", "endchar").width());
    }

    @Test
    void ignoresUnreachableData() throws FontFormatException {
        assertEquals("M 1 0 Z", path(interpret("-107 callsubr endchar #0000ff", "1 hmoveto return #0000ff")));
    }

    @ParameterizedTest
    @CsvSource({ "1, 107", "1239, 107", "1240, 1131", "33899, 1131", "33900, 32768", "65535, 32768" })
    void numbersOfSubroutinesDependOnTheirBias(int count, int bias) throws FontFormatException {
        byte[][] subrs = new byte[count][];
        Arrays.setAll(subrs, i -> encode(i / 256 + " " + i % 256 + " rmoveto return"));
        for (int i : new int[] { 0, count / 2, count - 1 }) {
            String expected = "M " + i / 256 + " " + i % 256 + " Z";
            byte[] local = encode(i - bias + " callsubr endchar");
            byte[] global = encode(i - bias + " callgsubr endchar");
            CffTable table = read(new CffBuilder(local).offsetSize(3).font(new Font().subrs(subrs)));
            assertEquals(expected, path(table.outline(0)));
            table = read(new CffBuilder(global).offsetSize(3).globalSubrs(subrs));
            assertEquals(expected, path(table.outline(0)));
        }
    }

    @Test
    void localAndGlobalSubroutinesHaveSeparateNumbers() throws FontFormatException {
        byte[][] globalSubrs = new byte[1240][];
        Arrays.fill(globalSubrs, encode("return"));
        globalSubrs[0] = encode("10 vmoveto -106 callsubr return"); // calls a local one
        CffTable table = read(new CffBuilder(encode("-107 callsubr -1131 callgsubr -107 callsubr endchar"))
                .globalSubrs(globalSubrs)
                .font(new Font().subrs(encode("1 hmoveto return"), encode("7 hmoveto return"))));
        assertEquals("M 1 0 Z M 1 10 Z M 8 10 Z M 9 10 Z", path(table.outline(0)));
    }

    @Test
    void rejectsMissingSubroutines() {
        assertError("CharStrings INDEX entry 0, offset 1 (file offset ", "-107 callgsubr endchar");
        assertError("subroutine -107 with bias 107 does not exist, there are 0", "-107 callgsubr endchar", "return");
        assertError("subroutine -106 with bias 107 does not exist, there are 1", "-106 callsubr endchar", "return");
        assertError("subroutine -108 with bias 107 does not exist, there are 1", "-108 callsubr endchar", "return");
    }

    @Test
    void nestingOfSubroutinesIsLimited() throws FontFormatException {
        String[] subrs = IntStream.range(0, 11)
                .mapToObj(i -> i < 10 ? i - 106 + " callsubr return" : "return").toArray(String[]::new);
        assertPath("", "-106 callsubr", subrs); // calls 10 of the 11
        assertError("more than 10 nested subroutines", "-107 callsubr endchar", subrs);
        assertError("more than 10 nested subroutines", "-107 callsubr endchar", "-107 callsubr return");
        // Calls one after another do not count as nested.
        assertPath("", "-106 callsubr ".repeat(100), subrs);
    }

    @Test
    void everyProgramNeedsAnEnd() {
        assertError("offset 0", "");
        assertError("ends without endchar", "1 hmoveto");
        assertError("ends without return or endchar", "-107 callsubr endchar", "1 hmoveto");
        assertError("ends without return or endchar", "-107 callsubr endchar", "");
        assertError("return outside of a subroutine", "return endchar");
        assertError("unexpected end of data", "#1c00");
        assertError("unexpected end of data", "#f7");
        assertError("unexpected end of data", "#ff000000");
        assertError("unexpected end of data", "#0c");
        assertError("cannot skip 1 bytes", "1 1 hintmask");
    }

    // Fonts

    @Test
    void glyphsUseTheirOwnFontDictionary() throws FontFormatException {
        byte[] glyph = encode("5 -107 callsubr endchar");
        byte[] other = encode("-107 callsubr endchar");
        CffTable table = read(new CffBuilder(glyph, glyph, other, other).cid(bytes(0, 0, 1, 1, 0),
                font(100, 200, "10 hmoveto return"), font(300, 400, "20 vmoveto return")));
        assertOutline("M 10 0 Z", 205, table.outline(0));
        assertOutline("M 0 20 Z", 405, table.outline(1));
        assertOutline("M 0 20 Z", 300, table.outline(2));
        assertOutline("M 10 0 Z", 100, table.outline(3));
        assertThrows(IndexOutOfBoundsException.class, () -> table.outline(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> table.outline(4));
    }

    private static Font font(int defaultWidth, int nominalWidth, String subr) {
        return new Font().value(CffBuilder.DEFAULT_WIDTH_X, defaultWidth)
                .value(CffBuilder.NOMINAL_WIDTH_X, nominalWidth).subrs(encode(subr));
    }

    @Test
    void matrixIsNotApplied() throws FontFormatException {
        CffTable table = read(new CffBuilder(encode("7 1 2 rmoveto endchar"))
                .top(CffBuilder.FONT_MATRIX, 0.0005, 0, 0.0001, 0.0005, 3, 4));
        assertOutline("M 1 2 Z", 7, table.outline(0));
        assertEquals(new CffMatrix(0.0005, 0, 0.0001, 0.0005, 3, 4), table.fontDict(0).fontMatrix());
    }

    @Test
    void glyphsAreIndependent() throws FontFormatException {
        CffTable table = read(new CffBuilder(
                encode("9 0 put 1 1 hstem 1 1 hintmask #00 5 6 rmoveto 1 hlineto endchar"),
                encode("1 1 hstem 0 get hmoveto endchar"),
                encode("5 hmoveto #0f endchar"),
                encode("1 1 hintmask #00 7 hmoveto endchar")));
        for (int i = 0; i < 2; i++) {
            assertOutline("M 5 6 L 6 6 Z", 0, table.outline(0));
            assertOutline("M 0 0 Z", 0, table.outline(1)); // no value from the first glyph
            assertThrows(FontFormatException.class, () -> table.outline(2));
            assertOutline("M 7 0 Z", 0, table.outline(3));
        }
    }

    // Unsupported operators

    @Test
    void rejectsAccentedCharactersOfTwoGlyphs() {
        assertError("(seac) are not supported", "10 20 65 193 endchar");
        assertError("(seac) are not supported", "7 10 20 65 193 endchar");
        assertError("(seac) are not supported", "1 hmoveto 10 20 65 193 endchar");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "00", "02", "09", "0d", "0f", "10", "11", // reserved, from Type 1 or for CFF2
            "0c01", "0c02", "0c06", "0c07", "0c08", "0c0d", "0c10", "0c11", "0c13", "0c19", "0c1f", "0c20", "0c21",
            "0c26", "0cff",
    })
    void rejectsUnsupportedOperators(String operator) {
        assertError(": unsupported operator", "1 hmoveto 1 #" + operator + " endchar");
    }

    @Test
    void errorsDescribeTheirLocation() {
        assertError("CharStrings INDEX entry 0, offset 2 (file offset ", "1 hmoveto rlineto endchar");
        assertError("): operator 5: invalid number of operands, there are 0", "1 hmoveto rlineto endchar");
        assertError("Local Subr INDEX entry 1, offset 5 (file offset ",
                "-106 callsubr endchar", "return", "1 abs drop abs");
        assertError("): operator 12 9: ", "-106 callsubr endchar", "return", "1 abs drop abs");
    }

    // Limits

    @Test
    void numberOfPointsIsLimited() throws FontFormatException {
        // 24 points per line operator, 100 of them in a subroutine
        String subr = ("1 ".repeat(48) + "rlineto ").repeat(100) + "return";
        String calls = "-107 callsubr ".repeat(27); // 64,800 points
        String rest = ("1 ".repeat(48) + "rlineto ").repeat(30); // 720 more
        assertEquals(65536, interpret(
                "1 hmoveto " + calls + rest + "1 ".repeat(15) + "hlineto endchar", subr).pointCount());
        for (String last : new String[] { "1 hlineto", "1 hmoveto", "1 2 3 4 hhcurveto" }) {
            assertError("glyph has more than 65536 points",
                    "1 hmoveto " + calls + rest + "1 ".repeat(15) + "hlineto " + last + " endchar", subr);
        }
    }

    @Test
    void numberOfStepsIsLimited() {
        // Without a limit, these would run 2,000 to the power of 10 times.
        String[] subrs = new String[10];
        Arrays.setAll(subrs, i -> (i < 9 ? i - 106 + " callsubr " : "1 drop ").repeat(2000) + "return");
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertError("glyph has more than 1048576 operands and operators", "-107 callsubr endchar", subrs);
            // expensive operators
            subrs[9] = ("1 ".repeat(45) + "45 1 roll " + "45 1 roll ".repeat(2000) + "drop ".repeat(45) + "return");
            assertError("glyph has more than 1048576 operands and operators", "-107 callsubr endchar", subrs);
        });
    }

    @Test
    void coordinatesCanLeaveTheRangeOfOperands() throws FontFormatException {
        assertPath("M 32767 0 L 65534 0 L 65534 -32768 Z", "32767 hmoveto 32767 -32768 hlineto");
    }

    // Damaged data

    private static final String[] SUBRS = {
            "1 2 3 4 5 6 rrcurveto return", "1 2 3 4 hvcurveto -107 callsubr return", "hintmask #5a5a return",
    };
    private static final String GLYPH = "44 1 2 3 4 hstemhm 1 2 3 4 5 6 7 8 9 10 11 12 13 14 -105 callsubr "
            + "100 -200 rmoveto 10.5 1000 hlineto -106 callsubr cntrmask #0102 1 2 add 3 put 3 get 5 rlineto "
            + "300 vmoveto 1 2 3 4 5 6 7 hflex 1 2 3 4 5 6 7 8 9 10 11 flex1 1 2 3 4 5 6 7 8 rcurveline endchar";

    @Test
    void rejectsEveryTruncatedLength() throws FontFormatException {
        CffFontDict dict = read(builder(GLYPH, SUBRS)).fontDict(0);
        byte[] data = encode(GLYPH);
        CffCharStringInterpreter.interpret(new FontReader(data), CffSubrs.NONE, dict);
        for (int length = 0; length < data.length; length++) {
            FontReader truncated = new FontReader(Arrays.copyOf(data, length));
            assertThrows(FontFormatException.class,
                    () -> CffCharStringInterpreter.interpret(truncated, CffSubrs.NONE, dict), "length " + length);
        }
    }

    @Test
    void damagedDataCausesNoOtherExceptions() throws FontFormatException {
        Random random = new Random(32);
        int accepted = 0;
        for (int i = 0; i < 100_000; i++) {
            byte[][] programs = new byte[1 + SUBRS.length][];
            for (int j = 0; j < programs.length; j++) {
                programs[j] = encode(j == 0 ? GLYPH : SUBRS[j - 1]);
            }
            for (int j = random.nextInt(4); j >= 0; j--) {
                byte[] program = programs[random.nextInt(3) == 0 ? random.nextInt(programs.length) : 0];
                program[random.nextInt(program.length)] = (byte) random.nextInt(256);
            }
            accepted += accepts(programs) ? 1 : 0;
        }
        assertTrue(accepted > 1000 && accepted < 99_000, accepted + " were accepted");
    }

    @Test
    void randomDataCausesNoOtherExceptions() throws FontFormatException {
        Random random = new Random(33);
        int accepted = 0;
        for (int i = 0; i < 100_000; i++) {
            byte[][] programs = new byte[3][];
            for (int j = 0; j < programs.length; j++) {
                programs[j] = new byte[random.nextInt(30)];
                random.nextBytes(programs[j]);
                for (int k = 0; k < programs[j].length; k++) {
                    if (random.nextBoolean()) {
                        programs[j][k] = (byte) random.nextInt(32); // more operators
                    }
                }
            }
            accepted += accepts(programs) ? 1 : 0;
        }
        assertTrue(accepted > 100, accepted + " were accepted");
    }

    /** Runs the first program with the others as its subroutines. */
    private static boolean accepts(byte[][] programs) throws FontFormatException {
        byte[][] subrs = Arrays.copyOfRange(programs, 1, programs.length);
        CffSubrs index = new CffSubrs(CffIndex.read(new FontReader(CffBuilder.index(2, subrs)), "subroutines"));
        CffFontDict dict = new CffFontDict(CffMatrix.DEFAULT, DEFAULT_WIDTH, NOMINAL_WIDTH, 0, index);
        try {
            CharStringOutline outline = CffCharStringInterpreter.interpret(new FontReader(programs[0]), index, dict);
            assertTrue(Double.isFinite(outline.width()));
            CharStrings.Path path = CharStrings.Path.of(outline);
            assertTrue(path.coordinates().stream().allMatch(Double::isFinite));
            assertEquals(2 * outline.pointCount(), path.coordinates().size());
            return true;
        } catch (FontFormatException _) {
            return false; // expected for most of them
        }
    }

    private static CffBuilder builder(String program, String... localSubrs) {
        return new CffBuilder(encode(program)).offsetSize(3).font(new Font()
                .value(CffBuilder.DEFAULT_WIDTH_X, DEFAULT_WIDTH).value(CffBuilder.NOMINAL_WIDTH_X, NOMINAL_WIDTH)
                .subrs(Arrays.stream(localSubrs).map(CharStrings::encode).toArray(byte[][]::new)));
    }

    private static CffTable read(CffBuilder builder) throws FontFormatException {
        return CffTable.read(new FontReader(builder.build()), new MaxpTable(builder.glyphCount()));
    }

    private static CharStringOutline interpret(String program, String... localSubrs) throws FontFormatException {
        return read(builder(program, localSubrs)).outline(0);
    }

    private static String path(CharStringOutline outline) {
        return CharStrings.Path.of(outline).toString();
    }

    private static void assertOutline(String path, double width, CharStringOutline outline) {
        assertEquals(path, path(outline));
        assertEquals(width, outline.width());
    }

    /** Checks the contours of a program without its end. */
    private static void assertPath(String expected, String program, String... localSubrs) throws FontFormatException {
        assertEquals(expected, path(interpret(program + " endchar", localSubrs)));
    }

    private static void assertError(String message, String program, String... localSubrs) {
        String actual = assertThrows(FontFormatException.class, () -> interpret(program, localSubrs)).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}
