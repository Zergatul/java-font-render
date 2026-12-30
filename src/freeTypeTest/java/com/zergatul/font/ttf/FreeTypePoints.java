package com.zergatul.font.ttf;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.freetype.FT_Face;
import org.lwjgl.util.freetype.FT_Outline;
import org.lwjgl.util.freetype.FT_Vector;

import java.io.IOException;
import java.nio.ByteBuffer;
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
     */
    record Outline(int[] coordinates, byte[] touched, boolean[] onCurve) {}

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
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer pointer = stack.mallocPointer(1);
            check(FT_New_Memory_Face(library, file, 0, pointer));
            FT_Face face = FT_Face.create(pointer.get(0));
            try {
                check(FT_Set_Pixel_Sizes(face, 0, pixelsPerEm));
                int flags = FT_LOAD_NO_BITMAP | FT_LOAD_NO_AUTOHINT | FT_LOAD_PEDANTIC | FT_RENDER_MODE_MONO << 16;
                return FT_Load_Glyph(face, glyphId, flags) == 0
                        ? Optional.of(copy(face.glyph().outline())) : Optional.empty();
            } finally {
                FT_Done_Face(face);
            }
        }
    }

    private static Outline copy(FT_Outline outline) {
        int count = Short.toUnsignedInt(outline.n_points());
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
        return new Outline(coordinates, touched, onCurve);
    }

    @Override
    public void close() {
        FT_Done_FreeType(library);
        MemoryUtil.memFree(file);
    }

    private static void check(int error) throws IOException {
        if (error != 0) {
            throw new IOException(String.format("FreeType error 0x%02X", error));
        }
    }
}
