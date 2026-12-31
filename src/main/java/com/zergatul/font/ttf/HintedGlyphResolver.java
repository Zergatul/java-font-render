package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Hints a glyph together with all of its components at one size. An instance resolves a single glyph.
 *
 * <p>This is the counterpart of {@link OutlineResolver} with 26.6 numbers of pixels. The order of all steps matters,
 * because each one rounds its result, and it is the one of FreeType:
 *
 * <ol>
 * <li>Every component is scaled and runs its own program before anything else, starting with the innermost ones.
 * <li>The matrix of the component applies to its points, and then the component is moved. If the font asks for it, this
 *     offset is rounded to whole pixels.
 * <li>The program of the composite glyph sees the result as its original outline.
 * </ol>
 *
 * <p>The phantom points belong to the outline of the glyph itself and do not follow its placement as a component. Those
 * of a composite glyph without its own program are not even rounded.
 *
 * <p>Glyphs are read again for every reference to them, so limits apply to the total number of components, points and
 * steps of all programs.
 */
final class HintedGlyphResolver {

    private static final int MAX_POINTS = HintZone.MAX_POINTS - HintZone.PHANTOM_POINTS;

    private final HintedFace face;
    private final boolean runsPrograms;
    private final DropOutControl preparedDropOut; // for every glyph unless its program changes it
    private final HintWork work;
    private HintState state; // after the latest program
    private int steps; // of all programs so far, see HintInterpreter.MAX_STEPS

    private final int[] path = new int[OutlineResolver.MAX_DEPTH]; // composite glyphs, from the outermost
    private int depth;
    private int componentCount;

    private int[] contourEnds = new int[0];
    private DropOutControl[] dropOutControls = new DropOutControl[0]; // of each contour
    private int contourCount;
    private boolean[] onCurve = new boolean[0];
    private int[] xs = new int[0];
    private int[] ys = new int[0];
    private int pointCount;

    private HintedGlyphResolver(HintedFace face, HintState state, HintWork work) {
        this.face = face;
        this.work = work;
        this.runsPrograms = !state.skipsGlyphs();
        this.preparedDropOut = DropOutControl.of(state.graphics.forGlyph());
        this.state = state;
    }

    /**
     * Reads a glyph and everything it refers to, and runs their programs.
     *
     * @param state after {@code prep}
     * @param work  receives the steps of all programs, also if this fails
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    static HintedGlyph resolve(HintedFace face, HintState state, int glyphId, HintWork work)
            throws FontFormatException {
        HintedGlyphResolver resolver = new HintedGlyphResolver(face, state, work);
        return resolver.finish(resolver.append(glyphId));
    }

    /** Moves the first phantom point to the origin. Its y coordinate does not count, even if a program changes it. */
    private HintedGlyph finish(int[] phantoms) {
        int origin = phantoms[0];
        int[] movedXs = new int[pointCount];
        Arrays.setAll(movedXs, i -> xs[i] - origin);
        return new HintedGlyph(Arrays.copyOf(contourEnds, contourCount), Arrays.copyOf(onCurve, pointCount), movedXs,
                Arrays.copyOf(ys, pointCount), F26Dot6.round(phantoms[2] - origin),
                Arrays.copyOf(dropOutControls, contourCount));
    }

    /** Appends the outline of a glyph and returns x and y of each of its phantom points in turn. */
    private int[] append(int glyphId) throws FontFormatException {
        return switch (face.glyph(glyphId)) {
            case SimpleGlyph simple when simple.contourCount() > 0 -> appendContours(glyphId, simple);
            case CompositeGlyph composite -> appendComponents(glyphId, composite);
            // As in FreeType, the declared bounds of a glyph without contours do not count.
            case Glyph.Empty _, SimpleGlyph _ -> scale(face.phantomPoints(glyphId, 0, 0));
        };
    }

    private int[] appendContours(int glyphId, SimpleGlyph glyph) throws FontFormatException {
        int count = glyph.pointCount();
        int newPointCount = pointCount + count;
        if (newPointCount > MAX_POINTS) {
            throw error(glyphId, "hinting supports up to " + MAX_POINTS + " points, but there are " + newPointCount);
        }
        if (newPointCount > xs.length) {
            int capacity = Math.max(newPointCount, Math.min(xs.length * 2, MAX_POINTS));
            onCurve = Arrays.copyOf(onCurve, capacity);
            xs = Arrays.copyOf(xs, capacity);
            ys = Arrays.copyOf(ys, capacity);
        }
        int newContourCount = contourCount + glyph.contourCount();
        if (newContourCount > contourEnds.length) {
            contourEnds = Arrays.copyOf(contourEnds, Math.max(newContourCount, contourEnds.length * 2));
            dropOutControls = Arrays.copyOf(dropOutControls, contourEnds.length);
        }

        int[] ends = new int[glyph.contourCount()];
        for (int i = 0; i < ends.length; i++) {
            ends[i] = glyph.contourEnd(i);
            contourEnds[contourCount + i] = pointCount + ends[i];
        }
        boolean[] flags = new boolean[count];
        int[] coordinates = new int[2 * (count + HintZone.PHANTOM_POINTS)];
        for (int i = 0; i < count; i++) {
            flags[i] = glyph.onCurve(i);
            coordinates[2 * i] = glyph.x(i);
            coordinates[2 * i + 1] = glyph.y(i);
        }
        int[] phantoms = face.phantomPoints(glyphId, glyph.bounds().xMin(), glyph.bounds().yMax());
        System.arraycopy(phantoms, 0, coordinates, 2 * count, phantoms.length);
        HintZone points = HintZone.glyph(state.scale, ends, flags, coordinates);

        int firstPoint = pointCount;
        int firstContour = contourCount;
        pointCount = newPointCount;
        contourCount = newContourCount;
        Arrays.fill(dropOutControls, firstContour, contourCount, preparedDropOut);
        if (!runsPrograms) {
            return store(firstPoint, points, points.originalX, points.originalY);
        }
        HintProgram program = face.program(glyphId);
        if (program.bytes().length > 0) {
            points = run(glyphId, program, points, firstContour);
        }
        return store(firstPoint, points, points.currentX, points.currentY);
    }

    private int[] appendComponents(int glyphId, CompositeGlyph glyph) throws FontFormatException {
        // Only glyphs on the current path form a cycle. Other glyphs can be used any number of times.
        for (int i = 0; i < depth; i++) {
            if (path[i] == glyphId) {
                throw error(glyphId, "glyph is a component of itself");
            }
        }
        if (depth == path.length) {
            throw error(glyphId, "composite glyphs are nested more than " + path.length + " levels deep");
        }
        // Count the whole list before descending, as in OutlineResolver.
        componentCount += glyph.components().size();
        if (componentCount > CompositeGlyph.MAX_COMPONENTS) {
            throw error(glyphId, "outline exceeds " + CompositeGlyph.MAX_COMPONENTS + " components in total");
        }
        path[depth++] = glyphId;

        int firstPoint = pointCount;
        int firstContour = contourCount;
        int[] phantoms = scale(face.phantomPoints(glyphId, glyph.bounds().xMin(), glyph.bounds().yMax()));
        for (int i = 0; i < glyph.components().size(); i++) {
            CompositeGlyph.Component component = glyph.components().get(i);
            int childStart = pointCount;
            int[] childPhantoms = append(component.glyphId());
            if (component.useMyMetrics()) {
                phantoms = childPhantoms; // The last such component wins.
            }
            if (pointCount > childStart) { // Otherwise, FreeType also ignores a point that does not exist.
                place(glyphId, i, component, firstPoint, childStart);
            }
        }
        depth--;
        if (!runsPrograms || !glyph.runsInstructions() || pointCount == firstPoint) {
            return phantoms;
        }
        HintProgram program = face.program(glyphId);
        if (program.bytes().length == 0) {
            return phantoms;
        }
        HintZone points = run(glyphId, program, zone(firstPoint, firstContour, phantoms), firstContour);
        return store(firstPoint, points, points.currentX, points.currentY);
    }

    /** Transforms and moves the points of a component, which are the last ones appended. */
    private void place(int glyphId, int index, CompositeGlyph.Component component, int parentStart, int childStart)
            throws FontFormatException {
        // The format has 2.14 numbers, so these are exact.
        int xScale = Fixed.of(component.xScale());
        int scale01 = Fixed.of(component.scale01());
        int scale10 = Fixed.of(component.scale10());
        int yScale = Fixed.of(component.yScale());
        for (int i = childStart; i < pointCount; i++) {
            int x = xs[i];
            int y = ys[i];
            xs[i] = F26Dot6.scale(x, xScale) + F26Dot6.scale(y, scale10);
            ys[i] = F26Dot6.scale(x, scale01) + F26Dot6.scale(y, yScale);
        }

        int dx;
        int dy;
        switch (component.placement()) {
            case CompositeGlyph.Placement.Offset offset -> {
                dx = offset.x();
                dy = offset.y();
                if (offset.scaled() || offset.ambiguous()) {
                    // Unlike the matrix, this neither rotates nor mirrors the offset. It is still in font units.
                    dx = F26Dot6.scale(dx, HintVector.length(xScale, scale10));
                    dy = F26Dot6.scale(dy, HintVector.length(yScale, scale01));
                }
                dx = F26Dot6.scale(dx, state.scale);
                dy = F26Dot6.scale(dy, state.scale);
                if (offset.roundToGrid() && runsPrograms) {
                    dx = F26Dot6.round(dx);
                    dy = F26Dot6.round(dy);
                }
            }
            case CompositeGlyph.Placement.PointMatch match -> {
                checkPoint(glyphId, index, "preceding", match.parentPoint(), childStart - parentStart);
                checkPoint(glyphId, index, "its own", match.childPoint(), pointCount - childStart);
                int parentPoint = parentStart + match.parentPoint();
                int childPoint = childStart + match.childPoint();
                dx = xs[parentPoint] - xs[childPoint];
                dy = ys[parentPoint] - ys[childPoint];
            }
        }
        for (int i = childStart; i < pointCount; i++) {
            xs[i] += dx;
            ys[i] += dy;
        }
    }

    /** Returns the points of a composite glyph for its program. Their unscaled positions are the hinted ones. */
    private HintZone zone(int firstPoint, int firstContour, int[] phantoms) {
        int[] ends = new int[contourCount - firstContour];
        Arrays.setAll(ends, i -> contourEnds[firstContour + i] - firstPoint);
        int count = pointCount - firstPoint;
        int[] coordinates = new int[2 * count + phantoms.length];
        for (int i = 0; i < count; i++) {
            coordinates[2 * i] = xs[firstPoint + i];
            coordinates[2 * i + 1] = ys[firstPoint + i];
        }
        System.arraycopy(phantoms, 0, coordinates, 2 * count, phantoms.length);
        return HintZone.glyph(Fixed.ONE, ends, Arrays.copyOfRange(onCurve, firstPoint, pointCount), coordinates);
    }

    /**
     * A composite that explicitly sets the scan mode overrides its components, even when the value matches prep.
     * Otherwise each component keeps its own setting.
     */
    private HintZone run(int glyphId, HintProgram program, HintZone points, int firstContour)
            throws FontFormatException {
        HintInterpreter.Result result;
        try {
            result = HintInterpreter.runGlyph(program, state, points, steps, work);
        } catch (FontFormatException e) {
            throw error(glyphId, e.getMessage());
        }
        HintGraphics graphics = result.state().graphics;
        if (graphics.scanModeSet) {
            Arrays.fill(dropOutControls, firstContour, contourCount, DropOutControl.of(graphics));
        }
        int overhead = program.bytes().length + state.copiedElements(result.state());
        work.add(overhead);
        if (componentCount > 0) {
            // Charge for skipped bytecode and copied arrays even on the last program of the composite.
            steps = result.steps() + overhead;
            if (steps > HintInterpreter.MAX_STEPS) {
                throw error(glyphId, HintInterpreter.COMPOSITE_STEP_ERROR);
            }
            if (depth > 0) {
                state = state.withChangesOf(result.state());
            }
        }
        return result.points();
    }

    /** Replaces the last points of the outline with those of a zone and returns its phantom points. */
    private int[] store(int firstPoint, HintZone points, int[] zoneXs, int[] zoneYs) {
        int count = points.outlineCount();
        System.arraycopy(points.onCurve, 0, onCurve, firstPoint, count);
        System.arraycopy(zoneXs, 0, xs, firstPoint, count);
        System.arraycopy(zoneYs, 0, ys, firstPoint, count);
        int[] phantoms = new int[2 * HintZone.PHANTOM_POINTS];
        for (int i = 0; i < HintZone.PHANTOM_POINTS; i++) {
            phantoms[2 * i] = zoneXs[count + i];
            phantoms[2 * i + 1] = zoneYs[count + i];
        }
        return phantoms;
    }

    private int[] scale(int[] fontUnits) {
        return Arrays.stream(fontUnits).map(value -> F26Dot6.scale(value, state.scale)).toArray();
    }

    private static void checkPoint(int glyphId, int index, String owner, int point, int count)
            throws FontFormatException {
        if (point >= count) {
            throw error(glyphId, "component " + index + " is attached by " + owner + " point " + point
                    + ", but there are only " + count + " such points and phantom points are not supported");
        }
    }

    private static FontFormatException error(int glyphId, String message) {
        return new FontFormatException("glyph " + glyphId + ": " + message);
    }
}
