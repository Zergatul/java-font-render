package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static com.zergatul.font.ttf.DropOutControl.*;
import static com.zergatul.font.ttf.MonochromeRasterizerTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests which pixels preserve thin strokes, see {@link DropOutFiller}. The notation is that of
 * {@link MonochromeRasterizerTest}, so centers of pixels are at 32, 96, 160 and so on.
 */
class DropOutFillerTest {

    /** Base of 5 by 1 pixels for strokes above it, so that their pixels on both sides are inside the bounds. */
    private static final String BASE = "0 0  0 64  320 64  320 0 | ";

    // Choice between two pixels

    @Test
    void verticalStrokesKeepOneColumn() {
        // From 104 to 150, the middle is at 127 and closer to 96 than to 160.
        String stroke = BASE + "104 32  104 256  150 256  150 32";
        assertRows(stroke, DISABLED, ".....", ".....", ".....", "#####");
        for (DropOutControl control : List.of(SIMPLE_WITH_STUBS, SMART_WITH_STUBS)) {
            assertRows(stroke, control, ".#...", ".#...", ".#...", "#####");
        }
        // From 110 to 158, it is at 134. Only smart rules care.
        stroke = BASE + "110 32  110 256  158 256  158 32";
        assertRows(stroke, SIMPLE_WITH_STUBS, ".#...", ".#...", ".#...", "#####");
        assertRows(stroke, SMART_WITH_STUBS, "..#..", "..#..", "..#..", "#####");
    }

    @Test
    void horizontalStrokesKeepOneRow() {
        String stem = "0 0  64 0  64 320  0 320 | ";
        String stroke = stem + "32 104  256 104  256 150  32 150";
        assertRows(stroke, DISABLED, "#...", "#...", "#...", "#...", "#...");
        assertRows(stroke, SIMPLE_WITH_STUBS, "#...", "#...", "#...", "####", "#...");
        assertRows(stroke, SMART_WITH_STUBS, "#...", "#...", "#...", "####", "#...");
        stroke = stem + "32 110  256 110  256 158  32 158";
        assertRows(stroke, SIMPLE_WITH_STUBS, "#...", "#...", "#...", "####", "#...");
        assertRows(stroke, SMART_WITH_STUBS, "#...", "#...", "####", "#...", "#...");
    }

    /** The two centers are 96 and 160. The right one has to be closer by at least 1/128 of a pixel. */
    @ParameterizedTest
    @CsvSource({ "110, 146, 1", "110, 147, 2", "109, 147, 1", "97, 98, 1", "158, 159, 2", "97, 159, 1", "98, 159, 2" })
    void smartRulesPreferTheLeftPixelInTheMiddle(int left, int right, int column) {
        String stroke = BASE + left + " 32  " + left + " 128  " + right + " 128  " + right + " 32";
        assertRows(stroke, SMART_WITH_STUBS, column == 1 ? ".#..." : "..#..", "#####");
        // The same in the other direction, where the lower pixel is preferred
        stroke = "0 0  64 0  64 320  0 320 | 32 " + left + "  128 " + left + "  128 " + right + "  32 " + right;
        assertRows(stroke, SMART_WITH_STUBS, "#.", "#.", column == 1 ? "#." : "##", column == 1 ? "##" : "#.", "#.");
    }

    @Test
    void pixelsStayBetweenTheOutermostPoints() {
        // On its own, the first pixel of this stroke has its center outside, so the next one is used.
        assertRows("104 0  104 192  166 192  166 0", SIMPLE_WITH_STUBS, ".#", ".#", ".#"); // meets 160 anyway
        assertRows("104 0  104 192  150 192  150 0", SIMPLE_WITH_STUBS, "#.", "#.", "#."); // the middle is at 127
        assertRows("110 0  110 192  158 192  158 0", SIMPLE_WITH_STUBS, ".#", ".#", ".#"); // the middle is at 134
        assertRows("110 0  110 192  146 192  146 0", SIMPLE_WITH_STUBS, ".#", ".#", ".#"); // between both
        assertRows("0 104  192 104  192 150  0 150", SIMPLE_WITH_STUBS, "...", "###");
        assertRows("0 110  192 110  192 158  0 158", SIMPLE_WITH_STUBS, "###", "...");
        // With a serif at 160, the simple rule would choose 96, but the leftmost point is at 100.
        assertRows("100 0  100 128  150 128  150 64  170 64  170 0", SIMPLE_WITH_STUBS, ".#", ".#");
    }

    @Test
    void strokesDoNotBecomeThicker() {
        // Everything that already meets a center stays as it is.
        String stroke = BASE + "95 32  95 256  161 256  161 32";
        assertRows(stroke, SMART, ".##..", ".##..", ".##..", "#####");
        // Another shape already fills one of the two pixels, so nothing is missing: first the left and then the right.
        String left = "0 0  0 128  104 128  104 0 | 97 0  97 128  159 128  159 0 | 192 0  192 64  256 64  256 0";
        String right = "130 0  130 128  256 128  256 0 | 97 0  97 128  159 128  159 0 | 0 0  0 64  64 64  64 0";
        for (DropOutControl control : List.of(DISABLED, SIMPLE_WITH_STUBS, SMART_WITH_STUBS)) {
            assertRows(left, control, "##..", "##.#");
            assertRows(right, control, "..##", "#.##");
        }
    }

    @Test
    void rowsComeFirst() {
        // A diagonal line without width meets no center. Each row gets the left pixel. Then only the last
        // column needs another one, because the upper pixels of the others are already filled.
        String line = "0 16  256 272 | 0 0  0 1  320 1  320 0";
        assertEquals(0, pixels(MonochromeRasterizer.rasterize(glyph(line))).size());
        assertEquals(Set.of(new Pixel(0, 0), new Pixel(0, 1), new Pixel(1, 2), new Pixel(2, 3), new Pixel(3, 3)),
                without(pixels(rasterize(line, SIMPLE_WITH_STUBS)), 0));
    }

    /** Pixels of a row do not matter if the base of the test has added them. */
    private static Set<Pixel> without(Set<Pixel> pixels, int row) {
        Set<Pixel> result = new HashSet<>(pixels);
        result.removeIf(pixel -> pixel.y() == row && pixel.x() > 0);
        return result;
    }

    // Stubs

    @Test
    void pointedEndsAreStubs() {
        // The tip is 60 units wide at the base and ends 20 above the center of the third row.
        String tip = BASE + "98 32  128 180  158 32";
        assertRows(tip, DISABLED, ".....", ".....", "#####");
        assertRows(tip, SIMPLE_WITH_STUBS, ".#...", ".#...", "#####");
        assertRows(tip, SIMPLE, ".....", ".#...", "#####"); // The second row is not the last one.
        assertRows(tip, SMART, ".....", ".#...", "#####");
        // The same to the bottom, to the right and to the left
        assertRows("0 256  0 320  320 320  320 256 | 98 288  128 140  158 288", SIMPLE,
                "#####", ".#...", ".....");
        assertRows("0 0  64 0  64 320  0 320 | 32 98  180 128  32 158", SIMPLE,
                "#..", "#..", "#..", "##.", "#..");
        assertRows("256 0  320 0  320 320  256 320 | 288 98  140 128  288 158", SIMPLE,
                "..#", "..#", "..#", ".##", "..#");
    }

    /** A flat end counts if it is at least half a pixel wide and extends as far beyond the last center. */
    @ParameterizedTest
    @CsvSource({ "100, 132, 192, true", "100, 131, 192, false", "100, 132, 191, false", "100, 150, 200, true",
            "100, 150, 180, false" })
    void largeStubsAreDrawn(int left, int right, int top, boolean isDrawn) {
        String stroke = BASE + left + " 32  " + left + " " + top + "  " + right + " " + top + "  " + right + " 32";
        for (DropOutControl control : List.of(SIMPLE, SMART)) {
            assertEquals(isDrawn, pixels(rasterize(stroke, control)).contains(new Pixel(1, 2)));
            assertTrue(pixels(rasterize(stroke, control)).contains(new Pixel(1, 1)));
        }
        assertTrue(pixels(rasterize(stroke, SIMPLE_WITH_STUBS)).contains(new Pixel(1, 2)));
    }

    @Test
    void curvedEndsAreStubs() {
        // The curve turns back at 192, which is 32 above the last center, and is 36 wide there.
        String cap = BASE + "102 32  102 128  128 256*  154 128  154 32";
        // Its control point is higher, so the mask is too.
        assertRows(cap, SIMPLE_WITH_STUBS, ".....", ".#...", ".#...", "#####");
        assertRows(cap, SIMPLE, ".....", ".#...", ".#...", "#####");
        // Slightly lower, it is not far enough away anymore.
        cap = BASE + "102 32  102 128  128 254*  154 128  154 32";
        assertRows(cap, SIMPLE, ".....", ".....", ".#...", "#####");
        // The contour can also start at the end of the stroke, where FreeType gets another result.
        assertRows(BASE + "102 192  154 192  154 32  102 32", SIMPLE, ".#...", ".#...", "#####");
        assertRows(BASE + "102 130  102 192  154 192  154 32  102 32", SIMPLE, ".#...", ".#...", "#####");
        // A dent between two rows does not matter.
        assertRows(BASE + "102 32  102 192  120 170  130 192  154 192  154 32", SIMPLE, ".#...", ".#...", "#####");
        assertRows(BASE + "102 32  102 170  120 192  130 170  154 170  154 32", SIMPLE, ".#...", ".#...", "#####");
    }

    /** Both edges of a thin bridge belong to the same contour, but they do not meet nearby. */
    @Test
    void bridgesAreNotStubs() {
        String bridge = "0 0  0 192  64 192  64 116  192 116  192 192  256 192  256 0  192 0  192 104  64 104  64 0";
        assertRows(bridge, DISABLED, "#..#", "#..#", "#..#");
        for (DropOutControl control : List.of(SIMPLE_WITH_STUBS, SIMPLE, SMART_WITH_STUBS, SMART)) {
            assertRows(bridge, control, "#..#", "####", "#..#");
        }
    }

    // Contours without area

    @Test
    void linesWithoutWidthAreDrawn() {
        // They are between two rows or columns, where the mask without drop-out control is empty.
        for (String line : List.of("0 64  192 64", "192 64  0 64")) {
            assertSame(CoverageMask.EMPTY, MonochromeRasterizer.rasterize(glyph(line)));
            CoverageMask mask = rasterize(line, SIMPLE_WITH_STUBS);
            assertEquals("###", rows(mask));
            assertEquals(-2, mask.top()); // the upper of both rows
        }
        CoverageMask mask = rasterize("64 0  64 192", SMART_WITH_STUBS);
        assertEquals("#\n#\n#", rows(mask));
        assertEquals(1, mask.left()); // the right column
    }

    @Test
    void pointsDrawNothing() {
        for (String point : List.of("50 50", "64 64", "50 50  50 50", "50 50*")) {
            assertTrue(pixels(rasterize(point, SIMPLE_WITH_STUBS)).isEmpty());
        }
        assertSame(CoverageMask.EMPTY, rasterize("", SIMPLE_WITH_STUBS));
        assertSame(CoverageMask.EMPTY, rasterize("64 64", DISABLED));
    }

    /** The crescent starts at 129, but its control point at 90 allows the pixel around 96. */
    @Test
    void controlPointsCanExtendTheMask() {
        String crescent = "168 0  90 96*  168 192  158 96";
        CoverageMask plain = MonochromeRasterizer.rasterize(glyph(crescent));
        assertEquals("#\n.\n#", rows(plain));
        assertEquals(2, plain.left());
        CoverageMask mask = rasterize(crescent, SIMPLE_WITH_STUBS);
        assertEquals(".#\n#.\n.#", rows(mask));
        assertEquals(1, mask.left());
        // The first center has to be between the points.
        assertRows("168 0  97 96*  168 192  158 96", SIMPLE_WITH_STUBS, "#", "#", "#");
    }

    // Settings

    @Test
    void contoursHaveTheirOwnSettings() {
        String strokes = BASE + "110 32  110 128  158 128  158 32 | 238 32  238 128  286 128  286 32";
        HintedGlyph glyph = HintedGlyphs.withDropOutControl(
                glyph(strokes), DISABLED, SMART_WITH_STUBS, SIMPLE_WITH_STUBS);
        assertEquals("..##.\n#####", rows(MonochromeRasterizer.rasterizeWithDropOutControl(glyph)));
        glyph = HintedGlyphs.withDropOutControl(glyph(strokes), SMART, DISABLED, SMART_WITH_STUBS);
        assertEquals("....#\n#####", rows(MonochromeRasterizer.rasterizeWithDropOutControl(glyph)));
    }

    @Test
    void settingsDoNotAffectOtherRenderings() {
        String stroke = BASE + "104 32  104 256  150 256  150 32";
        HintedGlyph glyph = HintedGlyphs.withDropOutControl(glyph(stroke), SMART_WITH_STUBS);
        assertEquals(rows(MonochromeRasterizer.rasterize(glyph(stroke))), rows(MonochromeRasterizer.rasterize(glyph)));
        ReferenceSupersamplingRasterizer samples = new ReferenceSupersamplingRasterizer(4);
        assertArrayEquals(samples.rasterize(glyph(stroke), 1, 0, 0).coverage(),
                samples.rasterize(glyph, 1, 0, 0).coverage());
        // Without the last argument of the constructor, there is no drop-out control.
        assertEquals(DISABLED, glyph(stroke).dropOutControl(1));
        assertEquals(rows(MonochromeRasterizer.rasterize(glyph)),
                rows(MonochromeRasterizer.rasterizeWithDropOutControl(glyph(stroke))));
    }

    /** Stems and diagonals like those of an M with 6 pixels per em, all thinner than a pixel. */
    @Test
    void smallLettersKeepTheirShape() {
        String letter = "286 0  250 0  250 240  170 76  150 76  70 240  70 0  38 0  38 280  88 280  163 124  235 280  "
                + "286 280";
        assertRows(letter, DISABLED, ".....", ".#.#.", ".....", "..#..", ".....");
        assertRows(letter, SMART, ".....", ".#.#.", ".#.#.", ".###.", ".#.#.");
    }

    // Limits and random glyphs

    @Test
    void sizeAndWorkAreLimited() {
        int size = 64 * MonochromeRasterizer.MAX_SIZE;
        assertEquals(MonochromeRasterizer.MAX_SIZE,
                pixels(rasterize("0 40  0 50  " + size + " 50  " + size + " 40", SIMPLE_WITH_STUBS)).size());
        assertThrows(IllegalArgumentException.class,
                () -> rasterize("0 40  0 50  " + (size + 1) + " 50  " + (size + 1) + " 40", SMART));

        // The outline goes through all columns more often than allowed, but through few rows.
        int count = MonochromeRasterizer.MAX_CROSSINGS / MonochromeRasterizer.MAX_SIZE + 2;
        int[] xs = new int[count];
        int[] ys = new int[count];
        for (int i = 0; i < count; i++) {
            xs[i] = i % 2 * size;
            ys[i] = 40 + i % 3;
        }
        boolean[] onCurve = new boolean[count];
        Arrays.fill(onCurve, true);
        HintedGlyph wide = new HintedGlyph(new int[] { count - 1 }, onCurve, xs, ys, 0);
        assertEquals(MonochromeRasterizer.MAX_SIZE, MonochromeRasterizer.rasterize(wide).width());
        HintedGlyph controlled = HintedGlyphs.withDropOutControl(wide, SIMPLE);
        assertThrows(IllegalArgumentException.class,
                () -> MonochromeRasterizer.rasterizeWithDropOutControl(controlled));
    }

    /** All spans of a row or column that are at least one pixel long meet a center, so the others are close to it. */
    @ParameterizedTest
    @EnumSource(DropOutControl.class)
    void onlyAddsPixelsNextToTheOutline(DropOutControl control) {
        Random random = new Random(control.ordinal());
        int added = 0;
        for (int i = 0; i < 2000; i++) {
            HintedGlyph glyph = HintedGlyphs.withDropOutControl(randomGlyph(random, 1 << i % 6), control);
            Set<Pixel> plain = pixels(MonochromeRasterizer.rasterize(glyph));
            MonochromeRasterizer.Result result = MonochromeRasterizer.renderWithStatistics(glyph);
            Set<Pixel> actual = pixels(result.mask());
            assertTrue(actual.containsAll(plain), () -> describe(glyph));
            actual.removeAll(plain);
            assertEquals(actual.size(), result.addedPixels(), () -> describe(glyph));
            OutlineDistance distance = OutlineDistance.of(glyph);
            for (Pixel pixel : actual) {
                assertTrue(distance.from(pixel.x() + 0.5, pixel.y() + 0.5) < 1, () -> describe(glyph));
            }
            added += actual.size();
        }
        assertEquals(control != DISABLED, added > 0);
        assertTrue(control == DISABLED || added > 2000, "pixels: " + added);
    }

    /**
     * If several edges of a contour meet at one of its points, there is more than one way to pair them, so these
     * contours are left out. The direction can make a difference for stubs, because the edge that goes up decides.
     */
    @ParameterizedTest
    @ValueSource(ints = { 1, 8, 32 })
    void resultDoesNotDependOnFirstPointAndDirection(int grid) {
        Random random = new Random(grid);
        int compared = 0;
        for (int i = 0; i < 3000; i++) {
            HintedGlyph glyph = randomGlyph(random, grid);
            if (repeatsPoints(glyph)) {
                continue;
            }
            compared++;
            for (DropOutControl control : DropOutControl.values()) {
                Set<Pixel> expected = controlled(glyph, control);
                assertEquals(expected, controlled(withNextStart(glyph), control), () -> control + ": " + describe(glyph));
                if (!control.excludesStubs) {
                    assertEquals(expected, controlled(reversed(glyph), control), () -> control + ": " + describe(glyph));
                }
            }
        }
        assertTrue(compared > 2000, "glyphs: " + compared);
    }

    private static Set<Pixel> controlled(HintedGlyph glyph, DropOutControl control) {
        return pixels(MonochromeRasterizer.rasterizeWithDropOutControl(
                HintedGlyphs.withDropOutControl(glyph, control)));
    }

    /** Returns the same contours, but each one starts at its second point. */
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
                onCurve[i] = glyph.onCurve(from);
                xs[i] = glyph.x(from);
                ys[i] = glyph.y(from);
            }
            first = ends[contour] + 1;
        }
        return new HintedGlyph(ends, onCurve, xs, ys, 0);
    }

    private static boolean repeatsPoints(HintedGlyph glyph) {
        int first = 0;
        for (int contour = 0; contour < glyph.contourCount(); contour++) {
            Set<List<Integer>> points = new HashSet<>();
            for (int i = first; i <= glyph.contourEnd(contour); i++) {
                if (!points.add(List.of(glyph.x(i), glyph.y(i)))) {
                    return true;
                }
            }
            first = glyph.contourEnd(contour) + 1;
        }
        return false;
    }

    private static CoverageMask rasterize(String contours, DropOutControl control) {
        return MonochromeRasterizer.rasterizeWithDropOutControl(
                HintedGlyphs.withDropOutControl(glyph(contours), control));
    }

    private static void assertRows(String contours, DropOutControl control, String... rows) {
        assertEquals(String.join("\n", rows), rows(rasterize(contours, control)), control + ": " + contours);
    }
}
