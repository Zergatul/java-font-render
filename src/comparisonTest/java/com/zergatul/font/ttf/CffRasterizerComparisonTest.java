package com.zergatul.font.ttf;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import java.io.IOException;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Renders the cubic outlines of real CFF and CFF2 fonts directly, and with a {@linkplain QuadraticApproximation
 * quadratic approximation}. This needs no other renderer, but uses the same fonts as the other comparisons, see
 * {@link FontTools#fonts}.
 */
@Execution(ExecutionMode.CONCURRENT)
class CffRasterizerComparisonTest {

    private static final int SAMPLES = 8;

    /** Limits the time for large fonts. */
    private static final int MAX_GLYPHS = 2000;

    @Test
    void cubicCurvesMatchTheirQuadraticApproximation() throws IOException {
        Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(SAMPLES);
        Map<FontFace.OutlineFormat, Integer> faces = new EnumMap<>(FontFace.OutlineFormat.class);
        int glyphs = 0;
        long pixels = 0;
        long differing = 0;
        int maxError = 0;
        for (Path path : FontTools.fonts()) {
            FontFile file = new FontFile(FontReader.open(path));
            for (int i = 0; i < file.faceCount(); i++) {
                if (!file.directory(i).isCff()) {
                    continue;
                }
                FontFace face = file.face(i);
                try {
                    face.checkOutlines();
                } catch (FontFormatException e) {
                    continue; // The comparisons with fontTools check which tables and glyphs are supported.
                }
                faces.merge(face.outlineFormat(), 1, Integer::sum);
                int step = Math.ceilDiv(face.numGlyphs(), MAX_GLYPHS);
                for (int glyphId = 0; glyphId < face.numGlyphs(); glyphId += step) {
                    FaceOutline outline;
                    try {
                        outline = face.outline(glyphId);
                    } catch (FontFormatException e) {
                        continue;
                    }
                    GlyphOutline converted = QuadraticApproximation.convert(
                            AwtPath.of(outline), face.unitsPerEm(), glyphId);
                    double scale = (12 + glyphId % 50) / (double) face.unitsPerEm();
                    double fraction = glyphId % 7 / 7.0;
                    CoverageMask nativeMask = rasterizer.rasterize(outline, scale, fraction, 0.3);
                    CoverageDiff diff = CoverageDiff.compare(rasterizer.rasterize(converted, scale, fraction, 0.3),
                            nativeMask);
                    // One row or column of samples in a pixel, for curves that are almost horizontal or vertical
                    assertTrue(diff.maxError() <= Math.ceilDiv(255, SAMPLES),
                            path + ", face " + i + ", glyph " + glyphId + ": " + diff);
                    glyphs++;
                    differing += diff.differingPixels();
                    maxError = Math.max(maxError, diff.maxError());
                    pixels += nativeMask.coverage().length;
                }
            }
        }
        Assumptions.assumeFalse(faces.isEmpty(), "There are no fonts with a CFF or CFF2 table");
        System.out.println("Rendered " + glyphs + " glyphs with cubic and quadratic curves. Faces: " + faces + ". "
                + differing + " of " + pixels + " pixels differ by up to " + maxError);
        assertTrue(differing < pixels / 100);
    }
}
