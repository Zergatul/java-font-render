package com.zergatul.font.ttf;

import java.util.Arrays;

/** Changes hinted glyphs for tests. */
final class HintedGlyphs {

    private HintedGlyphs() {}

    /**
     * Returns the same glyph with other settings.
     *
     * @param controls for each contour, or a single one for all of them
     */
    static HintedGlyph withDropOutControl(HintedGlyph glyph, DropOutControl... controls) {
        int count = glyph.pointCount();
        int[] ends = new int[glyph.contourCount()];
        Arrays.setAll(ends, glyph::contourEnd);
        boolean[] onCurve = new boolean[count];
        int[] xs = new int[count];
        int[] ys = new int[count];
        for (int i = 0; i < count; i++) {
            onCurve[i] = glyph.onCurve(i);
            xs[i] = glyph.x(i);
            ys[i] = glyph.y(i);
        }
        DropOutControl[] all = new DropOutControl[ends.length];
        Arrays.setAll(all, i -> controls.length == 1 ? controls[0] : controls[i]);
        return new HintedGlyph(ends, onCurve, xs, ys, glyph.advanceWidth(), all);
    }
}
