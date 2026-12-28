package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compares cubic curves with their {@linkplain QuadraticApproximation quadratic approximation}. Both are rendered with
 * the same settings, but the rasterizer calculates their crossings in different ways. This needs no fonts.
 */
class CubicApproximationTest {

    private static final int UNITS_PER_EM = 1000;
    private static final int SAMPLES = 8;

    @Test
    void generatedOutlines() throws FontFormatException {
        Random random = new Random(34);
        Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(SAMPLES);
        long pixels = 0;
        long differing = 0;
        for (int i = 0; i < 300; i++) {
            CharStringOutline.Builder builder = new CharStringOutline.Builder();
            for (int j = 0; j <= i % 3; j++) {
                double[] c = random.ints(16, -200, 1001).asDoubleStream().toArray();
                builder.moveTo(c[0], c[1]);
                builder.cubicTo(c[2], c[3], c[4], c[5], c[6], c[7]);
                builder.cubicTo(c[8], c[9], c[10], c[11], c[6], c[7]); // a loop
                builder.lineTo(c[12], c[13]);
                builder.cubicTo(c[6], c[7], c[14], c[15], c[0], c[1]);
            }
            Outline outline = builder.build(0);
            GlyphOutline converted = QuadraticApproximation.convert(AwtPath.of(outline), UNITS_PER_EM, 0);
            assertTrue(converted.pointCount() > outline.pointCount());

            double scale = random.nextDouble(8, 100) / UNITS_PER_EM;
            double x = random.nextDouble();
            double y = random.nextDouble();
            CoverageMask expected = rasterizer.rasterize(converted, scale, x, y);
            CoverageMask actual = rasterizer.rasterize(outline, scale, x, y);
            CoverageDiff diff = CoverageDiff.compare(expected, actual);
            // The curves are less than 1/600 of a pixel apart. This can only affect samples close to them, but an
            // almost horizontal curve can pass a whole row of samples in a pixel.
            assertTrue(diff.maxError() <= Math.ceilDiv(255, SAMPLES), "outline " + i + ": " + diff);
            pixels += actual.coverage().length;
            differing += diff.differingPixels();
        }
        assertTrue(differing < pixels / 100, differing + " of " + pixels + " pixels differ");
    }
}
