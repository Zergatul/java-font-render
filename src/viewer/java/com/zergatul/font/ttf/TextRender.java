package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import com.zergatul.font.ttf.TextLine.LineGlyph;

import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Line of text laid out, measured and drawn by the library, with all masks combined into one. It does not change, so
 * it can be created in the background.
 *
 * @param fallback font for characters that the primary one does not have, whether the line uses it or not
 * @param pairs    pairs of glyphs that the kerning lists, from left to right, including those with zero values. Empty
 *                 if there are too many.
 * @param shapes   shape of each glyph, in the order of {@link PlacedTextLine#glyphs()}
 * @param ink      result of {@link PlacedTextLine#inkBounds()}, which is not cheap to calculate
 * @param placed   combined masks, empty if there is nothing to draw or if there is a problem
 * @param problem  reason why the line is not drawn although it can be measured
 */
record TextRender(
        RenderSettings settings, PlacedTextLine line, Optional<ViewerFont> fallback, List<KerningPair> pairs,
        List<GlyphShape> shapes, Optional<PixelBounds> ink, PlacedMask placed, Optional<String> problem) {

    /** Number of UTF-16 code units, which limits the layout and the number of overlays. */
    static final int MAX_LENGTH = 2000;

    /** Limits the memory for outlines. The line keeps a separate one for each occurrence of a glyph. */
    static final int MAX_POINTS = 1 << 20;

    /** Limits the memory for explanations. Real fonts have one or two lookups per pair, but there can be thousands. */
    static final int MAX_KERNING_STEPS = 1 << 16;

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

    /** Glyph IDs are only comparable within a face. */
    private record GlyphKey(FontFace face, int glyphId) {}

    /**
     * Lays out and draws a line. If drawing it would take too much time or memory, only the measurements are
     * available.
     *
     * @param fallback font for characters that the face does not have
     * @throws IllegalArgumentException if the text cannot be a line, or is too long
     * @throws FontFormatException      if the font cannot be used for lines, or if a glyph is malformed
     */
    static TextRender create(
            FontFace face, Optional<ViewerFont> fallback, String text, RenderSettings settings)
            throws FontFormatException {
        if (text.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("The text is longer than " + MAX_LENGTH + " characters");
        }
        FontFallback candidates = fallback.map(font -> FontFallback.of(font.face())).orElse(FontFallback.NONE);
        checkOutlines(face, candidates, text);
        List<PairAdjustment> kerning = new ArrayList<>();
        TextLine layout = TextLine.layOut(
                new ScaledFont(face, settings.pixelsPerEm()), candidates, text, settings.kerning(),
                TextLine.DEFAULT_SCRIPT, LayoutTable.DEFAULT_LANGUAGE, step -> {
                    if (kerning.size() <= MAX_KERNING_STEPS) { // one more, to tell that there are too many
                        kerning.add(step);
                    }
                });
        // A part of the steps would not add up to the actual kerning.
        List<KerningPair> pairs = kerning.size() > MAX_KERNING_STEPS ? List.of() : KerningPair.group(kerning);
        PlacedTextLine line = layout.place(settings.originX(), settings.originY(), settings.positioning());

        Map<GlyphKey, GlyphShape> shapesByGlyph = new HashMap<>();
        List<GlyphShape> shapes = new ArrayList<>();
        for (LineGlyph glyph : layout.glyphs()) {
            shapes.add(shapesByGlyph.computeIfAbsent(
                    new GlyphKey(glyph.font().face(), glyph.glyphId()), _ -> GlyphShape.of(
                            glyph.outline(), glyph.font().scale(), settings.samplesPerAxis())));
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
        return new TextRender(settings, line, fallback, pairs, List.copyOf(shapes), ink, placed, problem);
    }

    /** Reads every different glyph once, before the layout keeps an outline for each occurrence. */
    private static void checkOutlines(FontFace primary, FontFallback fallback, String text)
            throws FontFormatException {
        Map<GlyphKey, Integer> pointCounts = new HashMap<>();
        long points = 0;
        for (int codePoint : text.codePoints().toArray()) {
            FontFace face = fallback.select(primary, codePoint);
            GlyphKey glyph = new GlyphKey(face, face.glyphId(codePoint));
            Integer count = pointCounts.get(glyph);
            if (count == null) {
                try {
                    count = face.outline(glyph.glyphId()).pointCount();
                } catch (FontFormatException e) {
                    throw new FontFormatException(GlyphInput.describe(codePoint)
                            + (face == primary ? "" : " from the fallback font") + " uses " + e.getMessage());
                }
                pointCounts.put(glyph, count);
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

    /** Returns the scale of one glyph, which is not the same for all fonts. */
    static double scaleOf(PlacedGlyph glyph) {
        return glyph.glyph().font().scale();
    }

    /** Tells whether the glyph comes from the fallback font. */
    boolean isFallback(PlacedGlyph glyph) {
        return glyph.glyph().font().face() != line.line().font().face();
    }

    List<PlacedGlyph> glyphs() {
        return line.glyphs();
    }

    PixelBounds logical() {
        return line.logicalBounds();
    }

    /** Returns the number of glyphs with their own adjustment, of either the advance or the origin. */
    int adjustedGlyphs() {
        return (int) glyphs().stream().filter(TextRender::isAdjusted).count();
    }

    static boolean isAdjusted(PlacedGlyph placed) {
        LineGlyph glyph = placed.glyph();
        return glyph.kerning() != 0 || glyph.xPlacement() != 0 || glyph.yPlacement() != 0;
    }

    /** Returns the part of the advance width of the line that comes from kerning, in pixels. */
    double kerning() {
        return glyphs().stream().mapToDouble(PlacedGlyph::kerning).sum();
    }

    /** Returns the font that a glyph comes from, which is either the primary one of this line or its fallback. */
    ViewerFont fontOf(PlacedGlyph glyph, ViewerFont primary) {
        return isFallback(glyph) ? fallback.orElseThrow() : primary;
    }

    /** Returns the code points that neither font has, each one only once. */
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
        PlacedGlyph glyph = glyphs().get(index);
        GlyphPosition position = glyph.position();
        double x = position.x() + position.fractionX();
        double y = position.baselineY() + position.fractionY();
        double scale = scaleOf(glyph);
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

    /** Finds the pair with these two glyphs, even if it is not adjusted. */
    Optional<KerningPair> pair(int left, int right) {
        return pairs.stream().filter(pair -> pair.left() == left && pair.right() == right).findFirst();
    }

    /**
     * Returns the pair to show together with a glyph. Pairs that are adjusted come first, and then the ones that
     * start with the glyph.
     */
    Optional<KerningPair> pairOf(int glyph) {
        return pairs.stream().filter(pair -> pair.left() == glyph || pair.right() == glyph)
                .min(Comparator.comparing((KerningPair pair) -> !pair.isAdjusted())
                        .thenComparing(pair -> pair.left() != glyph));
    }

    /** Returns the closest adjusted pair before or after another one, or from the start or end if there is none. */
    Optional<KerningPair> nextAdjustedPair(Optional<KerningPair> current, int direction) {
        Comparator<KerningPair> order = Comparator.comparingInt(KerningPair::left).thenComparing(KerningPair::right);
        if (direction < 0) {
            order = order.reversed();
        }
        Comparator<KerningPair> ahead = order;
        return adjustedPairs().stream()
                .filter(pair -> current.isEmpty() || ahead.compare(pair, current.get()) > 0).min(ahead);
    }

    /** Returns the area around both glyphs of a pair, over the height of the line. */
    PixelBounds areaOf(KerningPair pair) {
        PixelBounds logical = logical();
        double left = Double.POSITIVE_INFINITY;
        double right = Double.NEGATIVE_INFINITY;
        for (int index : new int[] { pair.left(), pair.right() }) {
            PlacedGlyph glyph = glyphs().get(index);
            left = Math.min(left, Math.min(glyph.x(), glyph.x() + glyph.advance()));
            right = Math.max(right, Math.max(glyph.x(), glyph.x() + glyph.advance()));
        }
        PixelBounds area = new PixelBounds(left, logical.top(), right, logical.bottom());
        for (int index : new int[] { pair.left(), pair.right() }) {
            area = inkOf(index).map(area::union).orElse(area);
        }
        return area;
    }

    /** Returns only the pairs that change the line. */
    List<KerningPair> adjustedPairs() {
        return pairs.stream().filter(KerningPair::isAdjusted).toList();
    }

    /** Remembers a character across renders without keeping its old run and font file alive. */
    record Selection(int textIndex, int codePoint) {}

    Selection selectionAt(int index) {
        LineGlyph glyph = glyphs().get(index).glyph();
        return new Selection(glyph.textIndex(), glyph.codePoint());
    }

    /** Finds a glyph of an earlier line again, if the same character is still at the same place in the text. */
    OptionalInt find(Selection earlier) {
        for (int i = 0; i < glyphs().size(); i++) {
            LineGlyph glyph = glyphs().get(i).glyph();
            if (glyph.textIndex() == earlier.textIndex()) {
                return glyph.codePoint() == earlier.codePoint() ? OptionalInt.of(i) : OptionalInt.empty();
            }
        }
        return OptionalInt.empty();
    }
}
