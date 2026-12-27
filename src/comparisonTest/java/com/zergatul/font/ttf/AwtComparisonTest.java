package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;

import static org.junit.jupiter.api.Assertions.assertTrue;

class AwtComparisonTest {

    @Test
    void detectsOnePixelBaselineShift() {
        // Inject a known positioning error to exercise the comparison before we have a renderer.
        Font font = new Font(Font.SANS_SERIF, Font.PLAIN, 32);
        byte[] reference = render(font, 'g', 40);
        byte[] shifted = render(font, 'g', 41);
        CoverageDiff diff = CoverageDiff.compare(reference, shifted);
        assertTrue(diff.differingPixels() > 0, diff::toString);
    }

    private static byte[] render(Font font, int codePoint, int baseline) {
        BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            graphics.setColor(Color.WHITE);
            var glyph = font.createGlyphVector(graphics.getFontRenderContext(), Character.toString(codePoint));
            graphics.drawGlyphVector(glyph, 16, baseline);
        } finally {
            graphics.dispose();
        }
        return ((DataBufferByte) image.getRaster().getDataBuffer()).getData();
    }
}
