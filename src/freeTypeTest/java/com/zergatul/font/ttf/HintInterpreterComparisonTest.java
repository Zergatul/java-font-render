package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintInterpreter.Kind;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

/** Uses the top edge of a rectangle to read the result of a program back from FreeType. */
class HintInterpreterComparisonTest {

    /**
     * Only FreeType executes this. It sets the y coordinates of points 1 and 2 to the top stack value, so the height of
     * the rectangle is that value in 26.6 units.
     */
    private static final String SET_HEIGHT = "SVTCA DUP PUSHB 1 SWAP SCFS PUSHB 2 SWAP SCFS";

    private final HintedRasterizer freeType = HintedRasterizer.find().orElseThrow();

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 3 })
    void checksWhichInstructionControlsAGlyphCanUse(int selector) throws IOException {
        String program = "PUSHB " + (1 << (selector - 1)) + " " + selector + " INSTCTRL";
        byte[] file = font("", program);
        HintState size = prepare(file).atSize(16);
        var request = new HintedRasterizer.Request(file, 0, 0, 16, 35);
        var result = freeType.render(request, HintedRasterizer.Mode.MONOCHROME);
        assertEquals(selector != 3, result.problem().isPresent());
        if (result.problem().isPresent()) {
            assertThrows(FontFormatException.class,
                    () -> HintInterpreter.run(Kind.GLYPH, HintAssembler.program(program), size));
        } else {
            HintInterpreter.run(Kind.GLYPH, HintAssembler.program(program), size);
        }
    }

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

    @ParameterizedTest
    @ValueSource(ints = { 11, 16, 37 })
    void comparesGraphicsState(int ppem) throws IOException {
        for (String mode : new String[] { "RTG", "RTHG", "RTDG", "RUTG", "RDTG", "ROFF", "PUSHB 121 SROUND",
                "PUSHB 163 SROUND", "PUSHB 113 S45ROUND", "PUSHB 27 S45ROUND" }) {
            for (int value : new int[] { 0, 23, 48, 95, -1, -31, -32, -100 }) {
                compare(ppem, mode + " PUSHW " + value + " ROUND PUSHW 500 ADD");
            }
            compare(ppem, mode + " PUSHW -90 ODD PUSHB 40 EVEN PUSHB 2 ADD ADD PUSHB 50 ADD");
        }
        // The vectors are about (-9814, 13119) and (7327, 14654).
        compare(ppem, "PUSHW -300 401 SPVFS GPV POP NEG PUSHW 9000 SUB");
        compare(ppem, "PUSHW -300 401 SPVFS GPV SWAP POP PUSHW 13000 SUB");
        compare(ppem, "PUSHB 1 2 SFVFS PUSHB 0 0 SFVFS GFV POP PUSHW 7000 SUB");
        compare(ppem, "PUSHB 1 2 SPVFS SFVTPV GFV SWAP POP PUSHW 14000 SUB");
        compare(ppem, "MPPEM MPS ADD PUSHB 60 ADD");
        // Pairs of an exception and the index of the control value
        for (int base : new int[] { 2, 8, 9, 30 }) {
            compare(ppem, "NPUSHB 45 0 135 0 122 0 31 0 88 0 5 PUSHB " + base + " SDB DELTAC1 PUSHB 0 RCVT");
            compare(ppem, "PUSHB 57 0 196 0 127 0 3 PUSHB 2 SDS DELTAC2 PUSHB 0 RCVT");
        }
    }

    /** The values that the prep of the font below leaves for glyphs are different from the defaults. */
    @ParameterizedTest
    @ValueSource(ints = { 11, 16, 37 })
    void comparesStateAfterPrep(int ppem) throws IOException {
        String changes = "SVTCA RTHG PUSHB 5 SDB PUSHB 1 SDS ";
        for (String prep : new String[] { changes, changes + "PUSHB 2 2 INSTCTRL ", changes + "PUSHB 4 3 INSTCTRL " }) {
            compare(ppem, prep, "PUSHB 200 ROUND");
            compare(ppem, prep, "GPV PUSHB 2 MUL ADD PUSHB 16 MUL"); // 4096 for the x axis and 128 for the y axis
            compare(ppem, prep, "GFV PUSHB 2 MUL ADD PUSHB 16 MUL");
            // The control value depends on the delta base and shift for every size from 9 to 24.
            compare(ppem, prep, "NPUSHB 31 0 47 0 63 0 79 0 4 DELTAC1 NPUSHB 111 0 127 0 143 0 175 0 4 DELTAC1 "
                    + "PUSHB 0 RCVT PUSHB 150 ADD");
        }
    }

    /** Whole pixels of a monochrome glyph, which is the target of the interpreter. */
    @ParameterizedTest
    @ValueSource(ints = { 11, 16, 37 })
    void comparesMonochromeInformation(int ppem) throws IOException {
        for (int selector : new int[] { 1, 0x1FFF, 0x1FFE, 32 }) {
            compare(ppem, "", "PUSHW " + selector + " GETINFO PUSHB 9 ADD PUSHW 4096 MUL",
                    HintedRasterizer.Mode.MONOCHROME);
        }
        compare(ppem, "", "MPS PUSHW 4096 MUL", HintedRasterizer.Mode.MONOCHROME);
        compare(ppem, "", "x91 PUSHW 4096 MUL", HintedRasterizer.Mode.MONOCHROME); // IDEF, and not GETVARIATION
        compare(ppem, "PUSHB 145 IDEF PUSHB 7 ENDF ", "x91 PUSHW 4096 MUL", HintedRasterizer.Mode.MONOCHROME);
    }

    @ParameterizedTest
    @ValueSource(ints = { 11, 16, 37 })
    void prepDisablesGlyphs(int ppem) throws IOException {
        byte[] file = font("PUSHB 1 1 INSTCTRL", "PUSHB 100 " + SET_HEIGHT);
        assertTrue(prepare(file).atSize(ppem).skipsGlyphs());
        // FreeType does not change the outline then.
        HintedRasterizer.Request request = new HintedRasterizer.Request(file, 0, 0, ppem, 35);
        assertArrayEquals(freeType.render(request, HintedRasterizer.Mode.UNHINTED).mask().coverage(),
                freeType.render(request, HintedRasterizer.Mode.GRAYSCALE).mask().coverage());
    }

    private void compare(int ppem, int... program) throws IOException {
        StringBuilder text = new StringBuilder();
        for (int value : program) {
            text.append(String.format("x%02X ", value));
        }
        compare(ppem, text.toString());
    }

    private void compare(int ppem, String program) throws IOException {
        compare(ppem, "", program);
    }

    private void compare(int ppem, String prep, String program) throws IOException {
        compare(ppem, prep, program, HintedRasterizer.Mode.GRAYSCALE);
    }

    private void compare(int ppem, String prep, String program, HintedRasterizer.Mode mode) throws IOException {
        byte[] file = font(prep, program + " " + SET_HEIGHT);
        HintState size = prepare(file).atSize(ppem);
        int[] stack = HintInterpreter.run(Kind.GLYPH, HintAssembler.program(program), size).stack();

        HintedRasterizer.Result result = freeType.render(new HintedRasterizer.Request(file, 0, 0, ppem, 35), mode);
        assertTrue(result.problem().isEmpty(), result.problem().toString());
        CoverageMask mask = result.mask();
        assertTrue(mask.width() >= 3 && mask.height() > 0);
        assertEquals(0, mask.top() + mask.height());
        // All rows except the first one are fully covered in the middle of the rectangle.
        int top = Byte.toUnsignedInt(mask.coverage()[mask.width() / 2]);
        int height = (mask.height() - 1) * 64 + Math.round(top * 64f / 255);
        assertArrayEquals(new int[] { height }, stack, prep + program);
    }

    private static byte[] font(String prep, String program) {
        return new HintFontBuilder()
                .table("fpgm", HintAssembler.bytes(
                        "PUSHB 0 FDEF PUSHB 1 RS ADD ENDF PUSHB 145 IDEF PUSHB 5 ENDF")) // function 0 adds storage[1]
                .table("prep", HintAssembler.bytes("PUSHB 1 5 WS " + prep))
                .table("cvt ", 0, 230)
                .box(0, 500, 700, HintAssembler.bytes(program)).build();
    }

    private static HintFont prepare(byte[] file) throws FontFormatException {
        return HintFont.prepare(TrueTypeHints.open(new FontFile(new FontReader(file)).directory(0)));
    }
}
