package com.zergatul.font.ttf;

/**
 * Glyph with its own contours, or with a header but no contours at all.
 *
 * <p>Points keep their numbers and order from the font, with absolute coordinates in font units.
 * On-curve points implied between consecutive off-curve points are not included. Instructions are skipped.
 */
final class SimpleGlyph implements Glyph {

    private static final int ON_CURVE_POINT = 0x01;
    private static final int X_SHORT_VECTOR = 0x02;
    private static final int Y_SHORT_VECTOR = 0x04;
    private static final int REPEAT_FLAG = 0x08;
    private static final int X_IS_SAME_OR_POSITIVE = 0x10;
    private static final int Y_IS_SAME_OR_POSITIVE = 0x20;
    private static final int OVERLAP_SIMPLE = 0x40;
    private static final int RESERVED = 0x80; // used for cubic control points in experimental fonts

    private final GlyphBounds bounds;
    private final int[] contourEnds;
    private final boolean[] onCurve;
    private final int[] xs;
    private final int[] ys;
    private final boolean overlap;

    private SimpleGlyph(
            GlyphBounds bounds, int[] contourEnds, boolean[] onCurve, int[] xs, int[] ys, boolean overlap) {
        this.bounds = bounds;
        this.contourEnds = contourEnds;
        this.onCurve = onCurve;
        this.xs = xs;
        this.ys = ys;
        this.overlap = overlap;
    }

    /** Reads the rest of the glyph description from a reader positioned after the glyph header. */
    static SimpleGlyph read(FontReader glyph, int contourCount, GlyphBounds bounds) throws FontFormatException {
        if (contourCount == 0) {
            // The header alone is valid. An optional instruction stream can adjust phantom points.
            if (glyph.remaining() >= 2) {
                glyph.skip(glyph.readUInt16());
            }
            return new SimpleGlyph(bounds, new int[0], new boolean[0], new int[0], new int[0], false);
        }
        int[] contourEnds = readContourEnds(glyph, contourCount);
        int pointCount = contourEnds[contourCount - 1] + 1;
        glyph.skip(glyph.readUInt16()); // instructions

        int[] flags = readFlags(glyph, pointCount);
        int[] xs = readCoordinates(glyph, flags, X_SHORT_VECTOR, X_IS_SAME_OR_POSITIVE);
        int[] ys = readCoordinates(glyph, flags, Y_SHORT_VECTOR, Y_IS_SAME_OR_POSITIVE);
        boolean[] onCurve = new boolean[pointCount];
        for (int i = 0; i < pointCount; i++) {
            onCurve[i] = (flags[i] & ON_CURVE_POINT) != 0;
        }
        // Only the first flag is meaningful for overlaps.
        return new SimpleGlyph(bounds, contourEnds, onCurve, xs, ys, (flags[0] & OVERLAP_SIMPLE) != 0);
    }

    private static int[] readContourEnds(FontReader glyph, int contourCount) throws FontFormatException {
        int[] contourEnds = new int[contourCount];
        int previous = -1;
        for (int i = 0; i < contourCount; i++) {
            int position = glyph.position();
            int end = glyph.readUInt16();
            if (end <= previous) {
                throw glyph.error(position, "contour " + i + " ends at point " + end
                        + ", which is not after the previous end point " + previous);
            }
            contourEnds[i] = end;
            previous = end;
        }
        return contourEnds;
    }

    private static int[] readFlags(FontReader glyph, int pointCount) throws FontFormatException {
        int[] flags = new int[pointCount];
        int count = 0;
        while (count < pointCount) {
            int position = glyph.position();
            int flag = glyph.readUInt8();
            if ((flag & RESERVED) != 0) {
                // Ignoring the bit would silently turn cubic curves into quadratic ones.
                throw glyph.error(position, "unsupported reserved bit 7 in the flag of point " + count);
            }
            int run = 1;
            if ((flag & REPEAT_FLAG) != 0) {
                run += glyph.readUInt8();
            }
            if (run > pointCount - count) {
                throw glyph.error(position, "flag of point " + count + " applies to " + run + " points, but only "
                        + (pointCount - count) + " remain");
            }
            for (int i = 0; i < run; i++) {
                flags[count++] = flag;
            }
        }
        return flags;
    }

    /** Sums up the deltas of one axis. An int cannot overflow, because there are at most 65536 deltas of 16 bits. */
    private static int[] readCoordinates(FontReader glyph, int[] flags, int shortVector, int sameOrPositive)
            throws FontFormatException {
        int[] coordinates = new int[flags.length];
        int value = 0; // Continues across contours.
        for (int i = 0; i < flags.length; i++) {
            boolean isSameOrPositive = (flags[i] & sameOrPositive) != 0;
            if ((flags[i] & shortVector) != 0) {
                int magnitude = glyph.readUInt8();
                value += isSameOrPositive ? magnitude : -magnitude;
            } else if (!isSameOrPositive) {
                value += glyph.readInt16();
            }
            coordinates[i] = value;
        }
        return coordinates;
    }

    GlyphBounds bounds() {
        return bounds;
    }

    int contourCount() {
        return contourEnds.length;
    }

    /** Returns the number of the last point of a contour. The next contour starts at the following point. */
    int contourEnd(int contour) {
        return contourEnds[contour];
    }

    int pointCount() {
        return onCurve.length;
    }

    /** Tells whether the point is on the curve. Otherwise, it is a control point of a quadratic curve. */
    boolean onCurve(int point) {
        return onCurve[point];
    }

    int x(int point) {
        return xs[point];
    }

    int y(int point) {
        return ys[point];
    }

    /** Tells whether the font declares that contours could overlap. Fonts are not required to declare it. */
    boolean overlap() {
        return overlap;
    }

    /**
     * Returns the outline with every point moved by its deltas. Everything else stays the same, and the
     * {@linkplain #bounds() declared bounds} have no influence.
     *
     * @param glyphId ID of this glyph
     * @param deltas  deltas for this glyph. Those of the phantom points are not used.
     * @throws IllegalArgumentException if the deltas are for another number of points
     */
    GlyphOutline outline(int glyphId, GlyphDeltas deltas) {
        GlyphDeltas.checkPointCount(this, deltas.pointCount());
        double[] movedXs = new double[xs.length];
        double[] movedYs = new double[ys.length];
        for (int i = 0; i < xs.length; i++) {
            movedXs[i] = xs[i] + deltas.x(i);
            movedYs[i] = ys[i] + deltas.y(i);
        }
        // Neither class changes the other arrays, so both can use them.
        return new GlyphOutline(contourEnds, onCurve, movedXs, movedYs, overlap, glyphId);
    }
}
