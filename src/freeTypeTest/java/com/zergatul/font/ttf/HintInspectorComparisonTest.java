package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintComparison.Image;
import com.zergatul.font.ttf.HintComparison.Status;
import com.zergatul.font.ttf.HintInspector.Pixels;
import com.zergatul.font.ttf.HintInspector.Subject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Compares the images of the hinting window with each other, using the native library. */
class HintInspectorComparisonTest {

    /** Rounds the height of a box to whole pixels: SVTCA[0], MDAP[1] for the points 2 and 0, and IUP[0]. */
    private static final int[] ROUND_HEIGHT = { 0x00, 0xB1, 0, 2, 0x2F, 0x2F, 0x30 };

    @ParameterizedTest
    @ValueSource(ints = { 9, 10, 13, 24, 100 })
    void hintedImagesMatchFreeType(int pixelsPerEm) throws FontFormatException {
        // The declared left side bearing is another one than in the outline, which moves hinted glyphs.
        ViewerFont font = new ViewerFile(Path.of("test.ttf"), new HintFontBuilder().table("hmtx", 2, 88, 0, 170)
                .box(130, 367, 560, ROUND_HEIGHT).build()).openFace(0);
        HintInspector inspector = new HintInspector(HintedRasterizer::find);

        // One sample at the center of each pixel is the rule for monochrome, apart from drop-out control. If an edge is
        // exactly at the center, FreeType fills the pixel on both sides of a shape. No edge is at any of these sizes.
        HintComparison single = inspector.compare(new Subject(font, 0, pixelsPerEm, 1, Pixels.SAMPLES, 35));
        for (Image image : single.images()) {
            assertEquals(Status.DRAWN, image.status(), image.detail());
        }
        HintComparison exact = inspector.compare(new Subject(font, 0, pixelsPerEm, 64, Pixels.SAMPLES, 35));
        assertEquals(single.images().get(1).advance(), single.images().get(2).advance());
        assertEquals(single.images().get(1).advance(), single.images().get(3).advance());
        OutlineBounds area = exact.area();
        for (int y = (int) area.yMin(); y < area.yMax(); y++) {
            for (int x = (int) area.xMin(); x < area.xMax(); x++) {
                String position = "at " + x + ", " + y;
                assertEquals(coverage(single.images().get(2), x, y), coverage(single.images().get(1), x, y), position);
                assertEquals(coverage(exact.images().get(3), x, y), coverage(exact.images().get(1), x, y), 3, position);
            }
        }
    }

    /** The sides and the top go through the centers of pixels, which only the monochrome image fills on every side. */
    @Test
    void monochromeImageMatchesFreeType() throws FontFormatException {
        ViewerFont font = new ViewerFile(Path.of("test.ttf"), new HintFontBuilder().box(150, 300, 550).build())
                .openFace(0);
        HintInspector inspector = new HintInspector(HintedRasterizer::find);
        List<Image> images = inspector.compare(new Subject(font, 0, 10, 1, Pixels.MONOCHROME, 35)).images();
        assertEquals(Status.DRAWN, images.get(2).status(), images.get(2).detail());
        assertEquals(0, CoverageDiff.compare(images.get(2).mask(), images.get(1).mask()).differingPixels());
        Image samples = inspector.compare(new Subject(font, 0, 10, 1, Pixels.SAMPLES, 35)).images().get(1);
        assertEquals(6, CoverageDiff.compare(images.get(2).mask(), samples.mask()).differingPixels());
    }

    /** The strokes of a frame are between two centers, so nothing is left of them without drop-out control. */
    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 4, 5 })
    void dropOutControlMatchesFreeType(int scanType) throws FontFormatException {
        ViewerFont font = new ViewerFile(Path.of("test.ttf"), new HintFontBuilder()
                // PUSHW[0] 511, SCANCTRL, PUSHB[0] type, SCANTYPE
                .table("prep", 0xB8, 1, 0xFF, 0x85, 0xB0, scanType, 0x8D)
                .polygons(new int[] { 3, 7 }, new int[] { 160, 160, 160, 540, 540, 540, 540, 160,
                        230, 200, 460, 200, 460, 460, 230, 460 }).build()).openFace(0);
        HintInspector inspector = new HintInspector(HintedRasterizer::find);
        List<Image> images = inspector.compare(
                new Subject(font, 0, 10, 1, Pixels.MONOCHROME_WITH_DROP_OUT_CONTROL, 35)).images();
        assertTrue(images.get(1).detail().contains(", +8 px"), images.get(1).detail());
        assertEquals(0, CoverageDiff.compare(images.get(2).mask(), images.get(1).mask()).differingPixels());
        Image plain = inspector.compare(new Subject(font, 0, 10, 1, Pixels.MONOCHROME, 35)).images().get(1);
        assertEquals(8, CoverageDiff.compare(images.get(2).mask(), plain.mask()).differingPixels());
    }

    private static int coverage(Image image, int x, int y) {
        CoverageMask mask = image.mask();
        int column = x - mask.left();
        int row = y - mask.top();
        return column < 0 || row < 0 || column >= mask.width() || row >= mask.height()
                ? 0 : Byte.toUnsignedInt(mask.coverage()[row * mask.width() + column]);
    }
}
