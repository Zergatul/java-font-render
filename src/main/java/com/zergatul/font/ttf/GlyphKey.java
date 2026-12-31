package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Identifies the mask of a glyph or of a color layer by everything that affects its pixels. Equal keys stand for equal
 * masks, no matter in which line, at which whole pixel, in which color or for which characters they are drawn.
 *
 * <p>A key does not refer to the font, so a cache does not keep the font in memory. It only has an object that stands
 * for the face, which is the same for all of its instances and sizes. Reading a font again results in another one.
 *
 * @param face        stands for the face, see {@link FontFace#key()}
 * @param coordinates position in the design space, equal for all instances of the face with the same one
 * @param glyphId     glyph that provides the outline, after all substitutions. For a color layer, this is the glyph of
 *                    the layer, which has the same mask when it is drawn on its own.
 * @param scale       pixels per font unit
 * @param fractionX   resolved position of the glyph origin within its pixel, see {@link GlyphPosition#fractionX()}
 * @param fractionY   the same for the baseline
 * @param rasterizer  configuration of the rasterizer, see {@link Rasterizer#cacheKey()}, and for a hinted glyph
 *                    {@link Rasterizer#hintedCacheKey()}
 */
record GlyphKey(
        FontFace.Key face, NormalizedCoordinates coordinates, int glyphId, double scale, double fractionX,
        double fractionY, Object rasterizer) {

    GlyphKey {
        Objects.requireNonNull(face, "face");
        Objects.requireNonNull(coordinates, "coordinates");
        Objects.requireNonNull(rasterizer, "rasterizer");
        // Records distinguish both zeros, although they are the same position.
        fractionX += 0.0;
        fractionY += 0.0;
    }

    /**
     * Returns the key of a glyph that is rendered from {@link FontInstance#outline(int)}.
     *
     * @param scale    pixels per font unit, see {@link ScaledFont#scale()}
     * @param position resolved position, of which only the fractions count
     */
    static GlyphKey of(
            FontInstance instance, int glyphId, double scale, GlyphPosition position, Rasterizer rasterizer) {
        return new GlyphKey(instance.face().key(), instance.coordinates(), glyphId, scale,
                position.fractionX(), position.fractionY(), rasterizer.cacheKey());
    }

    /**
     * Returns the key of a glyph that is rendered from {@link HintedSize#glyph}, whose origin is always at a whole
     * pixel.
     *
     * @param scale pixels per font unit, which stand for the size that the glyph was hinted for
     */
    static GlyphKey ofHinted(FontInstance instance, int glyphId, double scale, Rasterizer rasterizer) {
        return new GlyphKey(
                instance.face().key(), instance.coordinates(), glyphId, scale, 0, 0, rasterizer.hintedCacheKey());
    }
}
