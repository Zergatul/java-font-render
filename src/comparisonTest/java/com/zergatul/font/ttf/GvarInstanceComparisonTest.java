package com.zergatul.font.ttf;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares TrueType outlines with fontTools at various positions in the design space, see {@link FontTools}. These are
 * the coordinates in font units before any rounding, and before the outline is moved to its left side bearing. The
 * scalars of all variations are compared as well. {@link GvarComparisonTest} compares everything that does not depend
 * on the position. The outlines of composite glyphs contain all of their components.
 */
@Execution(ExecutionMode.CONCURRENT)
class GvarInstanceComparisonTest {

    /**
     * Allowed difference in font units. Both sides use doubles, but fontTools multiplies by a rounded slope to infer
     * deltas, adds up the variations in another order, and moves components before it scales their offsets. Everything
     * else has to be identical.
     */
    private static final double TOLERANCE = 1e-9;

    /** Position for the script and glyphs that are compared there. */
    private record Position(int[] coordinates, int[] glyphs) {}

    // Output of the script

    /** @param coordinates x and y of each point */
    private record Outline(
            double[] scalars, int[] contourEnds, boolean[] onCurve, boolean overlap, int metricsGlyph,
            double[] coordinates) {}

    /** A face with the positions to compare. */
    private record Request(String name, GvarTable table, GlyfTable glyf, FontFace face, List<Position> positions) {}

    /** What was compared. */
    private static final class Counts {
        int faces;
        int positions;
        int glyphs;
        int empty;
        int points;
        int varied;
        int fractional;
        int combined;
        int partialScalars;
        int skippedMappings;
        double maxDifference;
        // Only composite glyphs
        int composites;
        int variedComposites;
        int nested;
        int inherited;
        int movedOffsets;
        int scaledOffsets;
        int attached;
        int ignoredDeltas;
        int otherMetrics;

        @Override
        public String toString() {
            return glyphs + " outlines with " + points + " points at " + positions + " positions of " + faces
                    + " faces. " + varied + " outlines differ from the default instance, " + fractional
                    + " have fractional coordinates, " + combined + " combine several variations, and " + empty
                    + " are empty. " + partialScalars + " scalars are between 0 and 1. The named instances of "
                    + skippedMappings + " faces were skipped because their mapping is not supported. The largest "
                    + "difference is " + maxDifference + " units. " + composites + " outlines are composite. "
                    + variedComposites + " of these differ from the default instance, " + inherited
                    + " although their own offsets do not vary, " + nested + " have nested composite glyphs, and "
                    + otherMetrics + " use the metrics of a component. At the first level, " + movedOffsets
                    + " components have varied offsets, " + scaledOffsets + " of which are scaled. " + attached
                    + " components are attached to points, " + ignoredDeltas
                    + " of which have deltas without any effect";
        }
    }

    @TempDir
    Path directory;

    @Test
    void generatedFonts() throws IOException {
        FontTools.checkout();
        Random random = new Random(46);
        List<Path> files = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            files.add(Files.write(directory.resolve(i + ".ttf"),
                    RandomFont.sfnt(GvarComparisonTest.tables(random), 0)));
        }
        Counts counts = compare(files, 40, 10, 5, random);
        System.out.println("Compared instances of generated TrueType outlines with fontTools: " + counts);
        assertEquals(400, counts.faces);
        assertTrue(counts.positions >= 4000, counts::toString);
        assertTrue(counts.varied >= 8000 && counts.fractional >= 5000, counts::toString);
        assertTrue(counts.combined >= 4000 && counts.partialScalars >= 4000 && counts.empty >= 500, counts::toString);
        assertTrue(counts.variedComposites >= 2000 && counts.nested >= 1000 && counts.inherited >= 200,
                counts::toString);
        assertTrue(counts.scaledOffsets >= 500 && counts.attached >= 500 && counts.ignoredDeltas >= 200
                && counts.otherMetrics >= 500, counts::toString);
    }

    /** Tables that fontTools builds from the XML dumps in its tests. */
    @Test
    void dumps() throws IOException {
        List<Path> files = FontTools.compile("gvar.py", FontTools.dumps(), directory);
        assertFalse(files.isEmpty(), "fontTools has no dumps with variations of TrueType outlines");
        Counts counts = compare(files, 40, 40, 20, new Random(47));
        System.out.println("Compared instances of TrueType outlines in dumps with fontTools: " + counts);
        assertEquals(files.size(), counts.faces);
        assertTrue(counts.varied > 0 && counts.fractional > 0 && counts.partialScalars > 0, counts::toString);
        assertTrue(counts.variedComposites > 0 && counts.movedOffsets > 0, counts::toString);
    }

    @Test
    void realFonts() throws IOException {
        List<Path> files = new ArrayList<>();
        for (Path path : FontTools.allFonts()) {
            FontFile file = new FontFile(FontReader.open(path));
            for (int i = 0; i < file.faceCount(); i++) {
                if (GvarComparisonTest.isVariable(file.directory(i))) {
                    files.add(path);
                    break;
                }
            }
        }
        assertFalse(files.isEmpty(), "fontTools has no fonts with variations of TrueType outlines");
        Counts counts = compare(files, 4, 150, 25, new Random(48));
        System.out.println("Compared instances of TrueType outlines in fonts with fontTools: " + counts);
        assertTrue(counts.varied > 0 && counts.fractional > 0 && counts.combined > 0, counts::toString);
    }

    // Selection

    /**
     * Compares all variable faces.
     *
     * @param batchSize       number of files whose outlines are in memory at the same time
     * @param randomPositions number of random positions for each face, in addition to all others
     * @param maxGlyphs       number of glyphs at each position, which are different ones if there are more
     */
    private Counts compare(List<Path> files, int batchSize, int randomPositions, int maxGlyphs, Random random)
            throws IOException {
        Counts counts = new Counts();
        for (int start = 0; start < files.size(); start += batchSize) {
            List<Path> batch = files.subList(start, Math.min(files.size(), start + batchSize));
            List<Request[]> requests = new ArrayList<>();
            for (Path path : batch) {
                FontFile file = new FontFile(FontReader.open(path));
                Request[] faces = new Request[file.faceCount()];
                for (int i = 0; i < faces.length; i++) {
                    if (GvarComparisonTest.isVariable(file.directory(i))) {
                        faces[i] = request(file, i, path + ", face " + i, randomPositions, maxGlyphs, random, counts);
                    }
                }
                requests.add(faces);
            }
            compare(batch, requests, counts);
        }
        return counts;
    }

    private static Request request(FontFile file, int index, String name, int randomPositions, int maxGlyphs,
                                   Random random, Counts counts) throws FontFormatException {
        FontFace face = file.face(index);
        FontVariations variations = face.variations().orElseThrow();
        int axisCount = variations.axes().size();
        Set<NormalizedCoordinates> positions = new LinkedHashSet<>();
        if (!addPositions(positions, variations, randomPositions, random)) {
            counts.skippedMappings++; // VariationComparisonTest makes sure that this is correct.
        }
        TableDirectory tables = file.directory(index);
        FontReader outlines = tables.open(GlyfTable.TAG);
        GlyfTable glyf = new GlyfTable(outlines, LocaTable.read(tables.open(LocaTable.TAG),
                HeadTable.read(tables.open(HeadTable.TAG)), MaxpTable.read(tables.open(MaxpTable.TAG)),
                outlines.length()));
        int[] glyphs = glyphs(face);
        List<Position> selection = positions.stream().map(position -> new Position(
                IntStream.range(0, axisCount).map(position::fixedValue).toArray(), glyphs.length <= maxGlyphs ? glyphs
                : random.ints(0, glyphs.length).distinct().limit(maxGlyphs).map(i -> glyphs[i]).toArray())).toList();
        return new Request(name, GvarTable.read(tables.open(GvarTable.TAG), axisCount, face.numGlyphs()), glyf, face,
                selection);
    }

    /**
     * Adds the default position, ends of axes, named instances and random coordinates.
     *
     * @return whether the font has a mapping that is supported. Otherwise, some named instances are missing.
     */
    static boolean addPositions(Set<NormalizedCoordinates> positions, FontVariations variations, int randomPositions,
                                Random random) {
        int axisCount = variations.axes().size();
        boolean isSupported = true;
        positions.add(variations.defaultCoordinates());
        addCorners(positions, axisCount, random);
        try {
            for (int i = 0; i < variations.instances().size(); i++) {
                positions.add(variations.normalizeInstance(i));
            }
        } catch (FontFormatException _) {
            isSupported = false;
        }
        for (int i = 0; i < randomPositions; i++) {
            // Regions often begin or end at simple values.
            positions.add(new NormalizedCoordinates(IntStream.range(0, axisCount).map(_ -> random.nextInt(4) == 0
                    ? 0x2000 * random.nextInt(-2, 3) : random.nextInt(-0x4000, 0x4001)).toArray()));
        }
        return isSupported;
    }

    /** Adds both ends of every axis, and the combinations of all ends, or some of them if there are too many. */
    private static void addCorners(Set<NormalizedCoordinates> positions, int axisCount, Random random) {
        for (int i = 0; i < 2 * axisCount; i++) {
            int[] coordinates = new int[axisCount];
            coordinates[i / 2] = i % 2 == 0 ? -0x4000 : 0x4000;
            positions.add(new NormalizedCoordinates(coordinates));
        }
        boolean all = axisCount <= 6;
        for (int i = 0; i < (all ? 1 << axisCount : 64); i++) {
            int corner = i;
            positions.add(new NormalizedCoordinates(IntStream.range(0, axisCount)
                    .map(axis -> (all ? (corner >> axis & 1) == 0 : random.nextBoolean()) ? -0x4000 : 0x4000)
                    .toArray()));
        }
    }

    /** Returns all glyphs that the library can read with their components. */
    static int[] glyphs(FontFace face) throws FontFormatException {
        List<Integer> glyphs = new ArrayList<>();
        for (int i = 0; i < face.numGlyphs(); i++) {
            try {
                face.outline(i);
                glyphs.add(i);
            } catch (FontFormatException e) {
                // Experimental cubic outlines, see GvarComparisonTest
                if (!e.getMessage().contains("unsupported reserved bit 7")) {
                    throw e;
                }
            }
        }
        return glyphs.stream().mapToInt(Integer::intValue).toArray();
    }

    // Comparison

    private void compare(List<Path> files, List<Request[]> requests, Counts counts) throws IOException {
        List<List<List<Position>>> positions = requests.stream().map(faces -> Arrays.stream(faces)
                .map(request -> request == null ? null : request.positions).toList()).toList();
        Path input = Files.writeString(directory.resolve("positions.json"), new Gson().toJson(positions));
        List<Outline[][][]> expected = FontTools.describe(
                "gvar.py", "instances", Outline[][][].class, files, directory, input.toString());
        for (int i = 0; i < files.size(); i++) {
            assertEquals(requests.get(i).length, expected.get(i).length);
            for (int face = 0; face < requests.get(i).length; face++) {
                if (requests.get(i)[face] != null) {
                    compare(expected.get(i)[face], requests.get(i)[face], counts);
                }
            }
        }
    }

    private static void compare(Outline[][] expected, Request request, Counts counts) throws FontFormatException {
        assertEquals(request.positions.size(), expected.length, request.name);
        for (int i = 0; i < expected.length; i++) {
            Position position = request.positions.get(i);
            assertEquals(position.glyphs.length, expected[i].length, request.name);
            NormalizedCoordinates coordinates = new NormalizedCoordinates(position.coordinates);
            for (int j = 0; j < position.glyphs.length; j++) {
                compare(expected[i][j], request, position.glyphs[j], coordinates,
                        request.name + ", glyph " + position.glyphs[j] + " at " + coordinates, counts);
            }
            counts.positions++;
        }
        counts.faces++;
    }

    private static void compare(Outline expected, Request request, int glyphId, NormalizedCoordinates coordinates,
                                String name, Counts counts) throws FontFormatException {
        Glyph glyph = request.face.glyph(glyphId);
        double[] scalars = request.table.glyph(glyphId, glyph).tuples().stream()
                .mapToDouble(tuple -> tuple.region().scalar(coordinates)).toArray();
        assertArrayEquals(expected.scalars, scalars, name);

        GlyphOutline actual = request.table.outline(request.glyf, glyphId, coordinates);
        assertEquals(expected.metricsGlyph, actual.metricsGlyphId(), name);
        assertEquals(expected.overlap, actual.overlap(), name);
        assertArrayEquals(expected.contourEnds,
                IntStream.range(0, actual.contourCount()).map(actual::contourEnd).toArray(), name);
        assertEquals(expected.onCurve.length, actual.pointCount(), name);
        double[] points = new double[2 * actual.pointCount()];
        for (int i = 0; i < actual.pointCount(); i++) {
            assertEquals(expected.onCurve[i], actual.onCurve(i), name);
            points[2 * i] = actual.x(i);
            points[2 * i + 1] = actual.y(i);
        }
        assertArrayEquals(expected.coordinates, points,
                coordinates.isDefault() && !(glyph instanceof CompositeGlyph) ? 0 : TOLERANCE, name);

        boolean varied = false;
        boolean fractional = false;
        GlyphOutline fixed = (GlyphOutline) request.face.outline(glyphId);
        for (int i = 0; i < points.length; i++) {
            double value = i % 2 == 0 ? fixed.x(i / 2) : fixed.y(i / 2);
            varied |= points[i] != value;
            fractional |= points[i] != Math.rint(points[i]);
            counts.maxDifference = Math.max(counts.maxDifference, Math.abs(points[i] - expected.coordinates[i]));
        }
        assertFalse(varied && coordinates.isDefault(), name);
        counts.glyphs++;
        counts.points += actual.pointCount();
        counts.empty += actual.pointCount() == 0 ? 1 : 0;
        counts.varied += varied ? 1 : 0;
        counts.fractional += fractional ? 1 : 0;
        counts.combined += Arrays.stream(scalars).filter(scalar -> scalar != 0).count() > 1 ? 1 : 0;
        counts.partialScalars += (int) Arrays.stream(scalars).filter(scalar -> scalar > 0 && scalar < 1).count();
        if (glyph instanceof CompositeGlyph composite) {
            count(composite, request.table.deltas(glyphId, glyph, coordinates), actual, varied, counts);
        }
    }

    private static void count(
            CompositeGlyph glyph, GlyphDeltas deltas, GlyphOutline outline, boolean varied, Counts counts) {
        int moved = 0;
        for (int i = 0; i < glyph.components().size(); i++) {
            boolean hasDeltas = deltas.x(i) != 0 || deltas.y(i) != 0;
            CompositeGlyph.Component component = glyph.components().get(i);
            boolean isTransformed = component.xScale() != 1 || component.yScale() != 1 || component.scale01() != 0
                    || component.scale10() != 0;
            switch (component.placement()) {
                case CompositeGlyph.Placement.Offset offset when hasDeltas -> {
                    moved++;
                    counts.scaledOffsets += offset.scaled() && isTransformed ? 1 : 0;
                }
                case CompositeGlyph.Placement.Offset _ -> {}
                case CompositeGlyph.Placement.PointMatch _ -> {
                    counts.attached++;
                    counts.ignoredDeltas += hasDeltas ? 1 : 0;
                }
            }
        }
        counts.movedOffsets += moved;
        counts.composites++;
        counts.variedComposites += varied ? 1 : 0;
        counts.inherited += varied && moved == 0 ? 1 : 0;
        counts.nested += outline.componentCount() > glyph.components().size() ? 1 : 0;
        counts.otherMetrics += glyph.components().stream().anyMatch(CompositeGlyph.Component::useMyMetrics) ? 1 : 0;
    }
}
