package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Outline and advance width of a glyph after hinting at one size, relative to its hinted origin with y pointing up.
 *
 * <p>Single points and the advance width are signed 26.6 numbers of pixels, which are exact. Paths and bounds are in
 * pixels. Points keep their order from the font, and on-curve points implied between consecutive off-curve points are
 * not included. A glyph that draws nothing has no contours, but can have an advance width.
 */
final class HintedGlyph implements Outline {

    private final int[] contourEnds;
    private final boolean[] onCurve;
    private final int[] xs;
    private final int[] ys;
    private final int advanceWidth;
    private final DropOutControl[] dropOutControls;

    /** Wraps the arrays without copying them. There is no drop-out control. */
    HintedGlyph(int[] contourEnds, boolean[] onCurve, int[] xs, int[] ys, int advanceWidth) {
        this(contourEnds, onCurve, xs, ys, advanceWidth, disabled(contourEnds.length));
    }

    /**
     * Wraps the arrays without copying them.
     *
     * @param dropOutControls for each contour
     */
    HintedGlyph(int[] contourEnds, boolean[] onCurve, int[] xs, int[] ys, int advanceWidth,
                DropOutControl[] dropOutControls) {
        this.contourEnds = contourEnds;
        this.onCurve = onCurve;
        this.xs = xs;
        this.ys = ys;
        this.advanceWidth = advanceWidth;
        this.dropOutControls = dropOutControls;
    }

    private static DropOutControl[] disabled(int contourCount) {
        DropOutControl[] controls = new DropOutControl[contourCount];
        Arrays.fill(controls, DropOutControl.DISABLED);
        return controls;
    }

    /**
     * Returns the distance between the first two phantom points as a 26.6 number. It is always rounded to whole pixels,
     * even if the glyph is not hinted, and can be negative. Device metrics in {@code hdmx} are not used.
     */
    int advanceWidth() {
        return advanceWidth;
    }

    @Override
    public int contourCount() {
        return contourEnds.length;
    }

    /** Returns the number of the last point of a contour. The next contour starts at the following point. */
    int contourEnd(int contour) {
        return contourEnds[contour];
    }

    /**
     * Returns the drop-out control that the font has selected for a contour, which only matters with one bit per pixel.
     * It can only differ between the components of a composite glyph.
     */
    DropOutControl dropOutControl(int contour) {
        return dropOutControls[contour];
    }

    @Override
    public int pointCount() {
        return onCurve.length;
    }

    /** Returns the size of all arrays in bytes. */
    long arrayBytes() {
        return (long) (Integer.BYTES + Integer.BYTES) * contourEnds.length // The settings are references.
                + (long) (1 + 2 * Integer.BYTES) * onCurve.length;
    }

    /** Tells whether the point is on the curve after hinting, which can change it. */
    boolean onCurve(int point) {
        return onCurve[point];
    }

    /** Returns a coordinate as a 26.6 number. */
    int x(int point) {
        return xs[point];
    }

    /** Returns a coordinate as a 26.6 number. */
    int y(int point) {
        return ys[point];
    }

    /** Passes every contour to the sink like {@link GlyphOutline#traceTo(QuadraticPathSink)}, but in pixels. */
    @Override
    public void traceTo(PathSink sink) {
        GlyphOutline.trace(contourEnds, onCurve, toPixels(xs), toPixels(ys), sink);
    }

    private static double[] toPixels(int[] coordinates) {
        return Arrays.stream(coordinates).mapToDouble(value -> value / (double) F26Dot6.ONE).toArray();
    }
}
