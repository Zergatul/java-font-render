package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Compares the coordinates and flags of all points after a program with those in FreeType, without rendering them. */
class HintPointComparisonTest {

    /** Points in font units. Their glyphs have an advance width of 600 and are 1000 units high. */
    private static final int[] OUTLINE = { 0, 0, 331, -57, 502, 203, 409, 411, 95, 699, 33, 333 };
    private static final int[] PHANTOM_POINTS = { 0, 0, 600, 0, 0, 800, 0, -200 };
    private static final int POINTS = OUTLINE.length / 2;
    private static final int TWILIGHT_POINTS = 3; // that are compared

    private static final int[] CONTROL_VALUES = { 203, 57, 700, -57, 5, 333, -699, 90 };
    private static final int[] SIZES = { 11, 16, 37 };

    /** Changes that remain for glyphs. The points of the twilight zone are not at round positions. */
    private static final String PREP = """
            PUSHB 0 SZPS PUSHB 0 2 MIAP[0] SVTCA[0] PUSHB 1 1 MIAP[1] PUSHW 300 401 SFVFS PUSHB 2 5 MIAP[1]
            PUSHB 0 SRP0 PUSHB 2 77 MSIRP""";

    @Test
    void movesPointsToAbsolutePositions() throws IOException {
        List<String> programs = new ArrayList<>();
        for (String zone : new String[] { "", "PUSHB 0 SZPS " }) {
            for (String axis : new String[] { "SVTCA[0] ", "SVTCA[1] ", "PUSHW 3 4 SPVFS SFVTPV ",
                    "PUSHW -3 4 SPVFS ", "PUSHB 5 4 SPVTL[1] SFVTCA[0] ", "PUSHB 1 2 SDPVTL[1] " }) {
                for (String rounding : new String[] { "", "RTHG ", "ROFF ", "PUSHB 113 S45ROUND " }) {
                    for (int value = 0; value < CONTROL_VALUES.length; value += 3) {
                        // Points 1 and 2 are far from most control values, but point 2 is at the first one.
                        programs.add(zone + axis + rounding + "PUSHB 1 " + value + " MIAP[1]");
                        programs.add(zone + axis + rounding + "PUSHB 2 " + value + " MIAP[1]");
                        programs.add(zone + axis + rounding + "PUSHB 2 " + value + " MIAP[0]");
                        programs.add(zone + axis + rounding + "PUSHW 32767 SCVTCI PUSHB 2 " + value + " MIAP[1]");
                    }
                    programs.add(zone + axis + rounding + "PUSHB 2 MDAP[0]");
                    programs.add(zone + axis + rounding + "PUSHB 2 MDAP[1]");
                    programs.add(zone + axis + "PUSHW 1 -111 SCFS");
                }
            }
        }
        compare(PREP, programs);
    }

    /** At one of these values, the difference is the same as the cut-in. */
    @Test
    void comparesTheCutIn() throws IOException {
        List<String> programs = new ArrayList<>();
        for (int cutIn = 0; cutIn < 256; cutIn++) {
            programs.add("ROFF SVTCA[0] PUSHB " + cutIn + " SCVTCI PUSHB 1 1 MIAP[1] PUSHB 2 7 MIAP[1]");
        }
        compare(PREP, programs);
    }

    /** The cosine of the vectors is close to 1/16 or 1, where the behavior changes. */
    @Test
    void movesPointsWithAlmostPerpendicularAndParallelVectors() throws IOException {
        List<String> programs = new ArrayList<>();
        for (int x = 1015; x <= 1035; x++) {
            for (int sign : new int[] { 1, -1 }) {
                programs.add("SPVTCA[1] PUSHW " + sign * x + " 16352 SFVFS PUSHB 1 100 SCFS PUSHB 2 MDAP[1]"
                        + " PUSHB 0 SZP0 PUSHB 1 1 MIAP[1]");
            }
        }
        for (int y : new int[] { 1, 2, 60, 90, 127, 128, 129, 150, 181, 182, 200, 256, 300, -1, -128, -200 }) {
            programs.add("SPVTCA[1] PUSHW 16384 " + y + " SFVFS PUSHW 1 30000 SCFS PUSHB 3 SHPIX PUSHB 2 MDAP[1]");
            programs.add("SPVTCA[0] PUSHW " + y + " 16384 SFVFS PUSHW 1 30000 SCFS PUSHB 2 MDAP[1]");
            programs.add("PUSHW 16384 " + y + " SPVFS SFVTPV PUSHW 1 30000 SCFS PUSHB 0 SZP0 PUSHB 1 2 MIAP[1]");
            programs.add("PUSHW -16384 " + y + " SPVFS SFVTPV PUSHW 1 30000 SCFS PUSHB 0 SZP0 PUSHB 1 2 MIAP[1]");
        }
        // Normalization rounds these to a coordinate of exactly 1, although the other one is not 0.
        for (String vector : new String[] { "PUSHW 236 1", "PUSHW 1 236", "PUSHW 236 -1", "PUSHW -1 236" }) {
            for (String use : new String[] { "SPVTCA[0] SFVFS", "SPVTCA[1] SFVFS", "SPVFS SFVTPV" }) {
                programs.add(vector + " " + use + " PUSHW 1 30000 SCFS PUSHB 1 DUP GC[0] PUSHB 2 MDAP[1]"
                        + " SVTCA[1] SCFS");
            }
        }
        programs.replaceAll(program -> program.replace("PUSHB 3 SHPIX", "PUSHB 3 PUSHW 30000 SHPIX"));
        compare("", programs);
    }

    @Test
    void readsPositionsAndDistances() throws IOException {
        List<String> programs = new ArrayList<>();
        // Both positions of points 1 and 2 are different. The result becomes a coordinate of point 0.
        String moves = "SVTCA[0] PUSHB 1 MDAP[1] PUSHB 0 SZP0 PUSHB 2 MDAP[1] PUSHB 1 SZP0 SVTCA[1] PUSHB 2 MDAP[1] ";
        for (String vectors : new String[] { "SVTCA[0]", "PUSHB 1 2 SPVTL[0]", "PUSHB 2 1 SDPVTL[0]",
                "PUSHB 1 2 SDPVTL[1]", "PUSHB 1 1 SDPVTL[1]", "PUSHB 1 1 SPVTL[1]", "PUSHB 4 2 SFVTL[1]" }) {
            for (int zones = 0; zones < 8; zones++) {
                for (String reading : new String[] { "PUSHB 1 GC[0]", "PUSHB 1 GC[1]", "PUSHB 1 2 MD[0]",
                        "PUSHB 2 1 MD[1]" }) {
                    programs.add(moves + "PUSHB " + (zones & 1) + " SZP0 PUSHB " + (zones >> 1 & 1) + " SZP1 PUSHB "
                            + (zones >> 2) + " SZP2 " + vectors + " PUSHB 0 " + reading
                            + " PUSHB 1 SZPS SVTCA[0] SCFS");
                }
            }
        }
        // Temporary points with the same original position, but different current ones
        for (String line : new String[] { "SDPVTL[0]", "SDPVTL[1]" }) {
            programs.add("PUSHB 0 SZPS PUSHB 0 9 SCFS PUSHB 1 9 SCFS SVTCA[0] PUSHB 0 9 SCFS PUSHB 1 9 SCFS"
                    + " PUSHB 1 100 SHPIX PUSHB 0 1 " + line + " SFVTPV PUSHB 1 SZPS PUSHB 1 30 SCFS"
                    + " PUSHB 2 1 GC[1] SCFS");
        }
        compare(PREP, programs);
    }

    @Test
    void interpolatesBetweenReferencePoints() throws IOException {
        List<String> programs = new ArrayList<>();
        for (String vectors : new String[] { "SVTCA[0]", "SVTCA[1]", "PUSHB 1 2 SDPVTL[0]" }) {
            for (int zones = 0; zones < 8; zones++) {
                String start = "SVTCA[0] PUSHB 1 MDAP[1] PUSHW 2 555 SCFS PUSHB " + (zones & 1) + " SZP0 PUSHB "
                        + (zones >> 1 & 1) + " SZP1 PUSHB " + (zones >> 2) + " SZP2 " + vectors;
                programs.add(start + " PUSHB 1 SRP1 PUSHB 2 SRP2 PUSHB 0 1 2 3 SLOOP IP");
                programs.add(start + " PUSHB 1 SRP1 PUSHB 1 SRP2 PUSHB 0 2 2 SLOOP IP"); // The original range can be 0.
                programs.add(start + " PUSHB 1 SRP1 PUSHB 200 SRP2 PUSHB 0 IP"); // This point does not exist.
            }
        }
        compare(PREP, programs);
    }

    /** Every variant of both instructions, for all zones of the two points. */
    @Test
    void movesPointsToRelativeDistances() throws IOException {
        List<String> programs = new ArrayList<>();
        // The original and current positions of the reference points are different.
        String start = "SVTCA[0] PUSHB 1 MDAP[1] PUSHB 0 SZP0 PUSHB 1 MDAP[1] PUSHB 1 SRP0 ";
        // The next movements depend on the new reference points.
        String end = " PUSHB 1 SZPS PUSHB 3 IP PUSHB 0 MDRP";
        for (int zones = 0; zones < 4; zones++) {
            String pointers = " PUSHB " + (zones & 1) + " SZP0 PUSHB " + (zones >> 1) + " SZP1 ";
            for (String vectors : new String[] { "SVTCA[0]", "SVTCA[1]", "PUSHW 3 4 SPVFS SFVTPV",
                    "PUSHB 1 2 SDPVTL[1] SFVTCA[0]" }) {
                for (int variant = 0; variant < 32; variant++) {
                    String bits = "[" + Integer.toBinaryString(32 | variant).substring(1) + "]";
                    programs.add(start + vectors + pointers + "PUSHB 2 MDRP" + bits + end);
                    programs.add(start + vectors + pointers + "PUSHB 2 5 MIRP" + bits + end);
                }
            }
        }
        compare(PREP, programs);
    }

    /** The distance of points 1 and 2 is 260 units vertically, and 203 is one of the control values. */
    @Test
    void comparesCutInsAndTheMinimumDistance() throws IOException {
        List<String> programs = new ArrayList<>();
        for (int limit = -8; limit < 700; limit += limit < 260 ? 1 : 20) {
            for (String use : new String[] { "PUSHB 2 MDRP[01100]", "PUSHB 2 0 MIRP[01100]",
                    "PUSHB 2 3 MIRP[01100]" }) {
                String program = "ROFF SVTCA[0] PUSHB 1 SRP0 PUSHW " + limit;
                programs.add(program + " SCVTCI " + use);
                programs.add(program + " SMD " + use);
                programs.add(program + " SSWCI PUSHB 200 SSW " + use);
                programs.add(program + " SSWCI PUSHW -200 SSW FLIPOFF " + use);
            }
        }
        compare(PREP, programs);
    }

    /** Point 2 is the rightmost one, so distances from it are negative. Those from point 0 are positive. */
    @Test
    void flipsAndReplacesRelativeDistances() throws IOException {
        List<String> programs = new ArrayList<>();
        for (String flip : new String[] { "FLIPON ", "FLIPOFF " }) {
            for (String rounding : new String[] { "", "RTHG ", "RTDG ", "RUTG ", "RDTG ", "ROFF ",
                    "PUSHB 121 SROUND ", "PUSHB 113 S45ROUND " }) {
                for (int point = 0; point < 2 * POINTS; point++) { // One of them is the reference point itself.
                    String start = flip + rounding + "PUSHB " + (point < POINTS ? 2 : 0) + " SRP0 PUSHW "
                            + point % POINTS;
                    for (int value = -1; value < CONTROL_VALUES.length; value++) {
                        for (String bits : new String[] { "00000", "00100", "01100" }) {
                            programs.add(start + " " + value + " MIRP[" + bits + "]");
                        }
                    }
                    programs.add(start + " MDRP[00100]");
                }
            }
        }
        compare(PREP, programs);
    }

    /** Glyphs start with the limits that {@code prep} has set. */
    @Test
    void usesLimitsOfPrepForRelativeDistances() throws IOException {
        List<String> programs = new ArrayList<>();
        for (int point = 0; point < POINTS; point++) {
            programs.add("PUSHB " + point + " MDRP[11100] PUSHB 0 MDRP[01000]");
            for (int value = 0; value < CONTROL_VALUES.length; value++) {
                programs.add("PUSHB " + point + " " + value + " MIRP[11100] SVTCA[0] PUSHB 0 1 MIRP[01100]");
            }
        }
        String limits = " PUSHB 150 SMD PUSHB 40 SCVTCI PUSHW 333 SSW PUSHB 30 SSWCI FLIPOFF";
        compare(PREP + limits, programs);
        compare(PREP + limits + " PUSHB 2 2 INSTCTRL", programs); // defaults for glyphs
        // Relative movements of prep itself
        compare(PREP + limits + " SVTCA[0] PUSHB 0 SRP0 PUSHB 1 3 MIRP[11101] PUSHB 2 MDRP[01110]", programs);
    }

    /** The same programs in every run. Points have valid numbers, and there is no limit for their positions. */
    @ParameterizedTest
    @ValueSource(longs = { 1, 2, 3 })
    void comparesRandomPrograms(long seed) throws IOException {
        Random random = new Random(seed);
        List<String> programs = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            StringBuilder program = new StringBuilder();
            for (int count = random.nextInt(2, 12); count > 0; count--) {
                program.append(randomInstruction(random)).append(' ');
            }
            programs.add(program.toString());
        }
        compare(PREP, programs);
    }

    private static String randomInstruction(Random random) {
        int bit = random.nextInt(2);
        int point = random.nextInt(TWILIGHT_POINTS); // exists in both zones
        int other = random.nextInt(TWILIGHT_POINTS);
        int value = random.nextInt(4) == 0 ? random.nextInt(-5000, 5000) : random.nextInt(-200, 200);
        return switch (random.nextInt(28)) {
            case 0 -> "SVTCA[" + bit + "]";
            case 1 -> "SPVTCA[" + bit + "]";
            case 2 -> "SFVTCA[" + bit + "]";
            case 3 -> "PUSHW " + value + " " + random.nextInt(-200, 200) + " SPVFS";
            case 4 -> "PUSHW " + value + " " + random.nextInt(-200, 200) + " SFVFS";
            case 5 -> "PUSHB " + point + " " + other + " SPVTL[" + bit + "]";
            case 6 -> "PUSHB " + point + " " + other + " SFVTL[" + bit + "]";
            case 7 -> "PUSHB " + point + " " + other + " SDPVTL[" + bit + "]";
            case 8 -> "PUSHB " + bit + " SZP" + random.nextInt(3);
            case 9 -> "PUSHB " + point + " SRP" + random.nextInt(3);
            case 10 -> new String[] { "RTG", "RTHG", "RTDG", "RUTG", "RDTG", "ROFF" }[random.nextInt(6)];
            case 11 -> "PUSHB " + random.nextInt(256) + (bit == 0 ? " SROUND" : " S45ROUND");
            case 12 -> "PUSHW " + point + " " + value + " SCFS";
            case 13 -> "PUSHB " + point + " MDAP[" + bit + "]";
            case 14 -> "PUSHB " + point + " " + random.nextInt(CONTROL_VALUES.length) + " MIAP[" + bit + "]";
            case 15 -> "PUSHW " + point + " " + value + " MSIRP[" + bit + "]";
            case 16 -> "PUSHB " + point + " " + other + " 2 SLOOP ALIGNRP";
            case 17 -> "PUSHB " + point + " " + other + " 2 SLOOP IP";
            case 18 -> "PUSHB " + point + " " + other + " 2 SLOOP PUSHW " + value + " SHPIX";
            case 19 -> "PUSHB " + point + " UTP";
            case 20 -> "PUSHB " + other + " " + point + " GC[" + bit + "] SCFS";
            case 21, 22 -> "PUSHB " + point + " MDRP[" + randomVariant(random) + "]";
            case 23, 24 -> "PUSHW " + point + " " + random.nextInt(-1, CONTROL_VALUES.length) + " MIRP["
                    + randomVariant(random) + "]";
            case 25 -> "PUSHW " + value + " " + new String[] { "SMD", "SCVTCI" }[bit];
            case 26 -> "PUSHW " + value + " SSW PUSHW " + random.nextInt(-20, 300) + " SSWCI"
                    + new String[] { " FLIPOFF", " FLIPON" }[bit];
            // One of 16 exceptions for a point applies to the sizes above in turn.
            default -> "PUSHB " + random.nextInt(32, 48) + " " + point + " " + random.nextInt(112, 128) + " " + other
                    + " 2 DELTAP" + (1 + random.nextInt(3));
        };
    }

    private static String randomVariant(Random random) {
        return Integer.toBinaryString(random.nextInt(32, 64)).substring(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "PUSHB 10 GC", "PUSHB 10 1 SCFS", "PUSHB 10 MDAP", "PUSHB 10 0 MIAP", "PUSHB 1 8 MIAP", "PUSHW 1 -1 MIAP",
            "PUSHB 10 1 MSIRP", "PUSHB 10 SRP0 PUSHB 1 1 MSIRP", "PUSHB 10 1 MD", "PUSHB 1 10 MD", "PUSHB 10 UTP",
            "PUSHB 10 1 SPVTL", "PUSHB 1 10 SFVTL", "PUSHB 1 10 SDPVTL", "PUSHB 10 PUSHB 1 SHPIX", "PUSHB 10 ALIGNRP",
            "PUSHB 10 SRP0 PUSHB 1 ALIGNRP", "PUSHB 10 SRP0 PUSHB 0 SLOOP ALIGNRP", "PUSHB 10 IP",
            "PUSHB 10 SRP1 PUSHB 1 IP", "PUSHB 1 2 3 SLOOP IP", "PUSHB 1 2 3 SLOOP ALIGNRP", "PUSHB 0 10 1 DELTAP1",
            "PUSHB 0 1 2 DELTAP1", "PUSHB 0 SZPS PUSHB 20 GC", "PUSHB 0 SZPS PUSHB 20 1 SCFS",
            "PUSHB 10 MDRP", "PUSHB 10 SRP0 PUSHB 1 MDRP", "PUSHB 0 SZP0 PUSHB 20 SRP0 PUSHB 1 MDRP", "MDRP",
            "PUSHB 10 1 MIRP", "PUSHB 10 SRP0 PUSHB 1 1 MIRP", "PUSHB 0 SZP1 PUSHB 20 1 MIRP", "PUSHB 1 MIRP",
            "PUSHB 1 8 MIRP", "PUSHW 1 -2 MIRP",
    })
    void rejectsTheSamePrograms(String program) throws IOException {
        byte[] file = font("", List.of(program), HintFontBuilder.LIMITS);
        HintState size = prepare(file).atSize(11);
        assertThrows(FontFormatException.class,
                () -> HintInterpreter.runGlyph(HintAssembler.program(program), size, points(size)));
        try (FreeTypePoints freeType = new FreeTypePoints(file)) {
            assertTrue(freeType.load(0, 11).isEmpty());
        }
    }

    /** The glyph has 10 points and there are 8 control values. */
    @ParameterizedTest
    @CsvSource({ "0, 4, 4", "26, 30, 30", "27, 30, 31", "32, 30, 36", "33, 30, 36", "1000, 30, 36", "65535, 30, 36" })
    void limitsTheTwilightZone(int declared, int prepCount, int glyphCount) throws IOException {
        int[] limits = HintFontBuilder.LIMITS.clone();
        limits[1] = declared;
        int[] numbers = { prepCount - 1, prepCount, glyphCount - 1, glyphCount };
        for (int i = 0; i < numbers.length; i++) {
            String program = "PUSHB 0 SZPS PUSHB " + numbers[i] + " MDAP";
            byte[] file = i < 2 ? font(program, List.of(""), limits) : font("", List.of(program), limits);
            HintFont font = prepare(file);
            boolean works = i % 2 == 0;
            try (FreeTypePoints freeType = new FreeTypePoints(file)) {
                assertEquals(works, freeType.load(0, 16).isPresent(), program);
            }
            if (works) {
                HintState size = font.atSize(16);
                assertEquals(prepCount, size.twilight.count());
                assertEquals(glyphCount, HintInterpreter.runGlyph(
                        HintAssembler.program(i < 2 ? "" : program), size, points(size)).state().twilight.count());
            } else {
                assertThrows(FontFormatException.class, () -> {
                    HintState size = font.atSize(16);
                    HintInterpreter.runGlyph(HintAssembler.program(program), size, points(size));
                }, program);
            }
        }
    }

    /** Compares the points of the glyph after each program, and then those of the twilight zone. */
    private static void compare(String prep, List<String> programs) throws IOException {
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
                    int origin = result.points().currentX[POINTS];
                    Optional<FreeTypePoints.Outline> glyph = freeType.load(2 * i, ppem);
                    assertTrue(glyph.isPresent(), name);
                    assertArrayEquals(glyph.get().coordinates(),
                            expected(Arrays.copyOf(result.points().current(), 2 * POINTS), origin), name);
                    assertArrayEquals(glyph.get().touched(), Arrays.copyOf(result.points().touched, POINTS), name);

                    int[] twilight = new int[2 * POINTS];
                    System.arraycopy(result.state().twilight.current(), 0, twilight, 0, 2 * TWILIGHT_POINTS);
                    System.arraycopy(result.state().twilight.original(), 0, twilight, POINTS, 2 * TWILIGHT_POINTS);
                    assertArrayEquals(freeType.load(2 * i + 1, ppem).orElseThrow().coordinates(),
                            expected(twilight, origin), name + " (twilight zone)");
                }
            }
        }
    }

    /** FreeType moves the first phantom point to the origin afterwards. */
    private static int[] expected(int[] coordinates, int origin) {
        for (int i = 0; i < coordinates.length; i += 2) {
            coordinates[i] -= origin;
        }
        return coordinates;
    }

    /** Scales the points of the glyph. As in FreeType, the phantom points are already rounded for the program. */
    private static HintZone points(HintState size) {
        int[] coordinates = Arrays.copyOf(OUTLINE, OUTLINE.length + PHANTOM_POINTS.length);
        System.arraycopy(PHANTOM_POINTS, 0, coordinates, OUTLINE.length, PHANTOM_POINTS.length);
        HintZone points = HintZone.scaled(size.scale, coordinates);
        for (int i = 0; i < 2; i++) {
            points.currentX[POINTS + i] = F26Dot6.floor(points.currentX[POINTS + i] + 32);
            points.currentY[POINTS + 2 + i] = F26Dot6.floor(points.currentY[POINTS + 2 + i] + 32);
        }
        return points;
    }

    /**
     * Builds a font with two glyphs for each program. The second one continues by copying the current positions of the
     * temporary points to its first points, and the original ones to the others.
     */
    private static byte[] font(String prep, List<String> programs, int[] limits) {
        StringBuilder copy = new StringBuilder();
        for (int axis = 0; axis < 2; axis++) {
            copy.append(" SVTCA[").append(axis).append("]");
            for (int point = 0; point < POINTS; point++) {
                copy.append(" PUSHB ").append(point).append(" ").append(point % TWILIGHT_POINTS)
                        .append(" 0 SZP2 GC[").append(point / TWILIGHT_POINTS).append("] PUSHB 1 SZP2 SCFS");
            }
        }
        int[] cvt = new int[2 * CONTROL_VALUES.length];
        for (int i = 0; i < CONTROL_VALUES.length; i++) {
            cvt[2 * i] = CONTROL_VALUES[i] >> 8;
            cvt[2 * i + 1] = CONTROL_VALUES[i];
        }
        // The first instruction makes sure that there is always a program. Without fpgm and prep, glyphs in FreeType
        // 2.14.3 start with 0 for the cut-in and similar values instead of the defaults in the specification.
        HintFontBuilder builder = new HintFontBuilder()
                .table("prep", HintAssembler.bytes("SVTCA[1] " + prep)).table("cvt ", cvt);
        for (String program : programs) {
            builder.polygon(OUTLINE, HintAssembler.bytes("SVTCA[1] " + program));
            builder.polygon(OUTLINE, HintAssembler.bytes("SVTCA[1] " + program + copy));
        }
        return builder.limits(limits).build();
    }

    private static HintFont prepare(byte[] file) throws FontFormatException {
        return HintFont.prepare(TrueTypeHints.open(new FontFile(new FontReader(file)).directory(0)));
    }
}
