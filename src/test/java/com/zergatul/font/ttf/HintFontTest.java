package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintInterpreter.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/** Prepares fonts with 1000 units per em, see {@link HintAssembler} for the notation of programs. */
class HintFontTest {

    @Test
    void preparesSizes() throws FontFormatException {
        HintFont font = prepare(font("PUSHB 0 FDEF PUSHB 0 RCVT ADD ENDF", "PUSHB 0 0 CALL PUSHB 3 SWAP WS")
                .table("cvt ", 0, 100, 0xFF, 0x9C, 7)); // 100, -100 and a byte that is not a part of a value
        HintState size = font.atSize(16);
        assertEquals(16, size.pixelsPerEm);
        assertEquals(67109, size.scale); // 1024 / 1000 as 16.16
        assertArrayEquals(new int[] { 102, -102 }, size.controlValues);
        assertEquals(102, size.storage[3]);
        assertArrayEquals(new int[] { 107 }, glyph(size, "PUSHB 5 0 CALL"));

        // Sizes are independent, in any order.
        assertEquals(64, font.atSize(10).storage[3]);
        assertArrayEquals(size.storage, font.atSize(16).storage);
    }

    @Test
    void runsFontProgramOnce() throws FontFormatException {
        // prep would see the storage area and the changed function of an earlier size.
        HintFont font = prepare(font("PUSHB 0 FDEF PUSHB 1 ENDF PUSHB 0 9 WS SVTCA",
                "PUSHB 1 PUSHB 0 RS WS PUSHB 0 CALL PUSHB 2 SWAP WS PUSHB 0 7 WS PUSHB 0 FDEF PUSHB 2 ENDF"));
        for (int ppem : new int[] { 10, 20, 10 }) {
            HintState size = font.atSize(ppem);
            assertArrayEquals(new int[] { 7, 0, 1 }, new int[] { size.storage[0], size.storage[1], size.storage[2] });
            assertArrayEquals(new int[] { 2 }, glyph(size, "PUSHB 0 CALL"));
        }
    }

    @Test
    void programsAreOptional() throws FontFormatException {
        HintState size = prepare(new HintFontBuilder().box(0, 100, 100)).atSize(12);
        assertEquals(0, size.functionCount);
        assertEquals(0, size.controlValues.length);
        assertEquals(12, size.pixelsPerEm);
        assertFalse(size.skipsGlyphs());
        assertArrayEquals(new int[] { 12, 64 }, glyph(size, "MPPEM PUSHB 32 ROUND"));
        // Control values are also scaled without prep.
        size = prepare(new HintFontBuilder().box(0, 100, 100).table("cvt ", 0, 100)).atSize(100);
        assertArrayEquals(new int[] { 640 }, size.controlValues);
    }

    @Test
    void usesDefaultCutInAndDeltasWithoutEitherSetupProgram() throws FontFormatException {
        HintState size = prepare(new HintFontBuilder().box(0, 100, 100).table("cvt ", 0, 100)).atSize(10);
        // The default cut-in accepts 64 at a distance of 54. At 10 ppem, 0x18 adds one eighth of a pixel.
        HintProgram program = HintAssembler.program("PUSHB 0 0 MIAP[1] PUSHB 24 0 1 DELTAP1");
        HintZone points = HintInterpreter.runGlyph(program, size, HintZone.of(10, 0)).points();
        assertArrayEquals(new int[] { 72, 0 }, points.current());
    }

    @Test
    void failureOfFontProgramAffectsAllSizes() {
        HintFontBuilder builder = font("PUSHB 1 POP POP", "");
        String message = assertThrows(FontFormatException.class, () -> prepare(builder)).getMessage();
        assertEquals("fpgm, byte 3 (POP): there are too few elements on the stack", message);
    }

    @Test
    void failureOfPrepAffectsOneSize() throws FontFormatException {
        HintFont font = prepare(font("", "PUSHB 0 9 WS MPPEM PUSHB 12 EQ IF MIRP EIF"));
        for (int i = 0; i < 2; i++) {
            String message = assertThrows(FontFormatException.class, () -> font.atSize(12)).getMessage();
            assertEquals("prep, byte 9 (MIRP[00000]): the instruction is not supported", message);
            assertEquals(9, font.atSize(13).storage[0]);
        }
    }

    /** Several fonts align heights like this: the third point follows the rounded positions of the first two. */
    @Test
    void prepCanCalculateWithTemporaryPoints() throws FontFormatException {
        HintFont font = prepare(font("", """
                PUSHB 0 SZPS SVTCA[0] PUSHB 2 2 MIAP[0] PUSHB 0 0 MIAP[1] PUSHB 1 1 MIAP[1]
                PUSHB 0 SRP1 PUSHB 1 SRP2 PUSHB 2 IP PUSHB 2 2 GC[0] WCVTP""")
                .table("cvt ", 0, 0, 2, 188, 1, 244)); // 0, 700 and 500
        for (int ppem : new int[] { 16, 10, 16 }) {
            HintState size = font.atSize(ppem);
            // At 16, 717 is rounded to 704, so 512 becomes 512 * 704 / 717. At 10, all are whole pixels.
            assertArrayEquals(ppem == 16 ? new int[] { 0, 717, 503 } : new int[] { 0, 448, 320 }, size.controlValues);
            assertEquals(ppem == 16 ? 704 : 448, size.twilight.currentY[1]);
            assertEquals(ppem == 16 ? 717 : 448, size.twilight.originalY[1]);
        }
    }

    @Test
    void prepSelectsSizesWithHints() throws FontFormatException {
        HintFont font = prepare(font("", "MPPEM PUSHB 50 GT IF PUSHB 1 1 INSTCTRL EIF"));
        assertFalse(font.atSize(50).skipsGlyphs());
        assertTrue(font.atSize(51).skipsGlyphs());
        assertFalse(font.atSize(50).skipsGlyphs());
    }

    @Test
    void rejectsOversizedControlTableDuringPreparation() throws FontFormatException {
        HintFontBuilder builder = new HintFontBuilder().box(0, 100, 100);
        builder.tables.put("cvt ", new byte[2 * (HintState.MAX_CONTROL_VALUES + 1)]);
        TrueTypeHints hints = TrueTypeHints.open(new FontFile(new FontReader(builder.build())).directory(0));
        assertThrows(FontFormatException.class, () -> HintFont.prepare(hints));
        assertEquals(65537, hints.controlValues().orElseThrow().values().length); // still available for inspection
    }

    @Test
    void rejectsMissingTables() {
        for (String tag : new String[] { "maxp", "head" }) {
            HintFontBuilder builder = font("", "").table(tag);
            assertThrows(FontFormatException.class, () -> prepare(builder), tag);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, -1, HintFont.MAX_PIXELS_PER_EM + 1 })
    void rejectsSizesOutOfRange(int ppem) throws FontFormatException {
        HintFont font = prepare(font("", ""));
        assertThrows(IllegalArgumentException.class, () -> font.atSize(ppem));
    }

    @Test
    void scaleOfTheLargestSizeFits() throws FontFormatException {
        byte[] head = new byte[54];
        HintFontBuilder builder = font("", "").table("cvt ", 0, 1);
        builder.build(); // adds head
        System.arraycopy(builder.tables.get("head"), 0, head, 0, head.length);
        head[18] = 0;
        head[19] = 16; // the smallest number of units per em
        builder.tables.put("head", head);
        HintState size = prepare(builder).atSize(HintFont.MAX_PIXELS_PER_EM);
        assertEquals(HintFont.MAX_PIXELS_PER_EM * 4 * Fixed.ONE, size.scale);
        assertArrayEquals(new int[] { HintFont.MAX_PIXELS_PER_EM * 4 }, size.controlValues);
    }

    private static HintFontBuilder font(String fpgm, String prep) {
        return new HintFontBuilder().box(0, 100, 100)
                .table("fpgm", HintAssembler.bytes(fpgm)).table("prep", HintAssembler.bytes(prep));
    }

    private static HintFont prepare(HintFontBuilder builder) throws FontFormatException {
        return HintFont.prepare(TrueTypeHints.open(new FontFile(new FontReader(builder.build())).directory(0)));
    }

    private static int[] glyph(HintState size, String program) throws FontFormatException {
        return HintInterpreter.run(Kind.GLYPH, HintAssembler.program(program), size).stack();
    }
}
