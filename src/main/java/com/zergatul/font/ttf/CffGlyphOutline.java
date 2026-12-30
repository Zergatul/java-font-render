package com.zergatul.font.ttf;

/**
 * Contours of a glyph in a {@code CFF} or {@code CFF2} table in font units, with the matrix of the font applied. The
 * lines and cubic curves are those of the {@linkplain #charString charstring}. Transforming their points does not
 * change the curves in any other way, so nothing is approximated.
 */
final class CffGlyphOutline implements FaceOutline {

    private final int glyphId;
    private final CharStringOutline charString;
    private final CffMatrix matrix; // to font units

    private CffGlyphOutline(int glyphId, CharStringOutline charString, CffMatrix matrix) {
        this.glyphId = glyphId;
        this.charString = charString;
        this.matrix = matrix;
    }

    /**
     * Interprets the charstring of a glyph and transforms it to font units. A problem with a glyph, or with its font
     * dictionary, does not affect glyphs that do not use the same data.
     *
     * @param unitsPerEm size of the em in {@code head}. The matrix does not have to match it.
     * @throws FontFormatException       if the charstring or its font dictionary is malformed or not supported, if the
     *                                   matrix is not invertible, or if the result is too large to be represented
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    static CffGlyphOutline read(CharStringTable table, int glyphId, int unitsPerEm) throws FontFormatException {
        CffMatrix matrix = table.fontMatrix(glyphId);
        try {
            if (!matrix.isInvertible()) {
                throw new FontFormatException("font matrix is not invertible");
            }
            CffGlyphOutline outline = new CffGlyphOutline(glyphId, table.outline(glyphId), matrix.scale(unitsPerEm));
            if (!outline.matrix.isFinite() || !outline.isFinite()) {
                throw new FontFormatException("font matrix makes the outline too large");
            }
            return outline;
        } catch (FontFormatException e) {
            throw new FontFormatException("glyph " + glyphId + ": " + e.getMessage());
        }
    }

    /** Returns the same contours in the units of the charstring. Only {@code CFF} also has a width there. */
    CharStringOutline charString() {
        return charString;
    }

    /** Returns the transformation from the units of the charstring to font units. */
    CffMatrix matrix() {
        return matrix;
    }

    /** Returns the glyph itself. CFF glyphs always have their own metrics. */
    @Override
    public int metricsGlyphId() {
        return glyphId;
    }

    @Override
    public int contourCount() {
        return charString.contourCount();
    }

    @Override
    public int pointCount() {
        return charString.pointCount();
    }

    @Override
    public long arrayBytes() {
        return charString.arrayBytes();
    }

    /** Passes the same calls to the sink as {@link CharStringOutline#traceTo(CubicPathSink)}, but in font units. */
    void traceTo(CubicPathSink sink) {
        charString.traceTo(new CubicPathSink() {
            @Override
            public void moveTo(double x, double y) {
                sink.moveTo(matrix.x(x, y), matrix.y(x, y));
            }

            @Override
            public void lineTo(double x, double y) {
                sink.lineTo(matrix.x(x, y), matrix.y(x, y));
            }

            @Override
            public void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x,
                                double y) {
                sink.cubicTo(matrix.x(control1X, control1Y), matrix.y(control1X, control1Y),
                        matrix.x(control2X, control2Y), matrix.y(control2X, control2Y),
                        matrix.x(x, y), matrix.y(x, y));
            }

            @Override
            public void closePath() {
                sink.closePath();
            }
        });
    }

    @Override
    public void traceTo(PathSink sink) {
        traceTo((CubicPathSink) sink);
    }

    private boolean isFinite() {
        var check = new CubicPathSink() {
            private boolean finite = true;

            @Override
            public void moveTo(double x, double y) {
                finite &= Double.isFinite(x) && Double.isFinite(y);
            }

            @Override
            public void lineTo(double x, double y) {
                moveTo(x, y);
            }

            @Override
            public void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x,
                                double y) {
                moveTo(control1X, control1Y);
                moveTo(control2X, control2Y);
                moveTo(x, y);
            }

            @Override
            public void closePath() {}
        };
        traceTo(check);
        return check.finite;
    }
}
