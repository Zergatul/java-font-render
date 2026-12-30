package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintComparison.Image;
import com.zergatul.font.ttf.HintComparison.Status;
import com.zergatul.font.ttf.HintInspector.Pixels;
import com.zergatul.font.ttf.HintInspector.Subject;
import com.zergatul.font.ttf.HintedRasterizer.Mode;
import com.zergatul.font.ttf.HintedRasterizer.Request;
import com.zergatul.font.ttf.HintedRasterizer.Result;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Tests the texts and images of the hinting window. */
class HintInspectionTest {

    private static final int PIXELS_PER_EM = 10;
    private static final int SAMPLES = 4;

    /** Rounds the height of a box to whole pixels: SVTCA[0], MDAP[1] for the points 2 and 0, and IUP[0]. */
    private static final int[] ROUND_HEIGHT = { 0x00, 0xB1, 0, 2, 0x2F, 0x2F, 0x30 };

    @Test
    void describesTheInstructions() throws FontFormatException {
        ViewerFont font = open(new HintFontBuilder().table("cvt ", 0, 7, 0xFF, 0xFF).table("fpgm", 0x2D)
                .box(0, 500, 500).box(0, 500, 500, 0x00, 0x30).composite(0, 1, 0x31));
        HintReport.FontPart part = HintReport.readFont(font);
        HintReport report = HintReport.of(part, 1);
        assertEquals("     0  00  SVTCA[0]\n     1  30  IUP[0]\n", report.glyph());
        assertEquals("     0  2D  ENDF\n", report.fpgm());
        assertEquals("missing, which is allowed", report.prep());
        assertTrue(report.cvt().endsWith("\n     0       7     -1\n"), report.cvt());
        assertTrue(report.overview().contains("cvt    2 values\n"), report.overview());
        assertTrue(report.overview().contains("stack 256"), report.overview());
        assertTrue(report.overview().contains("Glyph  1: simple, 2 bytes at offset "), report.overview());

        HintReport composite = HintReport.of(part, 2);
        assertEquals("     0  31  IUP[1]\n", composite.glyph());
        assertTrue(composite.overview().contains("composite of glyphs 0, 1, 1 bytes"), composite.overview());
        assertTrue(composite.overview().contains("components are not included"), composite.overview());
        assertSame(report.fpgm(), composite.fpgm());
        assertEquals("exists, but has no instructions", HintReport.of(part, 0).glyph());
    }

    @Test
    void describesMalformedParts() throws FontFormatException {
        ViewerFont font = new TestFont().open(); // Its last glyph is malformed.
        HintReport.FontPart part = HintReport.readFont(font);
        assertTrue(HintReport.of(part, 3).glyph().startsWith("malformed: glyph 3"));
        assertEquals("empty, without a description or instructions", HintReport.of(part, 1).glyph());
        HintComparison comparison = compare(font, 3, 40, Optional.empty());
        assertEquals(4, comparison.images().size());
        assertFailed(comparison.images().get(0), "Cannot read the glyph: ");
        assertFailed(comparison.images().get(1), "Cannot hint ");
        assertTrue(comparison.unhinted().isEmpty());
        assertTrue(comparison.hinted().isEmpty());
    }

    @Test
    void explainsThatCffHasNoInstructions() throws FontFormatException {
        ViewerFont font = new TestFont().cff("CFF ").open();
        HintReport report = HintReport.of(HintReport.readFont(font), 0);
        for (String text : List.of(report.glyph(), report.prep(), report.fpgm(), report.cvt())) {
            assertEquals("The font has CFF outlines, which do not use TrueType instructions.", text);
        }
        CoverageMask mask = new CoverageMask(0, -1, 1, 1, new byte[1]);
        HintComparison comparison = compare(font, 0, 40, Optional.of(
                (_, _) -> new Result(mask, 6, "test", Optional.empty())));
        assertEquals(List.of(Status.DRAWN, Status.FAILED, Status.DRAWN, Status.DRAWN), statuses(comparison));
        assertFailed(comparison.images().get(1), "Cannot hint this font: The font has CFF outlines");
        assertTrue(comparison.unhinted().isPresent());
        assertTrue(comparison.hinted().isEmpty());
        assertTrue(comparison.note().contains("CFF hints"));
    }

    @Test
    void longTextsAreLimited() throws FontFormatException {
        ViewerFont font = open(new HintFontBuilder().table("fpgm", new int[1_000_000])
                .table("cvt ", new int[1_000_000]).box(0, 500, 500));
        HintReport report = HintReport.of(HintReport.readFont(font), 0);
        assertEquals(HintReport.MAX_LINES + 1, report.fpgm().lines().count());
        assertTrue(report.fpgm().endsWith("… stopped at byte 5000 of 1000000\n"));
        assertTrue(report.cvt().endsWith("… stopped at value 50000 of 500000\n"));
    }

    @Test
    void rendersTheSameGlyphAtTheSamePosition() throws FontFormatException {
        ViewerFont font = open(new HintFontBuilder().box(0, 500, 500).box(100, 300, 550));
        List<Request> requests = new ArrayList<>();
        CoverageMask hinted = new CoverageMask(1, -6, 3, 6, new byte[18]);
        HintComparison comparison = compare(font, 1, 35, Optional.of((request, mode) -> {
            requests.add(request);
            return new Result(hinted, 6, mode.toString(),
                    mode == Mode.GRAYSCALE ? Optional.of("stack overflow") : Optional.empty());
        }));
        for (Request request : requests) {
            assertSame(font.file().bytes(), request.file());
            assertEquals(new Request(request.file(), 0, 1, 10, 35), request);
        }
        assertEquals(2, requests.size());

        Image own = comparison.images().getFirst();
        assertEquals(1, own.mask().left());
        assertEquals(-6, own.mask().top());
        assertEquals(128, own.mask().coverage()[0] & 0xFF);
        assertEquals(6, own.advance().orElseThrow());
        assertTrue(comparison.images().get(2).detail().contains("MONOCHROME"));
        assertTrue(comparison.images().get(3).detail().contains("stack overflow"));
        assertEquals(List.of(Status.DRAWN, Status.DRAWN, Status.DRAWN, Status.WARNING), statuses(comparison));
        assertEquals(new OutlineBounds(-1, -7, 7, 1), comparison.area());
        assertEquals("", comparison.note());
        assertEquals(-5.5, comparison.unhinted().orElseThrow().path().getBounds2D().getMinY(), 1e-9);
    }

    @Test
    void onlyHintingMakesTheJavaImagesDifferent() throws FontFormatException {
        ViewerFont font = open(new HintFontBuilder().box(100, 300, 560).box(100, 300, 560, ROUND_HEIGHT));
        HintInspector inspector = new HintInspector(Optional::empty);
        for (int samples : new int[] { 1, 4, 5, 64 }) {
            HintComparison plain = inspector.compare(new Subject(font, 0, PIXELS_PER_EM, samples, Pixels.SAMPLES, 40));
            assertArrayEquals(plain.images().get(0).mask().coverage(), plain.images().get(1).mask().coverage());

            HintComparison rounded = inspector.compare(new Subject(font, 1, PIXELS_PER_EM, samples, Pixels.SAMPLES, 40));
            CoverageMask unhinted = rounded.images().get(0).mask();
            CoverageMask hinted = rounded.images().get(1).mask();
            // 5.6 pixels high in the font, and 6 after hinting. So only the coverage of the top row depends on samples.
            int rows = samples == 1 ? 1 : (int) Math.round(0.6 * samples);
            assertEquals(255.0 * rows / samples, unhinted.coverage()[0] & 0xFF, 1);
            assertEquals(6, hinted.height());
            for (byte coverage : hinted.coverage()) {
                assertEquals(255, coverage & 0xFF);
            }
            assertTrue(rounded.images().get(1).detail().contains(samples + " × " + samples + " samples"));
            assertEquals(-5.6, rounded.unhinted().orElseThrow().bounds().yMin(), 1e-9);
            assertEquals(-6, rounded.hinted().orElseThrow().bounds().yMin(), 1e-9);
        }
    }

    @Test
    void hintedImageCanBeMonochrome() throws FontFormatException {
        // Both sides are at the center of a pixel.
        ViewerFont font = open(new HintFontBuilder().box(150, 300, 560, ROUND_HEIGHT));
        HintInspector inspector = new HintInspector(Optional::empty);
        List<Image> samples = inspector.compare(new Subject(font, 0, PIXELS_PER_EM, 1, Pixels.SAMPLES, 35)).images();
        List<Image> monochrome = inspector.compare(new Subject(font, 0, PIXELS_PER_EM, 1, Pixels.MONOCHROME, 35)).images();
        assertEquals("Java hinted", samples.get(1).title());
        assertEquals("Java hinted, monochrome", monochrome.get(1).title());
        assertEquals(3 * 6, filledPixels(samples.get(1)));
        assertEquals(4 * 6, filledPixels(monochrome.get(1)));
        assertEquals(samples.get(1).advance(), monochrome.get(1).advance());
        assertTrue(monochrome.get(1).detail().contains("no drop-out control"), monochrome.get(1).detail());
        assertFalse(monochrome.get(1).detail().contains("samples"), monochrome.get(1).detail());
        // The unhinted image always uses samples.
        assertSame(samples.get(0), monochrome.get(0));
        List<Image> moreSamples = inspector.compare(new Subject(font, 0, PIXELS_PER_EM, 8, Pixels.MONOCHROME, 35)).images();
        assertNotSame(monochrome.get(0), moreSamples.get(0));
        assertSame(monochrome.get(1), moreSamples.get(1));

        // The number of samples does not limit the size.
        List<Image> large = inspector.compare(new Subject(font, 0, 2048, 64, Pixels.MONOCHROME, 35)).images();
        assertEquals(List.of(Status.FAILED, Status.DRAWN), large.subList(0, 2).stream().map(Image::status).toList());
        HintComparison tooLarge = inspector.compare(new Subject(
                open(new HintFontBuilder().box(0, 9000, 9000)), 0, 1024, 1, Pixels.MONOCHROME, 35));
        assertFailed(tooLarge.images().get(1), "The glyph covers too many pixels.");
    }

    @Test
    void showsDropOutControlOfTheFont() throws FontFormatException {
        // The box goes from 3.3 to 3.45 pixels, between two centers, and is 6 pixels high.
        int[] box = { 0, 0, 0, 100, 1000, 100, 1000, 0, 330, 100, 330, 600, 345, 600, 345, 100 };
        int[] ends = { 3, 7 };
        int[] smart = { 0xB8, 1, 0xFF, 0x85, 0xB0, 4, 0x8D }; // PUSHW[0] 511, SCANCTRL, PUSHB[0] 4, SCANTYPE
        ViewerFont font = open(new HintFontBuilder().table("prep", smart)
                .polygons(ends, box).polygons(ends, box, 0xB0, 0, 0x85) // PUSHB[0] 0, SCANCTRL
                .composite(0, 1, null).glyph(new byte[0]));
        HintInspector inspector = new HintInspector(Optional::empty);
        Image plain = draw(inspector, font, 0, Pixels.MONOCHROME);
        Image complete = draw(inspector, font, 0, Pixels.MONOCHROME_WITH_DROP_OUT_CONTROL);
        assertEquals(10, filledPixels(plain));
        assertEquals(15, filledPixels(complete));
        assertEquals(plain.title(), complete.title());
        assertTrue(plain.detail().contains("\nOne bit per pixel, no drop-out control, "), plain.detail());
        assertTrue(complete.detail().contains("\nDrop-out control: smart, including stubs, +5 px\nOne bit per pixel, "),
                complete.detail());

        Image disabled = draw(inspector, font, 1, Pixels.MONOCHROME_WITH_DROP_OUT_CONTROL);
        assertEquals(10, filledPixels(disabled));
        assertTrue(disabled.detail().contains("\nDrop-out control: off in the font\n"), disabled.detail());
        Image composite = draw(inspector, font, 2, Pixels.MONOCHROME_WITH_DROP_OUT_CONTROL);
        assertTrue(composite.detail().contains("smart, including stubs / off, +5 px"), composite.detail());
        Image empty = draw(inspector, font, 3, Pixels.MONOCHROME_WITH_DROP_OUT_CONTROL);
        assertTrue(empty.detail().contains("Drop-out control: no contours"), empty.detail());
    }

    private static Image draw(HintInspector inspector, ViewerFont font, int glyphId, Pixels pixels) {
        return inspector.compare(new Subject(font, glyphId, PIXELS_PER_EM, 1, pixels, 35)).images().get(1);
    }

    private static int filledPixels(Image image) {
        int count = 0;
        for (byte coverage : image.mask().coverage()) {
            count += coverage & 1;
        }
        return count;
    }

    @Test
    void comparesAdvanceWidths() throws FontFormatException {
        ViewerFont font = open(new HintFontBuilder().table("hmtx", 2, 0x3A, 0, 100).box(100, 300, 560)); // 570 units
        HintComparison comparison = compare(font, 0, 40, Optional.of((_, mode) -> new Result(
                CoverageMask.EMPTY, mode == Mode.MONOCHROME ? 7 : 5, "test", Optional.empty())));
        double[] advances = { 5.7, 6, 7, 5 };
        for (int i = 0; i < advances.length; i++) {
            Image image = comparison.images().get(i);
            assertEquals(advances[i], image.advance().orElseThrow(), 1e-9);
            assertEquals(advances[i] - 5.7, comparison.advanceChange(image).orElseThrow(), 1e-9);
        }
    }

    @Test
    void failuresOfHintingAreShown() throws FontFormatException {
        int[] pop = { 0x21 }; // without a value
        assertHintingFails(new HintFontBuilder().table("fpgm", pop).box(0, 500, 500), "Cannot hint this font: ");
        assertHintingFails(new HintFontBuilder().table("prep", pop).box(0, 500, 500), "Cannot hint at this size: ");
        assertHintingFails(new HintFontBuilder().box(0, 500, 500, pop), "Cannot hint the glyph: ");
    }

    private static void assertHintingFails(HintFontBuilder builder, String expected) throws FontFormatException {
        CoverageMask mask = new CoverageMask(0, -1, 1, 1, new byte[1]);
        HintComparison comparison = compare(open(builder), 0, 40, Optional.of(
                (_, _) -> new Result(mask, 6, "test", Optional.empty())));
        assertEquals(List.of(Status.DRAWN, Status.FAILED, Status.DRAWN, Status.DRAWN), statuses(comparison));
        assertFailed(comparison.images().get(1), expected);
        assertTrue(comparison.unhinted().isPresent());
        assertTrue(comparison.hinted().isEmpty());
    }

    @Test
    void explainsThatPrepDisablesInstructions() throws FontFormatException {
        // PUSHB[1] 1 1, INSTCTRL
        ViewerFont font = open(new HintFontBuilder().table("prep", 0xB1, 1, 1, 0x8E).box(100, 300, 560, ROUND_HEIGHT));
        HintComparison comparison = compare(font, 0, 40, Optional.empty());
        assertTrue(comparison.images().get(1).detail().contains("prep disables"));
        assertArrayEquals(comparison.images().get(0).mask().coverage(), comparison.images().get(1).mask().coverage());
    }

    @Test
    void expensiveImagesAreNotRendered() throws FontFormatException {
        ViewerFont font = open(new HintFontBuilder().box(0, 1000, 1000, ROUND_HEIGHT));
        HintInspector inspector = new HintInspector(Optional::empty);
        HintComparison comparison = inspector.compare(new Subject(font, 0, 1024, 64, Pixels.SAMPLES, 40));
        for (Image image : comparison.images().subList(0, 2)) {
            assertFailed(image, "Rendering would take too long.");
            assertTrue(image.advance().isPresent());
        }
        assertTrue(comparison.area().yMin() <= -1024); // the outlines are still known
        comparison = inspector.compare(new Subject(font, 0, 1024, 8, Pixels.SAMPLES, 40));
        assertEquals(Status.DRAWN, comparison.images().get(1).status());
    }

    @Test
    void preparesFontsAndSizesOnce() throws FontFormatException {
        ViewerFont font = open(new HintFontBuilder().box(0, 500, 500).box(100, 300, 560, ROUND_HEIGHT));
        List<Request> requests = new ArrayList<>();
        int[] searches = { 0 };
        HintInspector inspector = new HintInspector(() -> {
            searches[0]++;
            return Optional.of((request, _) -> {
                requests.add(request);
                return new Result(CoverageMask.EMPTY, 6, "test", Optional.empty());
            });
        });
        assertEquals(0, searches[0]);
        HintComparison first = inspector.compare(new Subject(font, 1, 10, 4, Pixels.SAMPLES, 40));
        HintComparison other = inspector.compare(new Subject(font, 1, 10, 8, Pixels.SAMPLES, 40)); // only other samples
        assertEquals(2, requests.size());
        assertSame(first.hinted().orElseThrow(), other.hinted().orElseThrow());
        assertSame(first.unhinted().orElseThrow(), other.unhinted().orElseThrow());
        for (int i = 0; i < 2; i++) {
            assertNotSame(first.images().get(i), other.images().get(i));
            assertSame(first.images().get(i + 2), other.images().get(i + 2));
        }
        HintComparison previous = other;
        other = inspector.compare(new Subject(font, 1, 10, 8, Pixels.SAMPLES, 35)); // only another interpreter
        assertEquals(4, requests.size());
        assertSame(first.hinted().orElseThrow(), other.hinted().orElseThrow());
        for (int i = 0; i < 2; i++) {
            assertSame(previous.images().get(i), other.images().get(i));
            assertNotSame(previous.images().get(i + 2), other.images().get(i + 2));
        }

        inspector.compare(new Subject(font, 0, 10, 8, Pixels.SAMPLES, 35));
        inspector.compare(new Subject(font, 1, 20, 8, Pixels.SAMPLES, 35));
        assertEquals(8, requests.size());
        assertEquals(20, requests.getLast().pixelsPerEm());
        assertEquals(1, searches[0]);
        // Going back gives the same result as at first.
        assertArrayEquals(first.images().get(1).mask().coverage(),
                inspector.compare(new Subject(font, 1, 10, 4, Pixels.SAMPLES, 40)).images().get(1).mask().coverage());
    }

    @Test
    void missingNativeDependenciesDoNotPreventJavaRendering() throws FontFormatException {
        ViewerFont font = open(new HintFontBuilder().box(0, 500, 500));
        HintInspector inspector = new HintInspector(() -> {
            throw new NoClassDefFoundError("missing binding");
        });
        HintComparison result = inspector.compare(new Subject(font, 0, 10, 4, Pixels.SAMPLES, 35));
        assertEquals(List.of(Status.DRAWN, Status.DRAWN, Status.FAILED, Status.FAILED), statuses(result));
        assertTrue(result.images().get(2).detail().contains("missing binding"));
    }

    @Test
    void failuresOfTheRendererAreShown() throws FontFormatException {
        ViewerFont font = open(new HintFontBuilder().box(0, 500, 500));
        assertTrue(HintedRasterizer.find().isEmpty()); // These tests do not have the native library.
        assertDetails(font, Optional.empty(), HintInspector.UNAVAILABLE);
        assertDetails(font, Optional.of((_, _) -> {
            throw new IOException("rejected");
        }), "rejected");
        assertDetails(font, Optional.of((_, _) -> {
            throw new UnsatisfiedLinkError("no library");
        }), "Cannot load the native library: java.lang.UnsatisfiedLinkError: no library");
    }

    private static void assertDetails(ViewerFont font, Optional<HintedRasterizer> rasterizer, String expected) {
        HintComparison comparison = compare(font, 0, 40, rasterizer);
        assertEquals(List.of(Status.DRAWN, Status.DRAWN, Status.FAILED, Status.FAILED), statuses(comparison));
        for (Image image : comparison.images().subList(2, 4)) {
            assertTrue(image.mask().isEmpty());
            assertEquals(expected, image.detail());
        }
    }

    @Test
    void explainsBearingsThatMoveTheGlyph() throws FontFormatException {
        ViewerFont font = open(new HintFontBuilder().table("hmtx", 2, 88, 0, 120).box(20, 500, 500));
        HintComparison comparison = compare(font, 0, 40, Optional.empty());
        assertTrue(comparison.note().contains("by 100 units"));
        assertEquals(0.2, comparison.unhinted().orElseThrow().bounds().xMin(), 1e-9);
        assertEquals(1.2, comparison.hinted().orElseThrow().bounds().xMin(), 1.0 / 32);
    }

    private static HintComparison compare(
            ViewerFont font, int glyphId, int interpreter, Optional<HintedRasterizer> rasterizer) {
        return new HintInspector(() -> rasterizer).compare(
                new Subject(font, glyphId, PIXELS_PER_EM, SAMPLES, Pixels.SAMPLES, interpreter));
    }

    private static List<Status> statuses(HintComparison comparison) {
        return comparison.images().stream().map(Image::status).toList();
    }

    private static void assertFailed(Image image, String expected) {
        assertEquals(Status.FAILED, image.status());
        assertTrue(image.mask().isEmpty());
        assertTrue(image.detail().startsWith(expected), image.detail());
    }

    private static ViewerFont open(HintFontBuilder font) throws FontFormatException {
        return new ViewerFile(Path.of("test.ttf"), font.build()).openFace(0);
    }
}
