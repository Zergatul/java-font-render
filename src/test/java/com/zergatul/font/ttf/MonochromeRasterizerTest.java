package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests the rule for pixels, see {@link MonochromeRasterizer}. Points are in 1/64 of a pixel with y pointing up, so the
 * centers of pixels are at 32, 96, 160 and so on. A star marks control points, and a bar separates contours.
 */
class MonochromeRasterizerTest {

    /** Filled pixel, given by its lower left corner relative to the origin with y pointing up. */
    record Pixel(int x, int y) {}

    // Edges through centers

    @Test
    void centersOnAllSidesAreFilled() {
        assertRows("32 32  160 32  160 160  32 160", 0, "###", "###", "###");
        assertRows("33 33  159 33  159 159  33 159", 0, "...", ".#.", "...");
        assertRows("31 31  161 31  161 161  31 161", 0, "###", "###", "###");
        // The sampling rasterizer only fills those on the left and at the top.
        CoverageMask samples = new ReferenceSupersamplingRasterizer(1).rasterize(
                glyph("32 32  160 32  160 160  32 160"), 1, 0, 0);
        assertEquals(Set.of(new Pixel(0, 2), new Pixel(1, 2), new Pixel(0, 1), new Pixel(1, 1)), pixels(samples));
    }

    @Test
    void bordersOfHolesAreFilled() {
        String square = "0 0  0 320  320 320  320 0 | ";
        assertRows(square + "96 96  224 96  224 224  96 224", 0, "#####", "#####", "##.##", "#####", "#####");
        assertRows(square + "95 95  225 95  225 225  95 225", 0, "#####", "#...#", "#...#", "#...#", "#####");
    }

    @Test
    void slantedEdgesThroughCentersAreFilled() {
        assertRows("32 32  224 32  224 224", 0, "...#", "..##", ".###", "####");
        assertRows("32 32  224 224  32 224", 0, "####", "###.", "##..", "#...");
        // Moving the slanted edge by 1/64 of a pixel is enough to miss all centers.
        assertRows("33 32  225 32  225 224", 0, "....", "...#", "..##", ".###");
        // A slope of 1/3 only meets every third center.
        assertRows("32 32  416 160  32 160", 0, "#######", "####...", "#......");
    }

    @Test
    void verticesOnTheCenterOfARowCountOnce() {
        // The left and right corner of a diamond, once with centers at all corners and once without any.
        assertRows("32 160  160 288  288 160  160 32", 0, "..#..", ".###.", "#####", ".###.", "..#..");
        assertRows("0 160  128 288  256 160  128 32", 0, "....", ".##.", "####", ".##.", "....");
        // Steps along the center of a row, to the inside and to the outside
        assertRows("0 0  0 160  64 160  64 256  256 256  256 160  320 160  320 0", 0,
                ".###.", "#####", "#####", "#####");
        // The outline turns back at the center of the lower row, from above and from below.
        assertRows("0 64  64 0  192 0  192 128  160 32  96 128  32 32  0 128", 0, ".#.", "###");
    }

    @Test
    void horizontalEdgesThroughCentersAreFilled() {
        // A step from 32 to 224 along the center of a row, where the area on both sides is elsewhere.
        assertRows("0 0  0 96  224 96  224 192  256 192  256 0", 0, "...#", "####", "####");
        // The inside of a slit without height
        assertRows("0 0  0 192  256 192  256 96  32 96  256 96  256 0", 0, "####", "####", "####");
    }

    @Test
    void flatTipNarrowerThanAPixelStillCoversItsCenter() {
        // Like the middle of Verdana's M at 13 ppem, the tip ends exactly on a row of centers.
        HintedGlyph tip = glyph("256 256  323 96  379 96  448 256");
        Pixel center = new Pixel(5, 1);
        assertFalse(pixels(new ReferenceSupersamplingRasterizer(1).rasterize(tip, 1, 0, 0)).contains(center));
        assertTrue(pixels(MonochromeRasterizer.rasterize(tip)).contains(center));
    }

    @Test
    void quadraticPassingJustBesideACenterIsNotRoundedOntoIt() {
        // At y = 32 the curve has moved less than a billionth of a pixel from x = 32.
        Pixel center = new Pixel(0, 0);
        assertFalse(pixels(rasterize("32 0  32 131073*  33 262144  128 262144  128 0")).contains(center));
        assertTrue(pixels(rasterize("32 0  32 131073*  31 262144  128 262144  128 0")).contains(center));
    }

    // Winding numbers

    @Test
    void contoursAreCombined() {
        String left = "0 0  0 128  128 128  128 0 | ";
        assertRows(left + "64 0  64 128  192 128  192 0", 0, "###", "###");
        assertRows(left + "64 0  192 0  192 128  64 128", 0, "#.#", "#.#");
        assertRows(left + "0 0  128 0  128 128  0 128", 0, "..", "..");
        // The remaining outline of contours that cancel out still goes through centers.
        assertRows("32 32  32 160  160 160  160 32 | 32 32  160 32  160 160  32 160", 0, "###", "#.#", "###");
        // Intersections at a center: a bow tie, whose halves have opposite directions
        assertRows("0 0  192 192  192 0  0 192", 0, "#.#", "###", "#.#");
    }

    @Test
    void contoursWithoutAreaAreLines() {
        assertRows("32 32  32 160", 0, "#", "#", "#");
        assertRows("32 32  160 32", 0, "###");
        assertRows("32 32  160 160", 0, "..#", ".#.", "#..");
        assertRows("32 32  160 32  96 32", 0, "###");
        assertRows("31 32  33 160", 0, ".", "#", "."); // only meets the middle
        assertTrue(rasterize("64 0  64 640").isEmpty()); // between two columns
        assertRows("65 0  65 128", 1, ".", ".");
    }

    @Test
    void singlePointsDrawNothing() {
        assertTrue(pixels(rasterize("32 32")).isEmpty());
        assertTrue(pixels(rasterize("32 32*")).isEmpty());
        assertTrue(pixels(rasterize("32 32  32 32")).isEmpty());
        assertRows("32 32 | 128 0  128 64  192 64  192 0", 0, "..#");
        assertSame(CoverageMask.EMPTY, rasterize(""));
        assertSame(CoverageMask.EMPTY, rasterize("64 64"));
    }

    // Curves

    @Test
    void curvesThroughCentersAreFilledOnBothSides() {
        // x = y² relative to the first center, from (0, 0) to (9, 3), closed to the right and to the left
        String curve = "32 32  32 128*  608 224  ";
        assertRows(curve + "608 32", 0, ".........#", "....######", ".#########", "##########");
        assertRows(curve + "32 224", 0, "##########", "#####.....", "##........", "#.........");
        // One unit to the right, it meets no center.
        assertRows("33 32  33 128*  609 224  609 32", 0, "..........", ".....#####", "..########", ".#########");
    }

    @Test
    void curvesCanTurnAtACenter() {
        // The curve reaches 160 at x = 160, and the line below it closes the shape.
        assertRows("32 32  160 288*  288 32", 0, "..#..", ".###.", "#####");
        assertRows("32 32  160 287*  288 32", 0, ".....", ".###.", "#####");
        assertRows("32 32  288 160*  32 288", 0, "#..", "##.", "###", "##.", "#..");
        assertRows("288 32  32 160*  288 288", 2, "..#", ".##", "###", ".##", "..#");
        // Turning at a height that is not a whole unit
        assertRows("0 0  100 191*  300 0", 0, ".....", "####.");
        assertRows("0 0  100 200*  300 0", 0, ".#...", "####."); // meets the center at 96
    }

    @Test
    void straightCurvesAreLines() {
        assertRows("32 32  96 32*  160 32", 0, "###"); // in a row
        assertRows("32 32  288 32*  32 32", 0, "###"); // turns back at 160
        assertRows("32 32  32 288*  32 32", 0, "#", "#", "#");
        assertRows("32 32  288 288*  32 32", 0, "..#", ".#.", "#..");
        assertRows("32 32  96 96*  224 224", 0, "...#", "..#.", ".#..", "#...");
        assertRows("32 32  96 96*  224 224  224 32", 0, "...#", "..##", ".###", "####");
    }

    @Test
    void impliedPointsAreNotRounded() {
        // At the center of the row, the sides are at 32.5 and 31.5. Rounding either of them would fill the pixel.
        assertRows("32 0*  33 64*  300 64  300 0", 0, ".####");
        assertRows("32 0*  31 64*  -300 64  -300 0", -5, "#####.");
        assertRows("32 0*  32 64*  300 64  300 0", 0, "#####");
    }

    // Placement and limits

    @Test
    void masksAreRelativeToTheOrigin() {
        CoverageMask mask = rasterize("-160 -96  -160 32  -32 32  -32 -96");
        assertEquals(-3, mask.left());
        assertEquals(-1, mask.top());
        assertEquals(3, mask.width());
        assertEquals(3, mask.height());
        assertEquals(9, pixels(mask).size());
        // Mirrored at the origin, the same centers are met.
        assertRows("-160 -160  -32 -32  -32 -160", -3, "..#", ".##", "###");
    }

    @Test
    void distantGlyphsKeepTheirPixels() {
        int[] offsets = { -(1 << 24), -640, 640, 1 << 24 }; // in pixels
        HintedGlyph glyph = glyph("32 32  70 300*  288 32  111 -200*");
        Set<Pixel> expected = pixels(MonochromeRasterizer.rasterize(glyph));
        assertFalse(expected.isEmpty());
        for (int offset : offsets) {
            Set<Pixel> actual = pixels(MonochromeRasterizer.rasterize(map(glyph, point -> new int[] {
                    point[0] + 64 * offset, point[1] - 64 * offset })));
            Set<Pixel> moved = new HashSet<>();
            actual.forEach(pixel -> moved.add(new Pixel(pixel.x - offset, pixel.y + offset)));
            assertEquals(expected, moved);
        }
    }

    @Test
    void sizeIsLimited() {
        int size = 64 * MonochromeRasterizer.MAX_SIZE;
        assertEquals(MonochromeRasterizer.MAX_SIZE,
                pixels(rasterize("0 0  0 64  " + size + " 64  " + size + " 0")).size());
        for (String box : List.of("0 0  0 64  " + (size + 1) + " 0", "0 0  64 0  0 " + (size + 1),
                Integer.MIN_VALUE + " " + Integer.MIN_VALUE + "  " + Integer.MAX_VALUE + " " + Integer.MAX_VALUE)) {
            assertThrows(IllegalArgumentException.class, () -> rasterize(box));
        }
        // A control point can be further away than the curve.
        assertEquals(MonochromeRasterizer.MAX_SIZE, rasterize("0 0  32 " + 2 * size + "*  64 0").height());
    }

    @Test
    void crossingsAreLimited() {
        int height = 64 * MonochromeRasterizer.MAX_SIZE;
        int allowed = MonochromeRasterizer.MAX_CROSSINGS / MonochromeRasterizer.MAX_SIZE;
        for (int count : new int[] { allowed, allowed + 2 }) {
            int[] ys = new int[count];
            for (int i = 0; i < count; i++) {
                ys[i] = i % 2 * height;
            }
            boolean[] onCurve = new boolean[count];
            Arrays.fill(onCurve, true);
            HintedGlyph glyph = new HintedGlyph(new int[] { count - 1 }, onCurve, new int[count], ys, 0);
            HintedGlyph wide = map(glyph, point -> new int[] { point[1] == 0 ? 0 : 64, point[1] });
            if (count == allowed) {
                assertEquals(MonochromeRasterizer.MAX_SIZE, MonochromeRasterizer.rasterize(wide).height());
            } else {
                assertThrows(IllegalArgumentException.class, () -> MonochromeRasterizer.rasterize(wide));
            }
        }
    }

    // Random glyphs

    /**
     * Rows and columns are treated differently, so exchanging them checks every crossing in another way. The grid
     * decides how often points and curves meet centers.
     */
    @ParameterizedTest
    @ValueSource(ints = { 1, 8, 32 })
    void resultDoesNotDependOnTheOrientation(int grid) {
        Random random = new Random(grid);
        int filled = 0;
        for (int i = 0; i < 3000; i++) {
            HintedGlyph glyph = randomGlyph(random, grid);
            Set<Pixel> expected = pixels(MonochromeRasterizer.rasterize(glyph));
            filled += expected.size();
            assertPixels(expected, glyph, point -> new int[] { point[1], point[0] },
                    pixel -> new Pixel(pixel.y, pixel.x));
            assertPixels(expected, glyph, point -> new int[] { -point[0], point[1] },
                    pixel -> new Pixel(-1 - pixel.x, pixel.y));
            assertPixels(expected, glyph, point -> new int[] { point[0], -point[1] },
                    pixel -> new Pixel(pixel.x, -1 - pixel.y));
            assertEquals(expected, pixels(MonochromeRasterizer.rasterize(reversed(glyph))), () -> describe(glyph));
        }
        assertTrue(filled > 30_000, "pixels: " + filled);
    }

    /** Both can only differ where a center is on the outline, because the winding number is the same elsewhere. */
    @ParameterizedTest
    @ValueSource(ints = { 1, 8, 32 })
    void matchesSamplesAwayFromTheOutline(int grid) {
        Random random = new Random(100 + grid);
        int differences = 0;
        for (int i = 0; i < 3000; i++) {
            HintedGlyph glyph = randomGlyph(random, grid);
            CoverageMask mask = MonochromeRasterizer.rasterize(glyph);
            CoverageMask samples = new ReferenceSupersamplingRasterizer(1).rasterize(glyph, 1, 0, 0);
            if (!samples.isEmpty()) {
                assertEquals(List.of(samples.left(), samples.top(), samples.width(), samples.height()),
                        List.of(mask.left(), mask.top(), mask.width(), mask.height()));
            }
            Set<Pixel> actual = pixels(mask);
            Set<Pixel> expected = pixels(samples);
            assertTrue(actual.containsAll(expected), () -> describe(glyph));
            actual.removeAll(expected);
            OutlineDistance distance = OutlineDistance.of(glyph);
            for (Pixel pixel : actual) {
                assertEquals(0, distance.from(pixel.x + 0.5, pixel.y + 0.5), 1e-3, () -> describe(glyph));
            }
            differences += actual.size();
        }
        assertTrue(differences > (grid == 32 ? 1000 : grid), "differences: " + differences);
    }

    static HintedGlyph randomGlyph(Random random, int grid) {
        int[] ends = new int[random.nextInt(1, 4)];
        int count = 0;
        for (int i = 0; i < ends.length; i++) {
            count += random.nextInt(2, 7);
            ends[i] = count - 1;
        }
        boolean[] onCurve = new boolean[count];
        int[] xs = new int[count];
        int[] ys = new int[count];
        for (int i = 0; i < count; i++) {
            onCurve[i] = random.nextInt(3) > 0;
            xs[i] = random.nextInt(-320 / grid, 320 / grid + 1) * grid;
            ys[i] = random.nextInt(-320 / grid, 320 / grid + 1) * grid;
        }
        return new HintedGlyph(ends, onCurve, xs, ys, 0);
    }

    private static void assertPixels(
            Set<Pixel> expected, HintedGlyph glyph, UnaryOperator<int[]> points, UnaryOperator<Pixel> back) {
        Set<Pixel> actual = new HashSet<>();
        pixels(MonochromeRasterizer.rasterize(map(glyph, points))).forEach(pixel -> actual.add(back.apply(pixel)));
        assertEquals(expected, actual, () -> describe(glyph));
    }

    static HintedGlyph map(HintedGlyph glyph, UnaryOperator<int[]> points) {
        int count = glyph.pointCount();
        boolean[] onCurve = new boolean[count];
        int[] xs = new int[count];
        int[] ys = new int[count];
        for (int i = 0; i < count; i++) {
            int[] point = points.apply(new int[] { glyph.x(i), glyph.y(i) });
            onCurve[i] = glyph.onCurve(i);
            xs[i] = point[0];
            ys[i] = point[1];
        }
        return new HintedGlyph(ends(glyph), onCurve, xs, ys, 0);
    }

    /** Returns the same contours in the opposite direction, which also start at other points. */
    static HintedGlyph reversed(HintedGlyph glyph) {
        int count = glyph.pointCount();
        boolean[] onCurve = new boolean[count];
        int[] xs = new int[count];
        int[] ys = new int[count];
        int first = 0;
        for (int last : ends(glyph)) {
            for (int i = first; i <= last; i++) {
                int from = first + last - i;
                onCurve[i] = glyph.onCurve(from);
                xs[i] = glyph.x(from);
                ys[i] = glyph.y(from);
            }
            first = last + 1;
        }
        return new HintedGlyph(ends(glyph), onCurve, xs, ys, 0);
    }

    private static int[] ends(HintedGlyph glyph) {
        int[] ends = new int[glyph.contourCount()];
        Arrays.setAll(ends, glyph::contourEnd);
        return ends;
    }

    static String describe(HintedGlyph glyph) {
        StringBuilder text = new StringBuilder();
        int contour = 0;
        for (int i = 0; i < glyph.pointCount(); i++) {
            text.append(glyph.x(i)).append(' ').append(glyph.y(i)).append(glyph.onCurve(i) ? "  " : "*  ");
            if (i == glyph.contourEnd(contour)) {
                contour++;
                text.append("| ");
            }
        }
        return text.toString();
    }

    private static CoverageMask rasterize(String contours) {
        return MonochromeRasterizer.rasterize(glyph(contours));
    }

    static HintedGlyph glyph(String contours) {
        List<Integer> ends = new ArrayList<>();
        List<Boolean> onCurve = new ArrayList<>();
        List<Integer> coordinates = new ArrayList<>();
        for (String contour : contours.isBlank() ? new String[0] : contours.split("\\|")) {
            String[] values = contour.trim().split("\\s+");
            for (int i = 0; i < values.length; i += 2) {
                coordinates.add(Integer.parseInt(values[i]));
                onCurve.add(!values[i + 1].endsWith("*"));
                coordinates.add(Integer.parseInt(values[i + 1].replace("*", "")));
            }
            ends.add(onCurve.size() - 1);
        }
        boolean[] flags = new boolean[onCurve.size()];
        int[] xs = new int[flags.length];
        int[] ys = new int[flags.length];
        for (int i = 0; i < flags.length; i++) {
            flags[i] = onCurve.get(i);
            xs[i] = coordinates.get(2 * i);
            ys[i] = coordinates.get(2 * i + 1);
        }
        return new HintedGlyph(ends.stream().mapToInt(Integer::intValue).toArray(), flags, xs, ys, 0);
    }

    static Set<Pixel> pixels(CoverageMask mask) {
        Set<Pixel> pixels = new HashSet<>();
        for (int i = 0; i < mask.coverage().length; i++) {
            int coverage = Byte.toUnsignedInt(mask.coverage()[i]);
            if (coverage != 0) {
                assertEquals(255, coverage);
                pixels.add(new Pixel(mask.left() + i % mask.width(), -1 - mask.top() - i / mask.width()));
            }
        }
        return pixels;
    }

    /** Checks all pixels from top to bottom, where the mask ends at the bottom of the lowest point. */
    private static void assertRows(String contours, int left, String... rows) {
        CoverageMask mask = rasterize(contours);
        assertEquals(String.join("\n", rows), rows(mask), contours);
        assertEquals(left, mask.left(), contours);
    }

    /** Shows all pixels of a mask, from top to bottom. */
    static String rows(CoverageMask mask) {
        List<String> rows = new ArrayList<>();
        for (int y = 0; y < mask.height(); y++) {
            StringBuilder row = new StringBuilder();
            for (int x = 0; x < mask.width(); x++) {
                row.append(mask.coverage()[y * mask.width() + x] == 0 ? '.' : '#');
            }
            rows.add(row.toString());
        }
        return String.join("\n", rows);
    }
}
