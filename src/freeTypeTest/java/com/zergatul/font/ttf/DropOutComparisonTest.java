package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Compares {@link DropOutFiller} with the drop-out control of FreeType, pixel by pixel relative to the origin.
 * {@link MonochromeComparisonTest} compares everything else.
 *
 * <p>For fonts, FreeType draws the image that applications get by default with version 35 of the interpreter. There are
 * three images of this library to compare it with, which separate the reasons for a difference:
 *
 * <ul>
 * <li>without drop-out control, which tells how many pixels depend on it
 * <li>with the settings that FreeType has used, so that only the rules for pixels and rounding matter
 * <li>with the settings of {@link HintedGlyph}, which follow the programs of the font where FreeType does not
 * </ul>
 *
 * <p>Rounding also matters without drop-out control. So the pixels that it adds to the image without it are compared
 * separately, and only these have a limit. Larger glyphs are also rendered with the high precision that FreeType uses
 * for small ones.
 */
class DropOutComparisonTest {

    private static final int[] FONT_SIZES = { 6, 8, 9, 12, 13, 16, 27, 50 };
    private static final int GLYPHS = 300; // of each face in a directory, for every size
    private static final int THREADS = 8; // Each one can hold a large font collection in memory.

    /** Largest number of different pixels that drop-out control adds, relative to those that FreeType adds. */
    private static final double SHARE = 0.01;
    /** From 24 pixels per em, FreeType rounds more, which can turn a thin stroke into a drop-out or vice versa. */
    private static final double LOW_PRECISION_SHARE = 0.2;
    private static final int LOW_PRECISION_SIZE = 24;

    /** Differences between images of this library and those of FreeType. */
    private static final class Counts {

        private int glyphs;
        private int differentGlyphs;
        private long filled; // by FreeType
        private int added; // by this library
        private int missing;

        private void compare(CoverageMask expected, CoverageMask actual) {
            glyphs++;
            filled += filled(expected);
            int extra = countExtra(actual, expected);
            int lost = countExtra(expected, actual);
            added += extra;
            missing += lost;
            differentGlyphs += extra + lost > 0 ? 1 : 0;
        }

        private void add(Counts other) {
            glyphs += other.glyphs;
            differentGlyphs += other.differentGlyphs;
            filled += other.filled;
            added += other.added;
            missing += other.missing;
        }

        private void assertRare(double share, String name) {
            assertTrue(added + missing <= share * filled, () -> name + ": " + this);
        }

        @Override
        public String toString() {
            return String.format(Locale.US, "%,d of %,d glyphs differ, %,d pixels more and %,d fewer of %,d",
                    differentGlyphs, glyphs, added, missing, filled);
        }
    }

    private static int filled(CoverageMask mask) {
        int count = 0;
        for (byte coverage : mask.coverage()) {
            count += coverage & 1;
        }
        return count;
    }

    /** Counts pixels that are only in the first mask. */
    private static int countExtra(CoverageMask first, CoverageMask second) {
        return filled(difference(first, second));
    }

    private static boolean isFilled(CoverageMask mask, int x, int y) {
        int column = x - mask.left();
        int row = y - mask.top();
        return column >= 0 && row >= 0 && column < mask.width() && row < mask.height()
                && mask.coverage()[row * mask.width() + column] != 0;
    }

    /** Returns the pixels that are only in the first mask. */
    private static CoverageMask difference(CoverageMask mask, CoverageMask other) {
        byte[] coverage = mask.coverage().clone();
        for (int i = 0; i < coverage.length; i++) {
            if (isFilled(other, mask.left() + i % mask.width(), mask.top() + i / mask.width())) {
                coverage[i] = 0;
            }
        }
        return new CoverageMask(mask.left(), mask.top(), mask.width(), mask.height(), coverage);
    }

    /** Counts for one size. */
    private static final class SizeCounts {

        private final Counts plain = new Counts();
        private final Counts sameSettings = new Counts();
        private final Counts fontSettings = new Counts();
        private final Counts additions = new Counts(); // only what drop-out control adds, with the same settings
        private final Counts precise = new Counts(); // the same, but always with the high precision of FreeType
        private int otherSettings; // glyphs

        private void add(SizeCounts other) {
            plain.add(other.plain);
            sameSettings.add(other.sameSettings);
            fontSettings.add(other.fontSettings);
            additions.add(other.additions);
            precise.add(other.precise);
            otherSettings += other.otherSettings;
        }

        @Override
        public String toString() {
            return "\n  Without drop-out control: " + plain + "\n  Settings of FreeType: " + sameSettings
                    + "\n  Added by drop-out control: " + additions
                    + (precise.glyphs == 0 ? "" : "\n  Added with high precision: " + precise)
                    + "\n  Settings of the font: " + fontSettings
                    + String.format(Locale.US, "\n  Glyphs with other settings than in FreeType: %,d", otherSettings);
        }
    }

    private static final class FontCounts {

        private int faces;
        private int skippedGlyphs; // cannot be hinted, or are too large for FreeType
        private final Map<Integer, SizeCounts> sizes = new TreeMap<>();

        private SizeCounts size(int ppem) {
            return sizes.computeIfAbsent(ppem, _ -> new SizeCounts());
        }

        private void add(FontCounts other) {
            faces += other.faces;
            skippedGlyphs += other.skippedGlyphs;
            other.sizes.forEach((ppem, counts) -> size(ppem).add(counts));
        }
    }

    /** Compares the fonts of a directory, which is the Gradle property {@code comparisonFonts}. */
    @Test
    void comparesFontFiles() throws Exception {
        String directory = System.getProperty("comparisonFonts");
        assumeTrue(directory != null, "The Gradle property comparisonFonts is not set");
        FontCounts total = new FontCounts();
        try (ExecutorService executor = Executors.newFixedThreadPool(THREADS)) {
            List<Future<FontCounts>> results = new ArrayList<>();
            for (Path path : InstalledFonts.list(List.of(Path.of(directory)))) {
                results.add(executor.submit(() -> compareFont(path)));
            }
            for (Future<FontCounts> result : results) {
                total.add(result.get());
            }
        }
        System.out.println(total.faces + " faces, " + total.skippedGlyphs + " glyphs skipped");
        total.sizes.forEach((ppem, counts) -> System.out.println(ppem + " ppem:" + counts));
        assumeTrue(total.faces > 0, "There is no font with TrueType outlines");
        total.sizes.forEach((ppem, counts) -> {
            counts.additions.assertRare(ppem < LOW_PRECISION_SIZE ? SHARE : LOW_PRECISION_SHARE, ppem + " ppem");
            counts.precise.assertRare(SHARE, ppem + " ppem with high precision");
        });
    }

    /** The settings of the font have to keep the thin strokes of a small letter, exactly like in FreeType. */
    @ParameterizedTest
    @CsvSource({ "6, true", "8, true", "13, false" })
    void keepsTheStrokesOfVerdana(int ppem, boolean needsDropOutControl) throws IOException {
        String directory = System.getProperty("comparisonFonts");
        assumeTrue(directory != null, "The Gradle property comparisonFonts is not set");
        Path path = Path.of(directory, "verdana.ttf");
        assumeTrue(Files.exists(path), "There is no Verdana");
        byte[] bytes = Files.readAllBytes(path);
        int glyphId = 48; // M
        HintedGlyph glyph = HintedFace.read(new FontFile(new FontReader(bytes)).directory(0)).atSize(ppem).glyph(glyphId);
        CoverageMask expected;
        try (FreeTypePoints freeType = new FreeTypePoints(bytes)) {
            expected = freeType.load(0, glyphId, ppem, FreeTypeBitmaps::render).orElseThrow().dropOut().orElseThrow();
        }
        CoverageMask mask = MonochromeRasterizer.rasterizeWithDropOutControl(glyph);
        CoverageMask plain = MonochromeRasterizer.rasterize(glyph);
        System.out.println(ppem + " ppem, " + glyph.dropOutControl(0) + ", +" + countExtra(mask, plain));
        assertTrue(filled(expected) > 0);
        assertEquals(0, countExtra(expected, mask) + countExtra(mask, expected));
        assertEquals(needsDropOutControl, countExtra(expected, plain) > 0);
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
        if (images.get().dropOut().isEmpty()) {
            counts.skippedGlyphs++;
            return;
        }
        CoverageMask expected = images.get().dropOut().get();
        CoverageMask plain = MonochromeRasterizer.rasterize(glyph);
        DropOutControl[] nativeControls = images.get().dropOutControls();
        HintedGlyph withSameSettings = HintedGlyphs.withDropOutControl(glyph, nativeControls);
        CoverageMask same = MonochromeRasterizer.rasterizeWithDropOutControl(withSameSettings);
        SizeCounts sizeCounts = counts.size(ppem);
        sizeCounts.plain.compare(expected, plain);
        sizeCounts.sameSettings.compare(expected, same);
        sizeCounts.additions.compare(difference(expected, images.get().plain()), difference(same, plain));
        if (ppem >= LOW_PRECISION_SIZE) {
            sizeCounts.precise.compare(difference(freeType.renderWithDropOutControl(withSameSettings, true),
                    images.get().precise()), difference(same, plain));
        }
        sizeCounts.fontSettings.compare(expected, MonochromeRasterizer.rasterizeWithDropOutControl(glyph));
        for (int i = 0; i < nativeControls.length; i++) {
            if (glyph.dropOutControl(i) != nativeControls[i]) {
                sizeCounts.otherSettings++;
                break;
            }
        }
    }

    /** With several settings, each contour has its own one. */
    @ParameterizedTest
    @CsvSource({
            "1, SIMPLE_WITH_STUBS", "1, SIMPLE", "1, SMART_WITH_STUBS", "1, SMART", "1,",
            "8, SIMPLE_WITH_STUBS", "8, SIMPLE", "8, SMART_WITH_STUBS", "8, SMART", "8,",
            "32, SIMPLE_WITH_STUBS", "32, SIMPLE", "32, SMART_WITH_STUBS", "32, SMART", "32,",
    })
    void comparesGeneratedOutlines(int grid, DropOutControl control) throws IOException {
        for (boolean hasCurves : new boolean[] { false, true }) {
            Random random = new Random(grid);
            Counts plain = new Counts();
            Counts counts = new Counts();
            try (FreeTypePoints freeType = new FreeTypePoints(new byte[1])) {
                for (int i = 0; i < 5000; i++) {
                    HintedGlyph glyph = randomOutline(random, grid, hasCurves, control);
                    CoverageMask expected = freeType.renderWithDropOutControl(glyph, true);
                    plain.compare(expected, MonochromeRasterizer.rasterize(glyph));
                    counts.compare(expected, MonochromeRasterizer.rasterizeWithDropOutControl(glyph));
                }
            }
            String name = "Grid " + grid + ", " + (control == null ? "several settings" : control)
                    + (hasCurves ? ", curves" : ", lines");
            System.out.println(name + "\n  Without drop-out control: " + plain + "\n  With drop-out control: " + counts);
            assertTrue(plain.missing > 9000, name);
            assertTrue(counts.added + counts.missing <= SHARE * plain.missing, () -> name + ": " + counts);
        }
    }

    /** Contours in all directions with many thin parts and tips. */
    private static HintedGlyph randomOutline(Random random, int grid, boolean hasCurves, DropOutControl control) {
        int[] ends = new int[random.nextInt(1, 4)];
        DropOutControl[] controls = new DropOutControl[ends.length];
        int count = 0;
        for (int i = 0; i < ends.length; i++) {
            count += random.nextInt(2, 7);
            ends[i] = count - 1;
            controls[i] = control != null ? control
                    : DropOutControl.values()[random.nextInt(DropOutControl.values().length)];
        }
        boolean[] onCurve = new boolean[count];
        int[] xs = new int[count];
        int[] ys = new int[count];
        for (int i = 0; i < count; i++) {
            onCurve[i] = !hasCurves || random.nextInt(3) > 0;
            xs[i] = random.nextInt(-256 / grid, 256 / grid + 1) * grid;
            ys[i] = random.nextInt(-256 / grid, 256 / grid + 1) * grid;
        }
        return new HintedGlyph(ends, onCurve, xs, ys, 0, controls);
    }
}
