package com.zergatul.font.ttf;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares the variations of horizontal metrics with fontTools, see {@link FontTools}. All adjustments have to be
 * identical before and after rounding.
 *
 * <p>This test selects the positions. Those of complete fonts are calculated by the library from settings and named
 * instances, which {@link VariationComparisonTest} compares.
 */
@Execution(ExecutionMode.CONCURRENT)
class HvarComparisonTest {

    private static final int MAX_GLYPHS = 1000; // at each position

    /** Input of the script. The lists have the same order as its output. */
    private record Position(int[] coordinates, int[] glyphs) {}

    // Output of the script

    /**
     * @param deltas adjustments of the advance width and of the left and right side bearing, where the last two are
     *               null if the font does not have them
     */
    private record Metrics(Double[] deltas, int advanceWidth, int leftSideBearing) {}

    /**
     * A table with the positions to compare.
     *
     * @param face null if there is only the table, or if the instances also derive metrics from TrueType outlines
     */
    private record Request(String name, HvarTable table, FontFace face, List<Position> positions) {}

    /** What was compared. */
    private static final class Counts {
        int faces;
        int positions;
        int glyphs;
        int varied;
        int fractional;
        int bearings;
        int instances;

        @Override
        public String toString() {
            return glyphs + " glyphs at " + positions + " positions of " + faces + " faces. " + varied
                    + " advance widths differ from the default instance, " + fractional
                    + " of them by a fraction before rounding. " + bearings + " side bearings have data, and " + instances
                    + " glyphs were also compared as those of an instance of the face";
        }
    }

    @TempDir
    Path directory;

    @Test
    void generatedFonts() throws IOException {
        FontTools.checkout();
        Random random = new Random(41);
        RandomCharStrings generator = new RandomCharStrings(random);
        List<Path> files = new ArrayList<>();
        List<Request[]> requests = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            int axisCount = 1 + random.nextInt(3);
            byte[] data = RandomFont.sfnt(tables(axisCount, random, generator), 0);
            ByteBuffer.wrap(data).putInt(0, 0x4F54544F); // CFF outlines
            files.add(Files.write(directory.resolve(i + ".otf"), data));
            List<Position> positions = IntStream.range(0, 6)
                    .mapToObj(_ -> position(axisCount, 30, random)).toList();
            requests.add(new Request[] { request(
                    new FontFile(new FontReader(data)), 0, "font " + i, positions) });
        }
        Counts counts = compare(files, requests);
        System.out.println("Compared metrics of generated fonts with fontTools: " + counts);
        assertEquals(500, counts.faces);
        assertEquals(counts.glyphs, counts.instances);
        assertTrue(counts.varied >= 20_000, counts::toString);
        assertTrue(counts.fractional >= 5_000, counts::toString);
        assertTrue(counts.bearings >= 20_000, counts::toString);
    }

    /** Tables that fontTools builds from the XML dumps in its tests, for fonts with all kinds of outlines. */
    @Test
    void dumps() throws IOException {
        Random random = new Random(42);
        List<Path> files = FontTools.compile("hvar.py", FontTools.dumps(), directory);
        assertFalse(files.isEmpty(), "fontTools has no dumps with variations of metrics");
        List<Request[]> requests = new ArrayList<>();
        for (Path path : files) {
            TableDirectory tables = new FontFile(FontReader.open(path)).directory(0);
            FontReader reader = tables.open(HvarTable.TAG);
            // Only the store knows the number of axes, because these fonts do not have the axes themselves. It has none
            // if there are no regions, in which case any position will do.
            int axisCount = Math.max(1, ItemVariationStore.read(reader.sliceFrom(
                    reader.slice(4, 4, "offset").readUInt32(), "item variation store")).axisCount());
            int numGlyphs = MaxpTable.readCff(tables.open(MaxpTable.TAG)).numGlyphs();
            requests.add(new Request[] { new Request(path.toString(), HvarTable.read(reader, axisCount), null,
                    IntStream.range(0, 20).mapToObj(_ -> position(axisCount, numGlyphs, random)).toList()) });
        }
        Counts counts = compare(files, requests);
        System.out.println("Compared metrics of dumps with fontTools: " + counts);
        assertTrue(counts.varied > 0 && counts.bearings > 0, counts::toString);
    }

    /** For TrueType fonts, only the tables are compared. {@link GvarMetricsComparisonTest} compares their instances. */
    @Test
    void realFonts() throws IOException {
        Random random = new Random(43);
        List<Path> files = new ArrayList<>();
        List<Request[]> requests = new ArrayList<>();
        for (Path path : FontTools.allFonts()) {
            FontFile file = new FontFile(FontReader.open(path));
            Request[] faces = new Request[file.faceCount()];
            for (int i = 0; i < faces.length; i++) {
                TableDirectory tables = file.directory(i);
                if (tables.find(HvarTable.TAG).isEmpty() || !FvarTable.hasAxes(tables)) {
                    continue;
                }
                FontVariations variations = file.face(i).variations().orElseThrow();
                try {
                    variations.checkMapping();
                } catch (FontFormatException _) {
                    continue; // VariationComparisonTest makes sure that this is correct.
                }
                faces[i] = request(file, i, path + ", face " + i,
                        positions(variations, file.face(i).numGlyphs(), random));
            }
            if (Arrays.stream(faces).anyMatch(request -> request != null)) {
                files.add(path);
                requests.add(faces);
            }
        }
        assertFalse(files.isEmpty(), "fontTools has no fonts with variations of metrics");
        Counts counts = compare(files, requests);
        System.out.println("Compared metrics of fonts with fontTools: " + counts);
        assertTrue(counts.varied > 0 && counts.instances > 0, counts::toString);
    }

    private static Request request(FontFile file, int index, String name, List<Position> positions)
            throws FontFormatException {
        FontFace face = file.face(index);
        int axisCount = face.variations().orElseThrow().axes().size();
        HvarTable table = HvarTable.read(file.directory(index).open(HvarTable.TAG), axisCount);
        boolean isSupported = face.outlineFormat() != FontFace.OutlineFormat.TRUETYPE;
        return new Request(name, table, isSupported ? face : null, positions);
    }

    /** Selects the ends of all axes, the named instances and random settings. */
    private static List<Position> positions(FontVariations variations, int numGlyphs, Random random)
            throws FontFormatException {
        List<NormalizedCoordinates> selected = new ArrayList<>();
        for (VariationAxis axis : variations.axes()) {
            selected.add(variations.normalize(VariationSettings.DEFAULT.with(axis.tag(), axis.minValue())));
            selected.add(variations.normalize(VariationSettings.DEFAULT.with(axis.tag(), axis.maxValue())));
        }
        for (int i = 0; i < variations.instances().size(); i++) {
            selected.add(variations.normalizeInstance(i));
        }
        for (int i = 0; i < 6; i++) {
            selected.add(variations.normalize(variations.axes().stream().map(axis -> axis.minValue()
                    + (axis.maxValue() - axis.minValue()) * random.nextDouble()).toList()));
        }
        return selected.stream().filter(coordinates -> !coordinates.isDefault())
                .map(coordinates -> new Position(
                        IntStream.range(0, coordinates.axisCount()).map(coordinates::fixedValue).toArray(),
                        glyphs(numGlyphs, random)))
                .toList();
    }

    /** Returns random coordinates, some of which are simple values where regions often begin or end. */
    private static Position position(int axisCount, int numGlyphs, Random random) {
        int[] coordinates = new int[axisCount];
        while (Arrays.stream(coordinates).allMatch(value -> value == 0)) { // The default instance needs no data.
            Arrays.setAll(coordinates, _ -> random.nextInt(3) == 0
                    ? 0x2000 * random.nextInt(-2, 3) : random.nextInt(-0x4000, 0x4001));
        }
        return new Position(coordinates, glyphs(numGlyphs, random));
    }

    /** Returns all glyphs, or other ones at each position if there are too many. */
    private static int[] glyphs(int numGlyphs, Random random) {
        return numGlyphs <= MAX_GLYPHS ? IntStream.range(0, numGlyphs).toArray()
                : random.ints(0, numGlyphs).distinct().limit(MAX_GLYPHS).sorted().toArray();
    }

    private Counts compare(List<Path> files, List<Request[]> requests) throws IOException {
        List<List<List<Position>>> positions = requests.stream().map(faces -> Arrays.stream(faces)
                .map(request -> request == null ? null : request.positions).toList()).toList();
        Path input = Files.writeString(directory.resolve("positions.json"), new Gson().toJson(positions));
        List<Metrics[][][]> expected = FontTools.describe(
                "hvar.py", "metrics", Metrics[][][].class, files, directory, input.toString());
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

    private static void compare(Metrics[][] expected, Request request, Counts counts) throws FontFormatException {
        assertEquals(request.positions.size(), expected.length, request.name);
        for (int i = 0; i < expected.length; i++) {
            Position position = request.positions.get(i);
            NormalizedCoordinates coordinates = new NormalizedCoordinates(position.coordinates);
            RegionScalars scalars = request.table.scalars(coordinates);
            FontInstance instance = request.face == null ? null : request.face.instance(coordinates);
            for (int j = 0; j < position.glyphs.length; j++) {
                int glyphId = position.glyphs[j];
                String name = request.name + ", coordinates " + coordinates + ", glyph " + glyphId;
                compare(expected[i][j], request.table, scalars, glyphId, name, counts);
                if (instance != null) {
                    compare(expected[i][j], request.face, instance, glyphId, name);
                    counts.instances++;
                }
            }
            counts.positions++;
        }
    }

    private static void compare(Metrics expected, HvarTable table, RegionScalars scalars, int glyphId, String name,
                                Counts counts) throws FontFormatException {
        double advance = table.advanceWidthDelta(glyphId, scalars);
        assertEquals(expected.deltas[0], advance, name);
        counts.glyphs++;
        counts.varied += advance == 0 ? 0 : 1;
        counts.fractional += advance == Math.rint(advance) ? 0 : 1;
        if (expected.deltas[1] == null) {
            assertTrue(table.leftSideBearingDelta(glyphId, scalars).isEmpty(), name);
        } else {
            assertEquals(expected.deltas[1], table.leftSideBearingDelta(glyphId, scalars).orElseThrow(), name);
            counts.bearings++;
        }
        if (expected.deltas[2] == null) {
            assertTrue(table.rightSideBearingDelta(glyphId, scalars).isEmpty(), name);
        } else {
            assertEquals(expected.deltas[2], table.rightSideBearingDelta(glyphId, scalars).orElseThrow(), name);
            counts.bearings++;
        }
    }

    private static void compare(Metrics expected, FontFace face, FontInstance instance, int glyphId, String name)
            throws FontFormatException {
        if (!face.hasMetrics()) {
            assertTrue(instance.metrics(glyphId).isEmpty(), name);
            return;
        }
        InstanceMetrics actual = instance.metrics(glyphId).orElseThrow();
        assertEquals(new GlyphMetrics(expected.advanceWidth, expected.leftSideBearing), actual.values(), name);
        assertTrue(actual.advanceProblem().isEmpty(), name);
        assertEquals(expected.deltas[1] == null, actual.leftSideBearingProblem().isPresent(), name);
        assertEquals(expected.deltas[2] == null, actual.rightSideBearingDelta().isEmpty(), name);
        if (expected.deltas[2] != null) {
            assertEquals(expected.deltas[2], actual.rightSideBearingDelta().orElseThrow(), name);
        }
    }

    // Generated fonts

    /** Creates a font with 30 glyphs whose outlines are empty and do not vary. */
    private static Map<String, byte[]> tables(int axisCount, Random random, RandomCharStrings generator) {
        int numGlyphs = 30;
        Map<String, byte[]> tables = new TreeMap<>();
        tables.put("CFF2", new Cff2Builder(new byte[numGlyphs][0]).build());
        tables.put("HVAR", hvar(axisCount, random, generator));
        ByteBuffer fvar = ByteBuffer.allocate(16 + 20 * axisCount).putInt(0x00010000).putShort((short) 16)
                .putShort((short) 2).putShort((short) axisCount).putShort((short) 20).putInt(4 + 4 * axisCount);
        for (int i = 0; i < axisCount; i++) {
            fvar.putInt(0x41584941 + i).putInt(-1 << 16).putInt(0).putInt(1 << 16).putInt(256); // "AXIA" and so on
        }
        tables.put("fvar", fvar.array());
        tables.put("head", ByteBuffer.allocate(54)
                .putInt(0, 0x00010000).putInt(12, 0x5F0F3CF5).putShort(18, (short) 1000).array());
        int metricCount = 1 + random.nextInt(numGlyphs); // The last advance width applies to all other glyphs.
        tables.put("hhea", ByteBuffer.allocate(36).putInt(0, 0x00010000).putShort(34, (short) metricCount).array());
        ByteBuffer hmtx = ByteBuffer.allocate(2 * (metricCount + numGlyphs));
        for (int i = 0; i < numGlyphs; i++) {
            if (i < metricCount) {
                hmtx.putShort((short) random.nextInt(random.nextInt(8) == 0 ? 0x10000 : 1000));
            }
            hmtx.putShort((short) random.nextInt(-100, 100));
        }
        tables.put("hmtx", hmtx.array());
        tables.put("maxp", ByteBuffer.allocate(6).putInt(0x00005000).putShort((short) numGlyphs).array());
        return tables;
    }

    /** Creates a random table, in which any of the maps can be missing and some glyphs have no delta set. */
    static byte[] hvar(int axisCount, Random random, RandomCharStrings generator) {
        double[][] regions = new double[1 + random.nextInt(8)][];
        Arrays.setAll(regions, _ -> generator.randomRegion(axisCount));
        int[] sizes = random.ints(1 + random.nextInt(4), 1, 40).toArray(); // Some glyphs have no delta sets.
        byte[][] lists = Arrays.stream(sizes)
                .mapToObj(size -> list(regions.length, size, random)).toArray(byte[][]::new);
        byte[][] maps = new byte[3][];
        Arrays.setAll(maps, _ -> random.nextInt(3) == 0 ? null : map(sizes, random));
        return VariationBuilder.hvar(VariationBuilder.store(axisCount, regions, lists), maps);
    }

    private static byte[] list(int regionCount, int size, Random random) {
        int[] regions = random.ints(random.nextInt(7), 0, regionCount).toArray();
        int wordCount = random.nextInt(regions.length + 1);
        boolean isLong = random.nextInt(4) == 0;
        int[][] deltaSets = new int[size][regions.length];
        for (int[] deltas : deltaSets) {
            Arrays.setAll(deltas, i -> {
                int bits = (isLong ? 16 : 8) * (i < wordCount ? 2 : 1);
                // Most values are small, so that the results are not all limited.
                return random.nextInt() >> 32 - (random.nextInt(4) == 0 ? bits : Math.min(bits, 9));
            });
        }
        return VariationBuilder.list(wordCount | (isLong ? VariationBuilder.LONG_WORDS : 0), regions, deltaSets);
    }

    /** Creates a map with up to 40 entries, some of which refer to nothing. */
    private static byte[] map(int[] sizes, Random random) {
        // Five inner bits leave three outer bits in a single byte.
        int minBits = Arrays.stream(sizes).max().orElseThrow() <= 32 ? 5 : 6;
        int innerBits = random.nextInt(minBits, 17);
        int entrySize = Math.min(4, (innerBits + 3 + 7) / 8 + random.nextInt(2)); // The outer index has 3 bits.
        int[][] entries = new int[1 + random.nextInt(40)][];
        Arrays.setAll(entries, _ -> {
            int outer = random.nextInt(8) == 0 ? random.nextInt(8) : random.nextInt(sizes.length);
            int inner = random.nextInt(random.nextInt(8) == 0 || outer >= sizes.length ? 1 << innerBits : sizes[outer]);
            return innerBits == 16 && entrySize == 4 && random.nextInt(8) == 0
                    ? new int[] { 0xFFFF, 0xFFFF } : new int[] { outer, inner };
        });
        return VariationBuilder.map(random.nextInt(2), entrySize, innerBits, entries);
    }
}
