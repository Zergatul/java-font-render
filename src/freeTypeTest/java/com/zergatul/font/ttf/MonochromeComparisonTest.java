package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Compares {@link MonochromeRasterizer} with the monochrome rasterizer of FreeType, pixel by pixel relative to the
 * origin. Both get the same outlines, so hinting cannot make a difference.
 *
 * <p>There are two possible reasons for different pixels, which are counted separately:
 *
 * <ul>
 * <li>Drop-out control. The comparison turns it off, and then determines what it adds in FreeType from another image
 *     with the settings of the font. {@link DropOutComparisonTest} compares it with that of this library.
 * <li>Rounding. FreeType rounds intersections to 1/64 of a pixel, or to 1/4096 for sizes below 24 pixels per em, and
 *     replaces curves by lines. So it can only have other pixels if their centers are close to the outline. Every
 *     single one is checked. Larger glyphs are also rendered with the high precision, which shows how many differences
 *     only come from the low one.
 * </ul>
 */
class MonochromeComparisonTest {

    private static final int[] FONT_SIZES = { 9, 12, 13, 16, 27, 50 };
    private static final int GLYPHS = 300; // of each face in a directory, for every size
    private static final int THREADS = 8; // Each one can hold a large font collection in memory.

    /** Largest distance from the outline to the center of a pixel that FreeType treats differently, in pixels. */
    private static final double TOLERANCE = 0.25;
    private static final double HIGH_PRECISION_TOLERANCE = 0.02;

    /** Largest number of different pixels in real fonts, relative to the number of filled ones. */
    private static final double SHARE = 0.01;
    private static final double HIGH_PRECISION_SHARE = 0.0005;

    /** Differences for one precision of FreeType. */
    private static final class Counts {

        private int glyphs;
        private int differentGlyphs;
        private long filled; // by FreeType without drop-out control
        private int added; // by this library
        private int missing;
        private double greatestDistance;
        private int sampleDifferences; // with one sample per pixel instead
        private int dropOutGlyphs;
        private int dropOutPixels;
        private final List<String> examples = new ArrayList<>();

        private void compare(HintedGlyph glyph, CoverageMask expected, String name) {
            CoverageMask actual = MonochromeRasterizer.rasterize(glyph);
            glyphs++;
            for (byte coverage : expected.coverage()) {
                filled += coverage & 1;
            }
            CoverageMask samples = new ReferenceSupersamplingRasterizer(1).rasterize(glyph, 1, 0, 0);
            sampleDifferences += CoverageDiff.compare(expected, samples).differingPixels();
            if (CoverageDiff.compare(expected, actual).differingPixels() == 0) {
                return;
            }
            differentGlyphs++;
            added += measureExtra(actual, expected, glyph, name);
            missing += measureExtra(expected, actual, glyph, name);
        }

        /** Counts pixels that are only in the first mask, and measures how far away from the outline they are. */
        private int measureExtra(CoverageMask first, CoverageMask second, HintedGlyph glyph, String name) {
            OutlineDistance outline = OutlineDistance.of(glyph);
            int count = 0;
            for (int i = 0; i < first.coverage().length; i++) {
                int x = first.left() + i % first.width();
                int y = first.top() + i / first.width();
                if (first.coverage()[i] != 0 && !isFilled(second, x, y)) {
                    count++;
                    double distance = outline.from(x + 0.5, -y - 0.5);
                    if (distance > greatestDistance) {
                        greatestDistance = distance;
                        examples.add(String.format(Locale.US, "%s, pixel %d, %d at a distance of %.5f",
                                name, x, y, distance));
                    }
                }
            }
            return count;
        }

        private void countDropOuts(CoverageMask plain, CoverageMask dropOut, String name) {
            assertEquals(0, countExtra(plain, dropOut), () -> name + ": Drop-out control should only add pixels");
            int extra = countExtra(dropOut, plain);
            dropOutPixels += extra;
            dropOutGlyphs += extra > 0 ? 1 : 0;
        }

        private static int countExtra(CoverageMask first, CoverageMask second) {
            int count = 0;
            for (int i = 0; i < first.coverage().length; i++) {
                if (first.coverage()[i] != 0
                        && !isFilled(second, first.left() + i % first.width(), first.top() + i / first.width())) {
                    count++;
                }
            }
            return count;
        }

        private static boolean isFilled(CoverageMask mask, int x, int y) {
            int column = x - mask.left();
            int row = y - mask.top();
            return column >= 0 && row >= 0 && column < mask.width() && row < mask.height()
                    && mask.coverage()[row * mask.width() + column] != 0;
        }

        private void add(Counts other) {
            glyphs += other.glyphs;
            differentGlyphs += other.differentGlyphs;
            filled += other.filled;
            added += other.added;
            missing += other.missing;
            greatestDistance = Math.max(greatestDistance, other.greatestDistance);
            sampleDifferences += other.sampleDifferences;
            dropOutGlyphs += other.dropOutGlyphs;
            dropOutPixels += other.dropOutPixels;
            examples.addAll(other.examples);
        }

        private void assertClose(double tolerance) {
            assertTrue(greatestDistance <= tolerance, () -> "Differences include\n" + String.join("\n", examples));
        }

        private void assertRare(double share) {
            assertTrue(added + missing <= share * filled, this::toString);
        }

        @Override
        public String toString() {
            return String.format(Locale.US, "%,d glyphs with %,d pixels, of which %,d glyphs are different. Java has "
                    + "%,d more pixels and misses %,d, all within %.5f pixels of the outline. One sample per pixel "
                    + "would differ in %,d pixels.", glyphs, filled, differentGlyphs, added, missing,
                    greatestDistance, sampleDifferences)
                    + (dropOutGlyphs == 0 ? "" : String.format(Locale.US, " Drop-out control of FreeType adds %,d "
                    + "pixels to %,d glyphs, which are not included.", dropOutPixels, dropOutGlyphs));
        }
    }

    /**
     * Straight edges along the grid have exact intersections in FreeType too, so every pixel has to match. There is
     * only one exception: where a contour starts, FreeType drops one of two intersections if it continues in the same
     * direction, although a step can separate them. The corner of this step is then missing if it is at the center of
     * a pixel. So no image may have additional pixels, and those from two different starting points have them all.
     */
    @ParameterizedTest
    @ValueSource(ints = { 1, 8, 32 })
    void rectilinearOutlinesAreIdentical(int grid) throws IOException {
        Random random = new Random(grid);
        int filled = 0;
        int missing = 0;
        try (FreeTypePoints freeType = new FreeTypePoints(new byte[1])) {
            for (int i = 0; i < 4000; i++) {
                HintedGlyph glyph = randomRectilinear(random, grid);
                String name = "outline " + i;
                CoverageMask actual = MonochromeRasterizer.rasterize(glyph);
                CoverageMask first = freeType.render(glyph, i % 2 == 0);
                CoverageMask second = freeType.render(withNextStart(glyph), i % 2 == 0);
                assertEquals(0, Counts.countExtra(first, actual), name);
                assertEquals(0, Counts.countExtra(second, actual), name);
                for (int j = 0; j < actual.coverage().length; j++) {
                    int x = actual.left() + j % actual.width();
                    int y = actual.top() + j / actual.width();
                    boolean isFilled = actual.coverage()[j] != 0;
                    assertEquals(isFilled, Counts.isFilled(first, x, y) || Counts.isFilled(second, x, y), name);
                    filled += isFilled ? 1 : 0;
                }
                missing += Counts.countExtra(actual, first);
            }
        }
        assertTrue(filled > 50_000, "pixels: " + filled);
        assertTrue(missing <= 20, "missing in FreeType: " + missing);
    }

    /** Returns the same contours, but each one starts at its second point. All points are on the curve. */
    private static HintedGlyph withNextStart(HintedGlyph glyph) {
        int count = glyph.pointCount();
        int[] ends = new int[glyph.contourCount()];
        boolean[] onCurve = new boolean[count];
        int[] xs = new int[count];
        int[] ys = new int[count];
        int first = 0;
        for (int contour = 0; contour < ends.length; contour++) {
            ends[contour] = glyph.contourEnd(contour);
            for (int i = first; i <= ends[contour]; i++) {
                int from = i == ends[contour] ? first : i + 1;
                onCurve[i] = true;
                xs[i] = glyph.x(from);
                ys[i] = glyph.y(from);
            }
            first = ends[contour] + 1;
        }
        return new HintedGlyph(ends, onCurve, xs, ys, 0);
    }

    /** Lines and curves in any direction, with overlaps, holes, contours without area and repeated points. */
    @ParameterizedTest
    @CsvSource({ "1, 5, true", "8, 5, true", "32, 5, true", "1, 40, true", "1, 5, false", "8, 5, false",
            "32, 5, false", "1, 40, false", "1, 200, false", "32, 200, false" })
    void comparesGeneratedOutlines(int grid, int size, boolean highPrecision) throws IOException {
        Random random = new Random(1000L * grid + size);
        Counts counts = new Counts();
        try (FreeTypePoints freeType = new FreeTypePoints(new byte[1])) {
            for (int i = 0; i < 80_000 / (size + 15); i++) {
                HintedGlyph glyph = randomOutline(random, grid, size);
                counts.compare(glyph, freeType.render(glyph, highPrecision), "outline " + i);
            }
        }
        System.out.println("Grid " + grid + ", size " + size + ", high precision " + highPrecision + ": " + counts);
        counts.assertClose(highPrecision ? HIGH_PRECISION_TOLERANCE : TOLERANCE);
        assertTrue(counts.filled > 10_000, "pixels: " + counts.filled);
    }

    /** Compares the fonts of a directory, which is the Gradle property {@code comparisonFonts}. */
    @Test
    void comparesFontFiles() throws Exception {
        String directory = System.getProperty("comparisonFonts");
        assumeTrue(directory != null, "The Gradle property comparisonFonts is not set");
        List<Future<FontCounts>> results = new ArrayList<>();
        FontCounts total = new FontCounts();
        try (ExecutorService executor = Executors.newFixedThreadPool(THREADS)) {
            for (Path path : InstalledFonts.list(List.of(Path.of(directory)))) {
                results.add(executor.submit(() -> compareFont(path)));
            }
            for (Future<FontCounts> result : results) {
                total.add(result.get());
            }
        }
        System.out.println(total.faces + " faces, " + total.skippedGlyphs + " glyphs skipped, "
                + total.refused + " without an image from FreeType\nBelow 24 ppem: " + total.small
                + "\nFrom 24 ppem: " + total.large + "\nThe same with high precision: " + total.precise);
        assumeTrue(total.faces > 0, "There is no font with TrueType outlines");
        total.large.assertClose(TOLERANCE);
        total.large.assertRare(SHARE);
        for (Counts counts : List.of(total.small, total.precise)) {
            counts.assertClose(HIGH_PRECISION_TOLERANCE);
            counts.assertRare(HIGH_PRECISION_SHARE);
        }
    }

    private static final class FontCounts {

        private int faces;
        private int skippedGlyphs; // cannot be hinted
        private int refused; // too large for FreeType with drop-out control
        private final Counts small = new Counts();
        private final Counts large = new Counts();
        private final Counts precise = new Counts(); // the same glyphs

        private void add(FontCounts other) {
            faces += other.faces;
            skippedGlyphs += other.skippedGlyphs;
            refused += other.refused;
            small.add(other.small);
            large.add(other.large);
            precise.add(other.precise);
        }
    }

    private static FontCounts compareFont(Path path) throws IOException {
        FontCounts counts = new FontCounts();
        byte[] bytes = Files.readAllBytes(path);
        FontFile file = new FontFile(new FontReader(bytes));
        try (FreeTypePoints freeType = new FreeTypePoints(bytes)) {
            for (int faceIndex = 0; faceIndex < file.faceCount(); faceIndex++) {
                HintedFace face;
                try {
                    if (file.directory(faceIndex).isCff()) {
                        continue;
                    }
                    face = HintedFace.read(file.directory(faceIndex));
                } catch (FontFormatException _) {
                    continue; // HintedFaceComparisonTest reports it.
                }
                counts.faces++;
                int step = (face.numGlyphs() + GLYPHS - 1) / GLYPHS;
                for (int ppem : FONT_SIZES) {
                    HintedSize size;
                    try {
                        size = face.atSize(ppem);
                    } catch (FontFormatException _) {
                        counts.skippedGlyphs += (face.numGlyphs() + step - 1) / step;
                        continue;
                    }
                    for (int glyphId = 0; glyphId < face.numGlyphs(); glyphId += step) {
                        String name = path.getFileName() + " (" + faceIndex + "), glyph " + glyphId + " at " + ppem;
                        compareGlyph(freeType, size, faceIndex, glyphId, ppem, name, counts);
                    }
                }
            }
        }
        return counts;
    }

    private static void compareGlyph(FreeTypePoints freeType, HintedSize size, int faceIndex, int glyphId, int ppem,
                                     String name, FontCounts counts) throws IOException {
        HintedGlyph glyph;
        try {
            glyph = size.glyph(glyphId);
        } catch (FontFormatException _) {
            counts.skippedGlyphs++;
            return;
        }
        Optional<FreeTypeBitmaps.Images> images = freeType.load(faceIndex, glyphId, ppem, FreeTypeBitmaps::render);
        assertTrue(images.isPresent(), name);
        Counts sizeCounts = ppem < 24 ? counts.small : counts.large;
        sizeCounts.compare(glyph, images.get().plain(), name);
        if (sizeCounts == counts.large) {
            counts.precise.compare(glyph, images.get().precise(), name);
        }
        if (images.get().dropOut().isPresent()) {
            sizeCounts.countDropOuts(images.get().plain(), images.get().dropOut().get(), name);
        } else {
            counts.refused++;
        }
    }

    private static HintedGlyph randomOutline(Random random, int grid, int size) {
        int[] ends = new int[random.nextInt(1, 4)];
        int count = 0;
        for (int i = 0; i < ends.length; i++) {
            count += random.nextInt(1, 7);
            ends[i] = count - 1;
        }
        boolean[] onCurve = new boolean[count];
        int[] xs = new int[count];
        int[] ys = new int[count];
        int limit = 64 * size / grid;
        for (int i = 0; i < count; i++) {
            onCurve[i] = random.nextInt(3) > 0;
            xs[i] = random.nextInt(-limit, limit + 1) * grid;
            ys[i] = random.nextInt(-limit, limit + 1) * grid;
        }
        return new HintedGlyph(ends, onCurve, xs, ys, 0);
    }

    /** Contours whose edges are horizontal and vertical in turn. They can cross themselves and turn back. */
    private static HintedGlyph randomRectilinear(Random random, int grid) {
        int contours = random.nextInt(1, 4);
        int[] ends = new int[contours];
        List<int[]> points = new ArrayList<>();
        int limit = 320 / grid;
        for (int i = 0; i < contours; i++) {
            int corners = random.nextInt(1, 5);
            int startX = random.nextInt(-limit, limit + 1) * grid;
            int x = startX;
            for (int corner = 0; corner < corners; corner++) {
                int y = random.nextInt(-limit, limit + 1) * grid;
                points.add(new int[] { x, y });
                x = corner == corners - 1 ? startX : random.nextInt(-limit, limit + 1) * grid;
                points.add(new int[] { x, y });
            }
            ends[i] = points.size() - 1;
        }
        boolean[] onCurve = new boolean[points.size()];
        Arrays.fill(onCurve, true);
        return new HintedGlyph(ends, onCurve, points.stream().mapToInt(point -> point[0]).toArray(),
                points.stream().mapToInt(point -> point[1]).toArray(), 0);
    }
}
