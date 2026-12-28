package com.zergatul.font.ttf;

/**
 * Adjustments of the values in {@code GPOS} at one position in the design space. The font refers to them next to each
 * value, and their data is in the {@link GdefTable#variationStore store} of {@code GDEF}. All lookups of an instance
 * share one object, so the scalars of the regions are only calculated once. It is immutable.
 *
 * <p>These references are optional and only read when a glyph needs the value. If one is malformed, only this value
 * stays that of the default instance.
 */
final class GposVariations {

    /** Keeps the values of the default instance, and does not even look at the references. */
    static final GposVariations NONE = new GposVariations(null);

    /**
     * Limits the work for one value. Many lookups can apply to the same glyph, and each could otherwise refer to a list
     * with as many regions as fit in the font. Real fonts have far fewer, because a value only needs about as many as
     * there are master designs.
     */
    static final int MAX_REGIONS = 1 << 10;

    /** Marks a reference to a delta set. Conventional device tables for certain sizes have other formats. */
    private static final int VARIATION_INDEX = 0x8000;

    private final RegionScalars scalars; // null if nothing varies

    private GposVariations(RegionScalars scalars) {
        this.scalars = scalars;
    }

    /** @param scalars those of the store in {@code GDEF} at the position */
    static GposVariations of(RegionScalars scalars) {
        return new GposVariations(scalars);
    }

    /**
     * Returns a value at this position. The adjustment is rounded to whole units, where a tie goes to the greater
     * number, and the result is limited to the range that the value can have in the font.
     *
     * @param value  16-bit value of the default instance
     * @param parent table that the offset is relative to, whose reader is behind the last field of its own data
     * @param offset offset of the reference or device table, or 0 if there is none
     */
    int adjust(int value, FontReader parent, int offset) {
        return Math.clamp(value + Math.round(delta(parent, offset)), Short.MIN_VALUE, Short.MAX_VALUE);
    }

    /** Preserve fractions until the distance between two anchors is known. */
    double anchor(int value, FontReader parent, int offset) {
        return Math.clamp(value + delta(parent, offset), Short.MIN_VALUE, Short.MAX_VALUE);
    }

    private double delta(FontReader parent, int offset) {
        if (scalars == null || offset == 0) {
            return 0;
        }
        try {
            FontReader table = LayoutTable.open(parent, offset, parent.position(), "variation index");
            int outer = table.readUInt16();
            int inner = table.readUInt16();
            if (table.readUInt16() != VARIATION_INDEX) {
                return 0;
            }
            return scalars.delta(outer, inner, MAX_REGIONS);
        } catch (FontFormatException _) {
            return 0;
        }
    }
}
