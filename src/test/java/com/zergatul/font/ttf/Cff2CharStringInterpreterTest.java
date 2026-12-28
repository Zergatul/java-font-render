package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.Arrays;
import java.util.Random;
import java.util.stream.IntStream;

import static com.zergatul.font.ttf.CharStrings.encode;
import static com.zergatul.font.ttf.ItemVariationStoreTest.coordinates;
import static org.junit.jupiter.api.Assertions.*;

/** Tests what is different in CFF2. {@link CharStringInterpreterTest} covers the shared operators. */
class Cff2CharStringInterpreterTest {

    /** Lists with two deltas without effect, one whose last delta always applies, one without deltas and a wrong one. */
    private static final byte[] STORE = Cff2Builder.store(1,
            new double[][] { { 0, 1, 1 }, { -1, -1, 0 }, { 0, 0, 0 } },
            new int[] { 0, 1 }, new int[] { 0, 2 }, new int[] {}, null);

    @Test
    void glyphsEndWithTheirData() throws FontFormatException {
        assertPath("", "");
        assertPath("M 1 2 L 4 6 Z", "1 2 rmoveto 3 4 rlineto");
        assertTrue(Double.isNaN(interpret("1 hmoveto").width()));
        assertError("offset 3 (file offset ", "1 hmoveto 5");
        assertError("ends with operands that have no operator", "1 hmoveto 5");
        assertError("unexpected end of data", "#1c00");
        assertError("unexpected end of data", "#0c");
        assertError("cannot skip 1 bytes", "1 1 hintmask");
    }

    @Test
    void lengthLimitOnlyAffectsTheOversizedGlyph() throws FontFormatException {
        // Zero is an unknown operator, so the only problem with the second charstring is its size.
        Cff2Table table = read(new Cff2Builder(new byte[65535], new byte[65536], encode("5 hmoveto")).offsetSize(3));
        assertEquals(0, table.outline(0).pointCount());
        assertEquals(65536, table.charString(1).length());
        assertTrue(assertThrows(FontFormatException.class, () -> table.outline(1)).getMessage()
                .contains("length 65536 exceeds the limit of 65535 bytes"));
        assertEquals(1, table.outline(2).pointCount());
    }

    @Test
    void subroutinesEndWithTheirData() throws FontFormatException {
        assertPath("M 1 2 L 4 6 Z", "1 -107 callsubr -106 callsubr rlineto", "2 rmoveto", "3 4");
        assertPath("M 1 0 Z", "-107 callsubr 1 hmoveto", "");
        // The last call returns from all of them.
        assertPath("M 1 0 Z", "-107 callsubr", "-106 callsubr", "-105 callsubr", "1 hmoveto");
        assertError("ends with operands", "-107 callsubr", "5");
    }

    @Test
    void nestingOfSubroutinesIsLimited() throws FontFormatException {
        String[] subrs = IntStream.range(0, 11)
                .mapToObj(i -> i < 10 ? i - 106 + " callsubr" : "").toArray(String[]::new);
        assertPath("", "-106 callsubr -106 callsubr", subrs); // calls 10 of the 11
        assertError("more than 10 nested subroutines", "-107 callsubr", subrs);
        assertError("more than 10 nested subroutines", "-107 callsubr", "-107 callsubr");
    }

    @Test
    void thereAreNoWidths() {
        assertError("operator 22: invalid number of operands, there are 2", "7 1 hmoveto");
        assertError("operator 21: invalid number of operands, there are 3", "7 1 2 rmoveto");
        assertError("operator 1: invalid number of operands, there are 3", "7 1 2 hstem");
        assertError("operator 19: invalid number of operands, there are 1", "7 hintmask");
    }

    @Test
    void masksDependOnTheNumberOfStems() throws FontFormatException {
        assertPath("M 5 0 Z", "1 1 1 1 hstemhm 1 1 1 1 1 1 1 1 1 1 1 1 1 1 hintmask #1616 5 hmoveto");
        // Unlike version 1, the specification has no limit of 96.
        assertPath("M 5 0 Z", "1 1 ".repeat(200) + "hstemhm cntrmask #" + "16".repeat(25) + " 5 hmoveto");
        assertError("stem hints after the first hint mask", "1 1 hintmask #00 1 1 vstem");
    }

    @Test
    void pathsHaveToBeginWithMove() {
        assertError("path does not begin with a moveto operator", "1 2 rlineto");
    }

    // Variations

    @Test
    void mostRegionsDoNotAffectTheDefaultInstance() throws FontFormatException {
        assertPath("M 5 0 Z", "5 1 2 1 blend hmoveto");
        assertPath("M 5 6 Z", "0 vsindex 5 6 100 0.5 200 -300 2 blend rmoveto");
    }

    @Test
    void regionsCanAffectTheDefaultInstance() throws FontFormatException {
        assertPath("M 7 0 Z", "1 vsindex 5 100 2 1 blend hmoveto");
        assertPath("M 5 0 Z", "2 vsindex 5 1 blend hmoveto");
        assertPath("M 10 30 Z", "1 vsindex 9 20 100 1 100 10 2 blend rmoveto");
    }

    @Test
    void blendsPartOfTheOperands() throws FontFormatException {
        assertPath("M 0 0 L 1 2 L 4 6 L 9 12 Z",
                "0 hmoveto 1 2 3 7 7 7 7 2 blend 4 9 9 1 blend 5 6 rlineto");
        // Results can be blended again, or be deltas of others.
        assertPath("M 7 0 Z", "1 vsindex 5 50 1 60 1 1 blend 1 blend hmoveto");
        assertPath("M 1 0 Z", "1 0 blend hmoveto");
    }

    @Test
    void subroutinesShareTheSelectedRegions() throws FontFormatException {
        assertPath("M 7 0 Z", "-107 callsubr 5 0 -106 callsubr hmoveto", "1 vsindex", "2 1 blend");
    }

    /** Deltas are for the lists of {@link #STORE}, whose regions reach their peaks at 1 and -1, or apply everywhere. */
    @Test
    void positionsSelectTheEffectOfDeltas() throws FontFormatException {
        assertPathAt(1, "M 105 0 Z", "5 100 -200 1 blend hmoveto");
        assertPathAt(0.25, "M 30 0 Z", "5 100 -200 1 blend hmoveto");
        assertPathAt(-1, "M -195 0 Z", "5 100 -200 1 blend hmoveto");
        assertPathAt(-0.25, "M -45 0 Z", "5 100 -200 1 blend hmoveto");
        assertPathAt(-0.25, "M 7 0 Z", "1 vsindex 5 100 2 1 blend hmoveto");
        assertPathAt(0.5, "M 57 0 Z", "1 vsindex 5 100 2 1 blend hmoveto");
        assertPathAt(0.5, "M 5 0 Z", "2 vsindex 5 1 blend hmoveto");
        // Several values, results that are not integers, and values of other operands
        assertPathAt(0.25, "M 1.25 2.5 L 5.25 8.5 Z", "1 2 1 9 2 9 2 blend rmoveto 4 5 4 9 1 blend rlineto");
        // Results can be the deltas of others.
        assertPathAt(0.5, "M 25 0 Z", "5 20 40 0 1 blend 0 1 blend hmoveto");
    }

    /** The deltas and the operator can be in different subroutines, and so can the selection of the list. */
    @Test
    void subroutinesBlendAtTheSamePosition() throws FontFormatException {
        for (double coordinate : new double[] { 0, 0.5, 1 }) {
            assertPathAt(coordinate, "M " + (long) (7 + 10 * coordinate) + " 0 Z",
                    "-107 callsubr 5 -106 callsubr hmoveto", "1 vsindex", "10 2 -105 callsubr", "1 blend");
        }
    }

    /** A problem that only exists at some positions does not affect others. */
    @Test
    void resultsAreCheckedAtEveryPosition() throws FontFormatException {
        Cff2Table table = read(new Cff2Builder(encode("32000 1000 0 1 blend hmoveto")).store(STORE));
        assertEquals("M 32500 0 Z", CharStrings.Path.of(table.instance(coordinates(0.5)).outline(0)).toString());
        Cff2Table last = table.instance(coordinates(1));
        assertTrue(assertThrows(FontFormatException.class, () -> last.outline(0)).getMessage()
                .contains("result 33000.0 is out of range"));
        assertEquals("M 32000 0 Z", CharStrings.Path.of(table.outline(0)).toString());
    }

    @Test
    void rejectsInvalidBlends() {
        assertError("operator 16: invalid number of operands, there are 0", "blend");
        assertError("cannot blend 1 values with deltas for 2 regions, there are 2 operands", "5 1 1 blend hmoveto");
        assertError("cannot blend -1 values", "5 1 -1 blend hmoveto");
        assertError("cannot blend 32767 values", "5 1 32767 blend hmoveto");
        assertError("operand must be an integer, but it is 0.5", "5 1 0.5 blend hmoveto");
        assertError("result 32768.0 is out of range", "1 vsindex 32767 0 1 1 blend hmoveto");
    }

    @Test
    void rejectsInvalidSelections() {
        assertError("operator 15: item variation store: variation data 4 does not exist", "4 vsindex");
        assertError("variation data -1 does not exist", "-1 vsindex");
        assertError("variation data 3 has invalid offset 0", "3 vsindex");
        assertError("operand must be an integer", "0.5 vsindex");
        assertError("invalid number of operands, there are 0", "vsindex");
        assertError("invalid number of operands, there are 1", "5 0 vsindex");
        assertError("vsindex is repeated or follows a blended value", "0 vsindex 0 vsindex");
        assertError("vsindex is repeated or follows a blended value", "5 0 0 1 blend hmoveto 0 vsindex");
    }

    @Test
    void variationsNeedVariationStore() throws FontFormatException {
        Cff2Table table = read(new Cff2Builder(
                encode("5 1 blend hmoveto"), encode("0 vsindex 5 hmoveto"), encode("5 hmoveto")));
        for (int i = 0; i < 2; i++) {
            int glyphId = i;
            String message = assertThrows(FontFormatException.class, () -> table.outline(glyphId)).getMessage();
            assertTrue(message.contains("the font has no variation store"), message);
        }
        assertEquals("M 5 0 Z", CharStrings.Path.of(table.outline(2)).toString());
    }

    // Other operators

    @ParameterizedTest
    @ValueSource(strings = {
            "00", "02", "09", "0b", "0d", "0e", "11", // including return and endchar
            "0c00", "0c03", "0c09", "0c0a", "0c0c", "0c12", "0c17", "0c1b", "0c1e", "0c26", "0cff",
    })
    void ignoresOtherOperatorsWithTheirOperands(String operator) throws FontFormatException {
        assertPath("M 1 0 L 4 0 Z", "1 hmoveto 8 9 #" + operator + " 3 hlineto #" + operator);
        assertPath("M 1 0 L 4 0 Z", "1 hmoveto 8 -107 callsubr 3 hlineto", "9 #" + operator);
    }

    // Limits

    @Test
    void numberOfOperandsIsLimited() throws FontFormatException {
        assertEquals(257, interpret("0 hmoveto " + "1 ".repeat(512) + "rlineto").pointCount());
        assertEquals(514, interpret("0 hmoveto " + "1 ".repeat(513) + "hlineto").pointCount());
        assertError("more than 513 operands", "0 hmoveto " + "1 ".repeat(514) + "hlineto");
        assertEquals(171, interpret("0 hmoveto " + "1 ".repeat(510) + "170 blend hlineto").pointCount());
    }

    @Test
    void numberOfStepsIsLimited() {
        String[] subrs = new String[10];
        Arrays.setAll(subrs, i -> (i < 9 ? i - 106 + " callsubr " : "1 endchar ").repeat(2000));
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> {
            assertError("glyph has more than 1048576 operands and operators", "-107 callsubr", subrs);
            // Calls of empty subroutines count as well, and so do expensive operators.
            subrs[9] = "";
            assertError("glyph has more than 1048576 operands and operators", "-107 callsubr", subrs);
            subrs[9] = "1 ".repeat(500) + "500 blend ".repeat(2000) + "endchar";
            assertError("glyph has more than 1048576 operands and operators", "2 vsindex -107 callsubr", subrs);
        });
    }

    // Damaged data

    @Test
    void randomDataCausesNoOtherExceptions() throws FontFormatException {
        Random random = new Random(37);
        ItemVariationStore store = ItemVariationStore.read(new FontReader(STORE));
        RegionScalars regions = store.defaultScalars();
        RegionScalars other = store.scalars(coordinates(0.3));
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
            CffSubrs subrs = new CffSubrs(CffIndex.readCff2(
                    new FontReader(Cff2Builder.index(1, programs[1], programs[2])), "subroutines"));
            Cff2FontDict dict = new Cff2FontDict(CffDict.readCff2(new FontReader(new byte[0])), 1, subrs);
            try {
                CharStringOutline outline = Cff2CharStringInterpreter.interpret(
                        new FontReader(programs[0]), subrs, dict, i % 2 == 0 ? regions : other);
                CharStrings.Path path = CharStrings.Path.of(outline);
                assertTrue(path.coordinates().stream().allMatch(Double::isFinite));
                accepted++;
            } catch (FontFormatException _) {
                // expected for most of them
            }
        }
        assertTrue(accepted > 1000 && accepted < 99_000, accepted + " were accepted");
    }

    private static Cff2Table read(Cff2Builder builder) throws FontFormatException {
        return Cff2Table.read(new FontReader(builder.build()), new MaxpTable(builder.glyphCount()));
    }

    private static CharStringOutline interpret(String program, String... localSubrs) throws FontFormatException {
        return table(program, localSubrs).outline(0);
    }

    private static Cff2Table table(String program, String... localSubrs) throws FontFormatException {
        byte[][] subrs = Arrays.stream(localSubrs).map(CharStrings::encode).toArray(byte[][]::new);
        return read(new Cff2Builder(encode(program)).offsetSize(3).store(STORE)
                .fonts(null, new Cff2Builder.Font().subrs(subrs)));
    }

    private static void assertPath(String expected, String program, String... localSubrs) throws FontFormatException {
        assertEquals(expected, CharStrings.Path.of(interpret(program, localSubrs)).toString());
    }

    private static void assertPathAt(double coordinate, String expected, String program, String... localSubrs)
            throws FontFormatException {
        Cff2Table table = table(program, localSubrs).instance(coordinates(coordinate));
        assertEquals(expected, CharStrings.Path.of(table.outline(0)).toString());
    }

    private static void assertError(String message, String program, String... localSubrs) {
        String actual = assertThrows(FontFormatException.class, () -> interpret(program, localSubrs)).getMessage();
        assertTrue(actual.contains(message), actual);
    }
}
