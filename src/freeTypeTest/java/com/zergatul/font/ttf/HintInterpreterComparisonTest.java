package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintInterpreter.Kind;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.Arrays;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

/** Uses the top edge of a rectangle to read the result of a calculation back from FreeType. */
class HintInterpreterComparisonTest {

    private final HintedRasterizer freeType = HintedRasterizer.find().orElseThrow();

    @ParameterizedTest
    @ValueSource(ints = { 11, 16, 37 })
    void comparesStackResults(int ppem) throws IOException {
        compare(ppem, 0xB1, 127, 96, 0x62); // DIV truncates
        compare(ppem, 0xB1, 99, 96, 0x63); // MUL rounds a tie up
        compare(ppem, 0xB2, 200, 99, 96, 0x23, 0x65, 0x63, 0x60); // a negative tie
        compare(ppem, 0xB2, 88, 3, 0, 0x2A); // call function 0 three times
        compare(ppem, 0xB0, 0, 0x45, 0xB0, 0, 0x2B); // read cvt[0], then call function 0
        compare(ppem, 0xB1, 0, 253, 0x70, 0xB0, 0, 0x45); // write in font units, read in pixels
        // Choose a branch based on the scaled control value.
        compare(ppem, 0xB0, 0, 0x45, 0xB0, 200, 0x50, 0x58, 0xB0, 100, 0x1B, 0xB0, 150, 0x59);
    }

    private void compare(int ppem, int... program) throws IOException {
        // Only FreeType executes the suffix. SVTCA[y], DUP and two SCFS instructions set the y coordinates
        // of points 1 and 2 to the top stack value, so the rectangle's height is that value in 26.6 units.
        int[] suffix = { 0x00, 0x20, 0xB0, 1, 0x23, 0x48, 0xB0, 2, 0x23, 0x48 };
        int[] instructions = Arrays.copyOf(program, program.length + suffix.length);
        System.arraycopy(suffix, 0, instructions, program.length, suffix.length);
        byte[] file = new HintFontBuilder()
                .table("fpgm", 0xB0, 0, 0x2C, 0xB0, 1, 0x43, 0x60, 0x2D) // function 0 adds storage[1]
                .table("prep", 0xB1, 1, 5, 0x42)
                .table("cvt ", 0, 230)
                .box(0, 500, 700, instructions).build();
        TrueTypeHints hints = TrueTypeHints.open(new FontFile(new FontReader(file)).directory(0));
        HintState font = HintInterpreter.run(Kind.FPGM, hints.fontProgram().orElseThrow(),
                HintState.initial(hints.limits())).state();
        int scale = Fixed.of(ppem * 64.0 / 1000);
        HintState size = HintInterpreter.run(Kind.PREP, hints.controlValueProgram().orElseThrow(),
                font.withControlValues(hints.controlValues().orElseThrow().values(), scale)).state();
        HintProgram calculation = new HintProgram(0, HintFontBuilder.bytes(program));
        int[] stack = HintInterpreter.run(Kind.GLYPH, calculation, size).stack();

        HintedRasterizer.Result result = freeType.render(new HintedRasterizer.Request(file, 0, 0, ppem, 35),
                HintedRasterizer.Mode.GRAYSCALE);
        assertTrue(result.problem().isEmpty(), result.problem().toString());
        CoverageMask mask = result.mask();
        assertTrue(mask.width() >= 3 && mask.height() > 0);
        assertEquals(0, mask.top() + mask.height());
        // All rows except the first one are fully covered in the middle of the rectangle.
        int top = Byte.toUnsignedInt(mask.coverage()[mask.width() / 2]);
        int height = (mask.height() - 1) * 64 + Math.round(top * 64f / 255);
        assertArrayEquals(new int[] { height }, stack, HexFormat.of().formatHex(calculation.bytes()));
    }
}
