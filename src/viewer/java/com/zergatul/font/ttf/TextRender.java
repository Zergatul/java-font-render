package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import com.zergatul.font.ttf.TextLine.LineGlyph;

import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Line of text laid out, measured and drawn by the library, with all masks combined into one. It does not change, so
 * it can be created in the background.
 *
 * @param shapes  shape of each glyph, in the order of {@link PlacedTextLine#glyphs()}
 * @param ink     result of {@link PlacedTextLine#inkBounds()}, which is not cheap to calculate
 * @param placed  combined masks, empty if there is nothing to draw or if there is a problem
 * @param problem reason why the line is not drawn although it can be measured
 */
record TextRender(
        RenderSettings settings, PlacedTextLine line, List<GlyphShape> shapes, Optional<PixelBounds> ink,
        PlacedMask placed, Optional<String> problem) {

    /** Number of UTF-16 code units, which limits the layout and the number of overlays. */
    static final int MAX_LENGTH = 2000;

    /** Limits the memory for outlines. The line keeps a separate one for each occurrence of a glyph. */
    static final int MAX_POINTS = 1 << 20;

    /**
     * Shape of a glyph in font units, shared by all of its occurrences in the line.
     *
     * @param bounds empty if the shape has no area
     */
    record GlyphShape(Path2D path, int pointCount, Optional<OutlineBounds> bounds, double workload) {

        private static GlyphShape of(GlyphOutline outline, double scale, int samplesPerAxis) {
            Optional<OutlineBounds> bounds = outline.bounds()
                    .filter(box -> box.xMin() < box.xMax() && box.yMin() < box.yMax());
            return new GlyphShape(
                    GlyphRender.path(outline), outline.pointCount(), bounds,
                    bounds.map(box -> GlyphRender.workload(outline, box, scale, samplesPerAxis)).orElse(0.0));
        }
    }

    /**
     * Lays out and draws a line. If drawing it would take too much time or memory, only the measurements are
     * available.
     *
     * @throws IllegalArgumentException if the text cannot be a line, or is too long
     * @throws FontFormatException      if the font cannot be used for lines, or if a glyph is malformed
     */
    static TextRender create(FontFace face, String text, RenderSettings settings) throws FontFormatException {
        if (text.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("The text is longer than " + MAX_LENGTH + " characters");
        }
        checkOutlines(face, text);
        TextLine layout = TextLine.layOut(
                new ScaledFont(face, settings.pixelsPerEm()), text, settings.kerning());
        PlacedTextLine line = layout.place(settings.originX(), settings.originY(), settings.positioning());

        Map<Integer, GlyphShape> shapesById = new HashMap<>();
        List<GlyphShape> shapes = new ArrayList<>();
        for (LineGlyph glyph : layout.glyphs()) {
            shapes.add(shapesById.computeIfAbsent(glyph.glyphId(), _ -> GlyphShape.of(
                    glyph.outline(), layout.font().scale(), settings.samplesPerAxis())));
        }

        Optional<PixelBounds> ink = line.inkBounds();
        PlacedMask placed = new PlacedMask(0, 0, CoverageMask.EMPTY);
        Optional<String> problem = ink.flatMap(bounds -> checkWorkload(bounds, shapes));
        if (ink.isPresent() && problem.isEmpty()) {
            try {
                placed = draw(line, ink.get(), new SupersamplingRasterizer(settings.samplesPerAxis()));
            } catch (IllegalArgumentException e) {
                problem = Optional.of(e.getMessage() + ".");
            }
        }
        return new TextRender(settings, line, List.copyOf(shapes), ink, placed, problem);
    }

    /** Reads every different glyph once, before the layout keeps an outline for each occurrence. */
    private static void checkOutlines(FontFace face, String text) throws FontFormatException {
        Map<Integer, Integer> pointCounts = new HashMap<>();
        long points = 0;
        for (int codePoint : text.codePoints().toArray()) {
            int glyphId = face.glyphId(codePoint);
            Integer count = pointCounts.get(glyphId);
            if (count == null) {
                try {
                    count = face.outline(glyphId).pointCount();
                } catch (FontFormatException e) {
                    throw new FontFormatException(GlyphInput.describe(codePoint) + " uses " + e.getMessage());
                }
                pointCounts.put(glyphId, count);
            }
            points += count;
            if (points > MAX_POINTS) {
                throw new IllegalArgumentException("The outlines of this text are too complex. Shorten the text");
            }
        }
    }

    private static Optional<String> checkWorkload(PixelBounds ink, List<GlyphShape> shapes) {
        // Two more pixels for rounding, and two for the margin of the combined mask.
        double width = ink.right() - ink.left() + 4;
        double height = ink.bottom() - ink.top() + 4;
        if (width * height > GlyphRender.MAX_PIXELS) {
            return Optional.of("The line covers too many pixels. Reduce the size or shorten the text.");
        }
        if (shapes.stream().mapToDouble(GlyphShape::workload).sum() > GlyphRender.MAX_WORKLOAD) {
            return Optional.of("Rendering would take too long. Reduce the size or the samples, or shorten the text.");
        }
        return Optional.empty();
    }

    /** Combines the masks as if the glyphs were painted one after another in the same color. */
    private static PlacedMask draw(PlacedTextLine line, PixelBounds ink, Rasterizer rasterizer) {
        // Far from zero, the bounds and the mask of a glyph can round differently. A margin makes up for it.
        int left = (int) Math.floor(ink.left()) - 1;
        int top = (int) Math.floor(ink.top()) - 1;
        int width = (int) Math.ceil(ink.right()) + 1 - left;
        int height = (int) Math.ceil(ink.bottom()) + 1 - top;
        byte[] combined = new byte[width * height];
        line.draw(rasterizer, (_, placed) -> {
            CoverageMask mask = placed.mask();
            for (int row = 0; row < mask.height(); row++) {
                int source = row * mask.width();
                int target = (placed.top() - top + row) * width + placed.left() - left;
                for (int column = 0; column < mask.width(); column++) {
                    combined[target + column] = over(combined[target + column], mask.coverage()[source + column]);
                }
            }
        });
        return new PlacedMask(left, top, new CoverageMask(left, top, width, height, combined));
    }

    /** Returns the coverage of two layers on top of each other. */
    static byte over(byte first, byte second) {
        int uncovered = (255 - Byte.toUnsignedInt(first)) * (255 - Byte.toUnsignedInt(second));
        return (byte) (255 - (uncovered + 127) / 255);
    }

    double scale() {
        return line.line().font().scale();
    }

    List<PlacedGlyph> glyphs() {
        return line.glyphs();
    }

    PixelBounds logical() {
        return line.logicalBounds();
    }

    /** Returns the number of glyphs with their own adjustment, of either the advance or the origin. */
    int adjustedGlyphs() {
        return (int) glyphs().stream().map(PlacedGlyph::glyph)
                .filter(glyph -> glyph.kerning() != 0 || glyph.xPlacement() != 0 || glyph.yPlacement() != 0).count();
    }

    /** Returns the part of the advance width of the line that comes from kerning, in pixels. */
    double kerning() {
        return scale() * glyphs().stream().mapToLong(glyph -> glyph.glyph().kerning()).sum();
    }

    /** Returns the code points that the font does not have, each one only once. */
    List<Integer> missingCodePoints() {
        return glyphs().stream().filter(TextRender::isMissing).map(glyph -> glyph.glyph().codePoint())
                .distinct().toList();
    }

    static boolean isMissing(PlacedGlyph glyph) {
        return glyph.glyph().glyphId() == 0;
    }

    /** Returns the filled area, extended to whole pixels, or empty if it has no pixels. */
    Optional<PixelBounds> background(LineBackground background) {
        PixelBounds logical = logical();
        PixelBounds area = switch (background) {
            case OFF -> null;
            case LOGICAL -> logical;
            case UNION -> ink.map(logical::union).orElse(logical);
        };
        // Rounding would extend an area without a width to a pixel if it is not at a whole position.
        return area == null || area.left() == area.right() ? Optional.empty() : Optional.of(new PixelBounds(
                Math.floor(area.left()), Math.floor(area.top()), Math.ceil(area.right()), Math.ceil(area.bottom())));
    }

    /** Returns the box around the ink of a glyph where it is drawn, or empty if it has none. */
    Optional<PixelBounds> inkOf(int index) {
        GlyphPosition position = glyphs().get(index).position();
        double x = position.x() + position.fractionX();
        double y = position.baselineY() + position.fractionY();
        double scale = scale();
        return shapes.get(index).bounds().map(bounds -> new PixelBounds(
                x + scale * bounds.xMin(), y - scale * bounds.yMax(),
                x + scale * bounds.xMax(), y - scale * bounds.yMin()));
    }

    /**
     * Finds the glyph at a position on the canvas. The one whose advance, including kerning, contains the position
     * comes first. If its ink is elsewhere, another glyph with ink there is preferred, such as a combining mark without
     * an advance.
     */
    OptionalInt glyphAt(double x, double y) {
        PixelBounds logical = logical();
        PixelBounds area = ink.map(logical::union).orElse(logical);
        // With negative advances, intermediate origins can be outside both the logical bounds and the ink.
        if (y < area.top() || y > area.bottom()) {
            return OptionalInt.empty();
        }
        OptionalInt byAdvance = OptionalInt.empty();
        OptionalInt byInk = OptionalInt.empty();
        double smallest = Double.POSITIVE_INFINITY;
        for (int i = 0; i < glyphs().size(); i++) {
            PlacedGlyph glyph = glyphs().get(i);
            Optional<PixelBounds> box = inkOf(i).filter(bounds -> contains(bounds, x, y));
            double end = glyph.x() + glyph.advance();
            if (x >= Math.min(glyph.x(), end) && x < Math.max(glyph.x(), end)) {
                if (box.isPresent()) {
                    return OptionalInt.of(i);
                }
                byAdvance = OptionalInt.of(i);
            }
            if (box.isPresent()) {
                double size = (box.get().right() - box.get().left()) * (box.get().bottom() - box.get().top());
                if (size < smallest) {
                    smallest = size;
                    byInk = OptionalInt.of(i);
                }
            }
        }
        return byInk.isPresent() ? byInk : byAdvance;
    }

    private static boolean contains(PixelBounds bounds, double x, double y) {
        return x >= bounds.left() && x <= bounds.right() && y >= bounds.top() && y <= bounds.bottom();
    }

    /** Finds a glyph of an earlier line again, if the same character is still at the same place in the text. */
    OptionalInt find(LineGlyph earlier) {
        for (int i = 0; i < glyphs().size(); i++) {
            LineGlyph glyph = glyphs().get(i).glyph();
            if (glyph.textIndex() == earlier.textIndex()) {
                return glyph.codePoint() == earlier.codePoint() ? OptionalInt.of(i) : OptionalInt.empty();
            }
        }
        return OptionalInt.empty();
    }
}
