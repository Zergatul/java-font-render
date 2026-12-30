package com.zergatul.font.ttf;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.freetype.FT_Face;
import org.lwjgl.util.freetype.FT_GlyphSlot;
import org.lwjgl.util.freetype.FT_Outline;
import org.lwjgl.util.freetype.FT_Vector;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Optional;

import static org.lwjgl.util.freetype.FreeType.*;

/**
 * Loads hinted outlines with version 35 of the interpreter in FreeType for monochrome glyphs, and reports all errors in
 * their programs. Every glyph uses its own face, because programs can change the twilight zone for the next one.
 */
final class FreeTypePoints implements AutoCloseable {

    /**
     * Hinted points without the phantom points.
     *
     * @param coordinates x and y of each point in turn as 26.6 numbers, relative to the first phantom point
     * @param touched     flags of {@link HintZone}
     * @param onCurve     false for control points
     * @param contourEnds last point of each contour
     * @param advance     distance between the first two phantom points, rounded to whole pixels, as a 26.6 number
     */
    record Outline(int[] coordinates, byte[] touched, boolean[] onCurve, int[] contourEnds, int advance) {}

    private final long library;
    private final ByteBuffer file;

    FreeTypePoints(byte[] file) throws IOException {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer pointer = stack.mallocPointer(1);
            check(FT_Init_FreeType(pointer));
            this.library = pointer.get(0);
            try {
                check(FT_Property_Set(library, "truetype", "interpreter-version", stack.malloc(4).putInt(0, 35)));
                this.file = MemoryUtil.memAlloc(file.length);
            } catch (IOException | RuntimeException | Error e) {
                FT_Done_FreeType(library);
                throw e;
            }
        }
        this.file.put(file).flip();
    }

    /** Returns nothing if {@code fpgm}, {@code prep} or the program of the glyph fails. */
    Optional<Outline> load(int glyphId, int pixelsPerEm) throws IOException {
        return load(0, glyphId, pixelsPerEm);
    }

    Optional<Outline> load(int faceIndex, int glyphId, int pixelsPerEm) throws IOException {
        return load(faceIndex, glyphId, pixelsPerEm, (_, slot) -> copy(slot));
    }

    /** Uses a hinted glyph before it is released. */
    interface Reader<T> {
        T read(long library, FT_GlyphSlot slot) throws IOException;
    }

    /** Returns what the reader returns, or nothing in the same cases as above. */
    <T> Optional<T> load(int faceIndex, int glyphId, int pixelsPerEm, Reader<T> reader) throws IOException {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer pointer = stack.mallocPointer(1);
            check(FT_New_Memory_Face(library, file, faceIndex, pointer));
            FT_Face face = FT_Face.create(pointer.get(0));
            try {
                check(FT_Set_Pixel_Sizes(face, 0, pixelsPerEm));
                // FT_LOAD_COMPUTE_METRICS ignores the advance widths in hdmx.
                int flags = FT_LOAD_NO_BITMAP | FT_LOAD_NO_AUTOHINT | FT_LOAD_PEDANTIC | FT_LOAD_COMPUTE_METRICS
                        | FT_RENDER_MODE_MONO << 16;
                return FT_Load_Glyph(face, glyphId, flags) == 0
                        ? Optional.of(reader.read(library, face.glyph())) : Optional.empty();
            } finally {
                FT_Done_Face(face);
            }
        }
    }

    /** Renders any outline without drop-out control, see {@link FreeTypeBitmaps}. The font is not used. */
    CoverageMask render(HintedGlyph glyph, boolean highPrecision) throws IOException {
        return FreeTypeBitmaps.render(library, glyph, highPrecision);
    }

    /** Renders any outline with the drop-out control of its contours. The font is not used. */
    CoverageMask renderWithDropOutControl(HintedGlyph glyph, boolean highPrecision) throws IOException {
        return FreeTypeBitmaps.render(library, glyph, highPrecision, true);
    }

    private static Outline copy(FT_GlyphSlot slot) {
        FT_Outline outline = slot.outline();
        int advance = (int) slot.advance().x();
        int count = Short.toUnsignedInt(outline.n_points());
        if (count == 0) { // Then there may be no arrays.
            return new Outline(new int[0], new byte[0], new boolean[0], new int[0], advance);
        }
        int[] coordinates = new int[2 * count];
        byte[] touched = new byte[count];
        boolean[] onCurve = new boolean[count];
        FT_Vector.Buffer points = outline.points();
        ByteBuffer tags = outline.tags();
        for (int i = 0; i < count; i++) {
            coordinates[2 * i] = (int) points.get(i).x();
            coordinates[2 * i + 1] = (int) points.get(i).y();
            touched[i] = (byte) (tags.get(i) >> 3 & 3); // FT_CURVE_TAG_TOUCH_X and FT_CURVE_TAG_TOUCH_Y
            onCurve[i] = (tags.get(i) & FT_CURVE_TAG_ON) != 0;
        }
        int[] contourEnds = new int[Short.toUnsignedInt(outline.n_contours())];
        Arrays.setAll(contourEnds, i -> Short.toUnsignedInt(outline.contours().get(i)));
        return new Outline(coordinates, touched, onCurve, contourEnds, advance);
    }

    @Override
    public void close() {
        FT_Done_FreeType(library);
        MemoryUtil.memFree(file);
    }

    static void check(int error) throws IOException {
        if (error != 0) {
            throw new IOException(String.format("FreeType error 0x%02X", error));
        }
    }
}
