package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Identifies the mask of a glyph or of a color layer by everything that affects its pixels. Equal keys stand for equal
 * masks, no matter in which line, at which whole pixel, in which color or for which characters they are drawn. Use it as
 * the key of a map to rasterize every mask only once.
 *
 * <p>Keys are immutable and compare by value, so several threads can share them. They do not refer to the font, so a
 * cache does not keep the font in memory. Keys of different {@link FontFace} objects are never equal, even if both come
 * from the same file. For a variable font, they distinguish the settings, but not {@link FontInstance} objects with the
 * same ones.
 */
public final class GlyphKey {

    // The object that stands for the face is the same for all of its instances and sizes.

    private final FontFace.Key face;
    private final NormalizedCoordinates coordinates;
    private final int glyphId;
    private final double scale;
    private final double fractionX;
    private final double fractionY;
    private final Object rasterizer;

    /** The accessors describe the parameters. */
    GlyphKey(
            FontFace.Key face, NormalizedCoordinates coordinates, int glyphId, double scale, double fractionX,
            double fractionY, Object rasterizer) {
        this.face = Objects.requireNonNull(face, "face");
        this.coordinates = Objects.requireNonNull(coordinates, "coordinates");
        this.glyphId = glyphId;
        this.scale = scale;
        // Comparing distinguishes both zeros, although they are the same position.
        this.fractionX = fractionX + 0.0;
        this.fractionY = fractionY + 0.0;
        this.rasterizer = Objects.requireNonNull(rasterizer, "rasterizer");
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

    /**
     * Tells whether the glyph comes from a face, at any size and with any settings of a variable font. Use this to
     * remove everything of this face from a cache that several of them share. In a line with fallback fonts, every
     * glyph has a key from its own font.
     *
     * @param face the face to compare with
     * @return whether the outline of the glyph belongs to exactly this object
     */
    public boolean isFrom(FontFace face) {
        return this.face == face.key();
    }

    /** Returns the object that stands for the face, see {@link FontFace#key()}. */
    FontFace.Key face() {
        return face;
    }

    /** Returns the position in the design space, equal for all instances of the face with the same one. */
    NormalizedCoordinates coordinates() {
        return coordinates;
    }

    /**
     * Returns the glyph that provides the outline, after all substitutions. For a color layer, this is the glyph of the
     * layer, which has the same mask when it is drawn on its own.
     */
    int glyphId() {
        return glyphId;
    }

    /** Returns the pixels per font unit. */
    double scale() {
        return scale;
    }

    /** Returns the resolved position of the glyph origin within its pixel, see {@link GlyphPosition#fractionX()}. */
    double fractionX() {
        return fractionX;
    }

    /** Returns the same as {@link #fractionX()} for the baseline. */
    double fractionY() {
        return fractionY;
    }

    /**
     * Returns the configuration of the rasterizer, see {@link Rasterizer#cacheKey()}, and for a hinted glyph
     * {@link Rasterizer#hintedCacheKey()}.
     */
    Object rasterizer() {
        return rasterizer;
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof GlyphKey that
                && glyphId == that.glyphId
                && Double.compare(scale, that.scale) == 0
                && Double.compare(fractionX, that.fractionX) == 0
                && Double.compare(fractionY, that.fractionY) == 0
                && face.equals(that.face)
                && coordinates.equals(that.coordinates)
                && rasterizer.equals(that.rasterizer);
    }

    @Override
    public int hashCode() {
        int hash = face.hashCode();
        hash = 31 * hash + coordinates.hashCode();
        hash = 31 * hash + glyphId;
        hash = 31 * hash + Double.hashCode(scale);
        hash = 31 * hash + Double.hashCode(fractionX);
        hash = 31 * hash + Double.hashCode(fractionY);
        return 31 * hash + rasterizer.hashCode();
    }

    @Override
    public String toString() {
        return "GlyphKey[face=" + face + ", coordinates=" + coordinates + ", glyphId=" + glyphId + ", scale=" + scale
                + ", fractionX=" + fractionX + ", fractionY=" + fractionY + ", rasterizer=" + rasterizer + "]";
    }
}
