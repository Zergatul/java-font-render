package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Compares {@code SHP}, {@code SHC}, {@code SHZ} and {@code IUP} with FreeType for a glyph with several contours. */
class HintContourComparisonTest {

    /**
     * Several points have one or both coordinates in common. The second contour is a single point, and the points of
     * the last one are at the same position at small sizes.
     */
    private static final int[] OUTLINE = {
            0, 0, 331, -57, 331, 203, 331, 411, 95, 411,
            250, 250,
            400, 100, 600, 100, 600, 500, 510, 333, 510, 333, 400, 500,
            20, 600, 21, 601,
    };
    private static final int[] CONTOUR_ENDS = { 4, 5, 11, 13 };
    private static final int POINTS = OUTLINE.length / 2;
    private static final int ALL_POINTS = POINTS + HintZone.PHANTOM_POINTS;
    private static final String PREP = HintProgramComparison.PREP;

    /** The phantom points are not at whole pixels before they are rounded. */
    private enum Glyph {
        SIMPLE(false), COMPOSITE(true);

        private final HintProgramComparison comparison;

        Glyph(boolean isComposite) {
            this.comparison = new HintProgramComparison(isComposite, -37, CONTOUR_ENDS, OUTLINE);
        }
    }

    /** Every combination of touched points in the third contour. */
    @ParameterizedTest
    @EnumSource
    void interpolatesEverySpan(Glyph glyph) throws IOException {
        Random random = new Random(1);
        List<String> programs = new ArrayList<>();
        for (int touched = 0; touched < 1 << 6; touched++) {
            for (int axis = 0; axis < 2; axis++) {
                StringBuilder program = new StringBuilder("SVTCA[" + axis + "]");
                StringBuilder same = new StringBuilder(program);
                for (int i = 0; i < 6; i++) {
                    if ((touched >> i & 1) != 0) {
                        program.append(" PUSHB ").append(6 + i).append(" DUP GC[0] PUSHW ")
                                .append(random.nextInt(-100, 100)).append(" ADD SCFS");
                        same.append(" PUSHW ").append(6 + i).append(" 333 SCFS");
                    }
                }
                programs.add(program + " IUP[" + axis + "]");
                programs.add(program + " IUP[" + (1 - axis) + "]"); // These points are not touched along this axis.
                programs.add(same + " IUP[" + axis + "]"); // All touched points have the same current position.
            }
        }
        glyph.comparison.compare("", programs);
    }

    /** Two touched points in every contour, whose order and distance change by different amounts. */
    @ParameterizedTest
    @EnumSource
    void interpolatesAllContours(Glyph glyph) throws IOException {
        List<String> programs = new ArrayList<>();
        for (int change : new int[] { -3000, -700, -64, -1, 0, 1, 64, 700, 32000 }) {
            for (int axis = 0; axis < 2; axis++) {
                String start = "SVTCA[" + axis + "] PUSHB 0 MDAP[1] PUSHB 5 MDAP[1] PUSHB 7 MDAP[1] PUSHB 13 MDAP[1]"
                        + " PUSHB 3 9 12 3 SLOOP PUSHW " + change + " SHPIX";
                programs.add(start + " IUP[" + axis + "]");
                programs.add(start + " IUP[" + axis + "] IUP[" + axis + "]");
                programs.add(start + " PUSHB 0 SZP2 IUP[" + axis + "]"); // This is not the zone that counts.
                programs.add(start + " PUSHB 3 UTP PUSHB 13 UTP IUP[" + axis + "]");
                programs.add(start + " IUP[" + axis + "] PUSHB 2 MDAP[1] PUSHB 10 MDAP[1] IUP[" + axis + "]");
                // Untouched points and those next to a single touched one have moved before.
                programs.add(start + " PUSHB 5 SRP1 PUSHB 1 SHZ[1] PUSHB 0 MDAP[1] PUSHB 0 UTP IUP[" + axis + "]");
                programs.add("SVTCA[" + axis + "] PUSHB 1 MDAP[1] PUSHB 1 SRP1 PUSHB 1 SHZ[1] PUSHW 8 " + change
                        + " SCFS IUP[" + axis + "]");
            }
        }
        glyph.comparison.compare(PREP, programs);
    }

    /** Both variants for all zones, with reference points whose original and current positions are different. */
    @ParameterizedTest
    @EnumSource
    void shiftsByReferencePoints(Glyph glyph) throws IOException {
        String moves = "SVTCA[0] PUSHB 1 MDAP[1] PUSHW 2 55 SCFS PUSHB 0 SZPS PUSHB 1 90 SCFS PUSHB 1 MDAP[1]"
                + " SVTCA[1] PUSHB 1 MDAP[1] PUSHB 2 MDAP[1] PUSHB 1 SZPS PUSHW 1 -400 SCFS PUSHB 2 MDAP[1] ";
        List<String> programs = new ArrayList<>();
        for (int zones = 0; zones < 8; zones++) {
            String pointers = " PUSHB 1 SRP1 PUSHB 2 SRP2 PUSHB " + (zones & 1) + " SZP0 PUSHB " + (zones >> 1 & 1)
                    + " SZP1 PUSHB " + (zones >> 2) + " SZP2 ";
            for (String vectors : new String[] { "SVTCA[0]", "SVTCA[1]", "SPVTCA[0] SFVTCA[1]", "PUSHB 1 2 SDPVTL[1]",
                    "PUSHW 3 4 SPVFS SFVTPV", "PUSHW -3 4 SFVFS", "PUSHW -16384 0 SFVFS" }) {
                for (int variant = 0; variant < 2; variant++) {
                    String start = moves + vectors + pointers;
                    String bit = "[" + variant + "]";
                    programs.add(start + "PUSHB 0 1 2 1 4 SLOOP SHP" + bit + " PUSHB 0 SHP" + bit);
                    programs.add(start + "PUSHB 0 SLOOP SHP" + bit + " PUSHB 0 SHP" + bit);
                    programs.add(start + "PUSHB 0 SHC" + bit);
                    programs.add(start + "PUSHB 0 SHZ" + bit);
                    programs.add(start + "PUSHB 1 SHZ" + bit + " IUP" + bit);
                    if (zones >> 2 == 1) {
                        for (int contour = 1; contour < CONTOUR_ENDS.length; contour++) {
                            programs.add(start + "PUSHB " + contour + " SHC" + bit + " IUP[0] IUP[1]");
                        }
                    }
                }
            }
        }
        glyph.comparison.compare(PREP, programs);
    }

    /** The freedom vector (16384, 69) moves points along the x axis alone, except for these instructions. */
    @ParameterizedTest
    @EnumSource
    void followsVectorsNextToAnAxis(Glyph glyph) throws IOException {
        List<String> programs = new ArrayList<>();
        for (String vector : new String[] { "236 1", "236 -1", "1 236", "-1 236", "-236 1", "1015 16352", "1024 16352",
                "1035 16352" }) {
            for (String projection : new String[] { "SVTCA[0]", "SVTCA[1]", "PUSHW " + vector + " SPVFS" }) {
                String start = "SVTCA[0] PUSHW 6 20000 SCFS SVTCA[1] PUSHW 6 -20000 SCFS " + projection + " PUSHW "
                        + vector + " SFVFS PUSHB 6 SRP1 ";
                programs.add(start + "PUSHB 7 SHP[1]");
                programs.add(start + "PUSHB 2 SHC[1]");
                programs.add(start + "PUSHB 1 SHZ[1]");
                programs.add(start + "PUSHB 0 SZP2 PUSHB 0 SHC[1]");
            }
        }
        glyph.comparison.compare(PREP, programs);
    }

    @ParameterizedTest
    @EnumSource
    void movesPhantomPoints(Glyph glyph) throws IOException {
        List<String> programs = new ArrayList<>();
        programs.add("");
        for (int axis = 0; axis < 2; axis++) {
            for (int point = POINTS; point < ALL_POINTS; point++) {
                String start = "SVTCA[" + axis + "] PUSHB " + point;
                programs.add(start + " MDAP[1]");
                // Rounding has already moved it.
                programs.add(start + " SRP1 PUSHB 0 SHP[1] PUSHB 2 SHC[1] PUSHB 1 SHZ[1] IUP[" + axis + "]");
                programs.add("PUSHB 1 MDAP[0] " + start + " 99 SCFS IUP[" + axis + "]");
                programs.add("SVTCA[" + axis + "] PUSHW 6 -333 SCFS PUSHB 6 SRP2 PUSHB " + point + " SHP[0]");
                programs.add("SVTCA[" + axis + "] PUSHW 6 -333 SCFS PUSHB 6 SRP2 PUSHB 1 SHZ[0] PUSHB 3 SHC[0]");
                programs.add("PUSHB 0 SRP0 " + start + " MDRP[00100] " + start + " 7 MIRP[01101]");
            }
        }
        glyph.comparison.compare(PREP, programs);
    }

    /** {@code prep} has no glyph, but it can use the twilight zone. */
    @Test
    void shiftsTemporaryPointsInPrep() throws IOException {
        for (String shift : new String[] { "PUSHB 0 SHC[1]", "PUSHB 1 SHZ[1]", "PUSHB 0 1 2 3 SLOOP SHP[1]",
                "PUSHB 1 SZP2 PUSHB 1 SHZ[1]", "IUP[0] IUP[1]" }) {
            Glyph.SIMPLE.comparison.compare(PREP + " SVTCA[0] PUSHB 1 SRP1 PUSHB 1 222 SCFS PUSHB 1 MDAP[1] " + shift,
                    List.of("", "PUSHB 0 SZP0 PUSHB 1 SRP1 PUSHB 0 SHC[1]"));
        }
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
        int bit = random.nextInt(2);
        return switch (random.nextInt(8)) {
            case 0, 1 -> "IUP[" + bit + "]";
            case 2 -> "PUSHB 1 SZP2 PUSHB " + random.nextInt(CONTOUR_ENDS.length) + " SHC[" + bit + "]";
            case 3 -> "PUSHB 0 SHC[" + bit + "]";
            case 4 -> "PUSHB " + random.nextInt(2) + " SHZ[" + bit + "]";
            case 5 -> "PUSHB 0 2 2 SLOOP SHP[" + bit + "]";
            case 6 -> "PUSHB 1 SZP2 PUSHB " + random.nextInt(ALL_POINTS) + " " + random.nextInt(ALL_POINTS)
                    + " 2 SLOOP SHP[" + bit + "]";
            default -> "PUSHB 1 SZPS PUSHB " + random.nextInt(ALL_POINTS) + " MDAP[" + bit + "]";
        };
    }

    /** There are 18 points including phantom points, 4 contours and 20 points in the twilight zone. */
    @ParameterizedTest
    @ValueSource(strings = {
            "SHP", "PUSHB 18 SHP", "PUSHB 18 SRP1 PUSHB 0 SHP[1]", "PUSHB 18 SRP2 PUSHB 0 SHP[0]",
            "PUSHB 18 SRP1 PUSHB 0 SLOOP SHP[1]", "PUSHB 0 1 3 SLOOP SHP", "PUSHB 0 SZP2 PUSHB 20 SHP",
            "PUSHB 0 SZP0 PUSHB 20 SRP1 PUSHB 0 SHP[1]", "PUSHB 0 SZP1 PUSHB 20 SRP2 PUSHB 0 SHP[0]",
            "SHC", "PUSHB 4 SHC", "PUSHW -1 SHC", "PUSHB 0 SZP2 PUSHB 1 SHC", "PUSHB 18 SRP1 PUSHB 0 SHC[1]",
            "PUSHB 18 SRP2 PUSHB 0 SHC[0]", "SHZ", "PUSHB 2 SHZ", "PUSHW -1 SHZ", "PUSHB 18 SRP1 PUSHB 0 SHZ[1]",
            "PUSHB 18 SRP2 PUSHB 0 SHZ[0]",
    })
    void rejectsTheSamePrograms(String program) throws IOException {
        for (Glyph glyph : Glyph.values()) {
            glyph.comparison.assertRejected(program);
        }
    }

    /** Only the lowest 16 bits of these operands count. Both are 65536 more than a valid number. */
    @Test
    void acceptsTheSameLargeNumbers() throws IOException {
        String large = " PUSHW 16384 256 MUL ADD ";
        Glyph.SIMPLE.comparison.compare(PREP, List.of(
                "PUSHB 1 MDAP[1] PUSHB 1 SRP1 PUSHB 2" + large + "SHC[1]",
                "PUSHB 1 MDAP[1] PUSHB 1 SRP1 PUSHB 7" + large + "SHP[1]"));
        Glyph.SIMPLE.comparison.assertRejected("PUSHB 1" + large + "SHZ[1]");
    }
}
