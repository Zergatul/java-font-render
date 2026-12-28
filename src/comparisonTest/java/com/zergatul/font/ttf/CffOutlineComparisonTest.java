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

/**
 * Compares the contours of charstrings, their bounds and the widths with fontTools, see {@link FontTools}. Contours and
 * bounds are also compared in font units, after applying the matrix of the font.
 */
@Execution(ExecutionMode.CONCURRENT)
class CffOutlineComparisonTest {

    /** Allowed difference of the bounds in units, because fontTools calculates turning points in another way. */
    private static final double BOUNDS_TOLERANCE = 1e-9;

    /** Allowed difference in font units, because the matrices are multiplied in another order. */
    private static final double SCALED_TOLERANCE = 1e-6;

    /**
     * Output of the script. The letters M, L, C and Z stand for calls, and S for a part of an accented character. The
     * bounds are missing if there are no contours. The scaled values are in font units.
     */
    private record ExpectedOutline(double width, String commands, double[] coordinates, double[] bounds,
                                   double[] scaledCoordinates, double[] scaledBounds) {}

    /** Reads a glyph in font units. */
    private interface FaceOutlines {
        FaceOutline outline(int glyphId) throws FontFormatException;
    }

    /** What was compared, and in how many outlines curves extend beyond all points on the contours. */
    private static final class Counts {
        int glyphs;
        int accented;
        int extrema;
        int unusualMatrices;
    }

    @TempDir
    Path directory;

    @Test
    void generatedCharStrings() throws IOException {
        FontTools.checkout();
        RandomCharStrings generator = new RandomCharStrings(new Random(32));
        Random random = new Random(35);
        List<Path> files = new ArrayList<>();
        List<Integer> glyphCounts = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            CffBuilder builder = generator.table(() -> randomMatrix(random));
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
            assertOutlines(expected.get(i)[0], table, glyphId -> CffGlyphOutline.read(table, glyphId, 2048), 1e-9,
                    "table " + i, counts);
        }
        assertTrue(counts.unusualMatrices > 1000, counts.unusualMatrices + " do not have the default matrix");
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
                    assertOutlines(outlines, table, file.face(face)::outline, 0, files.get(i) + ", face " + face,
                            counts);
                    faces++;
                }
            }
        }
        Assumptions.assumeTrue(faces > 0, "There are no fonts with a CFF table");
        System.out.println("Compared the outlines of " + counts.glyphs + " glyphs in " + faces
                + " CFF faces with fontTools, " + counts.accented + " of them are unsupported accented characters and "
                + counts.extrema + " have curves beyond their points. The matrix of " + counts.unusualMatrices
                + " is not the default one.");
    }

    /** Returns a matrix that scales, skews, rotates or mirrors, with or without a translation, or no matrix. */
    private static Number[] randomMatrix(Random random) {
        if (random.nextInt(3) == 0) {
            return null;
        }
        Number[] matrix = { 0.001, 0, 0, 0.001, 0, 0 };
        for (int i = 0; i < 6; i++) {
            if (random.nextInt(3) == 0) {
                matrix[i] = random.nextInt(-3000, 3000) / (i < 4 ? 1e6 : 1e4);
            }
        }
        return matrix;
    }

    private List<ExpectedOutline[][]> describe(List<Path> files) throws IOException {
        return FontTools.describe("cff.py", "outlines", ExpectedOutline[][].class, files, directory);
    }

    /** Accented characters made of two others have to be rejected. */
    private static void assertOutlines(ExpectedOutline[] expected, CffTable table, FaceOutlines face, double tolerance,
                                       String name, Counts counts) throws FontFormatException {
        assertEquals(expected.length, table.numGlyphs(), name);
        counts.glyphs += expected.length;
        for (int glyphId = 0; glyphId < expected.length; glyphId++) {
            ExpectedOutline outline = expected[glyphId];
            String message = name + ", glyph " + glyphId;
            if (outline.commands.contains("S")) {
                int id = glyphId;
                assertThrows(FontFormatException.class, () -> table.outline(id), message);
                assertThrows(FontFormatException.class, () -> face.outline(id), message);
                counts.accented++;
                continue;
            }
            CharStringOutline actual = table.outline(glyphId);
            assertPath(outline.commands, outline.coordinates, outline.bounds, actual, tolerance, BOUNDS_TOLERANCE,
                    message);
            assertEquals(outline.width, actual.width(), tolerance, message);
            if (outline.bounds != null) {
                counts.extrema += actual.bounds().orElseThrow().equals(boundsOfPoints(actual)) ? 0 : 1;
            }

            // Both sides multiply in a different order. Singular matrices are rejected.
            CffMatrix matrix = table.fontDict(glyphId).fontMatrix();
            counts.unusualMatrices += matrix.equals(CffMatrix.DEFAULT) ? 0 : 1;
            if (matrix.isInvertible()) {
                FaceOutline scaled = face.outline(glyphId);
                assertEquals(glyphId, scaled.metricsGlyphId());
                assertPath(outline.commands, outline.scaledCoordinates, outline.scaledBounds, scaled,
                        SCALED_TOLERANCE, SCALED_TOLERANCE, message + " in font units");
            } else {
                int id = glyphId;
                assertThrows(FontFormatException.class, () -> face.outline(id), message);
            }
        }
    }

    private static void assertPath(String commands, double[] coordinates, double[] bounds, Outline actual,
                                   double tolerance, double boundsTolerance, String message) {
        CharStrings.Path path = CharStrings.Path.of(actual);
        assertEquals(commands, path.commands(), message);
        assertArrayEquals(coordinates, path.coordinates().stream().mapToDouble(Double::doubleValue).toArray(),
                tolerance, message);
        Optional<OutlineBounds> actualBounds = actual.bounds();
        assertEquals(bounds != null, actualBounds.isPresent(), message);
        if (bounds != null) {
            assertArrayEquals(bounds, toArray(actualBounds.get()), boundsTolerance, message);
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
