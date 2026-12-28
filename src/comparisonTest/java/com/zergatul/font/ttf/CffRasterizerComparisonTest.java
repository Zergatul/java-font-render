package com.zergatul.font.ttf;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Renders the cubic outlines of real fonts directly, and after the viewer has converted them to quadratic curves. This
 * needs no other renderer, but uses the same fonts as the other comparisons, see {@link FontTools#fonts}.
 */
@Execution(ExecutionMode.CONCURRENT)
class CffRasterizerComparisonTest {

    private static final int SAMPLES = 8;

    /** Limits the time for large fonts. */
    private static final int MAX_GLYPHS = 2000;

    @Test
    void cubicCurvesMatchTheirQuadraticApproximation() throws IOException {
        Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(SAMPLES);
        int faces = 0;
        int glyphs = 0;
        long pixels = 0;
        long differing = 0;
        int maxError = 0;
        for (Path path : FontTools.fonts()) {
            FontFile file = new FontFile(FontReader.open(path));
            for (int face = 0; face < file.faceCount(); face++) {
                if (file.directory(face).find("CFF ").isEmpty()) {
                    continue;
                }
                CffTable table = CffTable.read(file.directory(face));
                faces++;
                int step = Math.ceilDiv(table.numGlyphs(), MAX_GLYPHS);
                for (int glyphId = 0; glyphId < table.numGlyphs(); glyphId += step) {
                    CharStringOutline outline;
                    try {
                        outline = table.outline(glyphId);
                    } catch (FontFormatException e) {
                        continue; // CffOutlineComparisonTest checks which glyphs are supported.
                    }
                    // Fonts have 1000 units per em, or a few more. The matrix does not matter for this comparison.
                    GlyphOutline converted = CffOutline.convert(AwtPath.of(outline), 1000, glyphId);
                    double scale = (12 + glyphId % 50) / 1000.0;
                    double fraction = glyphId % 7 / 7.0;
                    CoverageMask nativeMask = rasterizer.rasterize(outline, scale, fraction, 0.3);
                    CoverageDiff diff = CoverageDiff.compare(rasterizer.rasterize(converted, scale, fraction, 0.3),
                            nativeMask);
                    // One row or column of samples in a pixel, for curves that are almost horizontal or vertical
                    assertTrue(diff.maxError() <= Math.ceilDiv(255, SAMPLES),
                            path + ", face " + face + ", glyph " + glyphId + ": " + diff);
                    glyphs++;
                    differing += diff.differingPixels();
                    maxError = Math.max(maxError, diff.maxError());
                    pixels += nativeMask.coverage().length;
                }
            }
        }
        Assumptions.assumeTrue(faces > 0, "There are no fonts with a CFF table");
        System.out.println("Rendered " + glyphs + " glyphs in " + faces + " CFF faces with cubic and quadratic curves. "
                + differing + " of " + pixels + " pixels differ by up to " + maxError);
        assertTrue(differing < pixels / 100);
    }
}
