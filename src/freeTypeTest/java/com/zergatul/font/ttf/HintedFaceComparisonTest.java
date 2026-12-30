package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.stream.IntStream;

import static com.zergatul.font.ttf.HintFontBuilder.os2;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Reads whole fonts and compares every hinted outline and advance width with FreeType, without any tolerance. */
class HintedFaceComparisonTest {

    private static final int[] SIZES = { 9, 10, 11, 12, 13, 16, 19, 24, 37, 96 };
    private static final int[] FONT_SIZES = { 9, 12, 13, 16, 27, 50 };
    private static final int GLYPHS = 300; // of each face in a directory, for every size
    private static final int MIN_POINTS = HintProgramComparison.TWILIGHT_POINTS;

    /** Where the last two phantom points come from. */
    private enum Vertical {
        HHEA, OS2, SHORT_OS2, VMTX, VHEA_ONLY;

        private void addTo(HintFontBuilder builder, Random random, int glyphCount) {
            int[] style = os2(4, 777, -333);
            switch (this) {
                case HHEA -> {}
                case OS2 -> builder.table("OS/2", style);
                case SHORT_OS2 -> builder.table("OS/2", Arrays.copyOf(os2(5, 777, -333), 78));
                case VMTX -> builder.table("OS/2", style).table("vhea", verticalHeader(glyphCount / 2))
                        .table("vmtx", metrics(random, glyphCount / 2, glyphCount));
                case VHEA_ONLY -> builder.table("OS/2", style).table("vhea", verticalHeader(1));
            }
        }
    }

    /** What {@code prep} does in addition to the usual changes. */
    private enum Setup {
        PLAIN(""), IGNORED("PUSHB 2 2 INSTCTRL"), DISABLED("PUSHB 1 1 INSTCTRL"),
        SOME_DISABLED("MPPEM PUSHB 12 GT IF PUSHB 1 1 INSTCTRL EIF");

        private final String program;

        Setup(String program) {
            this.program = program;
        }
    }

    /** Glyphs with random outlines, metrics and programs, some of which are empty or have no program. */
    @ParameterizedTest
    @EnumSource
    void comparesGeneratedFonts(Vertical vertical) throws IOException {
        Random random = new Random(vertical.ordinal());
        for (Setup setup : Setup.values()) {
            HintFontBuilder builder = new HintFontBuilder()
                    .table("cvt ", words(HintProgramComparison.CONTROL_VALUES))
                    .table("prep", HintAssembler.bytes(HintProgramComparison.PREP + " " + setup.program));
            int count = 200;
            for (int i = 0; i < count; i++) {
                switch (random.nextInt(12)) {
                    case 0 -> builder.glyph(new byte[0]);
                    case 1 -> builder.withoutContours(HintAssembler.bytes("PUSHB 0 PUSHB 100 SCFS"));
                    default -> addGlyph(builder, random);
                }
            }
            vertical.addTo(builder, random, count);
            builder.table("hmtx", metrics(random, count, count));
            byte[] file = builder.build();
            Counts counts = new Counts();
            compare(file, 0, SIZES, IntStream.range(0, count).toArray(), vertical + " " + setup, counts);
            counts.assertNoDifferences();
            assertEquals(SIZES.length * count, counts.glyphs + counts.failures);
            assertTrue(counts.glyphs > counts.failures, "Most programs should work");
            assertTrue(counts.empty > 0);
        }
    }

    /** Fonts without {@code fpgm} and {@code prep} still round phantom points. */
    @Test
    void comparesFontWithoutPrograms() throws IOException {
        Random random = new Random(1);
        HintFontBuilder builder = new HintFontBuilder();
        for (int i = 0; i < 50; i++) {
            int[] outline = randomOutline(random, 5);
            builder.contours(new int[] { 4 }, randomFlags(random, 5), outline);
        }
        builder.table("hmtx", metrics(random, 50, 50));
        Counts counts = new Counts();
        compare(builder.build(), 0, SIZES, IntStream.range(0, 50).toArray(), "no programs", counts);
        counts.assertNoDifferences();
        assertEquals(50 * SIZES.length, counts.glyphs);
    }

    @Test
    void rejectsTheSameGlyphs() throws IOException {
        HintFontBuilder builder = new HintFontBuilder().table("prep", HintAssembler.bytes("SVTCA[1]"))
                .box(0, 100, 100, HintAssembler.bytes("POP"))
                .box(0, 100, 100, HintAssembler.bytes("PUSHB 8 MDAP")) // one more than there are
                .glyph(new byte[8])
                .glyph(new byte[] { 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0 });
        Counts counts = new Counts();
        compare(builder.build(), 0, new int[] { 12 }, new int[] { 0, 1, 2, 3 }, "malformed", counts);
        counts.assertNoDifferences();
        assertEquals(4, counts.failures);
    }

    /** Compares the fonts of a directory, which is the Gradle property {@code comparisonFonts}. */
    @Test
    void comparesFontFiles() throws IOException {
        String directory = System.getProperty("comparisonFonts");
        assumeTrue(directory != null, "The Gradle property comparisonFonts is not set");
        Counts counts = new Counts();
        for (Path path : InstalledFonts.list(List.of(Path.of(directory)))) {
            byte[] bytes = Files.readAllBytes(path);
            FontFile file = new FontFile(new FontReader(bytes));
            for (int faceIndex = 0; faceIndex < file.faceCount(); faceIndex++) {
                String name = path.getFileName() + " (" + faceIndex + ")";
                HintedFace face;
                try {
                    if (file.directory(faceIndex).isCff()) {
                        continue;
                    }
                    face = HintedFace.read(file.directory(faceIndex));
                } catch (FontFormatException e) {
                    System.out.println("Skipping " + name + ": " + e.getMessage());
                    continue;
                }
                int step = (face.numGlyphs() + GLYPHS - 1) / GLYPHS;
                int[] glyphIds = IntStream.iterate(0, id -> id < face.numGlyphs(), id -> id + step).toArray();
                compare(bytes, faceIndex, FONT_SIZES, glyphIds, name, counts);
                counts.faces++;
            }
        }
        System.out.println(counts);
        assumeTrue(counts.faces > 0, "There is no font with TrueType outlines");
        counts.assertNoDifferences();
    }

    private static final class Counts {

        private int faces;
        private int glyphs;
        private int empty;
        private int composites;
        private int failures; // in both
        private int differences;
        private final List<String> examples = new ArrayList<>();

        private void assertNoDifferences() {
            assertEquals(0, differences, () -> "Differences include\n" + String.join("\n", examples));
        }

        @Override
        public String toString() {
            return "Compared " + glyphs + " glyphs of " + faces + " faces, of which " + empty + " have no contours. "
                    + composites + " composite glyphs are not supported, and both reject " + failures + " others. "
                    + differences + " are different.";
        }
    }

    private static void compare(byte[] file, int faceIndex, int[] sizes, int[] glyphIds, String name, Counts counts)
            throws IOException {
        HintedFace face = HintedFace.read(new FontFile(new FontReader(file)).directory(faceIndex));
        int failuresBefore = counts.failures;
        String firstFailure = null;
        try (FreeTypePoints freeType = new FreeTypePoints(file)) {
            for (int ppem : sizes) {
                HintedSize size = null;
                String setupProblem = null;
                try {
                    size = face.atSize(ppem);
                } catch (FontFormatException e) {
                    setupProblem = e.getMessage();
                }
                for (int glyphId : glyphIds) {
                    if (isComposite(face, glyphId)) {
                        counts.composites++;
                        continue;
                    }
                    HintedGlyph actual = null;
                    String problem = setupProblem;
                    if (size != null) {
                        try {
                            actual = size.glyph(glyphId);
                        } catch (FontFormatException e) {
                            problem = e.getMessage();
                        }
                    }
                    Optional<FreeTypePoints.Outline> expected = freeType.load(faceIndex, glyphId, ppem);
                    if (expected.isEmpty() && actual == null) {
                        counts.failures++;
                        if (firstFailure == null) {
                            firstFailure = "glyph " + glyphId + " at " + ppem + " ppem, " + problem;
                        }
                        continue;
                    }
                    counts.glyphs++;
                    if (actual != null && actual.contourCount() == 0) {
                        counts.empty++;
                    }
                    String difference;
                    if (actual == null) {
                        difference = "only Java rejected it, " + problem;
                    } else if (expected.isEmpty()) {
                        difference = "only FreeType rejected it";
                    } else {
                        difference = difference(expected.get(), actual);
                    }
                    if (difference != null) {
                        counts.differences++;
                        if (counts.examples.size() < 20) {
                            counts.examples.add(name + ", glyph " + glyphId + " at " + ppem + " ppem, " + difference);
                        }
                    }
                }
            }
        }
        if (firstFailure != null) {
            System.out.println(name + " rejected by both in " + (counts.failures - failuresBefore)
                    + " cases. First failure at " + firstFailure);
        }
    }

    private static boolean isComposite(HintedFace face, int glyphId) {
        try {
            return face.glyph(glyphId) instanceof CompositeGlyph;
        } catch (FontFormatException _) {
            return false;
        }
    }

    private static String difference(FreeTypePoints.Outline expected, HintedGlyph actual) {
        if (expected.advance() != actual.advanceWidth()) {
            return "expected advance " + expected.advance() + ", got " + actual.advanceWidth();
        }
        if (expected.contourEnds().length != actual.contourCount() || expected.onCurve().length != actual.pointCount()) {
            return "expected " + expected.contourEnds().length + " contours and " + expected.onCurve().length
                    + " points, got " + actual.contourCount() + " and " + actual.pointCount();
        }
        for (int i = 0; i < actual.contourCount(); i++) {
            if (expected.contourEnds()[i] != actual.contourEnd(i)) {
                return "expected contour " + i + " to end at " + expected.contourEnds()[i] + ", got " + actual.contourEnd(i);
            }
        }
        for (int i = 0; i < actual.pointCount(); i++) {
            int x = expected.coordinates()[2 * i];
            int y = expected.coordinates()[2 * i + 1];
            boolean on = expected.onCurve()[i];
            if (x != actual.x(i) || y != actual.y(i) || on != actual.onCurve(i)) {
                return "expected point " + i + " (" + x + ", " + y + ", onCurve=" + on + "), got ("
                        + actual.x(i) + ", " + actual.y(i) + ", onCurve=" + actual.onCurve(i) + ")";
            }
        }
        return null;
    }

    private static void addGlyph(HintFontBuilder builder, Random random) {
        int first = random.nextInt(MIN_POINTS, 8);
        int count = first + random.nextInt(1, 6);
        int[] outline = randomOutline(random, count);
        StringBuilder program = new StringBuilder();
        if (random.nextInt(6) > 0) {
            for (int i = random.nextInt(1, 12); i > 0; i--) {
                program.append(HintPointComparisonTest.randomInstruction(random)).append(' ');
            }
            program.append("PUSHB 1 SZPS PUSHB 1 SLOOP ");
            for (int i = random.nextInt(6); i > 0; i--) {
                int phantom = count + random.nextInt(HintZone.PHANTOM_POINTS);
                int point = random.nextInt(count);
                program.append(switch (random.nextInt(4)) {
                    case 0 -> "PUSHB " + point + " FLIPPT ";
                    case 1 -> "SVTCA[1] PUSHW " + phantom + " " + random.nextInt(-300, 900) + " SCFS ";
                    // The outline is the only way to see the phantom points.
                    case 2 -> "SVTCA[0] PUSHB " + point + " " + phantom + " GC[" + random.nextInt(2) + "] SCFS ";
                    default -> "SVTCA[1] PUSHB " + point + " " + phantom + " GC[" + random.nextInt(2) + "] SCFS ";
                });
            }
            program.append("IUP[0] IUP[1]");
        }
        builder.contours(new int[] { first - 1, count - 1 }, randomFlags(random, count), outline,
                HintAssembler.bytes(program.toString()));
    }

    private static int[] randomOutline(Random random, int count) {
        return random.ints(2L * count, -300, 1000).toArray();
    }

    private static boolean[] randomFlags(Random random, int count) {
        boolean[] onCurve = new boolean[count];
        for (int i = 0; i < count; i++) {
            onCurve[i] = random.nextInt(3) > 0;
        }
        return onCurve;
    }

    /** Returns a table with random metrics, where the glyphs after the first ones only have their own bearings. */
    private static int[] metrics(Random random, int longCount, int glyphCount) {
        List<Integer> values = new ArrayList<>();
        for (int i = 0; i < glyphCount; i++) {
            if (i < longCount) {
                values.add(random.nextInt(1500));
            }
            values.add(random.nextInt(-300, 300));
        }
        return words(values.stream().mapToInt(Integer::intValue).toArray());
    }

    private static int[] verticalHeader(int metricCount) {
        int[] words = new int[18];
        words[0] = 1;
        words[17] = metricCount;
        return words(words);
    }

    private static int[] words(int... values) {
        int[] bytes = new int[2 * values.length];
        for (int i = 0; i < values.length; i++) {
            bytes[2 * i] = values[i] >> 8;
            bytes[2 * i + 1] = values[i];
        }
        return bytes;
    }
}
