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
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Compares the contours and widths of charstrings with the interpreter of fontTools, see {@link FontTools}. */
@Execution(ExecutionMode.CONCURRENT)
class CffOutlineComparisonTest {

    /** Output of the script. The letters M, L, C and Z stand for calls, and S for a part of an accented character. */
    private record Outline(double width, String commands, double[] coordinates) {}

    @TempDir
    Path directory;

    @Test
    void generatedCharStrings() throws IOException {
        FontTools.checkout();
        RandomCharStrings generator = new RandomCharStrings(new Random(32));
        List<Path> files = new ArrayList<>();
        List<Integer> glyphCounts = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            CffBuilder builder = generator.table();
            files.add(Files.write(directory.resolve(i + ".cff"), builder.build()));
            glyphCounts.add(builder.glyphCount());
        }
        generator.usage.forEach((feature, count) -> assertTrue(count >= 50, feature + " is used " + count + " times"));
        // 27 operators, 3 values of the bias and 10 levels of nested subroutines
        assertEquals(27 + 3 + 10, generator.usage.size(), generator.usage::toString);

        List<Outline[][]> expected = describe(files);
        for (int i = 0; i < files.size(); i++) {
            CffTable table = CffTable.read(FontReader.open(files.get(i)), new MaxpTable(glyphCounts.get(i)));
            // Quotients are rounded, and both sides add up the coordinates of flexes in a different order.
            assertOutlines(expected.get(i)[0], table, 1e-9, "table " + i);
        }
    }

    @Test
    void realFonts() throws IOException {
        List<Path> files = FontTools.fonts();
        List<Outline[][]> expected = describe(files);
        int faces = 0;
        int glyphs = 0;
        int accented = 0;
        for (int i = 0; i < files.size(); i++) {
            FontFile file = new FontFile(FontReader.open(files.get(i)));
            assertEquals(expected.get(i).length, file.faceCount());
            for (int face = 0; face < file.faceCount(); face++) {
                Outline[] outlines = expected.get(i)[face];
                if (outlines != null) {
                    CffTable table = CffTable.read(file.directory(face));
                    accented += assertOutlines(outlines, table, 0, files.get(i) + ", face " + face);
                    glyphs += outlines.length;
                    faces++;
                }
            }
        }
        Assumptions.assumeTrue(faces > 0, "There are no fonts with a CFF table");
        System.out.println("Compared the outlines of " + glyphs + " glyphs in " + faces + " CFF faces with fontTools, "
                + accented + " of them are unsupported accented characters");
    }

    private List<Outline[][]> describe(List<Path> files) throws IOException {
        return FontTools.describe("outlines", Outline[][].class, files, directory);
    }

    /** Returns the number of accented characters made of two others, which have to be rejected. */
    private static int assertOutlines(Outline[] expected, CffTable table, double tolerance, String name)
            throws FontFormatException {
        assertEquals(expected.length, table.numGlyphs(), name);
        int accented = 0;
        for (int glyphId = 0; glyphId < expected.length; glyphId++) {
            Outline outline = expected[glyphId];
            String message = name + ", glyph " + glyphId;
            if (outline.commands.contains("S")) {
                int id = glyphId;
                assertThrows(FontFormatException.class, () -> table.outline(id), message);
                accented++;
                continue;
            }
            CharStringOutline actual = table.outline(glyphId);
            CharStrings.Path path = CharStrings.Path.of(actual);
            assertEquals(outline.commands, path.commands(), message);
            double[] coordinates = path.coordinates().stream().mapToDouble(Double::doubleValue).toArray();
            assertArrayEquals(outline.coordinates, coordinates, tolerance, message);
            assertEquals(outline.width, actual.width(), tolerance, message);
        }
        return accented;
    }
}
