package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * {@link HintedFace} at one size, which can hint any number of glyphs. Every glyph starts with the same state after
 * {@code prep}, so the result does not depend on the order.
 */
final class HintedSize {

    private static final int MAX_POINTS = HintZone.MAX_POINTS - HintZone.PHANTOM_POINTS;

    /** What {@code prep} has left behind, for inspection. */
    final HintState state;

    private final HintedFace face;

    HintedSize(HintedFace face, HintState state) {
        this.face = face;
        this.state = state;
    }

    /**
     * Reads a glyph and runs its instructions. The result is the one of FreeType for {@code FT_LOAD_TARGET_MONO} with
     * version 35 of the interpreter:
     *
     * <ul>
     * <li>Without instructions, points are only scaled, but the origin and the advance width are still rounded to whole
     *     pixels before the outline is moved to the origin.
     * <li>If {@code prep} has {@linkplain HintState#skipsGlyphs disabled} the programs of glyphs, the outline is moved
     *     by the exact origin instead.
     * <li>Without contours, there is an advance width but no outline. Instructions of such a glyph are not run.
     * </ul>
     *
     * @throws FontFormatException       if the glyph is malformed, if its program fails, or if it is a composite glyph,
     *                                   which is not supported yet. Other glyphs can still work. There is no fallback
     *                                   to an outline without hinting.
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    HintedGlyph glyph(int glyphId) throws FontFormatException {
        return switch (face.glyph(glyphId)) {
            case CompositeGlyph _ -> throw error(glyphId, "hinting does not support composite glyphs yet");
            case SimpleGlyph simple when simple.contourCount() > 0 -> hint(glyphId, simple);
            case Glyph.Empty _, SimpleGlyph _ -> empty(glyphId);
        };
    }

    /** As in FreeType, the declared bounds of a glyph without contours do not count. */
    private HintedGlyph empty(int glyphId) {
        int[] phantoms = face.phantomPoints(glyphId, 0, 0);
        int origin = F26Dot6.scale(phantoms[0], state.scale);
        int advance = F26Dot6.scale(phantoms[2], state.scale);
        return new HintedGlyph(new int[0], new boolean[0], new int[0], new int[0], F26Dot6.round(advance - origin));
    }

    private HintedGlyph hint(int glyphId, SimpleGlyph glyph) throws FontFormatException {
        int count = glyph.pointCount();
        if (count > MAX_POINTS) {
            throw error(glyphId, "hinting supports up to " + MAX_POINTS + " points, but there are " + count);
        }
        int[] contourEnds = new int[glyph.contourCount()];
        Arrays.setAll(contourEnds, glyph::contourEnd);
        HintZone points = zone(glyphId, glyph, contourEnds);
        if (state.skipsGlyphs()) {
            return finish(contourEnds, points, points.originalX, points.originalY);
        }
        HintProgram program = face.program(glyphId);
        if (program.bytes().length > 0) {
            try {
                points = HintInterpreter.runGlyph(program, state, points).points();
            } catch (FontFormatException e) {
                throw error(glyphId, e.getMessage());
            }
        }
        return finish(contourEnds, points, points.currentX, points.currentY);
    }

    private HintZone zone(int glyphId, SimpleGlyph glyph, int[] contourEnds) {
        int count = glyph.pointCount();
        boolean[] onCurve = new boolean[count];
        int[] coordinates = new int[2 * (count + HintZone.PHANTOM_POINTS)];
        for (int i = 0; i < count; i++) {
            onCurve[i] = glyph.onCurve(i);
            coordinates[2 * i] = glyph.x(i);
            coordinates[2 * i + 1] = glyph.y(i);
        }
        int[] phantoms = face.phantomPoints(glyphId, glyph.bounds().xMin(), glyph.bounds().yMax());
        System.arraycopy(phantoms, 0, coordinates, 2 * count, phantoms.length);
        return HintZone.glyph(state.scale, contourEnds, onCurve, coordinates);
    }

    /** Moves the first phantom point to the origin. Its y coordinate does not count, even if the program changes it. */
    private static HintedGlyph finish(int[] contourEnds, HintZone points, int[] xs, int[] ys) {
        int count = points.outlineCount();
        int origin = xs[count];
        int[] movedXs = new int[count];
        Arrays.setAll(movedXs, i -> xs[i] - origin);
        return new HintedGlyph(contourEnds, Arrays.copyOf(points.onCurve, count), movedXs, Arrays.copyOf(ys, count),
                F26Dot6.round(xs[count + 1] - origin));
    }

    private static FontFormatException error(int glyphId, String message) {
        return new FontFormatException("glyph " + glyphId + ": " + message);
    }
}
