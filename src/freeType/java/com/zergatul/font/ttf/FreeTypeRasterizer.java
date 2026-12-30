package com.zergatul.font.ttf;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.freetype.FT_BBox;
import org.lwjgl.util.freetype.FT_Bitmap;
import org.lwjgl.util.freetype.FT_Face;
import org.lwjgl.util.freetype.FT_GlyphSlot;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.Optional;

import static org.lwjgl.util.freetype.FreeType.*;

/**
 * Renders glyphs with FreeType. Every call uses its own library and face, so nothing that a program changes can affect
 * the next result.
 *
 * <p>Only the instructions of the font are used, never the automatic hinter or embedded bitmaps.
 */
final class FreeTypeRasterizer implements HintedRasterizer {

    /** Largest number of pixels, as for {@link GlyphRender}. */
    private static final long MAX_PIXELS = 1 << 24;

    @Override
    public Result render(Request request, Mode mode) throws IOException {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer pointer = stack.mallocPointer(1);
            check("start", FT_Init_FreeType(pointer));
            long library = pointer.get(0);
            // FreeType reads the font from this memory until the face is closed.
            ByteBuffer file = null;
            FT_Face face = null;
            try {
                check("select the interpreter", FT_Property_Set(library, "truetype", "interpreter-version",
                        stack.malloc(4).putInt(0, request.interpreterVersion())));
                file = MemoryUtil.memAlloc(request.file().length);
                file.put(request.file()).flip();
                check("open the font", FT_New_Memory_Face(library, file, request.faceIndex(), pointer));
                face = FT_Face.create(pointer.get(0));
                check("select the size", FT_Set_Pixel_Sizes(face, 0, request.pixelsPerEm()));
                int renderMode = mode == Mode.MONOCHROME ? FT_RENDER_MODE_MONO : FT_RENDER_MODE_NORMAL;
                // The last part selects FT_LOAD_TARGET_MONO or FT_LOAD_TARGET_NORMAL.
                int flags = FT_LOAD_NO_BITMAP | (mode == Mode.UNHINTED ? FT_LOAD_NO_HINTING : FT_LOAD_NO_AUTOHINT)
                        | renderMode << 16;
                check("load the glyph", FT_Load_Glyph(face, request.glyphId(), flags));
                CoverageMask mask = render(stack, face, renderMode);
                double advance = face.glyph().advance().x() / 64.0;
                Optional<String> problem = mode == Mode.UNHINTED ? Optional.empty()
                        : checkInstructions(library, file, pointer, request, flags);
                return new Result(mask, advance, describe(stack, library), problem);
            } finally {
                if (face != null) {
                    FT_Done_Face(face);
                }
                FT_Done_FreeType(library);
                MemoryUtil.memFree(file); // accepts null
            }
        }
    }

    // FreeType 2.14 keeps the first load's pedantic setting for subsequent glyphs at this size.
    // Check a fresh face over the same bytes so that an ignored error is actually reported.
    private static Optional<String> checkInstructions(
            long library, ByteBuffer file, PointerBuffer pointer, Request request, int flags) throws IOException {
        check("open the font for validation", FT_New_Memory_Face(library, file, request.faceIndex(), pointer));
        FT_Face face = FT_Face.create(pointer.get(0));
        try {
            check("select the size", FT_Set_Pixel_Sizes(face, 0, request.pixelsPerEm()));
            int error = FT_Load_Glyph(face, request.glyphId(), flags | FT_LOAD_PEDANTIC);
            return error == 0 ? Optional.empty() : Optional.of(message(error));
        } finally {
            FT_Done_Face(face);
        }
    }

    private static CoverageMask render(MemoryStack stack, FT_Face face, int renderMode) throws IOException {
        FT_GlyphSlot slot = face.glyph();
        if (slot == null || slot.format() != FT_GLYPH_FORMAT_OUTLINE) {
            throw new IOException("FreeType has no outline for this glyph");
        }
        FT_BBox box = FT_BBox.malloc(stack);
        FT_Outline_Get_CBox(slot.outline(), box); // in 1/64 of a pixel
        if (((box.xMax() - box.xMin()) / 64 + 2) * ((box.yMax() - box.yMin()) / 64 + 2) > MAX_PIXELS) {
            throw new IOException("The hinted glyph covers too many pixels");
        }
        check("render the glyph", FT_Render_Glyph(slot, renderMode));
        return copy(slot);
    }

    private static CoverageMask copy(FT_GlyphSlot slot) throws IOException {
        FT_Bitmap bitmap = slot.bitmap();
        int width = bitmap.width();
        int height = bitmap.rows();
        if (width == 0 || height == 0) {
            return CoverageMask.EMPTY;
        }
        int pitch = bitmap.pitch(); // Rows can have padding. FreeType only renders from top to bottom.
        boolean isMonochrome = bitmap.pixel_mode() == FT_PIXEL_MODE_MONO;
        if (!isMonochrome && bitmap.pixel_mode() != FT_PIXEL_MODE_GRAY
                || pitch < (isMonochrome ? (width + 7) / 8 : width)) {
            throw new IOException("FreeType returned an unexpected type of bitmap");
        }
        ByteBuffer pixels = bitmap.buffer(pitch * height);
        if (pixels == null) {
            throw new IOException("FreeType returned no bitmap");
        }
        byte[] coverage = new byte[width * height];
        for (int y = 0; y < height; y++) {
            if (isMonochrome) {
                for (int x = 0; x < width; x++) {
                    boolean isInside = (pixels.get(y * pitch + x / 8) & 0x80 >> x % 8) != 0;
                    coverage[y * width + x] = (byte) (isInside ? 255 : 0);
                }
            } else {
                pixels.get(y * pitch, coverage, y * width, width);
            }
        }
        return new CoverageMask(slot.bitmap_left(), -slot.bitmap_top(), width, height, coverage);
    }

    private static String describe(MemoryStack stack, long library) throws IOException {
        IntBuffer version = stack.mallocInt(3);
        FT_Library_Version(library, version.slice(0, 1), version.slice(1, 1), version.slice(2, 1));
        ByteBuffer interpreter = stack.malloc(4);
        check("query the interpreter", FT_Property_Get(library, "truetype", "interpreter-version", interpreter));
        return "FreeType " + version.get(0) + "." + version.get(1) + "." + version.get(2)
                + ", interpreter " + interpreter.getInt(0);
    }

    private static void check(String action, int error) throws IOException {
        if (error != 0) {
            throw new IOException("FreeType cannot " + action + ": " + message(error));
        }
    }

    private static String message(int error) {
        String text = FT_Error_String(error); // null if the library was built without messages
        return text == null ? String.format("error 0x%02X", error) : text;
    }
}
