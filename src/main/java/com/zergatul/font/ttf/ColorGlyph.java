package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Glyph as it appears in color. If the font has color layers for it, they replace its own outline, which can have a
 * completely different shape. Any other glyph consists of a single layer with its own outline in the foreground color.
 *
 * <p>Layers are drawn at the origin of the glyph. The metrics always come from the glyph itself and never from its
 * layers, so colors do not affect the layout.
 *
 * <p>Outlines of layers are read one at a time. If one of them is malformed, or if all of them
 * together are too complex, a synchronous draw fails after the target has already received the ones below it.
 * A deferred draw delivers layers only in complete groups. The glyph is still available without colors from
 * {@link FontInstance#outline}.
 *
 * <p>Drawing with a {@link GlyphCache} fails in the same cases, whatever the cache contains. The first complete draw,
 * or calculation of the bounds, therefore reads all layers. After that, only those that are not in the cache are read.
 *
 * <p>In an instance of a variable font, the outline of every layer varies on its own and is relative to its own origin.
 * The layers themselves and their colors stay the same.
 */
final class ColorGlyph {

    /** Largest number of layers that can be drawn. The most complex emoji of common fonts have about 100. */
    static final int MAX_LAYERS = 1024;

    /**
     * Limit on the sum of {@link #complexity} for all layers. Layers can refer to the same outlines, so a small file
     * could otherwise require a lot of work.
     */
    static final int MAX_COMPLEXITY = 1 << 20;

    private final FontInstance instance;
    private final boolean colored;
    private final List<ColorLayer> layers;
    private final FaceOutline ownOutline; // null if it is not known yet, or not used
    // Whether all outlines were read without a problem, which cannot change afterward. Several threads can find it out.
    private volatile boolean isChecked;

    /**
     * @param layers     color layers, or an empty list if the glyph has none or should not use them
     * @param ownOutline outline of the glyph itself if it has already been read, or null
     */
    ColorGlyph(FontInstance instance, int glyphId, List<ColorLayer> layers, FaceOutline ownOutline) {
        this.instance = instance;
        colored = !layers.isEmpty();
        this.layers = colored ? layers : List.of(new ColorLayer(glyphId, ColorLayer.FOREGROUND));
        this.ownOutline = colored ? null : ownOutline;
    }

    /** Returns the font of the glyph and its layers. */
    FontFace face() {
        return instance.face();
    }

    /** Tells whether the glyph is drawn from color layers. All of them can still use the foreground color. */
    boolean isColored() {
        return colored;
    }

    /** Returns the layers from bottom to top. There is always at least one. The list is unmodifiable. */
    List<ColorLayer> layers() {
        return layers;
    }

    /**
     * Resolves the color of a layer.
     *
     * @throws IllegalArgumentException if the selected palette does not exist
     */
    int color(ColorLayer layer, GlyphColors colors) {
        if (layer.usesForeground()) {
            return colors.foreground();
        }
        FontFace face = instance.face();
        CpalTable palettes = face.palettes().orElseThrow(); // Without them, there are no such layers.
        int palette = colors.palettes().paletteIndex(face);
        if (palette < 0 || palette >= palettes.paletteCount()) {
            throw new IllegalArgumentException(
                    "Palette " + palette + " does not exist, the font has " + palettes.paletteCount());
        }
        return palettes.color(palette, layer.paletteIndex());
    }

    /** Estimates the effort of reading an outline, which does not only depend on the points that are left in it. */
    static int complexity(FaceOutline outline) {
        int components = outline instanceof GlyphOutline glyph ? glyph.componentCount() : 0;
        return 1 + outline.pointCount() + components;
    }

    /**
     * Reads the outlines of all layers and passes them to the target from bottom to top, including empty ones.
     *
     * @throws FontFormatException if a layer is malformed, or if the layers exceed {@link #MAX_LAYERS},
     *                             {@link #MAX_COMPLEXITY} or the {@link VariationBudget} for all of them together
     */
    void readOutlines(BiConsumer<ColorLayer, FaceOutline> target) throws FontFormatException {
        if (ownOutline != null) {
            target.accept(layers.getFirst(), ownOutline);
            return;
        }
        if (layers.size() > MAX_LAYERS) {
            throw new FontFormatException("color glyph has more than " + MAX_LAYERS + " layers");
        }
        long complexity = 0;
        Optional<VariationBudget> budget = Optional.of(VariationBudget.layers());
        for (ColorLayer layer : layers) {
            FaceOutline outline = instance.outline(layer.glyphId(), budget);
            complexity += complexity(outline);
            if (complexity > MAX_COMPLEXITY) {
                throw new FontFormatException("layers of color glyph are too complex");
            }
            target.accept(layer, outline);
        }
        isChecked = true;
    }

    /**
     * Calculates the smallest box around the outlines of all layers in font units, regardless of their colors. Layers
     * whose own bounds have no area are ignored, and the result is empty if there are no others.
     *
     * @throws FontFormatException see {@link #readOutlines}
     */
    Optional<OutlineBounds> bounds() throws FontFormatException {
        double[] box = {
                Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY };
        readOutlines((_, outline) -> outline.bounds().filter(OutlineBounds::hasArea).ifPresent(bounds -> {
            box[0] = Math.min(box[0], bounds.xMin());
            box[1] = Math.min(box[1], bounds.yMin());
            box[2] = Math.max(box[2], bounds.xMax());
            box[3] = Math.max(box[3], bounds.yMax());
        }));
        return box[0] > box[2] ? Optional.empty() : Optional.of(new OutlineBounds(box[0], box[1], box[2], box[3]));
    }

    /**
     * Renders the layers from bottom to top and passes each mask to the target. Layers with an empty mask are skipped,
     * but not those with a transparent color. Only one mask is created at a time.
     *
     * @param scale    pixels per font unit
     * @param position origin of the glyph, which all layers share
     * @throws FontFormatException      see {@link #readOutlines}
     * @throws IllegalArgumentException if the rasterizer rejects a layer, or if the selected palette does not exist
     */
    void draw(Rasterizer rasterizer, double scale, GlyphPosition position, GlyphColors colors,
            Consumer<LayerMask> target) throws FontFormatException {
        readOutlines((layer, outline) -> {
            PlacedMask placed = rasterizer.rasterizeAt(outline, scale, position);
            if (placed.mask().coverage().length > 0) {
                target.accept(new LayerMask(layer, placed, color(layer, colors)));
            }
        });
    }

    /**
     * Draws the same layers in the same order, but takes their masks from a cache. Layers for which it returns null are
     * skipped.
     *
     * @throws FontFormatException      see {@link #readOutlines}. The target has then received the layers below.
     * @throws IllegalArgumentException if the rasterizer rejects a layer that is not in the cache, or if the selected
     *                                  palette does not exist
     */
    <T> void draw(Rasterizer rasterizer, double scale, GlyphPosition position, GlyphColors colors, GlyphCache<T> cache,
            Consumer<CachedLayer<T>> target) throws FontFormatException {
        if (isChecked) {
            for (ColorLayer layer : layers) {
                draw(layer, () -> readChecked(layer), rasterizer, scale, position, colors, cache, target);
            }
        } else {
            readOutlines((layer, outline) ->
                    draw(layer, () -> outline, rasterizer, scale, position, colors, cache, target));
        }
    }

    private <T> void draw(
            ColorLayer layer, Supplier<FaceOutline> outline, Rasterizer rasterizer, double scale,
            GlyphPosition position, GlyphColors colors, GlyphCache<T> cache, Consumer<CachedLayer<T>> target) {
        T entry = cache.getOrCreate(
                GlyphKey.of(instance, layer.glyphId(), scale, position, rasterizer),
                () -> rasterizer.rasterize(outline.get(), scale, position.fractionX(), position.fractionY()));
        if (entry != null) {
            target.accept(new CachedLayer<>(
                    layer, new CachedMask<>(position.x(), position.baselineY(), entry), color(layer, colors)));
        }
    }

    /**
     * Returns the same layers in the same order without rasterizing them. The list is unmodifiable and also contains
     * the layers whose masks are empty, because this is not known yet.
     *
     * <p>If the layers have already been checked, their outlines are only read for a {@link DeferredMask#request}.
     * Otherwise, all of them are read right away, and are kept for the requests.
     *
     * @throws FontFormatException      see {@link #readOutlines}
     * @throws IllegalArgumentException if the selected palette does not exist, also if its layers are empty
     */
    List<DeferredLayer> defer(Rasterizer rasterizer, double scale, GlyphPosition position, GlyphColors colors)
            throws FontFormatException {
        List<DeferredLayer> deferred = new ArrayList<>(layers.size());
        if (isChecked) {
            for (ColorLayer layer : layers) {
                deferred.add(defer(layer, () -> readChecked(layer), rasterizer, scale, position, colors));
            }
        } else {
            readOutlines((layer, outline) ->
                    deferred.add(defer(layer, () -> outline, rasterizer, scale, position, colors)));
        }
        return Collections.unmodifiableList(deferred);
    }

    private DeferredLayer defer(
            ColorLayer layer, Supplier<FaceOutline> outline, Rasterizer rasterizer, double scale,
            GlyphPosition position, GlyphColors colors) {
        GlyphKey key = GlyphKey.of(instance, layer.glyphId(), scale, position, rasterizer);
        return new DeferredLayer(
                layer, new DeferredMask(position, key, outline, rasterizer), color(layer, colors));
    }

    /** Reads a layer again that is known to be usable, also together with all others. */
    private FaceOutline readChecked(ColorLayer layer) {
        try {
            return instance.outline(layer.glyphId());
        } catch (FontFormatException e) {
            throw new IllegalStateException("Glyph " + layer.glyphId() + " has changed", e);
        }
    }
}
