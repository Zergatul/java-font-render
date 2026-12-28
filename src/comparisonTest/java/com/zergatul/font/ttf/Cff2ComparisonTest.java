package com.zergatul.font.ttf;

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

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares {@code CFF2} tables and the default instance of their outlines with fontTools, see {@link FontTools}. Real
 * data comes from fonts and from the XML dumps in the tests of fontTools, which it compiles for this. See
 * {@link Cff2InstanceComparisonTest} for other instances.
 */
@Execution(ExecutionMode.CONCURRENT)
class Cff2ComparisonTest {

    /** Allowed difference of values for hints, because both sides add up blended ones in a different order. */
    static final double VALUE_TOLERANCE = 1e-9;

    /** Allowed difference in font units, because the matrix is multiplied in another order. */
    static final double SCALED_TOLERANCE = 1e-6;

    /** Operators of the Private DICT whose values are lists. All but the first one are relative to the previous one. */
    private static final Map<String, Integer> LISTS = Map.of("BlueValues", 6, "OtherBlues", 7, "FamilyBlues", 8,
            "FamilyOtherBlues", 9, "StemSnapH", 0x0C0C, "StemSnapV", 0x0C0D);
    private static final Map<String, Integer> NUMBERS = Map.of("StdHW", 10, "StdVW", 11, "BlueScale", 0x0C09,
            "BlueShift", 0x0C0A, "BlueFuzz", 0x0C0B, "LanguageGroup", 0x0C11, "ExpansionFactor", 0x0C12);

    // Output of the script. Charstrings and subroutines are represented by their SHA-256.

    private record Table(List<String> globalSubrs, List<String> charStrings, double[] matrix, Store store,
                         List<FontDict> fontDicts, List<Integer> selection) {}

    /** @param scalars factor for the deltas of each region in the default instance */
    private record Store(int axisCount, double[] scalars, List<int[]> data) {}

    /** @param values absolute values of the operators for hints */
    private record FontDict(int vsindex, Map<String, double[]> values, List<String> localSubrs) {}

    /** The letters M, L, C and Z stand for calls. The outline is null if the charstring has a width. */
    record ExpectedOutline(String commands, double[] coordinates) {}

    private interface Comparison<T> {
        /** @param face the face with this table, or null if there is only the table */
        void run(T expected, Cff2Table actual, FontFace face, String name) throws IOException;
    }

    /** What was compared. */
    private static final class Counts {
        int faces;
        int variable;
        int glyphs;
        int rejected;
    }

    @TempDir
    Path directory;

    @Test
    void generatedTables() throws IOException {
        compareGenerated("tables", Table[].class, 36, Cff2ComparisonTest::assertTable);
    }

    @Test
    void generatedOutlines() throws IOException {
        compareGenerated("outlines", ExpectedOutline[][].class, 37,
                (expected, table, face, name) -> assertEquals(0, assertOutlines(expected, table, face, name)));
    }

    @Test
    void realTables() throws IOException {
        Counts counts = compareReal("tables", Table[].class, Cff2ComparisonTest::assertTable);
        System.out.println("Compared " + counts.faces + " CFF2 faces with fontTools, " + counts.variable
                + " of them are variable");
    }

    @Test
    void realOutlines() throws IOException {
        Counts rejected = new Counts();
        Counts counts = compareReal("outlines", ExpectedOutline[][].class,
                (expected, table, face, name) -> rejected.rejected += assertOutlines(expected, table, face, name));
        System.out.println("Compared the outlines of " + counts.glyphs + " glyphs in " + counts.faces
                + " CFF2 faces with fontTools, " + rejected.rejected + " of them are malformed and have a width");
    }

    private <T> void compareGenerated(String content, Class<T[]> type, int seed, Comparison<T> comparison)
            throws IOException {
        FontTools.checkout();
        RandomCharStrings generator = new RandomCharStrings(new Random(seed));
        List<Path> files = new ArrayList<>();
        List<Integer> glyphCounts = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            Cff2Builder builder = generator.cff2Table();
            files.add(Files.write(directory.resolve(i + ".cff2"), builder.build()));
            glyphCounts.add(builder.glyphCount());
        }
        generator.usage.forEach((feature, count) -> assertTrue(count >= 50, feature + " is used " + count + " times"));
        // 27 operators, blend in dictionaries, 3 formats of FDSelect, 3 values of the bias, 10 levels of nested
        // subroutines and more operands than in version 1
        assertEquals(27 + 1 + 3 + 3 + 10 + 1, generator.usage.size(), generator.usage::toString);

        List<T[]> expected = FontTools.describe("cff2.py", content, type, files, directory);
        for (int i = 0; i < files.size(); i++) {
            Cff2Table table = Cff2Table.read(FontReader.open(files.get(i)), new MaxpTable(glyphCounts.get(i)));
            comparison.run(expected.get(i)[0], table, null, "table " + i);
        }
    }

    private <T> Counts compareReal(String content, Class<T[]> type, Comparison<T> comparison) throws IOException {
        List<Path> files = new ArrayList<>(FontTools.compile("cff2.py", FontTools.dumps(), directory));
        int compiled = files.size();
        assertTrue(compiled > 0, "fontTools has no dumps of CFF2 tables");
        files.addAll(FontTools.fonts());
        List<T[]> expected = FontTools.describe("cff2.py", content, type, files, directory);
        Counts counts = new Counts();
        for (int i = 0; i < files.size(); i++) {
            FontReader reader = FontReader.open(files.get(i));
            if (i < compiled) {
                // The number of glyphs is a part of the table itself.
                int glyphCount = count(expected.get(i)[0]);
                compare(comparison, expected.get(i)[0], Cff2Table.read(reader, new MaxpTable(glyphCount)),
                        null, files.get(i).toString(), counts);
                continue;
            }
            FontFile file = new FontFile(reader);
            assertEquals(expected.get(i).length, file.faceCount());
            for (int face = 0; face < file.faceCount(); face++) {
                T description = expected.get(i)[face];
                if (description == null) {
                    continue;
                }
                String name = files.get(i) + ", face " + face;
                TableDirectory tables = file.directory(face);
                if (count(description) != MaxpTable.readCff(tables.open(MaxpTable.TAG)).numGlyphs()) {
                    // fontTools allows this for fonts with VARC, which is not supported.
                    assertThrows(FontFormatException.class, () -> Cff2Table.read(tables), name);
                    assertThrows(FontFormatException.class, file.face(face)::checkOutlines, name);
                    continue;
                }
                compare(comparison, description, Cff2Table.read(tables), file.face(face), name, counts);
            }
        }
        Assumptions.assumeTrue(counts.faces > compiled, "There are no fonts with a CFF2 table");
        return counts;
    }

    private static <T> void compare(Comparison<T> comparison, T expected, Cff2Table table, FontFace face, String name,
                                    Counts counts) throws IOException {
        comparison.run(expected, table, face, name);
        counts.faces++;
        counts.variable += table.variationStore().isPresent() ? 1 : 0;
        counts.glyphs += table.numGlyphs();
    }

    private static int count(Object description) {
        return description instanceof Table table
                ? table.charStrings.size() : ((ExpectedOutline[]) description).length;
    }

    private static void assertTable(Table expected, Cff2Table actual, FontFace face, String name)
            throws FontFormatException {
        CffMatrix matrix = actual.fontMatrix();
        assertArrayEquals(expected.matrix,
                new double[] { matrix.a(), matrix.b(), matrix.c(), matrix.d(), matrix.tx(), matrix.ty() }, name);
        assertStore(expected.store, actual, name);
        assertEquals(expected.charStrings.size(), actual.numGlyphs(), name);
        assertEquals(expected.globalSubrs, CffComparisonTest.hashes(actual.globalSubrs()), name);
        Cff2FontDict[] checked = new Cff2FontDict[expected.fontDicts.size()];
        for (int glyphId = 0; glyphId < actual.numGlyphs(); glyphId++) {
            String message = name + ", glyph " + glyphId;
            assertEquals(expected.charStrings.get(glyphId), CffComparisonTest.hash(actual.charString(glyphId)),
                    message);
            // Verify each dictionary once, then check the assignment without scanning earlier glyphs.
            int index = expected.selection.get(glyphId);
            Cff2FontDict dict = actual.fontDict(glyphId);
            if (checked[index] == null) {
                checked[index] = dict;
                assertFontDict(expected.fontDicts.get(index), dict, message);
            }
            assertSame(checked[index], dict, message);
        }
    }

    private static void assertStore(Store expected, Cff2Table table, String name) throws FontFormatException {
        assertEquals(expected != null, table.variationStore().isPresent(), name);
        if (expected == null) {
            return;
        }
        ItemVariationStore actual = table.variationStore().get();
        assertEquals(expected.axisCount, actual.axisCount(), name);
        assertEquals(expected.scalars.length, actual.regionCount(), name);
        assertEquals(expected.data.size(), actual.dataCount(), name);
        for (int i = 0; i < expected.data.size(); i++) {
            int[] regions = expected.data.get(i);
            assertArrayEquals(regions, actual.regions(i), name);
            double[] scalars = new double[regions.length];
            for (int j = 0; j < scalars.length; j++) {
                scalars[j] = expected.scalars[regions[j]];
            }
            assertArrayEquals(scalars, actual.defaultScalars().get(i), name);
        }
    }

    private static void assertFontDict(FontDict expected, Cff2FontDict actual, String name)
            throws FontFormatException {
        assertEquals(expected.vsindex, actual.vsindex(), name);
        assertEquals(expected.localSubrs, CffComparisonTest.hashes(actual.localSubrs()), name);
        assertValues(expected.values, actual, name);
    }

    /** @param expected absolute values of the operators for hints */
    static void assertValues(Map<String, double[]> expected, Cff2FontDict actual, String name) {
        LISTS.forEach((operator, code) -> {
            double[] values = actual.privateDict().values(code).orElse(null);
            for (int i = 1; values != null && i < values.length; i++) {
                values[i] += values[i - 1];
            }
            assertArrayEquals(expected.get(operator), values, VALUE_TOLERANCE, name + ", " + operator);
        });
        NUMBERS.forEach((operator, code) -> assertArrayEquals(expected.get(operator),
                actual.privateDict().values(code).orElse(null), VALUE_TOLERANCE, name + ", " + operator));
    }

    /**
     * Returns the number of glyphs with a width, which have to be rejected. Coordinates have to be identical, and those
     * of the face have to be in font units.
     */
    private static int assertOutlines(ExpectedOutline[] expected, Cff2Table table, FontFace face, String name)
            throws FontFormatException {
        assertEquals(expected.length, table.numGlyphs(), name);
        int rejected = 0;
        for (int glyphId = 0; glyphId < expected.length; glyphId++) {
            String message = name + ", glyph " + glyphId;
            if (expected[glyphId] == null) {
                int id = glyphId;
                assertThrows(FontFormatException.class, () -> table.outline(id), message);
                if (face != null) {
                    assertThrows(FontFormatException.class, () -> face.outline(id), message);
                }
                rejected++;
                continue;
            }
            CharStrings.Path path = CharStrings.Path.of(table.outline(glyphId));
            assertEquals(expected[glyphId].commands, path.commands(), message);
            assertArrayEquals(expected[glyphId].coordinates,
                    path.coordinates().stream().mapToDouble(Double::doubleValue).toArray(), message);
            if (face != null) {
                double scale = table.fontMatrix().a() * face.unitsPerEm(); // assertTable checks this matrix.
                CharStrings.Path scaled = CharStrings.Path.of(face.outline(glyphId));
                assertEquals(expected[glyphId].commands, scaled.commands(), message);
                assertArrayEquals(Arrays.stream(expected[glyphId].coordinates).map(value -> scale * value).toArray(),
                        scaled.coordinates().stream().mapToDouble(Double::doubleValue).toArray(), SCALED_TOLERANCE,
                        message + " in font units");
            }
        }
        return rejected;
    }
}
