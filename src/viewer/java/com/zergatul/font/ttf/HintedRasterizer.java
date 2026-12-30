package com.zergatul.font.ttf;

import java.io.IOException;
import java.util.Optional;

/**
 * Another renderer that executes the instructions of a font, for comparison. The viewer works without any. The only
 * implementation is in a separate source set, because it needs a native library.
 */
interface HintedRasterizer {

    enum Mode { MONOCHROME, GRAYSCALE, UNHINTED }

    /** Name of the implementation, which is not known at compile time. */
    String IMPLEMENTATION = "com.zergatul.font.ttf.FreeTypeRasterizer";

    /**
     * Glyph to render with whole pixels per em, its origin at a corner of a pixel, and the default instance of a
     * variable font.
     *
     * @param file               the whole font file, which is not modified
     * @param interpreterVersion 35 or 40, see {@code TT_INTERPRETER_VERSION_XXX} of FreeType
     */
    record Request(byte[] file, int faceIndex, int glyphId, int pixelsPerEm, int interpreterVersion) {}

    /**
     * Rendered glyph.
     *
     * @param mask     relative to the glyph origin, with only 0 and 255 in monochrome
     * @param advance  hinted advance width in pixels
     * @param renderer name and version, with the version of the interpreter that was really used
     * @param problem  error in the instructions, which the renderer ignored
     */
    record Result(CoverageMask mask, double advance, String renderer, Optional<String> problem) {}

    /**
     * Renders a glyph. All native resources are released before this returns.
     *
     * @throws IOException if the renderer rejects the font or the glyph
     */
    Result render(Request request, Mode mode) throws IOException;

    /** Returns the implementation, or empty if the viewer was started without one. */
    static Optional<HintedRasterizer> find() {
        try {
            return Optional.of(Class.forName(IMPLEMENTATION).asSubclass(HintedRasterizer.class)
                    .getDeclaredConstructor().newInstance());
        } catch (ReflectiveOperationException _) {
            return Optional.empty();
        }
    }
}
