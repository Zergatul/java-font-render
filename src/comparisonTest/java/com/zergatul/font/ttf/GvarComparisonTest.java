package com.zergatul.font.ttf;

import com.zergatul.font.ttf.GvarBuilder.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.ByteArrayOutputStream;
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

import static com.zergatul.font.ttf.VariationBuilder.writeInt;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares the variations of TrueType outlines with fontTools, see {@link FontTools}. This is the data as stored in the
 * font: regions, the points that have deltas, and the deltas themselves. The deltas that are inferred for the other
 * points of the same variation are compared as well. All of it has to be identical.
 */
@Execution(ExecutionMode.CONCURRENT)
class GvarComparisonTest {

    private static final int MAX_GLYPHS = 5000; // of each face

    // Output of the script

    /**
     * @param region         start, peak and end for each axis
     * @param points         those with explicit deltas, to which the elements of the following lists belong
     * @param inferredPoints those without explicit deltas, including phantom points and components
     */
    private record Variation(
            int[] region, int[] points, int[] x, int[] y,
            int[] inferredPoints, double[] inferredX, double[] inferredY) {}

    private record Variations(int id, int pointCount, Variation[] tuples) {}

    private record Table(
            int axisCount, int glyphCount, int sharedTupleCount, boolean longOffsets, Variations[] glyphs) {}

    /** What was compared. */
    private static final class Counts {
        int faces;
        int longOffsets;
        int glyphs;
        int composites;
        int empty;
        int unreadable;
        int tuples;
        int intermediate;
        int partial;
        int deltas;
        int zeros;
        int inferred;
        int fractional;

        @Override
        public String toString() {
            return tuples + " variations of " + glyphs + " glyphs in " + faces + " faces, " + longOffsets
                    + " of which have long offsets. " + composites + " varying glyphs are composite and " + empty
                    + " are empty. " + intermediate + " regions have their own start and end, and " + partial
                    + " variations leave out points. " + deltas + " points have explicit deltas, " + zeros
                    + " of which are 0,0. Of the deltas for other points, " + inferred + " are not 0,0 and "
                    + fractional + " are fractional. " + unreadable
                    + " glyphs were skipped because their outline is not supported";
        }
    }

    @TempDir
    Path directory;

    @Test
    void generatedFonts() throws IOException {
        FontTools.checkout();
        Random random = new Random(44);
        List<Path> files = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            files.add(Files.write(directory.resolve(i + ".ttf"), RandomFont.sfnt(tables(random), 0)));
        }
        Counts counts = compare(files);
        System.out.println("Compared variations of generated TrueType outlines with fontTools: " + counts);
        assertEquals(500, counts.faces);
        assertEquals(0, counts.unreadable);
        assertTrue(counts.longOffsets >= 100 && counts.longOffsets <= 400, counts::toString);
        assertTrue(counts.composites >= 500 && counts.empty >= 500, counts::toString);
        assertTrue(counts.intermediate >= 2000 && counts.partial >= 2000 && counts.zeros >= 10_000, counts::toString);
        assertTrue(counts.inferred >= 100_000 && counts.fractional >= 20_000, counts::toString);
    }

    /** Tables that fontTools builds from the XML dumps in its tests. */
    @Test
    void dumps() throws IOException {
        List<Path> files = FontTools.compile("gvar.py", FontTools.dumps(), directory);
        assertFalse(files.isEmpty(), "fontTools has no dumps with variations of TrueType outlines");
        Counts counts = compare(files);
        System.out.println("Compared variations of TrueType outlines in dumps with fontTools: " + counts);
        assertEquals(files.size(), counts.faces);
        assertTrue(counts.composites > 0 && counts.partial > 0 && counts.fractional > 0, counts::toString);
    }

    @Test
    void realFonts() throws IOException {
        List<Path> files = new ArrayList<>();
        for (Path path : FontTools.allFonts()) {
            FontFile file = new FontFile(FontReader.open(path));
            for (int i = 0; i < file.faceCount(); i++) {
                if (isVariable(file.directory(i))) {
                    files.add(path);
                    break;
                }
            }
        }
        assertFalse(files.isEmpty(), "fontTools has no fonts with variations of TrueType outlines");
        Counts counts = compare(files);
        System.out.println("Compared variations of TrueType outlines in fonts with fontTools: " + counts);
        assertTrue(counts.tuples > 0 && counts.partial > 0 && counts.fractional > 0, counts::toString);
    }

    static boolean isVariable(TableDirectory tables) throws FontFormatException {
        return tables.find(GvarTable.TAG).isPresent() && tables.find(GlyfTable.TAG).isPresent()
                && FvarTable.hasAxes(tables);
    }

    private Counts compare(List<Path> files) throws IOException {
        Counts counts = new Counts();
        // One after another, because the descriptions of large fonts take much memory.
        for (List<Path> batch : batches(files)) {
            List<Table[]> expected = FontTools.describe(
                    "gvar.py", "variations", Table[].class, batch, directory, Integer.toString(MAX_GLYPHS));
            for (int i = 0; i < batch.size(); i++) {
                FontFile file = new FontFile(FontReader.open(batch.get(i)));
                assertEquals(file.faceCount(), expected.get(i).length);
                for (int face = 0; face < file.faceCount(); face++) {
                    Table table = expected.get(i)[face];
                    assertEquals(isVariable(file.directory(face)), table != null);
                    if (table != null) {
                        compare(table, file, face, batch.get(i) + ", face " + face, counts);
                    }
                }
            }
        }
        return counts;
    }

    /** Groups small files, for which starting the script takes the most time. */
    private static List<List<Path>> batches(List<Path> files) throws IOException {
        List<List<Path>> batches = new ArrayList<>();
        long size = Long.MAX_VALUE;
        for (Path file : files) {
            size = size > 2_000_000 ? 0 : size;
            if (size == 0) {
                batches.add(new ArrayList<>());
            }
            batches.getLast().add(file);
            size += Files.size(file);
        }
        return batches;
    }

    private static void compare(Table expected, FontFile file, int index, String name, Counts counts)
            throws FontFormatException {
        FontFace face = file.face(index);
        int axisCount = face.variations().orElseThrow().axes().size();
        GvarTable table = GvarTable.read(file.directory(index).open(GvarTable.TAG), axisCount, face.numGlyphs());
        assertEquals(expected.axisCount, table.axisCount(), name);
        assertEquals(expected.glyphCount, table.glyphCount(), name);
        assertEquals(expected.sharedTupleCount, table.sharedTupleCount(), name);
        assertEquals(expected.longOffsets, table.hasLongOffsets(), name);
        for (Variations glyph : expected.glyphs) {
            compare(glyph, face, table, name + ", glyph " + glyph.id, counts);
        }
        counts.faces++;
        counts.longOffsets += expected.longOffsets ? 1 : 0;
    }

    private static void compare(Variations expected, FontFace face, GvarTable table, String name, Counts counts)
            throws FontFormatException {
        Glyph glyph;
        try {
            glyph = face.glyph(expected.id);
        } catch (FontFormatException e) {
            // Experimental cubic glyf outlines use a reserved flag. Other parse failures need investigation.
            if (!e.getMessage().contains("unsupported reserved bit 7")) {
                throw e;
            }
            System.out.println("Skipping " + name + " because " + e.getMessage());
            counts.unreadable++;
            return;
        }
        GlyphVariations actual = table.glyph(expected.id, glyph);
        assertEquals(expected.pointCount, actual.pointCount(), name);
        assertEquals(expected.tuples.length, actual.tuples().size(), name);
        for (int i = 0; i < expected.tuples.length; i++) {
            compare(expected.tuples[i], glyph, actual.tuples().get(i), name + ", variation " + i, counts);
        }
        counts.glyphs++;
        if (expected.tuples.length > 0) {
            counts.composites += glyph instanceof CompositeGlyph ? 1 : 0;
            counts.empty += glyph instanceof Glyph.Empty ? 1 : 0;
        }
    }

    private static void compare(
            Variation expected, Glyph glyph, TupleVariation actual, String name, Counts counts)
            throws FontFormatException {
        TupleRegion region = actual.region();
        assertArrayEquals(expected.region, IntStream.range(0, region.axisCount())
                .flatMap(axis -> IntStream.of(region.start(axis), region.peak(axis), region.end(axis)))
                .toArray(), name);
        PointDeltas deltas = actual.deltas();
        assertArrayEquals(expected.points, IntStream.range(0, deltas.size()).map(deltas::point).toArray(), name);
        assertArrayEquals(expected.x, IntStream.range(0, deltas.size()).map(deltas::x).toArray(), name);
        assertArrayEquals(expected.y, IntStream.range(0, deltas.size()).map(deltas::y).toArray(), name);
        GlyphDeltas all = GlyphDeltas.infer(glyph, deltas);
        assertEquals(expected.points.length + expected.inferredPoints.length, all.pointCount(), name);
        assertArrayEquals(Arrays.stream(expected.x).asDoubleStream().toArray(),
                IntStream.of(expected.points).mapToDouble(all::x).toArray(), name);
        assertArrayEquals(Arrays.stream(expected.y).asDoubleStream().toArray(),
                IntStream.of(expected.points).mapToDouble(all::y).toArray(), name);
        assertArrayEquals(expected.inferredX, IntStream.of(expected.inferredPoints).mapToDouble(all::x).toArray(),
                name);
        assertArrayEquals(expected.inferredY, IntStream.of(expected.inferredPoints).mapToDouble(all::y).toArray(),
                name);
        counts.tuples++;
        counts.intermediate += region.isIntermediate() ? 1 : 0;
        counts.partial += deltas.size() < deltas.pointCount() ? 1 : 0;
        counts.deltas += deltas.size();
        counts.zeros += (int) IntStream.range(0, deltas.size())
                .filter(i -> deltas.x(i) == 0 && deltas.y(i) == 0).count();
        counts.inferred += (int) IntStream.of(expected.inferredPoints)
                .filter(i -> all.x(i) != 0 || all.y(i) != 0).count();
        counts.fractional += (int) IntStream.of(expected.inferredPoints)
                .filter(i -> all.x(i) != Math.rint(all.x(i)) || all.y(i) != Math.rint(all.y(i))).count();
    }

    // Generated fonts

    /** Returns the tables of a font with up to three axes and at least five glyphs. */
    static Map<String, byte[]> tables(Random random) {
        int axisCount = 1 + random.nextInt(3);
        int numGlyphs = 5 + random.nextInt(20);
        ByteArrayOutputStream glyf = new ByteArrayOutputStream();
        ByteArrayOutputStream loca = new ByteArrayOutputStream();
        double[][] sharedTuples = new double[random.nextInt(6)][];
        Arrays.setAll(sharedTuples, _ -> coordinates(axisCount, random));
        int varyingCount = random.nextInt(4) == 0 ? random.nextInt(numGlyphs) : numGlyphs;
        byte[][] variations = new byte[varyingCount][];
        int[] outlineSizes = new int[numGlyphs]; // points including those of all components
        writeInt(loca, 0, 4);
        for (int i = 0; i < numGlyphs; i++) {
            int pointCount = writeGlyph(glyf, i, outlineSizes, random) + GlyphVariations.PHANTOM_POINTS;
            writeInt(loca, glyf.size(), 4);
            if (i < varyingCount) {
                variations[i] = random.nextInt(8) == 0
                        ? new byte[0] : variations(axisCount, sharedTuples.length, pointCount, random);
            }
        }
        Map<String, byte[]> tables = new TreeMap<>();
        ByteBuffer fvar = ByteBuffer.allocate(16 + 20 * axisCount).putInt(0x00010000).putShort((short) 16)
                .putShort((short) 2).putShort((short) axisCount).putShort((short) 20).putInt(4 + 4 * axisCount);
        for (int i = 0; i < axisCount; i++) {
            fvar.putInt(0x41584941 + i).putInt(-1 << 16).putInt(0).putInt(1 << 16).putInt(256); // "AXIA" and so on
        }
        tables.put("fvar", fvar.array());
        tables.put("glyf", glyf.toByteArray());
        tables.put("gvar", GvarBuilder.table(axisCount, random.nextBoolean(), sharedTuples, variations));
        tables.put("head", ByteBuffer.allocate(54).putInt(0, 0x00010000).putInt(12, 0x5F0F3CF5)
                .putShort(18, (short) 1000).putShort(50, (short) 1).array());
        tables.put("loca", loca.toByteArray());
        tables.put("maxp", ByteBuffer.allocate(32).putInt(0x00010000).putShort((short) numGlyphs).array());
        return tables;
    }

    /**
     * Writes a glyph of any type and returns the number of its points or components.
     *
     * @param outlineSizes number of points in the outlines of all previous glyphs, to which this one is added
     */
    private static int writeGlyph(ByteArrayOutputStream glyf, int glyphId, int[] outlineSizes, Random random) {
        int type = random.nextInt(4);
        if (type == 0) {
            return 0;
        }
        boolean isComposite = type == 1 && glyphId > 0;
        // Most glyphs are small, but some need several runs and larger numbers.
        int count = 1 + random.nextInt(isComposite ? 5 : random.nextInt(4) == 0 ? 1000 : 40);
        int[] contourEnds = isComposite ? new int[0] : contourEnds(count, random);
        writeInt(glyf, isComposite ? -1 : contourEnds.length, 2);
        glyf.writeBytes(new byte[8]); // bounds
        if (isComposite) {
            for (int i = 0; i < count; i++) {
                writeComponent(glyf, glyphId, i < count - 1, outlineSizes, random);
            }
            return count;
        }
        for (int end : contourEnds) {
            writeInt(glyf, end, 2);
        }
        writeInt(glyf, 0, 2); // instructions
        int overlap = random.nextInt(4) == 0 ? 0x40 : 0; // only for the first point
        for (int i = 0; i < count; i++) {
            glyf.write(random.nextInt(2) | (i == 0 ? overlap : 0)); // on the curve or not
        }
        writeCoordinates(glyf, count, random);
        writeCoordinates(glyf, count, random);
        outlineSizes[glyphId] = count;
        return count;
    }

    /**
     * Writes a component of any previous glyph, which is attached to the points of the preceding components if they
     * have any. Phantom points are not used, because neither side supports them. The two flags for scaled and unscaled
     * offsets are never set at the same time, because fontTools does not accept that.
     */
    private static void writeComponent(
            ByteArrayOutputStream glyf, int glyphId, boolean hasMore, int[] outlineSizes, Random random) {
        int component = random.nextInt(glyphId);
        boolean isAttached = outlineSizes[glyphId] > 0 && outlineSizes[component] > 0 && random.nextInt(3) == 0;
        boolean areWords = random.nextBoolean();
        int scaling = random.nextInt(4);
        int flags = (areWords ? 0x0001 : 0) | (isAttached ? 0 : 0x0002) | (hasMore ? 0x0020 : 0)
                | new int[] { 0, 0x0008, 0x0040, 0x0080 }[scaling] | new int[] { 0, 0x0800, 0x1000 }[random.nextInt(3)]
                | (random.nextInt(4) == 0 ? 0x0200 : 0) // for metrics
                | (random.nextInt(8) == 0 ? 0x0400 : 0); // for overlaps, which only matters in the first one
        writeInt(glyf, flags, 2);
        writeInt(glyf, component, 2);
        for (int size : new int[] { outlineSizes[glyphId], outlineSizes[component] }) {
            writeInt(glyf, isAttached ? random.nextInt(areWords ? size : Math.min(size, 256))
                    : areWords ? random.nextInt(-2000, 2001) : random.nextInt(), areWords ? 2 : 1);
        }
        for (int i = 0; i < new int[] { 0, 1, 2, 4 }[scaling]; i++) {
            writeInt(glyf, random.nextInt(3) == 0
                    ? 0x2000 * random.nextInt(-3, 4) : random.nextInt(-0x5000, 0x5001), 2);
        }
        outlineSizes[glyphId] += outlineSizes[component];
    }

    private static int[] contourEnds(int pointCount, Random random) {
        double share = random.nextInt(3) == 0 ? 0 : random.nextDouble() / 4; // Many of them have just a few points.
        return IntStream.range(0, pointCount).filter(i -> i == pointCount - 1 || random.nextDouble() < share)
                .toArray();
    }

    /** Writes the coordinates for one axis. Several points often have the same one, if there are few to choose from. */
    private static void writeCoordinates(ByteArrayOutputStream glyf, int count, Random random) {
        int limit = random.nextBoolean() ? 3 : 16000;
        int previous = 0;
        for (int i = 0; i < count; i++) {
            int coordinate = random.nextInt(-limit, limit + 1);
            writeInt(glyf, coordinate - previous, 2);
            previous = coordinate;
        }
    }

    private static byte[] variations(int axisCount, int sharedTupleCount, int pointCount, Random random) {
        int[] sharedPoints = random.nextInt(4) == 0 ? null : points(pointCount, random);
        Tuple[] tuples = new Tuple[1 + random.nextInt(6)];
        Arrays.setAll(tuples, _ -> {
            int index = random.nextInt(8) == 0 ? 0x1000 : 0; // a reserved flag
            int coordinateCount = 0;
            if (sharedTupleCount == 0 || random.nextInt(3) == 0) {
                index |= GvarBuilder.EMBEDDED_PEAK | random.nextInt(0x1000);
                coordinateCount += axisCount;
            } else {
                index |= random.nextInt(sharedTupleCount);
            }
            if (random.nextInt(3) == 0) {
                index |= GvarBuilder.INTERMEDIATE;
                coordinateCount += 2 * axisCount;
            }
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            int[] points = sharedPoints;
            if (points == null || random.nextInt(3) == 0) {
                index |= GvarBuilder.PRIVATE_POINTS;
                points = points(pointCount, random);
                data.writeBytes(packPoints(points, random));
            }
            int count = points.length == 0 ? pointCount : points.length;
            data.writeBytes(packDeltas(count, random));
            data.writeBytes(packDeltas(count, random));
            data.writeBytes(new byte[random.nextInt(4) == 0 ? random.nextInt(4) : 0]); // padding
            return new Tuple(index, coordinates(coordinateCount, random), data.toByteArray());
        });
        return GvarBuilder.glyph(sharedPoints == null ? null : packPoints(sharedPoints, random), tuples);
    }

    /** Returns some coordinates, which are not necessarily in the order that makes sense for a region. */
    private static double[] coordinates(int count, Random random) {
        return IntStream.range(0, count).mapToDouble(_ -> random.nextInt(3) == 0
                ? random.nextInt(-2, 3) / 2.0 : random.nextInt(-0x4000, 0x4001) / 16384.0).toArray();
    }

    /** Selects different points in ascending order. An empty result means all of them. */
    private static int[] points(int pointCount, Random random) {
        if (random.nextInt(3) == 0) {
            return new int[0];
        }
        double share = random.nextDouble();
        int[] points = IntStream.range(0, pointCount).filter(_ -> random.nextDouble() < share).toArray();
        return points.length == 0 ? new int[] { random.nextInt(pointCount) } : points;
    }

    private static byte[] packPoints(int[] points, Random random) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        if (points.length > 127 || random.nextInt(4) == 0) {
            writeInt(data, points.length | 0x8000, 2);
        } else {
            data.write(points.length);
        }
        int previous = 0;
        for (int i = 0; i < points.length; ) {
            int end = Math.min(points.length, i + 1 + random.nextInt(random.nextBoolean() ? 128 : 8));
            boolean areWords = random.nextInt(3) == 0;
            for (int j = i; j < end; j++) {
                areWords |= points[j] - (j == 0 ? 0 : points[j - 1]) > 255;
            }
            data.write(end - i - 1 | (areWords ? 0x80 : 0));
            for (; i < end; i++) {
                writeInt(data, points[i] - previous, areWords ? 2 : 1);
                previous = points[i];
            }
        }
        return data.toByteArray();
    }

    private static byte[] packDeltas(int count, Random random) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        while (count > 0) {
            int length = Math.min(count, 1 + random.nextInt(random.nextBoolean() ? 64 : 8));
            int type = random.nextInt(3); // zeros, bytes or words
            data.write(length - 1 | (type == 0 ? 0x80 : type == 1 ? 0 : 0x40));
            for (int i = 0; i < length && type > 0; i++) {
                writeInt(data, random.nextInt(4) == 0 ? 0 : random.nextInt(), type);
            }
            count -= length;
        }
        return data.toByteArray();
    }
}
