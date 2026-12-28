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
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Compares the contours of charstrings, their bounds and the widths with fontTools, see {@link FontTools}. */
@Execution(ExecutionMode.CONCURRENT)
class CffOutlineComparisonTest {

    /** Allowed difference of the bounds in units, because fontTools calculates turning points in another way. */
    private static final double BOUNDS_TOLERANCE = 1e-9;

    /**
     * Output of the script. The letters M, L, C and Z stand for calls, and S for a part of an accented character. The
     * bounds are missing if there are no contours.
     */
    private record ExpectedOutline(double width, String commands, double[] coordinates, double[] bounds) {}

    /** What was compared, and in how many outlines curves extend beyond all points on the contours. */
    private static final class Counts {
        int glyphs;
        int accented;
        int extrema;
    }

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

        List<ExpectedOutline[][]> expected = describe(files);
        Counts counts = new Counts();
        for (int i = 0; i < files.size(); i++) {
            CffTable table = CffTable.read(FontReader.open(files.get(i)), new MaxpTable(glyphCounts.get(i)));
            // Quotients are rounded, and both sides add up the coordinates of flexes in a different order.
            assertOutlines(expected.get(i)[0], table, 1e-9, "table " + i, counts);
        }
        assertTrue(counts.extrema > 1000, counts.extrema + " have curves beyond their points");
    }

    @Test
    void realFonts() throws IOException {
        List<Path> files = FontTools.fonts();
        List<ExpectedOutline[][]> expected = describe(files);
        int faces = 0;
        Counts counts = new Counts();
        for (int i = 0; i < files.size(); i++) {
            FontFile file = new FontFile(FontReader.open(files.get(i)));
            assertEquals(expected.get(i).length, file.faceCount());
            for (int face = 0; face < file.faceCount(); face++) {
                ExpectedOutline[] outlines = expected.get(i)[face];
                if (outlines != null) {
                    CffTable table = CffTable.read(file.directory(face));
                    assertOutlines(outlines, table, 0, files.get(i) + ", face " + face, counts);
                    faces++;
                }
            }
        }
        Assumptions.assumeTrue(faces > 0, "There are no fonts with a CFF table");
        System.out.println("Compared the outlines of " + counts.glyphs + " glyphs in " + faces
                + " CFF faces with fontTools, " + counts.accented + " of them are unsupported accented characters and "
                + counts.extrema + " have curves beyond their points");
    }

    private List<ExpectedOutline[][]> describe(List<Path> files) throws IOException {
        return FontTools.describe("outlines", ExpectedOutline[][].class, files, directory);
    }

    /** Accented characters made of two others have to be rejected. */
    private static void assertOutlines(ExpectedOutline[] expected, CffTable table, double tolerance, String name,
                                       Counts counts) throws FontFormatException {
        assertEquals(expected.length, table.numGlyphs(), name);
        counts.glyphs += expected.length;
        for (int glyphId = 0; glyphId < expected.length; glyphId++) {
            ExpectedOutline outline = expected[glyphId];
            String message = name + ", glyph " + glyphId;
            if (outline.commands.contains("S")) {
                int id = glyphId;
                assertThrows(FontFormatException.class, () -> table.outline(id), message);
                counts.accented++;
                continue;
            }
            CharStringOutline actual = table.outline(glyphId);
            CharStrings.Path path = CharStrings.Path.of(actual);
            assertEquals(outline.commands, path.commands(), message);
            double[] coordinates = path.coordinates().stream().mapToDouble(Double::doubleValue).toArray();
            assertArrayEquals(outline.coordinates, coordinates, tolerance, message);
            assertEquals(outline.width, actual.width(), tolerance, message);

            Optional<OutlineBounds> bounds = actual.bounds();
            assertEquals(outline.bounds != null, bounds.isPresent(), message);
            if (bounds.isPresent()) {
                assertArrayEquals(outline.bounds, toArray(bounds.get()), BOUNDS_TOLERANCE, message);
                counts.extrema += bounds.get().equals(boundsOfPoints(actual)) ? 0 : 1;
            }
        }
    }

    private static double[] toArray(OutlineBounds bounds) {
        return new double[] { bounds.xMin(), bounds.yMin(), bounds.xMax(), bounds.yMax() };
    }

    /** Returns the bounds with a line instead of each curve. */
    private static OutlineBounds boundsOfPoints(CharStringOutline outline) {
        BoundsSink points = new BoundsSink();
        outline.traceTo(new CubicPathSink() {
            @Override
            public void moveTo(double x, double y) {
                points.moveTo(x, y);
            }

            @Override
            public void lineTo(double x, double y) {
                points.lineTo(x, y);
            }

            @Override
            public void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x,
                                double y) {
                points.lineTo(x, y);
            }

            @Override
            public void closePath() {
                points.closePath();
            }
        });
        return points.bounds().orElseThrow();
    }
}
