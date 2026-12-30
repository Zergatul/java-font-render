package com.zergatul.font.ttf;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.freetype.FT_BBox;
import org.lwjgl.util.freetype.FT_Bitmap;
import org.lwjgl.util.freetype.FT_GlyphSlot;
import org.lwjgl.util.freetype.FT_Outline;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.util.Optional;

import static org.lwjgl.util.freetype.FreeType.*;

/** Renders outlines with the monochrome rasterizer of FreeType, with and without drop-out control. */
final class FreeTypeBitmaps {

    /**
     * Images of the same hinted glyph.
     *
     * @param plain   without drop-out control
     * @param precise like the plain one, but with the high precision that FreeType only uses for small sizes
     * @param dropOut with the settings of the font, or empty if FreeType refuses to render the glyph because it is much
     *                larger than its size
     * @param dropOutControls what FreeType has used for each contour of this image
     */
    record Images(CoverageMask plain, CoverageMask precise, Optional<CoverageMask> dropOut,
                  DropOutControl[] dropOutControls) {}

    private FreeTypeBitmaps() {}

    /** Renders a glyph of a font. The outline of the slot must not be used afterward. */
    static Images render(long library, FT_GlyphSlot slot) throws IOException {
        DropOutControl[] dropOutControls = dropOutControls(slot.outline());
        Optional<CoverageMask> dropOut = Optional.empty();
        if (FT_Render_Glyph(slot, FT_RENDER_MODE_MONO) == 0) {
            FT_Bitmap bitmap = slot.bitmap();
            dropOut = Optional.of(copy(bitmap, slot.bitmap_left(), -slot.bitmap_top()));
        }
        // Rendering has left the outline as it was. The mode of a contour takes precedence over that of the outline.
        FT_Outline outline = slot.outline();
        int first = 0;
        for (int i = 0; i < Short.toUnsignedInt(outline.n_contours()); i++) {
            outline.tags().put(first, (byte) (outline.tags().get(first) & 3)); // only the type of the point
            first = Short.toUnsignedInt(outline.contours().get(i)) + 1;
        }
        boolean isPrecise = (outline.flags() & FT_OUTLINE_HIGH_PRECISION) != 0;
        CoverageMask precise = renderPlain(library, outline, true);
        return new Images(isPrecise ? precise : renderPlain(library, outline, false), precise, dropOut,
                dropOutControls);
    }

    /**
     * Returns the settings that FreeType derives from the programs. They can differ from {@link HintedGlyph}, because
     * contours use the type from SCANTYPE even if SCANCTRL is off, as long as their glyph has a program.
     */
    private static DropOutControl[] dropOutControls(FT_Outline outline) {
        int flags = outline.flags();
        DropOutControl control = (flags & FT_OUTLINE_IGNORE_DROPOUTS) != 0 ? DropOutControl.DISABLED
                : dropOutControl((flags & FT_OUTLINE_SMART_DROPOUTS) != 0, (flags & FT_OUTLINE_INCLUDE_STUBS) == 0);
        DropOutControl[] controls = new DropOutControl[Short.toUnsignedInt(outline.n_contours())];
        int first = 0;
        for (int i = 0; i < controls.length; i++) {
            int tag = outline.tags().get(first);
            if ((tag & FT_CURVE_TAG_HAS_SCANMODE) != 0) { // This also applies to the next contours without a mode.
                control = (tag & 0x40) != 0 ? DropOutControl.DISABLED
                        : dropOutControl((tag & 0x80) != 0, (tag & 0x20) != 0);
            }
            controls[i] = control;
            first = Short.toUnsignedInt(outline.contours().get(i)) + 1;
        }
        return controls;
    }

    private static DropOutControl dropOutControl(boolean smart, boolean excludesStubs) {
        return smart ? excludesStubs ? DropOutControl.SMART : DropOutControl.SMART_WITH_STUBS
                : excludesStubs ? DropOutControl.SIMPLE : DropOutControl.SIMPLE_WITH_STUBS;
    }

    /**
     * Renders an outline that does not come from a font, without drop-out control.
     *
     * @param highPrecision whether FreeType may use 1/4096 instead of 1/64 of a pixel for intersections, which it does
     *                      for sizes below 24 pixels per em. It never does if the width and height add up to 258
     *                      pixels or more.
     */
    static CoverageMask render(long library, HintedGlyph glyph, boolean highPrecision) throws IOException {
        return render(library, glyph, highPrecision, false);
    }

    /** Renders an outline that does not come from a font, with or without its settings for drop-out control. */
    static CoverageMask render(long library, HintedGlyph glyph, boolean highPrecision, boolean dropOutControl)
            throws IOException {
        if (glyph.contourCount() == 0) {
            return CoverageMask.EMPTY; // FreeType would not allocate any arrays.
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FT_Outline outline = FT_Outline.calloc(stack);
            FreeTypePoints.check(FT_Outline_New(library, glyph.pointCount(), glyph.contourCount(), outline));
            try {
                for (int i = 0; i < glyph.pointCount(); i++) {
                    outline.points().get(i).set(glyph.x(i), glyph.y(i));
                    outline.tags().put(i, (byte) (glyph.onCurve(i) ? FT_CURVE_TAG_ON : FT_CURVE_TAG_CONIC));
                }
                ShortBuffer contours = outline.contours();
                for (int i = 0; i < glyph.contourCount(); i++) {
                    contours.put(i, (short) glyph.contourEnd(i));
                }
                if (dropOutControl) {
                    for (int i = 0; i < glyph.contourCount(); i++) {
                        int first = i == 0 ? 0 : glyph.contourEnd(i - 1) + 1;
                        outline.tags().put(first, (byte) (outline.tags().get(first) | tag(glyph.dropOutControl(i))));
                    }
                }
                return render(library, outline, highPrecision, dropOutControl);
            } finally {
                FT_Outline_Done(library, outline);
            }
        }
    }

    private static CoverageMask renderPlain(long library, FT_Outline outline, boolean highPrecision)
            throws IOException {
        return render(library, outline, highPrecision, false);
    }

    /**
     * The outline has the same coordinates afterward.
     *
     * @param dropOutControl whether the contours have settings for it
     */
    private static CoverageMask render(long library, FT_Outline outline, boolean highPrecision, boolean dropOutControl)
            throws IOException {
        if (outline.n_points() == 0) {
            return CoverageMask.EMPTY;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FT_BBox box = FT_BBox.malloc(stack);
            FT_Outline_Get_CBox(outline, box); // in 1/64 of a pixel
            // Includes every pixel whose center is not outside.
            int left = (int) (box.xMin() + 31 >> 6);
            int right = (int) (box.xMax() + 32 >> 6);
            int bottom = (int) (box.yMin() + 31 >> 6);
            int top = (int) (box.yMax() + 32 >> 6);
            if (dropOutControl) { // Like FT_Render_Glyph, if there is no center at all
                if (left == right) {
                    left = (int) (box.xMin() + box.xMax() >> 7);
                    right = left + 1;
                }
                if (bottom == top) {
                    bottom = (int) (box.yMin() + box.yMax() >> 7);
                    top = bottom + 1;
                }
            }
            int width = right - left;
            int height = top - bottom;
            if (width <= 0 || height <= 0) {
                return CoverageMask.EMPTY;
            }
            checkSize(width, height);
            int pitch = (width + 7) / 8;
            ByteBuffer pixels = MemoryUtil.memCalloc(pitch * height);
            try {
                FT_Bitmap bitmap = FT_Bitmap.calloc(stack);
                // The binding has no setters, because applications usually get their bitmaps from FreeType.
                MemoryUtil.memPutInt(bitmap.address() + FT_Bitmap.ROWS, height);
                MemoryUtil.memPutInt(bitmap.address() + FT_Bitmap.WIDTH, width);
                MemoryUtil.memPutInt(bitmap.address() + FT_Bitmap.PITCH, pitch);
                MemoryUtil.memPutAddress(bitmap.address() + FT_Bitmap.BUFFER, MemoryUtil.memAddress(pixels));
                MemoryUtil.memPutByte(bitmap.address() + FT_Bitmap.PIXEL_MODE, (byte) FT_PIXEL_MODE_MONO);
                int flags = outline.flags(); // FT_Outline_Done needs the original ownership flag.
                FT_Outline_Translate(outline, -64L * left, -64L * bottom);
                try {
                    MemoryUtil.memPutInt(outline.address() + FT_Outline.FLAGS,
                            FT_OUTLINE_IGNORE_DROPOUTS | (highPrecision ? FT_OUTLINE_HIGH_PRECISION : 0));
                    FreeTypePoints.check(FT_Outline_Get_Bitmap(library, outline, bitmap));
                } finally {
                    MemoryUtil.memPutInt(outline.address() + FT_Outline.FLAGS, flags);
                    FT_Outline_Translate(outline, 64L * left, 64L * bottom);
                }
                return copy(bitmap, left, -top);
            } finally {
                MemoryUtil.memFree(pixels);
            }
        }
    }

    /** Returns the bits for the first point of a contour, with the type from SCANTYPE in the highest ones. */
    private static int tag(DropOutControl control) {
        int type = control == DropOutControl.DISABLED ? 2 : (control.smart ? 4 : 0) | (control.excludesStubs ? 1 : 0);
        return type << 5 | FT_CURVE_TAG_HAS_SCANMODE;
    }

    private static void checkSize(int width, int height) throws IOException {
        if (width < 0 || height < 0 || width > MonochromeRasterizer.MAX_SIZE || height > MonochromeRasterizer.MAX_SIZE) {
            throw new IOException("Invalid bitmap size: " + width + "x" + height);
        }
    }

    private static CoverageMask copy(FT_Bitmap bitmap, int left, int top) throws IOException {
        int width = bitmap.width();
        int height = bitmap.rows();
        if (width == 0 || height == 0) {
            return CoverageMask.EMPTY;
        }
        checkSize(width, height);
        ByteBuffer pixels = bitmap.buffer(bitmap.pitch() * height);
        byte[] coverage = new byte[width * height];
        for (int i = 0; i < coverage.length; i++) {
            int x = i % width;
            boolean isFilled = (pixels.get(i / width * bitmap.pitch() + x / 8) & 0x80 >> x % 8) != 0;
            coverage[i] = (byte) (isFilled ? 255 : 0);
        }
        return new CoverageMask(left, top, width, height, coverage);
    }
}
