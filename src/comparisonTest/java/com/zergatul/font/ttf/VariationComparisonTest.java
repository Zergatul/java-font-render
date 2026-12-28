package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares the axes, named instances and normalized coordinates of variable fonts with fontTools, see
 * {@link FontTools}. All of them have to be identical.
 */
@Execution(ExecutionMode.CONCURRENT)
class VariationComparisonTest {

    /** Name ID that stands for a missing name. */
    private static final int NO_NAME = 0xFFFF;

    // Output of the script

    /** @param mappingVersion major version of {@code avar}, or 0 if there is none */
    private record Description(int mappingVersion, List<Axis> axes, List<Instance> instances, List<Position> samples) {}

    /** @param range minimum, default and maximum */
    private record Axis(String tag, double[] range, boolean hidden, int nameId, String name) {}

    private record Instance(int nameId, String name, int postScriptNameId, String postScriptName, Position position) {}

    /**
     * @param coordinates 2.14 numbers, or null if the mapping has version 2
     * @param unrounded   the same if fontTools does not round intermediate results
     */
    private record Position(double[] values, int[] coordinates, int[] unrounded) {}

    /** What was compared. */
    private static final class Counts {
        int faces;
        int trueType;
        int mapped;
        int unsupported;
        int instances;
        int coordinates;
        int differentlyRounded;

        @Override
        public String toString() {
            return faces + " variable faces with " + instances + " named instances and " + coordinates
                    + " coordinates. " + trueType + " have TrueType outlines, " + mapped + " have a mapping, and "
                    + unsupported + " one that is not supported. Without intermediate rounding, "
                    + differentlyRounded + " coordinates would differ";
        }
    }

    @TempDir
    Path directory;

    @Test
    void generatedTables() throws IOException {
        FontTools.checkout();
        Random random = new Random(39);
        List<Path> files = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            files.add(Files.write(directory.resolve(i + ".ttf"), RandomFont.sfnt(tables(random), 0)));
        }
        Counts counts = new Counts();
        List<Description[]> expected = describe(files, 40);
        for (int i = 0; i < files.size(); i++) {
            compare(expected.get(i)[0], read(files.get(i)), "font " + i, counts);
        }
        System.out.println("Compared generated tables with fontTools: " + counts);
        assertEquals(500, counts.faces);
        assertTrue(counts.mapped >= 200, counts::toString);
        assertTrue(counts.instances >= 500, counts::toString);
    }

    /** Fonts that fontTools builds from the XML dumps in its tests. */
    @Test
    void dumps() throws IOException {
        List<Path> files = FontTools.compile("variations.py", FontTools.dumps(), directory);
        assertFalse(files.isEmpty(), "fontTools has no dumps of variable fonts");
        Counts counts = new Counts();
        List<Description[]> expected = describe(files, 200);
        for (int i = 0; i < files.size(); i++) {
            compare(expected.get(i)[0], read(files.get(i)), files.get(i).toString(), counts);
        }
        System.out.println("Compared dumps with fontTools: " + counts);
        assertTrue(counts.mapped > 0, "There are no mappings");
    }

    @Test
    void realFonts() throws IOException {
        List<Path> files = FontTools.allFonts();
        List<Description[]> expected = describe(files, 500);
        Counts counts = new Counts();
        for (int i = 0; i < files.size(); i++) {
            FontFile file = null;
            for (int index = 0; index < expected.get(i).length; index++) {
                Description description = expected.get(i)[index];
                if (description == null) {
                    continue;
                }
                file = file == null ? new FontFile(FontReader.open(files.get(i))) : file;
                FontFace face = file.face(index);
                compare(description, face.variations().orElseThrow(), files.get(i) + ", face " + index, counts);
                counts.trueType += face.outlineFormat() == FontFace.OutlineFormat.TRUETYPE ? 1 : 0;
            }
        }
        System.out.println("Compared fonts with fontTools: " + counts);
        assertTrue(counts.unsupported > 0, "fontTools has no fonts with a mapping of version 2");
    }

    private List<Description[]> describe(List<Path> files, int samples) throws IOException {
        return FontTools.describe(
                "variations.py", "describe", Description[].class, files, directory, String.valueOf(samples));
    }

    /** Reads a font that only has the tables for variations and names. */
    private static FontVariations read(Path path) throws IOException {
        TableDirectory tables = new FontFile(FontReader.open(path)).directory(0);
        return FontVariations.read(tables, tables.find(NameTable.TAG).isEmpty()
                ? Optional.empty() : Optional.of(NameTable.read(tables.open(NameTable.TAG))));
    }

    private static void compare(Description expected, FontVariations actual, String name, Counts counts)
            throws FontFormatException {
        assertEquals(expected.axes.size(), actual.axes().size(), name);
        for (int i = 0; i < expected.axes.size(); i++) {
            Axis axis = expected.axes.get(i);
            String message = name + ", axis " + i;
            boolean hasName = isFontSpecific(axis.nameId);
            assertEquals(new VariationAxis(axis.tag, axis.range[0], axis.range[1], axis.range[2], axis.hidden,
                    axis.nameId, name(axis.name, hasName)), actual.axes().get(i), message);
        }
        boolean supported = expected.mappingVersion < 2;
        if (supported) {
            actual.checkMapping();
        } else {
            String problem = assertThrows(FontFormatException.class, actual::checkMapping, name).getMessage();
            assertTrue(problem.contains("unsupported version " + expected.mappingVersion + "."), problem);
        }
        assertEquals(expected.instances.size(), actual.instances().size(), name);
        for (int i = 0; i < expected.instances.size(); i++) {
            int index = i;
            Instance instance = expected.instances.get(i);
            NamedInstance other = actual.instances().get(i);
            String message = name + ", instance " + i;
            assertEquals(instance.nameId, other.nameId(), message);
            assertEquals(name(instance.name, isFontSpecific(instance.nameId) || instance.nameId == 2
                    || instance.nameId == 17), other.name(), message);
            assertEquals(instance.postScriptNameId, other.postScriptNameId().orElse(NO_NAME), message);
            assertEquals(name(instance.postScriptName, isFontSpecific(instance.postScriptNameId)
                    || instance.postScriptNameId == 6), other.postScriptName(), message);
            assertArrayEquals(instance.position.values,
                    other.values().stream().mapToDouble(Double::doubleValue).toArray(), message);
            compare(instance.position, actual, () -> actual.normalizeInstance(index), message, counts);
        }
        for (Position sample : expected.samples) {
            Map<String, Double> values = new HashMap<>();
            for (int i = 0; i < sample.values.length; i++) {
                values.put(expected.axes.get(i).tag, sample.values[i]);
            }
            compare(sample, actual, () -> actual.normalize(new VariationSettings(values)),
                    name + ", " + values, counts);
        }
        counts.faces++;
        counts.mapped += expected.mappingVersion > 0 ? 1 : 0;
        counts.unsupported += supported ? 0 : 1;
        counts.instances += expected.instances.size();
    }

    private interface Normalization {
        NormalizedCoordinates run() throws FontFormatException;
    }

    private static void compare(
            Position expected, FontVariations variations, Normalization normalization, String name, Counts counts)
            throws FontFormatException {
        if (expected.coordinates == null) {
            boolean isDefault = true;
            for (int i = 0; i < expected.values.length; i++) {
                isDefault &= variations.axes().get(i).normalize(expected.values[i]) == 0;
            }
            if (isDefault) {
                assertTrue(normalization.run().isDefault(), name);
            } else {
                assertThrows(FontFormatException.class, normalization::run, name);
            }
            return;
        }
        assertEquals(new NormalizedCoordinates(expected.coordinates), normalization.run(), name);
        counts.coordinates += expected.coordinates.length;
        for (int i = 0; i < expected.coordinates.length; i++) {
            counts.differentlyRounded += expected.coordinates[i] == expected.unrounded[i] ? 0 : 1;
        }
    }

    private static Optional<String> name(String name, boolean isValid) {
        return isValid ? Optional.ofNullable(name) : Optional.empty();
    }

    private static boolean isFontSpecific(int nameId) {
        return nameId >= 256 && nameId <= 32767;
    }

    // Generated tables. They are built independently of the helpers for the regular tests.

    private static Map<String, byte[]> tables(Random random) {
        int axisCount = 1 + random.nextInt(6);
        int instanceCount = random.nextInt(6);
        boolean hasPostScriptNames = random.nextBoolean();
        ByteBuffer fvar = ByteBuffer.allocate(1 << 12).putInt(0x00010000).putShort((short) 16).putShort((short) 2)
                .putShort((short) axisCount).putShort((short) 20).putShort((short) instanceCount)
                .putShort((short) (4 + 4 * axisCount + (hasPostScriptNames ? 2 : 0)));
        TreeSet<Integer> nameIds = new TreeSet<>();
        int[][] ranges = new int[axisCount][];
        for (int i = 0; i < axisCount; i++) {
            ranges[i] = range(random);
            fvar.put(("AX" + (char) ('A' + random.nextInt(26)) + i).getBytes(StandardCharsets.US_ASCII));
            for (int value : ranges[i]) {
                fvar.putInt(value);
            }
            fvar.putShort((short) random.nextInt(2)).putShort((short) nameId(random, nameIds));
        }
        for (int i = 0; i < instanceCount; i++) {
            fvar.putShort((short) nameId(random, nameIds)).putShort((short) 0);
            for (int[] range : ranges) {
                fvar.putInt(random.nextInt(3) == 0
                        ? range[random.nextInt(3)] : (int) random.nextLong(range[0], range[2] + 1L));
            }
            if (hasPostScriptNames) {
                fvar.putShort((short) (random.nextInt(4) == 0 ? NO_NAME : nameId(random, nameIds)));
            }
        }
        Map<String, byte[]> tables = new TreeMap<>();
        tables.put("fvar", bytes(fvar));
        tables.put("name", names(nameIds));
        if (random.nextInt(4) > 0) {
            ByteBuffer avar = ByteBuffer.allocate(1 << 12).putInt(0x00010000).putInt(axisCount);
            for (int i = 0; i < axisCount; i++) {
                addMap(avar, random);
            }
            tables.put("avar", bytes(avar));
        }
        return tables;
    }

    /** Returns 16.16 numbers in ascending order, some of which can be equal. */
    private static int[] range(Random random) {
        int limit = switch (random.nextInt(4)) {
            case 0 -> 2; // whole numbers have simple ratios and often end in a tie
            case 1 -> 1000;
            case 2 -> 0x7FFF;
            default -> 0;
        };
        int[] range = random.ints(3, -limit, limit + 1).map(value -> value << 16).toArray();
        if (random.nextBoolean()) { // fractions, or the full range
            range = random.ints(3, limit == 0 ? Integer.MIN_VALUE : -(limit << 16),
                    limit == 0 ? Integer.MAX_VALUE : limit << 16).toArray();
        }
        Arrays.sort(range);
        switch (random.nextInt(6)) {
            case 0 -> range[0] = range[1];
            case 1 -> range[2] = range[1];
            default -> {}
        }
        return range;
    }

    /** Adds an ID that is valid for all purposes, or sometimes one that is not. */
    private static int nameId(Random random, TreeSet<Integer> ids) {
        int id = random.nextInt(8) == 0
                ? new int[] { 0, 2, 6, 17, 255, 32768 }[random.nextInt(6)] : 256 + random.nextInt(20);
        if (random.nextInt(8) > 0) {
            ids.add(id);
        }
        return id;
    }

    private static byte[] names(TreeSet<Integer> ids) {
        int offset = 6 + 12 * ids.size();
        ByteBuffer records = ByteBuffer.allocate(offset)
                .putShort((short) 0).putShort((short) ids.size()).putShort((short) offset);
        ByteArrayOutputStream strings = new ByteArrayOutputStream();
        for (int id : ids) {
            byte[] name = ("Name " + id).getBytes(StandardCharsets.UTF_16BE);
            records.putShort((short) 3).putShort((short) 1).putShort((short) 0x409).putShort((short) id)
                    .putShort((short) name.length).putShort((short) strings.size());
            strings.writeBytes(name);
        }
        byte[] table = Arrays.copyOf(records.array(), offset + strings.size());
        System.arraycopy(strings.toByteArray(), 0, table, offset, strings.size());
        return table;
    }

    /** Adds the map of an axis, which can be empty or lack a required point. */
    private static void addMap(ByteBuffer avar, Random random) {
        TreeMap<Integer, Integer> points = new TreeMap<>();
        if (random.nextInt(4) > 0) {
            for (int side : new int[] { -0x4000, 0 }) {
                int count = random.nextInt(6);
                int[] from = random.ints(count, side + 1, side + 0x4000).distinct().sorted().toArray();
                int[] to = random.ints(count, side, side + 0x4001).sorted().toArray();
                for (int i = 0; i < from.length; i++) {
                    points.put(from[i], to[i]);
                }
                points.put(side, side);
            }
            points.put(0x4000, 0x4000);
            if (random.nextInt(8) == 0) {
                points.remove(0x4000 * (random.nextInt(3) - 1));
            }
        }
        avar.putShort((short) points.size());
        points.forEach((from, to) -> avar.putShort(from.shortValue()).putShort(to.shortValue()));
    }

    private static byte[] bytes(ByteBuffer buffer) {
        return Arrays.copyOf(buffer.array(), buffer.position());
    }
}
