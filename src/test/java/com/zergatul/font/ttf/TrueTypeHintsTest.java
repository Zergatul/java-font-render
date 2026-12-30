package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TrueTypeHints.ControlValues;
import com.zergatul.font.ttf.TrueTypeHints.GlyphKind;
import com.zergatul.font.ttf.TrueTypeHints.GlyphProgram;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class TrueTypeHintsTest {

    @Test
    void readsLimits() throws FontFormatException {
        assertEquals(new HintLimits(2, 16, 64, 32, 8, 256, 1000), open(font()).limits());
    }

    @Test
    void readsTables() throws FontFormatException {
        byte[] file = font().table("cvt ", 0, 1, 0xFF, 0xFE).table("fpgm", 0xB0, 1, 0x2C, 0x2D).table("prep").build();
        TrueTypeHints hints = open(file);
        ControlValues values = hints.controlValues().orElseThrow();
        assertArrayEquals(new short[] { 1, -2 }, values.values());
        assertFalse(values.hasTrailingByte());
        assertProgram(file, hints.fontProgram(), 0xB0, 1, 0x2C, 0x2D);
        assertProgram(file, hints.controlValueProgram()); // exists, but has no instructions
    }

    @Test
    void missingTablesAreEmpty() throws FontFormatException {
        TrueTypeHints hints = open(font());
        assertTrue(hints.controlValues().isEmpty());
        assertTrue(hints.fontProgram().isEmpty());
        assertTrue(hints.controlValueProgram().isEmpty());
    }

    @Test
    void oddControlValueTableHasATrailingByte() throws FontFormatException {
        ControlValues values = open(font().table("cvt ", 0, 1, 2)).controlValues().orElseThrow();
        assertArrayEquals(new short[] { 1 }, values.values());
        assertTrue(values.hasTrailingByte());
    }

    @Test
    void readsOnlyTheOwnInstructionsOfGlyphs() throws FontFormatException {
        byte[] file = font() // The first one is a box without instructions.
                .box(0, 100, 100, 0x00, 0x30)
                .withoutContours(0x4F)
                .composite(1, 2, 0x01, 0x31, 0x18)
                .composite(1, 2, (int[]) null)
                .composite(1, 2)
                .glyph(new byte[0])
                .glyph(new byte[10]) // A header without contours can stand alone.
                .build();
        TrueTypeHints hints = open(file);
        assertEquals(8, hints.numGlyphs());
        assertGlyph(file, hints, 0, GlyphKind.SIMPLE);
        assertGlyph(file, hints, 1, GlyphKind.SIMPLE, 0x00, 0x30);
        assertGlyph(file, hints, 2, GlyphKind.SIMPLE, 0x4F);
        assertGlyph(file, hints, 3, GlyphKind.COMPOSITE, 0x01, 0x31, 0x18);
        assertEquals(new GlyphProgram(GlyphKind.COMPOSITE, Optional.empty()), hints.glyph(4));
        assertGlyph(file, hints, 5, GlyphKind.COMPOSITE);
        assertEquals(new GlyphProgram(GlyphKind.EMPTY, Optional.empty()), hints.glyph(6));
        assertEquals(new GlyphProgram(GlyphKind.SIMPLE, Optional.empty()), hints.glyph(7));
        assertThrows(IndexOutOfBoundsException.class, () -> hints.glyph(8));
        assertThrows(IndexOutOfBoundsException.class, () -> hints.glyph(-1));
    }

    @Test
    void skipsEveryKindOfComponent() throws FontFormatException {
        ByteBuffer glyph = ByteBuffer.allocate(100).putShort(0, (short) -1).position(10);
        // Words and a scale, bytes and two scales, words and a matrix. Only the first one declares instructions.
        for (int[] component : new int[][] {
                { 0x0129 | 0x02, 0, 0, 0, 0 }, { 0x0062, 0, 0, 0, 0 }, { 0x0083, 0, 0, 0, 0, 0, 0, 0 },
                { 1, 0x4F00 } }) {
            for (int value : component) {
                glyph.putShort((short) value);
            }
        }
        byte[] file = font().glyph(Arrays.copyOf(glyph.array(), glyph.position())).build();
        assertGlyph(file, open(file), 1, GlyphKind.COMPOSITE, 0x4F);
    }

    @Test
    void malformedGlyphsDoNotAffectOthers() throws FontFormatException {
        byte[] file = font()
                .glyph(new byte[] { 0, 1, 0, 0 }) // ends within the header
                .glyph(shorts(1, 0, 0, 0, 0, 3)) // ends before the length
                .glyph(shorts(1, 0, 0, 0, 0, 3, 5, 0x4F4F)) // ends within the instructions
                .glyph(shorts(0x7FFF, 0, 0, 0, 0, 3, 0))
                .glyph(shorts(-1, 0, 0, 0, 0, 0x0022, 0, 0)) // another component is missing
                .glyph(shorts(-1, 0, 0, 0, 0, 0x0102, 0, 0)) // the instructions are missing
                .glyph(shorts(-1, 0, 0, 0, 0, 0x004A, 0, 0, 0, 0)) // conflicting scales
                .glyph(shorts(0, 0, 0, 0, 0, 1)) // has no contours, but too many instructions
                .box(0, 100, 100, 0x4F)
                .build();
        TrueTypeHints hints = open(file);
        for (int glyphId = 1; glyphId < 9; glyphId++) {
            int malformed = glyphId;
            String message = assertThrows(FontFormatException.class, () -> hints.glyph(malformed)).getMessage();
            assertTrue(message.startsWith("glyph " + malformed + ", offset"), message);
        }
        assertGlyph(file, hints, 9, GlyphKind.SIMPLE, 0x4F);
    }

    @Test
    void instructionsDoNotDependOnThePoints() throws FontFormatException {
        byte[] file = font().glyph(shorts(1, 0, 0, 0, 0, 500, 2, 0x0030)).build(); // 501 points are missing
        assertThrows(FontFormatException.class, () -> new FontFile(new FontReader(file)).face(0).outline(1));
        assertGlyph(file, open(file), 1, GlyphKind.SIMPLE, 0x00, 0x30);
    }

    @Test
    void malformedTablesDoNotAffectOthers() throws FontFormatException {
        HintFontBuilder font = font().table("maxp", 0, 1, 0, 0, 0, 1).table("cvt ", 0, 1).table("fpgm", 0x4F);
        byte[] file = font.build();
        int record = 12;
        while (!new String(file, record, 4, StandardCharsets.US_ASCII).equals("fpgm")) {
            record += 16;
        }
        ByteBuffer.wrap(file).putInt(record + 12, file.length);
        TrueTypeHints hints = open(file);
        assertThrows(FontFormatException.class, hints::limits);
        assertThrows(FontFormatException.class, hints::numGlyphs);
        assertThrows(FontFormatException.class, hints::fontProgram);
        assertEquals(1, hints.controlValues().orElseThrow().values().length);
    }

    @Test
    void shortProfileHasNoLimits() {
        FontReader maxp = new FontReader(new byte[] { 0, 0, 0x50, 0, 0, 1 });
        assertEquals("font file, offset 0: version 0.5 does not have limits for instructions",
                assertThrows(FontFormatException.class, () -> HintLimits.read(maxp)).getMessage());
        assertThrows(FontFormatException.class, () -> HintLimits.read(new FontReader(new byte[] { 0, 1, 0, 0 })));
    }

    @Test
    void cffOutlinesHaveNoInstructions() {
        byte[] file = ByteBuffer.allocate(12).putInt(0x4F54544F).array();
        String message = assertThrows(FontFormatException.class, () -> open(file)).getMessage();
        assertEquals("The font has CFF outlines, which do not use TrueType instructions", message);
    }

    /** Creates a font with a single glyph, which has no instructions. */
    private static HintFontBuilder font() {
        return new HintFontBuilder().box(0, 500, 500);
    }

    private static TrueTypeHints open(HintFontBuilder font) throws FontFormatException {
        return open(font.build());
    }

    private static TrueTypeHints open(byte[] file) throws FontFormatException {
        return TrueTypeHints.open(new FontFile(new FontReader(file)).directory(0));
    }

    private static void assertGlyph(byte[] file, TrueTypeHints hints, int glyphId, GlyphKind kind, int... program)
            throws FontFormatException {
        GlyphProgram glyph = hints.glyph(glyphId);
        assertEquals(kind, glyph.kind());
        assertProgram(file, glyph.program(), program);
    }

    private static void assertProgram(byte[] file, Optional<HintProgram> actual, int... expected) {
        byte[] bytes = HintFontBuilder.bytes(expected);
        assertArrayEquals(bytes, actual.orElseThrow().bytes());
        int offset = (int) actual.get().fileOffset();
        assertArrayEquals(bytes, Arrays.copyOfRange(file, offset, offset + bytes.length));
    }

    private static byte[] shorts(int... values) {
        ByteBuffer buffer = ByteBuffer.allocate(2 * values.length);
        for (int value : values) {
            buffer.putShort((short) value);
        }
        return buffer.array();
    }
}
