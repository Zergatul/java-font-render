package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintedRasterizer.Mode;
import com.zergatul.font.ttf.HintedRasterizer.Request;
import com.zergatul.font.ttf.HintedRasterizer.Result;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Tests the texts and images of the hinting dialog, which itself needs a screen. */
class HintInspectionTest {

    private static final RenderSettings SETTINGS = new RenderSettings(10, 4, 4, 1, 0.5, 0.25);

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
        HintComparison comparison = HintComparison.create(font, 3, SETTINGS, 40, Optional.empty());
        assertTrue(comparison.images().getFirst().isProblem());
        assertTrue(comparison.images().getFirst().detail().startsWith("Cannot read the glyph: "));
    }

    @Test
    void explainsThatCffHasNoInstructions() throws FontFormatException {
        ViewerFont font = new TestFont().cff("CFF ").open();
        HintReport report = HintReport.of(HintReport.readFont(font), 0);
        for (String text : List.of(report.glyph(), report.prep(), report.fpgm(), report.cvt())) {
            assertEquals("The font has CFF outlines, which do not use TrueType instructions.", text);
        }
        HintComparison comparison = HintComparison.create(font, 0, SETTINGS, 40, Optional.empty());
        assertFalse(comparison.images().getFirst().isProblem());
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
        HintComparison comparison = HintComparison.create(font, 1, SETTINGS, 35, Optional.of((request, mode) -> {
            requests.add(request);
            return new Result(hinted, 6, mode.toString(),
                    mode == Mode.GRAYSCALE ? Optional.of("stack overflow") : Optional.empty());
        }));
        for (Request request : requests) {
            assertSame(font.file().bytes(), request.file());
            assertEquals(new Request(request.file(), 0, 1, 10, 35), request);
        }
        assertEquals(2, requests.size());

        HintComparison.Image own = comparison.images().getFirst();
        assertEquals(1, own.mask().left()); // without the offset
        assertEquals(-6, own.mask().top());
        assertEquals(128, own.mask().coverage()[0] & 0xFF);
        assertEquals(6, own.advance().orElseThrow());
        assertTrue(comparison.images().get(1).detail().contains("MONOCHROME"));
        assertFalse(comparison.images().get(1).isProblem());
        assertTrue(comparison.images().get(2).detail().contains("stack overflow"));
        assertTrue(comparison.images().get(2).isProblem());
        assertEquals(new OutlineBounds(-1, -7, 7, 1), comparison.area());
        assertEquals("", comparison.note());
        assertEquals(-5.5, comparison.outline().orElseThrow().getBounds2D().getMinY(), 1e-9);
    }

    @Test
    void failuresOfTheRendererAreShown() throws FontFormatException {
        ViewerFont font = open(new HintFontBuilder().box(0, 500, 500));
        assertTrue(HintedRasterizer.find().isEmpty()); // These tests do not have the native library.
        assertDetails(font, Optional.empty(), HintComparison.UNAVAILABLE);
        assertDetails(font, Optional.of((_, _) -> {
            throw new IOException("rejected");
        }), "rejected");
        assertDetails(font, Optional.of((_, _) -> {
            throw new UnsatisfiedLinkError("no library");
        }), "Cannot load the native library: java.lang.UnsatisfiedLinkError: no library");
    }

    private static void assertDetails(ViewerFont font, Optional<HintedRasterizer> rasterizer, String expected) {
        HintComparison comparison = HintComparison.create(font, 0, SETTINGS, 40, rasterizer);
        assertFalse(comparison.images().getFirst().isProblem());
        for (HintComparison.Image image : comparison.images().subList(1, 3)) {
            assertTrue(image.isProblem());
            assertTrue(image.mask().isEmpty());
            assertEquals(expected, image.detail());
        }
    }

    @Test
    void explainsBearingsThatMoveTheGlyph() throws FontFormatException {
        ViewerFont font = open(new HintFontBuilder().table("hmtx", 2, 88, 0, 50).box(20, 500, 500));
        assertTrue(HintComparison.create(font, 0, SETTINGS, 40, Optional.empty()).note().contains("by 30 units"));
    }

    @Test
    void paintsAllImagesAligned() throws FontFormatException {
        ViewerFont font = open(new HintFontBuilder().box(0, 500, 500));
        byte[] coverage = new byte[25];
        Arrays.fill(coverage, (byte) 255);
        HintComparison comparison = HintComparison.create(font, 0, SETTINGS, 40, Optional.of(
                (_, _) -> new Result(new CoverageMask(0, -5, 5, 5, coverage), 6, "test", Optional.empty())));
        ComparisonView view = new ComparisonView();
        view.show(ComparisonView.Content.of(comparison));
        view.setOutlineVisible(false);
        view.setSize(916, 400);
        layOut(view);
        BufferedImage image = new BufferedImage(916, 400, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        view.paint(graphics);
        graphics.dispose();

        // Every panel is 300 wide with a gap of 8, so equal glyphs look the same.
        int ink = 0;
        for (int y = 40; y < 300; y++) {
            for (int x = 0; x < 300; x++) {
                assertEquals(image.getRGB(x, y), image.getRGB(x + 308, y));
                assertEquals(image.getRGB(x, y), image.getRGB(x + 616, y));
                ink += new Color(image.getRGB(x, y)).equals(Theme.INK) ? 1 : 0;
            }
        }
        assertTrue(ink > 1000, "ink: " + ink);
        view.show(null); // paints nothing
        view.paint(image.createGraphics());
    }

    private static void layOut(Container container) {
        container.doLayout();
        for (Component component : container.getComponents()) {
            if (component instanceof Container child) {
                layOut(child);
            }
        }
    }

    private static ViewerFont open(HintFontBuilder font) throws FontFormatException {
        return new ViewerFile(Path.of("test.ttf"), font.build()).openFace(0);
    }
}
