package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.freetype.FT_Vector;
import org.lwjgl.util.freetype.FreeType;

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

    // Flags of components
    private static final int XY = 0x0002;
    private static final int ROUND = 0x0004;
    private static final int SCALE = 0x0008;
    private static final int XY_SCALE = 0x0040;
    private static final int TWO_BY_TWO = 0x0080;
    private static final int INSTRUCTIONS = 0x0100;
    private static final int USE_MY_METRICS = 0x0200;
    private static final int SCALED_OFFSET = 0x0800;
    private static final int UNSCALED_OFFSET = 0x1000;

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

    /**
     * Glyphs with random components, matrices, offsets, attachments and metrics. Components can be nested and empty.
     * Programs leave values for the following ones in the storage area, the control values and the twilight zone.
     */
    @ParameterizedTest
    @EnumSource
    void comparesGeneratedCompositeGlyphs(Setup setup) throws IOException {
        for (int seed = 0; seed < 4; seed++) {
            Random random = new Random(10 * setup.ordinal() + seed);
            Composites font = new Composites(random, setup);
            byte[] file = font.build(seed % 2 == 0 ? Vertical.HHEA : Vertical.VMTX);
            Counts counts = new Counts();
            int[] glyphIds = IntStream.range(0, font.pointCounts.size()).toArray();
            compare(file, 0, SIZES, glyphIds, setup + " " + seed, counts);
            counts.assertNoDifferences();
            assertTrue(counts.glyphs > counts.failures, "Most programs should work");
            assertTrue(counts.composites > 1000, "There should be enough composite glyphs that work");
        }
    }

    /** Every combination of flags for the offset, with and without a matrix that rotates and mirrors. */
    @Test
    void comparesPlacements() throws IOException {
        HintFontBuilder builder = new HintFontBuilder().table("prep", HintAssembler.bytes("SVTCA[1]"))
                .box(37, 411, 703, HintAssembler.bytes("SVTCA[0] PUSHB 2 MDAP[1] SVTCA[1] PUSHB 1 MDAP[1]"));
        int[][] matrices = {
                {}, { SCALE, 0x3000 }, { SCALE, -0x5555 }, { XY_SCALE, -0x4000, 0x7FFF }, { XY_SCALE, 0, -0x8000 },
                { TWO_BY_TWO, 0x2D41, 0x2D41, -0x2D41, 0x2D41 }, { TWO_BY_TWO, 0, -0x4000, 0x4000, 0 },
                { TWO_BY_TWO, 0x1234, -0x7654, 0x4321, -0x0FED },
        };
        int count = 1;
        for (int[] matrix : matrices) {
            for (int flags = 0; flags < 16; flags++) {
                int all = XY | (flags & 1) * ROUND | (flags >> 1 & 1) * SCALED_OFFSET
                        | (flags >> 2 & 1) * UNSCALED_OFFSET | (flags >> 3) * USE_MY_METRICS;
                int[] component = { all, 0, 333, -471 };
                if (matrix.length > 0) {
                    component[0] |= matrix[0];
                    component = IntStream.concat(Arrays.stream(component), Arrays.stream(matrix).skip(1)).toArray();
                }
                builder.composite(-45, 700, new int[][] { { XY, 0, 0, 0 }, component }, (int[]) null);
                count++;
            }
        }
        Counts counts = new Counts();
        compare(builder.build(), 0, SIZES, IntStream.range(0, count).toArray(), "placements", counts);
        counts.assertNoDifferences();
        assertEquals(0, counts.failures);
    }

    /** Only FreeType's own rounding of these lengths gives the same offsets. */
    @Test
    void comparesVectorLengths() {
        Random random = new Random(1);
        int[] edges = { 0, 1, 2, 4, 0x4000, 0xFFFC, 0x10000, 0x1FFFC, 0x20000 };
        try (MemoryStack stack = MemoryStack.stackPush()) {
            FT_Vector vector = FT_Vector.malloc(stack);
            for (int i = 0; i < 1_000_000; i++) {
                int x = i < 1000 ? edges[random.nextInt(edges.length)] : 4 * random.nextInt(0x8001);
                int y = i < 1000 ? edges[random.nextInt(edges.length)]
                        : 4 * random.nextInt(0x8001) >> random.nextInt(8);
                x = random.nextBoolean() ? -x : x;
                y = random.nextBoolean() ? -y : y;
                vector.set(x, y);
                int expected = (int) FreeType.FT_Vector_Length(vector);
                if (expected != HintVector.length(x, y)) {
                    fail("Expected " + expected + " for (" + x + ", " + y + "), got " + HintVector.length(x, y));
                }
            }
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

    /** A glyph can only fail because of a component, and problems that do not matter are ignored. */
    @Test
    void rejectsTheSameCompositeGlyphs() throws IOException {
        int[] limits = HintFontBuilder.LIMITS.clone();
        limits[1] = 100; // twilight points
        int[] same = { XY, 0, 0, 0 };
        int[] program = HintAssembler.bytes("PUSHB 0 SZPS PUSHB 35 MDAP"); // needs at least 18 points
        int[][] five = { same, same, same, same, { XY | INSTRUCTIONS, 0, 0, 0 } };
        int[][] fiveAfterProgram = five.clone();
        fiveAfterProgram[0] = new int[] { XY, 3, 0, 0 };
        HintFontBuilder builder = new HintFontBuilder().table("prep", HintAssembler.bytes("SVTCA[1]")).limits(limits)
                .box(0, 100, 100)
                .box(0, 100, 100, HintAssembler.bytes("POP"))
                .glyph(new byte[0])
                .box(0, 100, 100, HintAssembler.bytes("PUSHB 0 MDAP"))
                // 4 to 8 fail
                .composite(0, 0, new int[][] { same, { XY, 1, 0, 0 } }, (int[]) null)
                .composite(0, 0, new int[][] { same, { XY | INSTRUCTIONS, 0, 0, 0 } }, HintAssembler.bytes("POP"))
                .composite(0, 0, new int[][] { same, { 0, 0, 4, 0 } }, (int[]) null)
                .composite(0, 0, new int[][] { same, { 0, 0, 0, 4 } }, (int[]) null)
                .composite(0, 0, new int[][] { same, { XY, 8, 0, 0 } }, (int[]) null)
                // Points of a component without any do not matter, and only the last component can enable instructions.
                .composite(0, 0, new int[][] { same, { 0, 2, 99, 99 } }, (int[]) null)
                .composite(0, 0, new int[][] { { XY | INSTRUCTIONS, 0, 0, 0 }, same }, HintAssembler.bytes("POP"))
                .composite(0, 0, new int[][] { { XY | INSTRUCTIONS, 2, 0, 0 } }, HintAssembler.bytes("POP"))
                // The first program leaves only 30 points in the twilight zone.
                .composite(0, 0, five, program)
                .composite(0, 0, fiveAfterProgram, program);
        Counts counts = new Counts();
        compare(builder.build(), 0, new int[] { 12 }, new int[] { 4, 5, 6, 7, 8, 13 }, "malformed", counts);
        assertEquals(6, counts.failures);
        compare(builder.build(), 0, new int[] { 12 }, new int[] { 9, 10, 11, 12 }, "tolerated", counts);
        counts.assertNoDifferences();
        assertEquals(4, counts.glyphs);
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
        private int composites; // of these glyphs
        private int failures; // in both
        private int differences;
        private final List<String> examples = new ArrayList<>();

        private void assertNoDifferences() {
            assertEquals(0, differences, () -> "Differences include\n" + String.join("\n", examples));
        }

        @Override
        public String toString() {
            return "Compared " + glyphs + " glyphs of " + faces + " faces, of which " + empty + " have no contours and "
                    + composites + " are composite. Both reject " + failures + " others. "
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
                    if (isComposite(face, glyphId)) {
                        counts.composites++;
                    }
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

    /** Font whose first glyphs are simple or empty. The others refer to any of the previous glyphs. */
    private static final class Composites {

        private static final int COUNT = 200;
        private static final int SIMPLE_COUNT = 40;
        private static final int MAX_POINTS = 100;

        private final Random random;
        private final HintFontBuilder builder;
        private final List<Integer> pointCounts = new ArrayList<>(); // of each glyph

        private Composites(Random random, Setup setup) {
            this.random = random;
            this.builder = new HintFontBuilder()
                    .table("cvt ", words(HintProgramComparison.CONTROL_VALUES))
                    .table("prep", HintAssembler.bytes(HintProgramComparison.PREP + " " + setup.program));
            for (int i = 0; i < SIMPLE_COUNT; i++) {
                if (random.nextInt(10) == 0) {
                    builder.glyph(new byte[0]);
                    pointCounts.add(0);
                } else {
                    pointCounts.add(addGlyph(builder, random, stateProgram()));
                }
            }
            while (pointCounts.size() < COUNT) {
                addComposite();
            }
        }

        private byte[] build(Vertical vertical) {
            vertical.addTo(builder, random, COUNT);
            return builder.table("hmtx", metrics(random, COUNT, COUNT)).build();
        }

        private void addComposite() {
            int[][] components = new int[random.nextInt(1, 5)][];
            int count = 0;
            for (int i = 0; i < components.length; i++) {
                int glyphId = random.nextInt(random.nextInt(4) == 0 ? pointCounts.size() : SIMPLE_COUNT);
                if (count + pointCounts.get(glyphId) > MAX_POINTS) {
                    glyphId = random.nextInt(SIMPLE_COUNT);
                }
                components[i] = component(glyphId, count);
                count += pointCounts.get(glyphId);
            }
            int[] program = null;
            if (random.nextInt(4) > 0) {
                components[components.length - 1][0] |= INSTRUCTIONS;
                program = random.nextInt(6) == 0 || count == 0 ? new int[0]
                        : HintAssembler.bytes(stateProgram() + randomProgram(random, count));
            }
            builder.composite(random.nextInt(-300, 300), random.nextInt(1000), components, program);
            pointCounts.add(count);
        }

        private int[] component(int glyphId, int precedingPoints) {
            int flags = random.nextInt(4) == 0 ? USE_MY_METRICS : 0;
            int[] arguments = { random.nextInt(-700, 700), random.nextInt(-700, 700) };
            if (precedingPoints > 0 && pointCounts.get(glyphId) > 0 && random.nextInt(4) == 0) {
                arguments = new int[] { random.nextInt(precedingPoints), random.nextInt(pointCounts.get(glyphId)) };
            } else {
                flags |= XY;
            }
            flags |= random.nextInt(8) * ROUND & ROUND | random.nextInt(4) * SCALED_OFFSET;
            int scaleCount = 0;
            switch (random.nextInt(8)) {
                case 0 -> { flags |= SCALE; scaleCount = 1; }
                case 1 -> { flags |= XY_SCALE; scaleCount = 2; }
                case 2, 3 -> { flags |= TWO_BY_TWO; scaleCount = 4; }
                default -> {}
            }
            int[] component = new int[4 + scaleCount];
            component[0] = flags;
            component[1] = glyphId;
            component[2] = arguments[0];
            component[3] = arguments[1];
            for (int i = 0; i < scaleCount; i++) {
                component[4 + i] = random.nextInt(3) == 0 ? 0x4000 : random.nextInt(-0x8000, 0x8000);
            }
            return component;
        }

        /** Exchanges coordinates and other numbers with the programs of other components. */
        private String stateProgram() {
            StringBuilder program = new StringBuilder("SVTCA[" + random.nextInt(2) + "] ");
            for (int i = random.nextInt(4); i > 0; i--) {
                int index = random.nextInt(4);
                int point = random.nextInt(MIN_POINTS);
                program.append(switch (random.nextInt(6)) {
                    case 0 -> "PUSHB " + index + " " + point + " GC[0] WS ";
                    case 1 -> "PUSHB " + point + " " + index + " RS SCFS ";
                    case 2 -> "PUSHB " + index + " DUP RCVT PUSHW " + random.nextInt(-99, 99) + " ADD WCVTP ";
                    case 3 -> "PUSHB " + point + " " + index + " RCVT SCFS ";
                    case 4 -> "PUSHB 0 SZP2 PUSHW " + point + " " + random.nextInt(-500, 500)
                            + " SCFS PUSHB 1 SZP2 ";
                    default -> "PUSHB " + point + " 0 SZP2 PUSHB " + point + " GC[0] PUSHB 1 SZP2 SCFS ";
                });
            }
            return program.toString();
        }
    }

    private static void addGlyph(HintFontBuilder builder, Random random) {
        addGlyph(builder, random, "");
    }

    /** Returns the number of points. */
    private static int addGlyph(HintFontBuilder builder, Random random, String start) {
        int first = random.nextInt(MIN_POINTS, 8);
        int count = first + random.nextInt(1, 6);
        int[] outline = randomOutline(random, count);
        String program = random.nextInt(6) > 0 ? start + randomProgram(random, count) : "";
        builder.contours(new int[] { first - 1, count - 1 }, randomFlags(random, count), outline,
                HintAssembler.bytes(program));
        return count;
    }

    private static String randomProgram(Random random, int count) {
        StringBuilder program = new StringBuilder();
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
        return program.toString();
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
