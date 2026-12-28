package com.zergatul.font.ttf;

import com.google.gson.Gson;
import com.zergatul.font.ttf.Cff2ComparisonTest.ExpectedOutline;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares {@code CFF2} tables with fontTools at various positions in the design space: the scalars of all regions, the
 * values of dictionaries and the outlines. {@link Cff2ComparisonTest} compares everything that does not vary.
 *
 * <p>This test selects the positions. Those of complete fonts are calculated by the library from settings and named
 * instances, which {@link VariationComparisonTest} compares.
 */
@Execution(ExecutionMode.CONCURRENT)
class Cff2InstanceComparisonTest {

    /** Allowed difference in units of the charstring. Blended values are rounded, and not in the same order. */
    private static final double TOLERANCE = 1e-9;

    private static final int MAX_GLYPHS = 1000; // at each position

    /** Input of the script. The lists have the same order as its output. */
    private record Position(int[] coordinates, int[] glyphs) {}

    // Output of the script

    /**
     * @param scalars   for each region
     * @param values    absolute values of the operators for hints, for each font dictionary
     * @param selection font dictionary of each requested glyph
     * @param outlines  outline of each requested glyph, or null if its charstring has a width
     */
    private record Instance(double[] scalars, List<Map<String, double[]>> values, int[] selection,
                            List<ExpectedOutline> outlines) {}

    /** A table with the positions to compare. The instances of the face are null if there is only the table. */
    private record Request(String name, Cff2Table table, List<Position> positions, List<FontInstance> instances) {}

    /** What was compared. */
    private static final class Counts {
        int faces;
        int instances;
        int glyphs;
        int varied;
        int partialScalars;
        int rejected;

        @Override
        public String toString() {
            return glyphs + " glyphs at " + instances + " positions of " + faces + " CFF2 faces. " + varied
                    + " outlines differ from the default instance, " + partialScalars
                    + " scalars are between 0 and 1, and " + rejected + " glyphs are malformed and have a width";
        }
    }

    @TempDir
    Path directory;

    @Test
    void generatedTables() throws IOException {
        FontTools.checkout();
        Random random = new Random(40);
        RandomCharStrings generator = new RandomCharStrings(random);
        List<Path> files = new ArrayList<>();
        List<Request[]> requests = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            Cff2Builder builder = generator.cff2Table();
            byte[] data = builder.build();
            files.add(Files.write(directory.resolve(i + ".cff2"), data));
            requests.add(new Request[] { request(
                    Cff2Table.read(new FontReader(data), new MaxpTable(builder.glyphCount())), "table " + i, random) });
        }
        Counts counts = compare(files, requests);
        System.out.println("Compared instances of generated tables with fontTools: " + counts);
        assertTrue(counts.varied >= 5000, counts::toString);
        assertTrue(counts.partialScalars >= 1000, counts::toString);
        assertEquals(0, counts.rejected);
    }

    /** Tables that fontTools builds from the XML dumps in its tests. They have no axes, only regions for them. */
    @Test
    void dumps() throws IOException {
        Random random = new Random(41);
        List<Path> files = new ArrayList<>();
        List<Request[]> requests = new ArrayList<>();
        List<Path> dumps = FontTools.compile("cff2.py", FontTools.dumps(), directory);
        // Standalone tables have no maxp. Ask fontTools for all charstring counts in one invocation.
        List<int[]> glyphCounts = FontTools.describe("cff2.py", "counts", int[].class, dumps, directory);
        for (int i = 0; i < dumps.size(); i++) {
            Path file = dumps.get(i);
            Cff2Table table = Cff2Table.read(FontReader.open(file), new MaxpTable(glyphCounts.get(i)[0]));
            if (table.variationStore().isPresent()) {
                files.add(file);
                requests.add(new Request[] { request(table, file.toString(), random) });
            }
        }
        assertFalse(files.isEmpty(), "fontTools has no dumps of variable CFF2 tables");
        Counts counts = compare(files, requests);
        System.out.println("Compared instances of dumps with fontTools: " + counts);
        assertTrue(counts.varied > 0, counts::toString);
    }

    @Test
    void realFonts() throws IOException {
        Random random = new Random(42);
        List<Path> files = new ArrayList<>();
        List<Request[]> requests = new ArrayList<>();
        for (Path path : FontTools.fonts()) {
            FontFile file = new FontFile(FontReader.open(path));
            Request[] faces = new Request[file.faceCount()];
            for (int i = 0; i < faces.length; i++) {
                TableDirectory tables = file.directory(i);
                if (!tables.isCff() || tables.find(Cff2Table.TAG).isEmpty()) {
                    continue;
                }
                FontFace face = file.face(i);
                try {
                    face.checkOutlines();
                } catch (FontFormatException _) {
                    continue; // Cff2ComparisonTest makes sure that this is correct.
                }
                Cff2Table table = Cff2Table.read(tables);
                if (face.variations().isPresent() && table.variationStore().isPresent()) {
                    faces[i] = request(face, table, path + ", face " + i, random);
                }
            }
            if (Arrays.stream(faces).anyMatch(request -> request != null)) {
                files.add(path);
                requests.add(faces);
            }
        }
        Assumptions.assumeFalse(files.isEmpty(), "There are no variable fonts with a CFF2 table");
        Counts counts = compare(files, requests);
        System.out.println("Compared instances of fonts with fontTools: " + counts);
        assertTrue(counts.varied > 0, counts::toString);
    }

    /** Selects positions for a table on its own. In half of them, some deltas apply in part if that is possible. */
    private static Request request(Cff2Table table, String name, Random random) throws FontFormatException {
        ItemVariationStore store = table.variationStore().orElseThrow();
        List<Position> positions = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            int[] coordinates = coordinates(store.axisCount(), random);
            for (int attempt = 0; i % 2 == 0 && attempt < 50 && !isPartial(store, coordinates); attempt++) {
                coordinates = coordinates(store.axisCount(), random);
            }
            positions.add(new Position(coordinates, glyphs(table, random)));
        }
        return new Request(name, table, positions, null);
    }

    /** Returns random coordinates, some of which are simple values where regions often begin or end. */
    private static int[] coordinates(int axisCount, Random random) {
        return IntStream.range(0, axisCount).map(_ -> random.nextInt(3) == 0
                ? 0x2000 * random.nextInt(-2, 3) : random.nextInt(-0x4000, 0x4001)).toArray();
    }

    private static boolean isPartial(ItemVariationStore store, int[] coordinates) throws FontFormatException {
        RegionScalars scalars = store.scalars(new NormalizedCoordinates(coordinates));
        for (int i = 0; i < store.dataCount(); i++) {
            if (Arrays.stream(scalars.get(i)).anyMatch(scalar -> scalar > 0 && scalar < 1)) {
                return true;
            }
        }
        return false;
    }

    /** Selects the ends of all axes, the named instances and random settings. */
    private static Request request(FontFace face, Cff2Table table, String name, Random random)
            throws FontFormatException {
        FontVariations variations = face.variations().orElseThrow();
        List<FontInstance> instances = new ArrayList<>();
        for (VariationAxis axis : variations.axes()) {
            instances.add(face.instance(VariationSettings.DEFAULT.with(axis.tag(), axis.minValue())));
            instances.add(face.instance(VariationSettings.DEFAULT.with(axis.tag(), axis.maxValue())));
        }
        for (int i = 0; i < variations.instances().size(); i++) {
            instances.add(face.instance(variations.normalizeInstance(i)));
        }
        for (int i = 0; i < 6; i++) {
            VariationSettings settings = VariationSettings.DEFAULT;
            for (VariationAxis axis : variations.axes()) {
                double range = axis.maxValue() - axis.minValue();
                settings = settings.with(axis.tag(), axis.minValue() + range * random.nextDouble());
            }
            instances.add(face.instance(settings));
        }
        List<Position> positions = instances.stream().map(instance -> {
            NormalizedCoordinates coordinates = instance.coordinates();
            return new Position(IntStream.range(0, coordinates.axisCount()).map(coordinates::fixedValue).toArray(),
                    glyphs(table, random));
        }).toList();
        return new Request(name, table, positions, instances);
    }

    /** Returns all glyphs, or other ones at each position if there are too many. */
    private static int[] glyphs(Cff2Table table, Random random) {
        return table.numGlyphs() <= MAX_GLYPHS
                ? IntStream.range(0, table.numGlyphs()).toArray()
                : random.ints(0, table.numGlyphs()).distinct().limit(MAX_GLYPHS).sorted().toArray();
    }

    private Counts compare(List<Path> files, List<Request[]> requests) throws IOException {
        List<List<List<Position>>> positions = requests.stream().map(faces -> Arrays.stream(faces)
                .map(request -> request == null ? null : request.positions).toList()).toList();
        Path input = Files.writeString(directory.resolve("positions.json"), new Gson().toJson(positions));
        List<Instance[][]> expected = FontTools.describe(
                "cff2.py", "instances", Instance[][].class, files, directory, input.toString());
        Counts counts = new Counts();
        for (int i = 0; i < files.size(); i++) {
            for (int face = 0; face < requests.get(i).length; face++) {
                Request request = requests.get(i)[face];
                if (request != null) {
                    compare(expected.get(i)[face], request, counts);
                    counts.faces++;
                }
            }
        }
        return counts;
    }

    private static void compare(Instance[] expected, Request request, Counts counts) throws FontFormatException {
        assertEquals(request.positions.size(), expected.length, request.name);
        // All instances exist at the same time, so that they could affect each other.
        List<Cff2Table> tables = new ArrayList<>();
        for (Position position : request.positions) {
            tables.add(request.table.instance(new NormalizedCoordinates(position.coordinates)));
        }
        for (int i = 0; i < expected.length; i++) {
            Position position = request.positions.get(i);
            FontInstance instance = request.instances == null ? null : request.instances.get(i);
            String name = request.name + ", coordinates " + Arrays.toString(position.coordinates);
            assertScalars(expected[i].scalars, request.table, position, name, counts);
            for (int j = 0; j < position.glyphs.length; j++) {
                compare(expected[i], j, request.table, tables.get(i), instance, position.glyphs[j],
                        name + ", glyph " + position.glyphs[j], counts);
            }
            counts.instances++;
        }
    }

    private static void assertScalars(double[] expected, Cff2Table table, Position position, String name,
                                      Counts counts) throws FontFormatException {
        ItemVariationStore store = table.variationStore().orElseThrow();
        assertEquals(expected.length, store.regionCount(), name);
        RegionScalars actual = store.scalars(new NormalizedCoordinates(position.coordinates));
        for (int i = 0; i < store.dataCount(); i++) {
            assertArrayEquals(Arrays.stream(store.regions(i)).mapToDouble(region -> expected[region]).toArray(),
                    actual.get(i), name);
        }
        counts.partialScalars += (int) Arrays.stream(expected).filter(scalar -> scalar > 0 && scalar < 1).count();
    }

    private static void compare(Instance expected, int index, Cff2Table defaultInstance, Cff2Table table,
                                FontInstance instance, int glyphId, String name, Counts counts)
            throws FontFormatException {
        Cff2ComparisonTest.assertValues(
                expected.values.get(expected.selection[index]), table.fontDict(glyphId), name);
        ExpectedOutline outline = expected.outlines.get(index);
        counts.glyphs++;
        if (outline == null) {
            assertThrows(FontFormatException.class, () -> table.outline(glyphId), name);
            counts.rejected++;
            return;
        }
        CharStrings.Path actual = CharStrings.Path.of(table.outline(glyphId));
        assertPath(outline, 1, actual, TOLERANCE, name);
        counts.varied += actual.equals(CharStrings.Path.of(defaultInstance.outline(glyphId))) ? 0 : 1;
        if (instance != null) {
            assertPath(outline, table.fontMatrix().a() * instance.face().unitsPerEm(),
                    CharStrings.Path.of(instance.outline(glyphId)), Cff2ComparisonTest.SCALED_TOLERANCE,
                    name + " in font units");
        }
    }

    private static void assertPath(ExpectedOutline expected, double scale, CharStrings.Path actual, double tolerance,
                                   String name) {
        assertEquals(expected.commands(), actual.commands(), name);
        assertArrayEquals(Arrays.stream(expected.coordinates()).map(value -> scale * value).toArray(),
                actual.coordinates().stream().mapToDouble(Double::doubleValue).toArray(), tolerance, name);
    }
}
