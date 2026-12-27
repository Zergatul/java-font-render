package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Paints into images, with and without display scaling. */
class GlyphPainterTest {

    private static final int SIZE = 240;

    // The square is 4 pixels wide and high. Its top left corner is at (4.75, -4.5).
    private static final GlyphRender RENDER = GlyphRenderTest.render(
            GlyphRenderTest.square(1, 0), new RenderSettings(4, 2, 4, 2, 0.75, -0.5));

    @ParameterizedTest
    @CsvSource({ "20, 1", "17.3, 1", "11.7, 1.5", "2, 1", "1, 2" })
    void pixelsShowTheirCoverage(double zoom, double displayScale) {
        Viewport viewport = new Viewport(zoom, 10.4, 130.7);
        BufferedImage image = paint(viewport, displayScale, EnumSet.noneOf(Overlay.class));
        for (int y = -6; y <= 1; y++) {
            for (int x = 3; x <= 10; x++) {
                int coverage = RENDER.coverageAt(x, y).orElseThrow();
                int deviceX = (int) (viewport.toScreenX(x + 0.5) * displayScale);
                int deviceY = (int) (viewport.toScreenY(y + 0.5) * displayScale);
                int expected = 255 + Math.round((Theme.INK.getRed() - 255) * coverage / 255f);
                assertEquals(expected, new Color(image.getRGB(deviceX, deviceY)).getRed(),
                        "pixel " + x + ", " + y);
            }
        }
    }

    @ParameterizedTest
    @CsvSource({ "20, 1", "17.3, 1.25", "7, 1.5" })
    void linesFollowTheFractionalPosition(double zoom, double displayScale) {
        Viewport viewport = new Viewport(zoom, 10.4, 130.7);
        double middleY = viewport.toScreenY(-2.5) * displayScale;

        BufferedImage outline = paint(viewport, displayScale, EnumSet.of(Overlay.OUTLINE));
        assertLine(Overlay.OUTLINE.color, outline, viewport.toScreenX(4.75) * displayScale, middleY);
        assertLine(Overlay.OUTLINE.color, outline, viewport.toScreenX(8.75) * displayScale, middleY);

        BufferedImage bounds = paint(viewport, displayScale, EnumSet.of(Overlay.COMPUTED_BOUNDS));
        assertLine(Overlay.COMPUTED_BOUNDS.color, bounds, viewport.toScreenX(4.75) * displayScale, middleY);
        assertLine(Overlay.COMPUTED_BOUNDS.color, bounds, viewport.toScreenX(8.75) * displayScale, middleY);
    }

    @Test
    void samplesAreCentered() {
        BufferedImage without = paint(new Viewport(24, 0, 144), 1, EnumSet.noneOf(Overlay.class));
        BufferedImage with = paint(new Viewport(24, 0, 144), 1, EnumSet.of(Overlay.SAMPLES));
        // Pixel (5, -3) starts at (120, 72). Its samples are 6 and 18 screen units away from its sides.
        for (int y = 72; y < 96; y++) {
            for (int x = 120; x < 144; x++) {
                boolean sample = isAround(x - 120, 6, 18) && isAround(y - 72, 6, 18);
                assertEquals(sample, with.getRGB(x, y) != without.getRGB(x, y), x + ", " + y);
            }
        }
    }

    @Test
    void paintsAtExtremeZoom() {
        for (double zoom : new double[] { Viewport.MIN_ZOOM, Viewport.MAX_ZOOM }) {
            BufferedImage image = paint(new Viewport(zoom, 0, 0).pan(-5 * zoom, 3 * zoom), 1,
                    EnumSet.allOf(Overlay.class));
            assertTrue(image.getWidth() > 0);
        }
    }

    private static boolean isAround(int value, int... centers) {
        for (int center : centers) {
            if (value == center - 1 || value == center) {
                return true;
            }
        }
        return false;
    }

    /** Checks that the strongest color near a vertical line is within half a device pixel of its position. */
    private static void assertLine(Color color, BufferedImage image, double x, double y) {
        double weight = 0;
        double sum = 0;
        for (int i = (int) x - 5; i <= (int) x + 5; i++) {
            // Only the line is saturated. Paper, ink and halos are nearly gray.
            Color actual = new Color(image.getRGB(i, (int) y));
            int max = Math.max(actual.getRed(), Math.max(actual.getGreen(), actual.getBlue()));
            int min = Math.min(actual.getRed(), Math.min(actual.getGreen(), actual.getBlue()));
            int saturation = max - min > 40 ? max - min : 0;
            weight += saturation;
            sum += saturation * (i + 0.5);
        }
        assertTrue(weight > 0, "no line in color " + color + " at " + x);
        assertEquals(x, sum / weight, 0.5);
    }

    private static BufferedImage paint(Viewport viewport, double displayScale, Set<Overlay> overlays) {
        int size = (int) Math.ceil(SIZE * displayScale);
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Theme.PAPER);
        graphics.fillRect(0, 0, size, size);
        graphics.scale(displayScale, displayScale);
        GlyphPainter.paint(graphics, SIZE, SIZE, viewport, RENDER, overlays, null);
        graphics.dispose();
        return image;
    }
}
