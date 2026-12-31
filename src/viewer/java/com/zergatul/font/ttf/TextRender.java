package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import com.zergatul.font.ttf.TextLine.LineGlyph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Line of text laid out, measured and drawn by the library, with all masks combined into one. If any glyph
 * is drawn from color layers, or if segments have their own colors, there is an image instead. It does not change, so
 * it can be created in the background.
 *
 * @param text     segments of the text, only one if it is not divided
 * @param fallback font for characters that the primary one does not have, whether the line uses it or not
 * @param runs     resolved glyphs of each of {@link TextLine#runs()}, which tell what the substitutions did
 * @param pairs    pairs of glyphs that the kerning lists, from left to right, including those with zero values. Empty
 *                 if there are too many. Pairs of other features do not count.
 * @param hasTooManyPairs whether the pairs are missing because of their number
 * @param shapes   shape of each glyph, in the order of {@link PlacedTextLine#glyphs()}. Glyphs that are the same share
 *                 it.
 * @param ink      result of {@link PlacedTextLine#inkBounds()}, or of {@link PlacedTextLine#colorInkBounds()} if color
 *                 layers are drawn. Neither is cheap to calculate. Glyphs with one bit per pixel count with the pixels
 *                 that they fill.
 * @param placed   combined masks, empty if there is an image, nothing to draw or a problem
 * @param image    all glyphs in their colors on a transparent background, only present if any of them has layers that
 *                 are drawn or the color of a segment. Without pixels if there is nothing to draw or a problem.
 * @param problem  reason why the line is not drawn although it can be measured
 */
record TextRender(
        RenderSettings settings, SegmentedText text, PlacedTextLine line, Optional<ViewerFont> fallback,
        List<ResolvedRun> runs, List<KerningPair> pairs, boolean hasTooManyPairs, List<GlyphShape> shapes,
        Optional<PixelBounds> ink, PlacedMask placed, Optional<ColorImage> image, Optional<String> problem) {

    /**
     * Number of UTF-16 code units, which limits the layout and the number of overlays. Substitutions can add glyphs,
     * but only up to the limits in {@link GsubSubstitution}.
     */
    static final int MAX_LENGTH = 2000;

    /**
     * Limits the work for measuring and drawing outlines, which is repeated for each occurrence of a glyph. The points
     * therefore count every time, although all occurrences share the outline.
     */
    static final int MAX_POINTS = 1 << 20;

    /** Limits the {@link GlyphShape#complexity} of all different color glyphs, whose outlines are kept for painting. */
    static final int MAX_COLOR_COMPLEXITY = 1 << 20;

    /** Limits the memory for explanations. Real fonts have one or two lookups per pair, but there can be thousands. */
    static final int MAX_KERNING_STEPS = 1 << 16;

    private static final GlyphPositioning WHOLE_PIXELS = new SubpixelPositioning(1, 1);

    /** Lays out and draws a line without keeping anything for the next one. */
    static TextRender create(
            FontDesign primary, Optional<FontDesign> fallback, String text, RenderSettings settings)
            throws FontFormatException {
        return create(primary, fallback, text, settings, new CoverageMaskCache(0), new OutlineCache(0),
                new LayoutPlanCache(0));
    }

    /** Lays out and draws a line without keeping any hinted glyphs for the next one. */
    static TextRender create(
            FontDesign primary, Optional<FontDesign> fallback, String text, RenderSettings settings,
            GlyphCache<CoverageMask> masks, OutlineCache outlines, LayoutPlanCache plans)
            throws FontFormatException {
        return create(primary, fallback, text, settings, masks, outlines, plans, new HintCache(0, 0));
    }

    /** Lays out and draws a line of a single segment. */
    static TextRender create(
            FontDesign primary, Optional<FontDesign> fallback, String text, RenderSettings settings,
            GlyphCache<CoverageMask> masks, OutlineCache outlines, LayoutPlanCache plans, HintCache hints)
            throws FontFormatException {
        return create(primary, fallback, SegmentedText.of(text), settings, masks, outlines, plans, hints);
    }

    /**
     * Lays out and draws a line. If drawing it would take too much time or memory, only the measurements are
     * available.
     *
     * @param primary  main font of the line
     * @param fallback font for characters and variation sequences that the primary one does not have. Both have their
     *                 own values for their axes.
     * @param masks    has masks from earlier renders. The limits count all glyphs, whether their masks are there or
     *                 not, so that a line does not depend on what was shown before.
     * @param outlines has outlines and metrics from earlier renders, to which the same applies. Color layers do not use
     *                 it.
     * @param plans    has the lookups of the fonts from earlier renders
     * @param hints    has hinted glyphs from earlier renders, and is only used if the settings ask for them
     * @throws IllegalArgumentException if the text cannot be a line, or is too long
     * @throws FontFormatException      if the font cannot be used for lines, or if a glyph or a color layer that is
     *                                  needed is malformed
     */
    static TextRender create(
            FontDesign primary, Optional<FontDesign> fallback, SegmentedText text, RenderSettings settings,
            GlyphCache<CoverageMask> masks, OutlineCache outlines, LayoutPlanCache plans, HintCache hints)
            throws FontFormatException {
        if (text.text().length() > MAX_LENGTH) {
            throw new IllegalArgumentException("The text is longer than " + MAX_LENGTH + " characters");
        }
        FontInstance instance = primary.instance();
        FontFallback candidates = (fallback.isPresent()
                ? FontFallback.ofInstances(fallback.get().instance()) : FontFallback.NONE)
                .with(settings.fallbackStrategy());
        LayoutSettings features = settings.layout();
        List<ResolvedRun> runs = ResolvedRun.resolve(instance, candidates, text, features, plans);
        LayoutGlyphs glyphs = checkOutlines(instance.face(), runs, outlines);
        List<PairAdjustment> kerning = new ArrayList<>();
        TextLine layout = TextLine.layOutResolved(
                new ScaledFont(instance, settings.pixelsPerEm()), text.text(), runs, glyphs, features,
                step -> {
                    if (kerning.size() <= MAX_KERNING_STEPS) { // one more, to tell that there are too many
                        kerning.add(step);
                    }
                }, plans);
        // A part of the steps would not add up to the actual kerning.
        boolean hasTooManyPairs = kerning.size() > MAX_KERNING_STEPS;
        List<KerningPair> pairs = hasTooManyPairs ? List.of() : KerningPair.group(kerning);
        if (settings.hinting() != TextHinting.OFF) {
            layout = layout.hinted(hints);
        }
        PlacedTextLine line = layout.place(settings.originX(), settings.originY(), settings.positioning());

        Map<ColorGlyph, GlyphShape> shapesByGlyph = new IdentityHashMap<>();
        List<GlyphShape> shapes = new ArrayList<>();
        boolean hasColors = !settings.coloring().segments().isEmpty() && !line.glyphs().isEmpty();
        long complexity = 0;
        for (PlacedGlyph placed : line.glyphs()) {
            LineGlyph glyph = placed.glyph();
            ColorGlyph color = layout.colorGlyph(glyph);
            GlyphShape shape = shapesByGlyph.get(color);
            if (shape == null) {
                double scale = glyph.font().scale();
                boolean isMonochrome = settings.hinting() == TextHinting.MONOCHROME;
                if (settings.coloring().usesLayers() && color.isColored()) {
                    shape = readLayers(glyph, color, scale, settings.samplesPerAxis());
                    hasColors = true;
                    complexity += shape.complexity();
                    if (complexity > MAX_COLOR_COMPLEXITY) {
                        throw new IllegalArgumentException(
                                "The color layers of this text are too complex. Shorten the text or choose Monochrome");
                    }
                } else if (glyph.hinted().isPresent()) {
                    shape = GlyphShape.of(glyph.hinted().get(), isMonochrome ? 1 : settings.samplesPerAxis());
                } else {
                    shape = GlyphShape.of(glyph.outline(), scale, settings.samplesPerAxis());
                }
                shapesByGlyph.put(color, shape);
            }
            shapes.add(shape);
        }

        Optional<PixelBounds> ink = inkOf(line, shapes);
        PlacedMask placed = new PlacedMask(0, 0, CoverageMask.EMPTY);
        Optional<ColorImage> image = hasColors ? Optional.of(new ColorImage(0, 0, 0, 0)) : Optional.empty();
        Optional<String> problem = checkWorkload(ink, shapes);
        Rasterizer rasterizer = rasterizer(settings);
        if (settings.hinting() == TextHinting.MONOCHROME && problem.isEmpty()) {
            try {
                masks = usePixels(line, shapes, rasterizer, masks);
                ink = inkOf(line, shapes);
                // Drop-out control can make a line visible even if none of its outlines had area.
                problem = ink.flatMap(TextRender::checkArea);
            } catch (IllegalArgumentException e) {
                problem = Optional.of(e.getMessage() + ".");
            }
        }
        if (ink.isPresent() && problem.isEmpty()) {
            try {
                if (hasColors) {
                    image = Optional.of(draw(line, ink.get(), rasterizer, settings.coloring(), masks));
                } else {
                    placed = draw(line, ink.get(), rasterizer, masks);
                }
            } catch (IllegalArgumentException e) {
                problem = Optional.of(e.getMessage() + ".");
            }
        }
        return new TextRender(
                settings, text, line, fallback.map(FontDesign::font), List.copyOf(runs), pairs, hasTooManyPairs,
                List.copyOf(shapes), ink, placed, image, problem);
    }

    private static Rasterizer rasterizer(RenderSettings settings) {
        Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(settings.samplesPerAxis());
        return settings.hinting() == TextHinting.MONOCHROME ? new HintedMonochromeRasterizer(rasterizer) : rasterizer;
    }

    /**
     * Returns the same line in other colors. It keeps the layout, the shapes and the measurements, and only fills the
     * masks again. A combined mask has no colors, so not even this is necessary for it.
     *
     * @param masks has the masks of this line, unless they were evicted
     * @throws IllegalArgumentException if more than colors would change, see {@link Coloring#differsOnlyInColors}
     */
    TextRender recolored(Coloring coloring, GlyphCache<CoverageMask> masks) throws FontFormatException {
        if (!coloring.differsOnlyInColors(settings.coloring())) {
            throw new IllegalArgumentException("The line has to be created again");
        }
        Optional<ColorImage> recolored = image;
        if (image.isPresent() && ink.isPresent() && problem.isEmpty()) {
            Rasterizer rasterizer = rasterizer(settings);
            GlyphCache<CoverageMask> cache = settings.hinting() == TextHinting.MONOCHROME
                    ? usePixels(line, new ArrayList<>(shapes), rasterizer, masks) : masks;
            recolored = Optional.of(draw(line, ink.get(), rasterizer, coloring, cache));
        }
        return new TextRender(settings.withColoring(coloring), text, line, fallback, runs, pairs, hasTooManyPairs,
                shapes, ink, placed, recolored, problem);
    }

    /** Combines the shapes needed for overlays instead of reading the color layers again for measurement. */
    private static Optional<PixelBounds> inkOf(PlacedTextLine line, List<GlyphShape> shapes) {
        PixelBounds ink = null;
        for (int i = 0; i < shapes.size(); i++) {
            GlyphShape shape = shapes.get(i);
            if (shape.bounds().isPresent()) {
                PixelBounds box = line.glyphs().get(i).position().place(shape.bounds().get(), shape.scale());
                ink = ink == null ? box : ink.union(box);
            }
        }
        return Optional.ofNullable(ink);
    }

    /**
     * Measures the actual pixels of each hinted monochrome glyph. Use those same masks for drawing even if the
     * caller's cache evicts them between measurement and drawing.
     */
    private static GlyphCache<CoverageMask> usePixels(
            PlacedTextLine line, List<GlyphShape> shapes, Rasterizer rasterizer, GlyphCache<CoverageMask> masks) {
        Map<GlyphKey, GlyphShape> known = new HashMap<>();
        for (int i = 0; i < shapes.size(); i++) {
            PlacedGlyph placed = line.glyphs().get(i);
            LineGlyph glyph = placed.glyph();
            GlyphShape shape = shapes.get(i);
            // Color layers are never hinted, even if the outline that they replace is.
            if (shape.isHinted()) {
                GlyphKey key = GlyphKey.ofHinted(glyph.font().instance(), glyph.glyphId(), glyph.font().scale(), rasterizer);
                shapes.set(i, known.computeIfAbsent(key, _ -> shape.pixels().isPresent() ? shape
                        : shape.withPixels(masks.getOrCreate(
                                key, () -> rasterizer.rasterizeHinted(glyph.hinted().orElseThrow())))));
            }
        }
        return (key, rasterize) -> {
            GlyphShape measured = known.get(key);
            if (measured == null) {
                return masks.getOrCreate(key, rasterize);
            }
            CoverageMask mask = measured.pixels().orElseThrow();
            return mask.isEmpty() ? null : mask;
        };
    }

    private static GlyphShape readLayers(LineGlyph glyph, ColorGlyph color, double scale, int samplesPerAxis)
            throws FontFormatException {
        try {
            return GlyphShape.ofLayers(color, scale, samplesPerAxis);
        } catch (FontFormatException e) {
            throw new FontFormatException("the color layers of "
                    + GlyphInput.describe(glyph) + " cannot be drawn: "
                    + e.getMessage() + ". Choose Monochrome to show the text without them");
        }
    }

    /**
     * Requests every different glyph once before the layout, to explain which character uses a malformed one and to
     * stop early if there are too many points. Only the glyphs after substitutions count, which can be more or less
     * complex than those of the characters.
     *
     * @return all glyphs of the line, so that the layout does not have to read them again
     */
    private static LayoutGlyphs checkOutlines(FontFace primary, List<ResolvedRun> runs, OutlineCache outlines)
            throws FontFormatException {
        LayoutGlyphs glyphs = new LayoutGlyphs(outlines);
        long points = 0;
        for (ResolvedRun run : runs) {
            for (SubstitutedGlyph glyph : run.glyphs()) {
                try {
                    points += glyphs.get(run.instance(), glyph.glyphId()).outline().pointCount();
                } catch (FontFormatException e) {
                    throw new FontFormatException(GlyphInput.describe(glyph.characters())
                            + (run.face() == primary ? "" : " from the fallback font") + " uses " + e.getMessage());
                }
                if (points > MAX_POINTS) {
                    throw new IllegalArgumentException("The outlines of this text are too complex. Shorten the text");
                }
            }
        }
        return glyphs;
    }

    private static Optional<String> checkArea(PixelBounds ink) {
        // Two more pixels for rounding, and two for the margin of the combined mask.
        double width = ink.right() - ink.left() + 4;
        double height = ink.bottom() - ink.top() + 4;
        if (width * height > GlyphRender.MAX_PIXELS) {
            return Optional.of("The line covers too many pixels. Reduce the size or shorten the text.");
        }
        return Optional.empty();
    }

    private static Optional<String> checkWorkload(Optional<PixelBounds> ink, List<GlyphShape> shapes) {
        Optional<String> problem = ink.flatMap(TextRender::checkArea);
        if (problem.isPresent()) {
            return problem;
        }
        if (shapes.stream().mapToDouble(GlyphShape::workload).sum() > GlyphRender.MAX_WORKLOAD) {
            return Optional.of("Rendering would take too long. Reduce the size or the samples, or shorten the text.");
        }
        return Optional.empty();
    }

    /** Draws all glyphs in their colors, one after another. The library does not know the colors of the segments. */
    private static ColorImage draw(
            PlacedTextLine line, PixelBounds ink, Rasterizer rasterizer, Coloring coloring,
            GlyphCache<CoverageMask> cache) throws FontFormatException {
        ColorImage image = ColorImage.covering(withMargin(ink));
        if (!coloring.usesLayers()) {
            line.draw(rasterizer, cache, (glyph, mask) -> image.draw(
                    glyph.position().place(mask.entry()), coloring.foreground(glyph.glyph().segmentIndex())));
            return image;
        }
        line.draw(rasterizer, coloring.colors(line.line().font().face()), cache, (glyph, layer) -> {
            int color = layer.layer().usesForeground()
                    ? coloring.foreground(glyph.glyph().segmentIndex()) : layer.color();
            image.draw(glyph.position().place(layer.mask().entry()), color);
        });
        return image;
    }

    /** Far from zero, the bounds and the mask of a glyph can round differently. A margin makes up for it. */
    private static PixelBounds withMargin(PixelBounds ink) {
        return new PixelBounds(ink.left() - 1, ink.top() - 1, ink.right() + 1, ink.bottom() + 1);
    }

    /** Combines the masks as if the glyphs were painted one after another in the same color. */
    private static PlacedMask draw(
            PlacedTextLine line, PixelBounds ink, Rasterizer rasterizer, GlyphCache<CoverageMask> cache) {
        PixelBounds area = withMargin(ink);
        int left = (int) Math.floor(area.left());
        int top = (int) Math.floor(area.top());
        int width = (int) Math.ceil(area.right()) - left;
        int height = (int) Math.ceil(area.bottom()) - top;
        byte[] combined = new byte[width * height];
        line.draw(rasterizer, cache, (glyph, cached) -> {
            CoverageMask mask = cached.entry();
            PlacedMask placed = glyph.position().place(mask);
            for (int row = 0; row < mask.height(); row++) {
                int source = row * mask.width();
                int target = (placed.top() - top + row) * width + placed.left() - left;
                for (int column = 0; column < mask.width(); column++) {
                    if (mask.coverage()[source + column] == 0) {
                        continue; // With one bit per pixel, empty borders of a mask can be outside of the ink.
                    }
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

    /** Returns the pixels per font unit of one glyph, which are not the same for all fonts. */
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

    /** Returns the colors that a glyph is drawn with, which depend on its segment. */
    GlyphColors colorsOf(PlacedGlyph glyph) {
        Coloring coloring = settings.coloring();
        return new GlyphColors(coloring.foreground(glyph.glyph().segmentIndex()),
                coloring.colors(line.line().font().face()).palettes());
    }

    PixelBounds logical() {
        return line.logicalBounds();
    }

    /** Returns the number of samples that most of the line is drawn with, which is 1 with one bit per pixel. */
    int samplesPerAxis() {
        return settings.hinting() == TextHinting.MONOCHROME && line.line().isHinted() ? 1 : settings.samplesPerAxis();
    }

    /** Resolves the start of the line, which is at a whole pixel if the first glyph is hinted. */
    GlyphPosition origin() {
        TextLine layout = line.line();
        boolean isHinted = !layout.glyphs().isEmpty() && layout.glyphs().getFirst().fit().isPresent();
        return (isHinted ? WHOLE_PIXELS : settings.positioning()).resolve(
                settings.originX(), layout.drawnBaseline(settings.originY()));
    }

    /** Returns the number of glyphs that the kerning adjusts itself, either their advance or their origin. */
    int adjustedGlyphs() {
        return (int) glyphs().stream().filter(TextRender::isAdjusted).count();
    }

    static boolean isAdjusted(PlacedGlyph placed) {
        LineGlyph glyph = placed.glyph();
        ValueRecord positioning = glyph.positioning();
        int attachedX = glyph.attachment().map(MarkAttachment::xPlacement).orElse(0);
        int attachedY = glyph.attachment().map(MarkAttachment::yPlacement).orElse(0);
        return glyph.kerning() != 0 || glyph.xPlacement() != positioning.xPlacement() + attachedX
                || glyph.yPlacement() != positioning.yPlacement() + attachedY;
    }

    /**
     * Tells whether any of the selected features adjusts the glyph, not counting the kerning. This includes
     * adjustments of the feature that attaches marks, but not the attachments.
     */
    static boolean isPositioned(PlacedGlyph placed) {
        return !placed.glyph().positioning().equals(ValueRecord.ZERO);
    }

    /**
     * Returns the index of the glyph where the chain of attachments of each glyph starts. This is a base glyph, a mark
     * that is not attached, or the glyph itself.
     */
    int[] attachmentRoots() {
        int[] roots = new int[glyphs().size()];
        for (int i = 0; i < roots.length; i++) {
            Optional<MarkAttachment> attachment = glyphs().get(i).glyph().attachment();
            roots[i] = attachment.isPresent() ? roots[attachment.get().base()] : i; // The other glyph comes first.
        }
        return roots;
    }

    /** Tells whether a glyph is attached to a mark instead of a base glyph. */
    boolean isStacked(int index) {
        return glyphs().get(index).glyph().attachment()
                .filter(attachment -> glyphs().get(attachment.base()).glyph().isZeroWidthMark()).isPresent();
    }

    /** Returns the part of the advance width of the line that comes from kerning, in pixels. */
    double kerning() {
        return glyphs().stream().mapToDouble(PlacedGlyph::kerning).sum();
    }

    /** Returns the part of the advance width of the line that comes from other features, in pixels. */
    double positioning() {
        return glyphs().stream().mapToDouble(PlacedGlyph::positioning).sum();
    }

    /** Returns the part of the advance width of the line that comes from letter spacing, in pixels. */
    double letterSpacing() {
        return LetterSpacing.total(line.line().glyphs());
    }

    /** Returns the font that a glyph comes from, which is either the primary one of this line or its fallback. */
    ViewerFont fontOf(PlacedGlyph glyph, ViewerFont primary) {
        return isFallback(glyph) ? fallback.orElseThrow() : primary;
    }

    /** Returns the code points that neither font has, each one only once. */
    List<Integer> missingCodePoints() {
        return glyphs().stream().flatMap(glyph -> glyph.glyph().characters().stream())
                .filter(character -> character.glyphId() == 0).map(ResolvedGlyph::codePoint).distinct().toList();
    }

    /** Tells whether any character of the glyph is in no font, even if a substitution replaces .notdef. */
    static boolean isMissing(PlacedGlyph glyph) {
        return glyph.glyph().characters().stream().anyMatch(character -> character.glyphId() == 0);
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
        GlyphShape shape = shapes.get(index);
        return shape.bounds().map(bounds -> glyph.position().place(bounds, shape.scale()));
    }

    /**
     * Finds the glyph at a position on the canvas. Attached ink takes priority where it covers another glyph.
     * Otherwise the glyph whose advance includes the position comes first, unless only another one has ink there.
     */
    OptionalInt glyphAt(double x, double y) {
        PixelBounds logical = logical();
        PixelBounds area = ink.map(logical::union).orElse(logical);
        // With negative advances, intermediate origins can be outside both the logical bounds and the ink.
        if (y < area.top() || y > area.bottom()) {
            return OptionalInt.empty();
        }
        if (settings.marks() != MarkPositioning.NONE) {
            // Test the outline in reverse drawing order. A diagonal stroke can cover the whole letter
            // with its bounding box while leaving most of the letter visible.
            for (int i = glyphs().size() - 1; i >= 0; i--) {
                PlacedGlyph glyph = glyphs().get(i);
                if (glyph.glyph().attachment().isEmpty() || !shapes.get(i).isPaintable()
                        || inkOf(i).filter(bounds -> contains(bounds, x, y)).isEmpty()) {
                    continue;
                }
                GlyphPosition position = glyph.position();
                if (shapes.get(i).contains(x - position.x() - position.fractionX(),
                        position.baselineY() + position.fractionY() - y)) {
                    return OptionalInt.of(i);
                }
            }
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

    /**
     * Remembers the first character of a glyph across renders without keeping its old run and font file alive.
     *
     * @param part number of earlier glyphs in the line that stand for the same character, which is only possible if
     *             substitutions made several glyphs from one
     */
    record Selection(int textIndex, int codePoint, int part) {}

    Selection selectionAt(int index) {
        LineGlyph glyph = glyphs().get(index).glyph();
        int part = glyph.isExpanded() ? glyphsOf(glyph.textIndex()).indexOf(index) : 0;
        return new Selection(glyph.textIndex(), glyph.codePoint(), part);
    }

    /**
     * Finds a glyph of an earlier line again, if the same character is still at the same place in the text. If the
     * character is now a part of a ligature, this is the glyph of the ligature. If it has fewer glyphs than before,
     * this can be the last one of them.
     */
    OptionalInt find(Selection earlier) {
        List<Integer> glyphs = glyphsOf(earlier.textIndex());
        if (glyphs.isEmpty()) {
            return OptionalInt.empty();
        }
        int index = glyphs.get(Math.min(earlier.part(), glyphs.size() - 1));
        return glyphs().get(index).glyph().characters().stream().anyMatch(
                character -> character.textIndex() == earlier.textIndex()
                        && character.codePoint() == earlier.codePoint())
                ? OptionalInt.of(index) : OptionalInt.empty();
    }

    /** Returns the indices of all glyphs that stand for the character at a place in the text, from left to right. */
    private List<Integer> glyphsOf(int textIndex) {
        List<Integer> indices = new ArrayList<>();
        for (int i = 0; i < glyphs().size(); i++) {
            for (ResolvedGlyph character : glyphs().get(i).glyph().characters()) {
                if (character.textIndex() == textIndex) {
                    indices.add(i);
                    break;
                }
            }
        }
        return indices;
    }

    /**
     * Returns the number of a glyph among those that stand for its first character, such as "2 of 3", or empty if it is
     * it is the only glyph for its first character. A later character can still be shared.
     */
    Optional<String> part(int index) {
        LineGlyph glyph = glyphs().get(index).glyph();
        if (!glyph.isExpanded()) {
            return Optional.empty();
        }
        List<Integer> glyphs = glyphsOf(glyph.textIndex());
        return glyphs.size() == 1 ? Optional.empty() : Optional.of(glyphs.indexOf(index) + 1 + " of " + glyphs.size());
    }
}
