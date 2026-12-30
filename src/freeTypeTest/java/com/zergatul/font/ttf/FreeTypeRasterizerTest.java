package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintedRasterizer.Mode;
import com.zergatul.font.ttf.HintedRasterizer.Request;
import com.zergatul.font.ttf.HintedRasterizer.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/** Smoke tests of the native library with generated fonts, which do not depend on installed ones. */
class FreeTypeRasterizerTest {

    private static final int PIXELS_PER_EM = 10;

    /** Rounds the height of a box with four points to whole pixels: SVTCA[0], MDAP[1] for point 2 and IUP[0]. */
    private static final int[] ROUND_HEIGHT = { 0x00, 0xB0, 2, 0x2F, 0x30 };

    private final HintedRasterizer freeType = HintedRasterizer.find().orElseThrow();

    @ParameterizedTest
    @ValueSource(ints = { 35, 40 })
    void executesTheInstructionsOfTheGlyph(int interpreter) throws IOException {
        // At 10 pixels per em, both boxes are 5.6 pixels high and start 1 pixel to the right of the origin.
        byte[] file = new HintFontBuilder().box(100, 300, 560).box(100, 300, 560, ROUND_HEIGHT).build();
        for (Mode mode : Mode.values()) {
            Result result = render(file, 1, interpreter, mode);
            assertEquals(1, result.mask().left());
            assertEquals(-6, result.mask().top());
            assertEquals(3, result.mask().width());
            assertEquals(6, result.mask().height());
            assertEquals(6, result.advance());
            assertTrue(result.problem().isEmpty());
            assertTrue(result.renderer().matches("FreeType 2\\.\\d+\\.\\d+, interpreter " + interpreter),
                    result.renderer());
        }
        assertEquals(255, topCoverage(render(file, 1, interpreter, Mode.GRAYSCALE)));
        assertEquals(153, topCoverage(render(file, 1, interpreter, Mode.UNHINTED)), 1);
        assertEquals(153, topCoverage(render(file, 0, interpreter, Mode.GRAYSCALE)), 1); // has no instructions
    }

    @Test
    void unhintedGlyphMatchesTheLibrary() throws IOException {
        byte[] file = new HintFontBuilder().box(-130, 470, 730, ROUND_HEIGHT).build();
        Result actual = render(file, 0, 40, Mode.UNHINTED);
        FontFace face = new FontFile(new FontReader(file)).face(0);
        CoverageMask expected = new ReferenceSupersamplingRasterizer(64).rasterize(face.outline(0), 0.01, 0, 0);
        assertEquals(expected.left(), actual.mask().left());
        assertEquals(expected.top(), actual.mask().top());
        assertEquals(expected.width(), actual.mask().width());
        assertEquals(expected.height(), actual.mask().height());
        for (int i = 0; i < expected.coverage().length; i++) {
            // FreeType rounds the points to 1/64 of a pixel.
            assertEquals(expected.coverage()[i] & 0xFF, actual.mask().coverage()[i] & 0xFF, 8);
        }
    }

    @Test
    void monochromeHasOnlyTwoLevels() throws IOException {
        // Wider than one byte of the bitmap.
        byte[] file = new HintFontBuilder().box(100, 1900, 560, ROUND_HEIGHT).build();
        CoverageMask mask = render(file, 0, 40, Mode.MONOCHROME).mask();
        assertEquals(19, mask.width());
        assertEquals(6, mask.height());
        byte[] expected = new byte[19 * 6];
        Arrays.fill(expected, (byte) 255);
        assertArrayEquals(expected, mask.coverage());
    }

    @Test
    void opensTheRequestedFace() throws IOException {
        byte[] collection = new HintFontBuilder().box(0, 300, 500).buildCollection(2);
        assertEquals(5, freeType.render(new Request(collection, 1, 0, 10, 40), Mode.GRAYSCALE).mask().height());
        assertThrows(IOException.class,
                () -> freeType.render(new Request(collection, 2, 0, 10, 40), Mode.GRAYSCALE));
    }

    @Test
    void glyphsWithoutContoursAreEmpty() throws IOException {
        Result result = render(new HintFontBuilder().glyph(new byte[0]).build(), 0, 40, Mode.GRAYSCALE);
        assertTrue(result.mask().isEmpty());
        assertEquals(6, result.advance());
    }

    @ParameterizedTest
    @ValueSource(ints = { 35, 40 })
    void reportsErrorsInInstructions(int interpreter) throws IOException {
        byte[] file = new HintFontBuilder().box(100, 300, 560, 0x21).build(); // POP without a value
        for (Mode mode : Mode.values()) {
            Result result = render(file, 0, interpreter, mode);
            assertFalse(result.mask().isEmpty());
            assertEquals(mode != Mode.UNHINTED, result.problem().isPresent(), mode.name());
        }
    }

    @Test
    void reportsUnreadableFontsAndGlyphs() {
        IOException e = assertThrows(IOException.class, () -> render(new byte[100], 0, 40, Mode.GRAYSCALE));
        assertTrue(e.getMessage().startsWith("FreeType cannot open the font: "), e.getMessage());
        byte[] file = new HintFontBuilder().box(100, 300, 560).build();
        assertThrows(IOException.class, () -> render(file, 7, 40, Mode.GRAYSCALE));
        assertThrows(IOException.class, () -> render(file, 0, 1, Mode.GRAYSCALE)); // There is no such interpreter.
    }

    @Test
    void failuresAndResultsReleaseTheirMemory() {
        byte[] file = Arrays.copyOf(new HintFontBuilder().box(100, 300, 560).build(), 16 << 20);
        for (int i = 0; i < 1000; i++) { // 16 GiB in total
            int glyphId = i % 2;
            try {
                render(file, glyphId, 40, Mode.GRAYSCALE);
                assertEquals(0, glyphId);
            } catch (IOException e) {
                assertEquals(1, glyphId);
            }
        }
    }

    private Result render(byte[] file, int glyphId, int interpreter, Mode mode) throws IOException {
        return freeType.render(new Request(file, 0, glyphId, PIXELS_PER_EM, interpreter), mode);
    }

    private static int topCoverage(Result result) {
        return Byte.toUnsignedInt(result.mask().coverage()[1]);
    }
}
