package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.awt.geom.Path2D;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RasterizerComparisonTest {

    @Test
    void matchesNonZeroWindingAtSubpixelCenters() {
        // Fractional coordinates make samples landing exactly on an edge unlikely. The regular
        // tests specify how to resolve ties, independently of AWT's boundary conventions.
        Random random = new Random(8);
        for (int i = 0; i < 48; i++) {
            int samples = 1 << (i % 4);
            int contours = 1 + i % 3;
            int[] ends = new int[contours];
            double[] xs = new double[contours * 6];
            double[] ys = new double[xs.length];
            boolean[] onCurve = new boolean[xs.length];
            Path2D.Double path = new Path2D.Double(Path2D.WIND_NON_ZERO);
            for (int j = 0; j < contours; j++) {
                int start = j * 6;
                ends[j] = start + 5;
                for (int p = start; p <= ends[j]; p++) {
                    xs[p] = random.nextDouble(-7, 7);
                    ys[p] = random.nextDouble(-7, 7);
                }
                onCurve[start] = onCurve[start + 2] = onCurve[start + 3] = onCurve[start + 5] = true;
                path.moveTo(xs[start], ys[start]);
                path.quadTo(xs[start + 1], ys[start + 1], xs[start + 2], ys[start + 2]);
                path.lineTo(xs[start + 3], ys[start + 3]);
                path.quadTo(xs[start + 4], ys[start + 4], xs[start + 5], ys[start + 5]);
                path.closePath();
            }

            GlyphOutline outline = new GlyphOutline(ends, onCurve, xs, ys, false, 0);
            GlyphPosition position = GlyphPosition.unrestricted(0.25, -0.375);
            PlacedMask placed = new ReferenceSupersamplingRasterizer(samples).rasterizeAt(outline, 1, position);
            CoverageMask mask = placed.mask();
            for (int y = -8; y < 8; y++) {
                for (int x = -8; x < 8; x++) {
                    int count = 0;
                    for (int sy = 0; sy < samples; sy++) {
                        for (int sx = 0; sx < samples; sx++) {
                            double px = x + (sx + 0.5) / samples;
                            double py = y + (sy + 0.5) / samples;
                            if (path.contains(px - 0.25, -0.375 - py)) {
                                count++;
                            }
                        }
                    }
                    int expected = (int) Math.round(255.0 * count / (samples * samples));
                    int col = x - placed.left();
                    int row = y - placed.top();
                    int actual = col >= 0 && row >= 0 && col < mask.width() && row < mask.height()
                            ? Byte.toUnsignedInt(mask.coverage()[row * mask.width() + col]) : 0;
                    assertEquals(expected, actual, "case " + i + ", pixel (" + x + ", " + y + ")");
                }
            }
        }
    }
}
