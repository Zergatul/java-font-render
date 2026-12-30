package com.zergatul.font.ttf;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runs programs for the same outline in this library and in FreeType, and compares the coordinates and all flags of its
 * points. FreeType only returns the outline, so more glyphs copy the phantom points and the twilight zone to it.
 */
final class HintProgramComparison {

    static final int[] CONTROL_VALUES = { 203, 57, 700, -57, 5, 333, -699, 90 };
    static final int TWILIGHT_POINTS = 3; // that are compared

    /** Changes that remain for glyphs. The points of the twilight zone are not at round positions. */
    static final String PREP = """
            PUSHB 0 SZPS PUSHB 0 2 MIAP[0] SVTCA[0] PUSHB 1 1 MIAP[1] PUSHW 300 401 SFVFS PUSHB 2 5 MIAP[1]
            PUSHB 0 SRP0 PUSHB 2 77 MSIRP""";

    private static final int[] SIZES = { 11, 16, 37 };
    private static final int ADVANCE_WIDTH = 600;

    /** Point whose current or original position is copied. */
    private record Source(int zone, int point, boolean isOriginal) {}

    private final boolean isComposite;
    private final int origin;
    private final int[] contourEnds;
    private final int[] outline;
    private final boolean[] onCurve;
    private final int count;
    private final List<Source> sources = new ArrayList<>();
    private final int glyphsPerProgram;

    /** Compares an outline without curves. */
    HintProgramComparison(boolean isComposite, int origin, int[] contourEnds, int[] outline) {
        this(isComposite, origin, contourEnds, outline, new boolean[outline.length / 2]);
        Arrays.fill(onCurve, true);
    }

    /**
     * @param isComposite whether the programs belong to a glyph with two components without any. The first component is
     *                    the first contour, and the second one has all others.
     * @param origin      x coordinate of the first phantom point in font units. The glyph has an advance width of 600
     *                    and is 1000 units high.
     * @param contourEnds last point of each contour
     * @param outline     x and y of each point in turn, in font units
     * @param onCurve     false for the control points
     */
    HintProgramComparison(boolean isComposite, int origin, int[] contourEnds, int[] outline, boolean[] onCurve) {
        this.isComposite = isComposite;
        this.origin = origin;
        this.contourEnds = contourEnds;
        this.outline = outline;
        this.onCurve = onCurve;
        this.count = outline.length / 2;
        for (boolean isOriginal : new boolean[] { false, true }) {
            for (int i = 0; i < TWILIGHT_POINTS; i++) {
                sources.add(new Source(0, i, isOriginal));
            }
            for (int i = 0; i < HintZone.PHANTOM_POINTS; i++) {
                sources.add(new Source(1, count + i, isOriginal));
            }
        }
        this.glyphsPerProgram = 1 + (sources.size() + count - 1) / count;
    }

    void compare(String prep, List<String> programs) throws IOException {
        byte[] file = font(prep, programs, HintFontBuilder.LIMITS);
        HintFont font = prepare(file);
        try (FreeTypePoints freeType = new FreeTypePoints(file)) {
            for (int ppem : SIZES) {
                HintState size = font.atSize(ppem);
                HintZone points = points(size);
                for (int i = 0; i < programs.size(); i++) {
                    String name = ppem + " ppem: " + programs.get(i);
                    HintInterpreter.Result result =
                            HintInterpreter.runGlyph(HintAssembler.program(programs.get(i)), size, points);
                    int glyphId = glyphId(i);
                    Optional<FreeTypePoints.Outline> glyph = freeType.load(glyphId, ppem);
                    assertTrue(glyph.isPresent(), name);
                    int[] coordinates = Arrays.copyOf(result.points().current(), 2 * count);
                    assertArrayEquals(glyph.get().coordinates(), relative(coordinates, result), name);
                    assertArrayEquals(glyph.get().touched(), Arrays.copyOf(result.points().touched, count), name);
                    assertArrayEquals(glyph.get().onCurve(), Arrays.copyOf(result.points().onCurve, count), name);
                    for (int copy = 0; copy < glyphsPerProgram - 1; copy++) {
                        assertArrayEquals(freeType.load(glyphId + 1 + copy, ppem).orElseThrow().coordinates(),
                                relative(copied(copy, result), result), name + " (" + sources(copy) + ")");
                    }
                }
            }
        }
    }

    /** Checks that a program without {@code prep} is an error in both. */
    void assertRejected(String program) throws IOException {
        byte[] file = font("", List.of(program), HintFontBuilder.LIMITS);
        HintState size = prepare(file).atSize(11);
        assertThrows(FontFormatException.class,
                () -> HintInterpreter.runGlyph(HintAssembler.program(program), size, points(size)));
        try (FreeTypePoints freeType = new FreeTypePoints(file)) {
            assertTrue(freeType.load(glyphId(0), 11).isEmpty());
        }
    }

    /** Returns the points of the glyph like a caller that has read them from the font. */
    HintZone points(HintState size) {
        int[] phantoms = { origin, 0, origin + ADVANCE_WIDTH, 0, 0, 800, 0, -200 };
        int[] coordinates = Arrays.copyOf(outline, outline.length + phantoms.length);
        System.arraycopy(phantoms, 0, coordinates, outline.length, phantoms.length);
        if (!isComposite) {
            return HintZone.glyph(size.scale, contourEnds, onCurve, coordinates);
        }
        Arrays.setAll(coordinates, i -> F26Dot6.scale(coordinates[i], size.scale));
        return HintZone.glyph(Fixed.ONE, contourEnds, onCurve, coordinates);
    }

    /** Builds a font with glyphs for each program. All but the first one continue by copying other points. */
    byte[] font(String prep, List<String> programs, int[] limits) {
        int[] cvt = new int[2 * CONTROL_VALUES.length];
        for (int i = 0; i < CONTROL_VALUES.length; i++) {
            cvt[2 * i] = CONTROL_VALUES[i] >> 8;
            cvt[2 * i + 1] = CONTROL_VALUES[i];
        }
        // The first instruction makes sure that there is always a program. Without fpgm and prep, glyphs in FreeType
        // 2.14.3 start with 0 for the cut-in and similar values instead of the defaults in the specification.
        HintFontBuilder builder = new HintFontBuilder()
                .table("prep", HintAssembler.bytes("SVTCA[1] " + prep)).table("cvt ", cvt);
        if (isComposite) {
            int split = contourEnds[0] + 1;
            int[] otherEnds = Arrays.stream(contourEnds).skip(1).map(end -> end - split).toArray();
            builder.contours(new int[] { split - 1 }, Arrays.copyOf(onCurve, split), Arrays.copyOf(outline, 2 * split));
            builder.contours(otherEnds, Arrays.copyOfRange(onCurve, split, count),
                    Arrays.copyOfRange(outline, 2 * split, outline.length));
        }
        for (String program : programs) {
            for (int i = 0; i < glyphsPerProgram; i++) {
                int[] code = HintAssembler.bytes("SVTCA[1] " + program + (i == 0 ? "" : copyProgram(i - 1)));
                if (isComposite) {
                    builder.composite(0, 1, code);
                } else {
                    builder.contours(contourEnds, onCurve, outline, code);
                }
            }
        }
        builder.table("hmtx", metrics(glyphId(programs.size())));
        return builder.limits(limits).build();
    }

    /** The first phantom point is where the left side bearing starts. The header of composite glyphs has only zeros. */
    private int[] metrics(int glyphCount) {
        int left = 0;
        if (!isComposite) {
            left = outline[0];
            for (int i = 2; i < outline.length; i += 2) {
                left = Math.min(left, outline[i]);
            }
        }
        int bearing = left - origin;
        int[] glyph = { ADVANCE_WIDTH >> 8, ADVANCE_WIDTH & 0xFF, bearing >> 8, bearing };
        int[] table = new int[glyph.length * glyphCount];
        Arrays.setAll(table, i -> glyph[i % glyph.length]);
        return table;
    }

    private int glyphId(int program) {
        return (isComposite ? 2 : 0) + glyphsPerProgram * program;
    }

    private List<Source> sources(int copy) {
        List<Source> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            result.add(sources.get((copy * count + i) % sources.size()));
        }
        return result;
    }

    private String copyProgram(int copy) {
        StringBuilder program = new StringBuilder();
        List<Source> copied = sources(copy);
        for (int axis = 0; axis < 2; axis++) {
            program.append(" SVTCA[").append(axis).append("]");
            for (int point = 0; point < count; point++) {
                Source source = copied.get(point);
                program.append(" PUSHB ").append(point).append(" ").append(source.point()).append(" ")
                        .append(source.zone()).append(" SZP2 GC[").append(source.isOriginal() ? 1 : 0)
                        .append("] PUSHB 1 SZP2 SCFS");
            }
        }
        return program.toString();
    }

    private int[] copied(int copy, HintInterpreter.Result result) {
        List<Source> copied = sources(copy);
        int[] coordinates = new int[2 * count];
        for (int i = 0; i < count; i++) {
            Source source = copied.get(i);
            HintZone zone = source.zone() == 0 ? result.state().twilight : result.points();
            coordinates[2 * i] = (source.isOriginal() ? zone.originalX : zone.currentX)[source.point()];
            coordinates[2 * i + 1] = (source.isOriginal() ? zone.originalY : zone.currentY)[source.point()];
        }
        return coordinates;
    }

    /** FreeType moves the first phantom point to the origin afterwards. */
    private int[] relative(int[] coordinates, HintInterpreter.Result result) {
        for (int i = 0; i < coordinates.length; i += 2) {
            coordinates[i] -= result.points().currentX[count];
        }
        return coordinates;
    }

    static HintFont prepare(byte[] file) throws FontFormatException {
        return HintFont.prepare(TrueTypeHints.open(new FontFile(new FontReader(file)).directory(0)));
    }
}
