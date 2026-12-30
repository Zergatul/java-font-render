package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.system.Pointer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Compares {@code ISECT}, {@code ALIGNPTS}, {@code FLIPPT}, {@code FLIPRGON} and {@code FLIPRGOFF} with FreeType for a
 * glyph with curves.
 */
class HintGeometryComparisonTest {

    /** The second contour starts and ends with a control point, and has no point on the curve between two others. */
    private static final int[] OUTLINE = {
            0, 0, 331, -57, 502, 203, 409, 411, 95, 699, 33, 333,
            300, 100, 400, 90, 410, 200, 290, 210,
    };
    private static final boolean[] ON_CURVE = {
            true, false, true, true, false, false,
            false, false, true, false,
    };
    private static final int[] CONTOUR_ENDS = { 5, 9 };
    private static final int POINTS = ON_CURVE.length;
    private static final int ALL_POINTS = POINTS + HintZone.PHANTOM_POINTS;
    private static final String PREP = HintProgramComparison.PREP;

    private enum Glyph {
        SIMPLE(false), COMPOSITE(true);

        private final HintProgramComparison comparison;

        Glyph(boolean isComposite) {
            this.comparison = new HintProgramComparison(isComposite, -37, CONTOUR_ENDS, OUTLINE, ON_CURVE);
        }
    }

    /** Random lines for all combinations of zones, including those that share points with each other. */
    @ParameterizedTest
    @EnumSource
    void movesPointsToIntersections(Glyph glyph) throws IOException {
        Random random = new Random(1);
        List<String> programs = new ArrayList<>();
        for (int zones = 0; zones < 8; zones++) {
            String start = pointers(zones);
            for (int i = 0; i < 60; i++) {
                String vectors = new String[] { "", "SVTCA[0] ", "SPVTCA[0] SFVTCA[1] " }[i % 3];
                programs.add(vectors + start + "PUSHB " + point(random, zones >> 2) + " " + point(random, zones >> 1)
                        + " " + point(random, zones >> 1) + " " + point(random, zones) + " " + point(random, zones)
                        + " ISECT");
            }
        }
        glyph.comparison.compare(PREP, programs);
    }

    /** The limit for the angle is a slope of 1/19, and products of short lines are rounded to 0. */
    @Test
    void comparesAlmostParallelAndShortLines() throws IOException {
        List<String> programs = new ArrayList<>();
        for (int sign : new int[] { 1, -1 }) {
            for (int x = 1180; x < 1250; x++) {
                programs.add(intersection(0, 0, 6400, 0, 7, 640, 7 + x, 640 + sign * 64));
                programs.add(intersection(0, 0, 0, -3200, 640, 7, 640 - sign * 64, 7 + x));
                programs.add(intersection(10, 20, 10 + 1900, 20 + 100, -50, 90, sign * x, 100));
            }
        }
        for (int length = 0; length < 14; length++) {
            for (int other = 0; other < 14; other++) {
                programs.add(intersection(3, 1, 3 + length, 1, -7, 2, -7, 2 - other));
                programs.add(intersection(3, 1, 3 - length, 1 + other, -7, 2, -7 + other, 2 + length));
            }
        }
        Glyph.SIMPLE.comparison.compare("", programs);
    }

    @Test
    void comparesDistantLines() throws IOException {
        Random random = new Random(2);
        List<String> programs = new ArrayList<>();
        for (int i = 0; i < 500; i++) { // up to 512 pixels, for which nothing overflows
            int[] lines = new int[8];
            Arrays.setAll(lines, j -> random.nextInt(-32768, 32768) >> random.nextInt(16));
            programs.add(intersection(lines));
        }
        Glyph.SIMPLE.comparison.compare("", programs);
    }

    /** Where {@code long} has 64 bits, FreeType does not wrap most values. */
    @Test
    void comparesOverflows() throws IOException {
        assumeTrue(Pointer.CLONG_SIZE == Integer.BYTES, "FreeType uses numbers with more than 32 bits");
        Random random = new Random(3);
        List<String> programs = new ArrayList<>();
        for (int sign : new int[] { 1, -1 }) { // The cross product is 0, and the dot product is 2^31.
            programs.add(intersection(0, 0, 1 << 20, 0, 0, sign, 1 << 17, sign));
            programs.add(intersection(0, 0, 0, 1 << 20, sign, 0, sign, 1 << 17));
            programs.add(intersection(5, 6, 5, 6, sign, 0, sign, 1 << 17));
        }
        for (int i = 0; i < 500; i++) {
            int[] lines = new int[8];
            Arrays.setAll(lines, j -> random.nextInt() >> random.nextInt(20));
            programs.add(intersection(lines));
            programs.add(place(1, lines[0], lines[1]) + place(2, lines[2], lines[3]) + "PUSHB 1 2 ALIGNPTS");
        }
        Glyph.SIMPLE.comparison.compare("", programs);
    }

    @ParameterizedTest
    @EnumSource
    void alignsPairs(Glyph glyph) throws IOException {
        List<String> programs = new ArrayList<>();
        for (int zones = 0; zones < 4; zones++) {
            for (String vectors : new String[] { "SVTCA[0]", "SVTCA[1]", "PUSHW 3 4 SPVFS SFVTPV", "PUSHW -3 4 SFVFS",
                    "PUSHB 1 2 SDPVTL[1]", "SPVTCA[0] SFVTCA[1]", "PUSHW 236 1 SFVFS" }) {
                for (int first = 0; first < 3; first++) {
                    for (int second = 0; second < 3; second++) {
                        programs.add(vectors + " " + pointers(zones) + "PUSHB " + first + " " + second + " ALIGNPTS");
                    }
                }
                programs.add(vectors + " PUSHB 1 " + (POINTS + 1) + " ALIGNPTS PUSHB " + (POINTS + 3) + " 6 ALIGNPTS"
                        + " IUP[0] IUP[1]");
            }
        }
        glyph.comparison.compare(PREP, programs);
    }

    @ParameterizedTest
    @EnumSource
    void changesPointTypes(Glyph glyph) throws IOException {
        List<String> programs = new ArrayList<>();
        programs.add("");
        for (int point = 0; point < ALL_POINTS; point++) {
            programs.add("PUSHB " + point + " FLIPPT");
            programs.add("PUSHB 0 SZPS PUSHB " + point + " 1 " + point + " 3 " + point + " 5 SLOOP FLIPPT");
            programs.add("PUSHB " + point + " MDAP[1] PUSHB 2 " + point + " 2 SLOOP FLIPPT PUSHB 0 FLIPPT IUP[1]");
            for (int last = 0; last < ALL_POINTS; last++) { // In the wrong order, nothing happens.
                programs.add("PUSHB " + point + " " + last + " FLIPRGON");
                programs.add("PUSHB " + point + " " + last + " FLIPRGOFF");
            }
        }
        programs.add("PUSHB 0 SLOOP FLIPPT PUSHB 1 FLIPPT");
        programs.add("PUSHB 2 SLOOP PUSHB 1 2 FLIPRGON PUSHB 0 1 2 3 4 ISECT PUSHB 4 5 ALIGNPTS PUSHB 0 1 FLIPPT");
        glyph.comparison.compare(PREP, programs);
    }

    /** The same programs in every run. Points have valid numbers, and there is no limit for their positions. */
    @ParameterizedTest
    @ValueSource(longs = { 1, 2, 3, 4 })
    void comparesRandomPrograms(long seed) throws IOException {
        Random random = new Random(seed);
        List<String> programs = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            StringBuilder program = new StringBuilder();
            for (int count = random.nextInt(4, 24); count > 0; count--) {
                program.append(random.nextInt(2) == 0
                        ? HintPointComparisonTest.randomInstruction(random) : randomInstruction(random)).append(' ');
            }
            programs.add(program.toString());
        }
        (seed % 2 == 0 ? Glyph.COMPOSITE : Glyph.SIMPLE).comparison.compare(PREP, programs);
    }

    private static String randomInstruction(Random random) {
        int zones = random.nextInt(8);
        return switch (random.nextInt(8)) {
            case 0, 1 -> pointers(zones) + "PUSHB " + point(random, zones >> 2) + " " + point(random, zones >> 1) + " "
                    + point(random, zones >> 1) + " " + point(random, zones) + " " + point(random, zones) + " ISECT";
            case 2, 3 -> pointers(zones) + "PUSHB " + point(random, zones >> 1) + " " + point(random, zones)
                    + " ALIGNPTS";
            case 4 -> "PUSHB " + point(random, 1) + " " + point(random, 1) + " 2 SLOOP FLIPPT";
            case 5 -> "PUSHB " + point(random, 1) + " " + point(random, 1) + " FLIPRGON";
            case 6 -> "PUSHB " + point(random, 1) + " " + point(random, 1) + " FLIPRGOFF";
            default -> "IUP[" + random.nextInt(2) + "]";
        };
    }

    /** There are 14 points including phantom points, and 20 points in the twilight zone. */
    @ParameterizedTest
    @ValueSource(strings = {
            "ISECT", "PUSHB 1 2 3 4 ISECT", "PUSHB 14 1 2 3 4 ISECT", "PUSHB 0 14 2 3 4 ISECT",
            "PUSHB 0 1 14 3 4 ISECT", "PUSHB 0 1 2 14 4 ISECT", "PUSHB 0 1 2 3 14 ISECT",
            "PUSHB 0 SZP2 PUSHB 20 1 2 3 4 ISECT", "PUSHB 0 SZP1 PUSHB 0 1 20 3 4 ISECT",
            "PUSHB 0 SZP0 PUSHB 0 1 2 20 4 ISECT", "PUSHB 0 ALIGNPTS", "PUSHB 14 0 ALIGNPTS", "PUSHB 0 14 ALIGNPTS",
            "PUSHB 0 SZP1 PUSHB 20 0 ALIGNPTS", "PUSHB 0 SZP0 PUSHB 0 20 ALIGNPTS",
            "FLIPPT", "PUSHB 14 FLIPPT", "PUSHB 0 0 3 SLOOP FLIPPT", "PUSHB 0 SZPS PUSHB 14 FLIPPT",
            "PUSHB 0 FLIPRGON", "PUSHB 14 0 FLIPRGON", "PUSHB 0 14 FLIPRGON", "PUSHB 0 FLIPRGOFF",
            "PUSHB 14 0 FLIPRGOFF", "PUSHB 0 14 FLIPRGOFF", "DEBUG", "PUSHB 0 DEBUG",
    })
    void rejectsTheSamePrograms(String program) throws IOException {
        for (Glyph glyph : Glyph.values()) {
            glyph.comparison.assertRejected(program);
        }
    }

    /** Only the lowest 16 bits of these operands count, which are 65536 more than a valid number. */
    @Test
    void acceptsTheSameLargeNumbers() throws IOException {
        String large = " PUSHW 16384 256 MUL ADD ";
        Glyph.SIMPLE.comparison.compare(PREP, List.of(
                "PUSHB 1" + large + "FLIPPT", "PUSHB 1" + large + "PUSHB 4" + large + "FLIPRGON",
                "PUSHB 1" + large + "PUSHB 4" + large + "FLIPRGOFF", "PUSHB 1" + large + "PUSHB 4" + large + "ALIGNPTS",
                "PUSHB 0" + large + "PUSHB 1" + large + "PUSHB 2" + large + "PUSHB 3" + large + "PUSHB 4" + large
                        + "ISECT"));
    }

    /** Selects the zone of zp0 with the lowest bit, and the others with the next ones. */
    private static String pointers(int zones) {
        return "PUSHB " + (zones & 1) + " SZP0 PUSHB " + (zones >> 1 & 1) + " SZP1 PUSHB " + (zones >> 2 & 1)
                + " SZP2 ";
    }

    /** Returns a point in the zone that the lowest bit selects. */
    private static int point(Random random, int zone) {
        return random.nextInt((zone & 1) == 0 ? HintProgramComparison.TWILIGHT_POINTS : ALL_POINTS);
    }

    /** Intersects two lines, for which x and y of their points are given in turn. */
    private static String intersection(int... lines) {
        StringBuilder program = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            program.append(place(i + 1, lines[2 * i], lines[2 * i + 1]));
        }
        return program + "PUSHB 0 1 2 3 4 ISECT";
    }

    private static String place(int point, int x, int y) {
        return "SVTCA[1] PUSHB " + point + " " + number(x) + "SCFS SVTCA[0] PUSHB " + point + " " + number(y) + "SCFS ";
    }

    /** Pushes a number with up to 32 bits. */
    private static String number(int value) {
        int low = (short) value;
        int high = (short) (value - low >> 16);
        return "PUSHW " + low + (high == 0 ? " " : " " + high + " 16384 MUL PUSHW 16384 MUL ADD ");
    }
}
