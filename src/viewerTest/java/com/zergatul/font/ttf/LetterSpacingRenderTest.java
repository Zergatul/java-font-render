package com.zergatul.font.ttf;

import com.zergatul.font.ttf.PlacedTextLine.PlacedGlyph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines with letter spacing. At 10 pixels per em, "p" is a square from 1, -2 to 6, 3, "s" is blank, all advances are 6
 * unless noted otherwise, and two "p" are a standard ligature that looks like a single one.
 */
class LetterSpacingRenderTest {

    private static final int PLAIN = 2;
    private static final int SIZE = 240;

    private static final RenderSettings SETTINGS = new RenderSettings(
            10, 4, 4, 1, 0, 0, Kerning.LEGACY, Substitutions.STANDARD, Coloring.MONOCHROME);

    private static ViewerFont font() throws FontFormatException {
        return TextRenderTest.font(600, new TestFont().ligature(PLAIN, PLAIN, PLAIN).kern(PLAIN, PLAIN, -100));
    }

    @ParameterizedTest
    @EnumSource
    void measurementsPixelsAndOverlaysAgree(TextHinting hinting) throws FontFormatException {
        ViewerFont font = font();
        double inkRight = font.renderText("p", SETTINGS.withHinting(hinting)).ink().orElseThrow().right();
        for (double distance : new double[] { 2.25, -1.5 }) {
            RenderSettings settings = SETTINGS.withHinting(hinting).withLetterSpacing(distance);
            TextRender render = font.renderText("pps", settings);
            double second = 5 + distance; // after the kerning
            assertEquals(List.of(0.0, second, second + 6 + distance),
                    render.glyphs().stream().map(PlacedGlyph::x).toList());
            assertEquals(second + 12 + distance, render.logical().right(), 1e-9);
            assertEquals(2 * distance, render.letterSpacing());
            // The ink and the pixels are where the second square is drawn, which is a whole pixel with hinting.
            double drawn = hinting == TextHinting.OFF ? second : Math.floor(second + 0.5);
            assertEquals(drawn + inkRight, render.ink().orElseThrow().right(), 1e-9);
            assertEquals(255, TextRenderTest.coverageAt(render, (int) Math.ceil(drawn) + 2, 0).orElseThrow());
            assertEquals(OptionalInt.of(1), render.glyphAt(drawn + 4.5, 0));
            // Each next glyph starts where the area of the one before it ends.
            for (int i = 0; i < 2; i++) {
                PlacedGlyph glyph = render.glyphs().get(i);
                assertEquals(render.glyphs().get(i + 1).x(), glyph.x() + glyph.advance(), 1e-9);
            }
        }
    }

    @Test
    void ligaturesComeBackWithoutSpacing() throws FontFormatException {
        ViewerFont font = font();
        assertEquals(1, font.renderText("pp", SETTINGS).glyphs().size());
        TextRender spaced = font.renderText("pp", SETTINGS.withLetterSpacing(0.5));
        assertEquals(2, spaced.glyphs().size());
        assertEquals(Substitutions.STANDARD, spaced.settings().substitutions());
        assertEquals("Standard ligatures resume at zero spacing. Only required substitutions apply.",
                SubstitutionText.summary(spaced));
        assertEquals("1 gap, +0.5 px in total.", ControlPanel.describeSpacing(spaced));
        assertEquals("1 gap, +0.001 px in total.",
                ControlPanel.describeSpacing(font.renderText("pp", SETTINGS.withLetterSpacing(0.001))));
        assertEquals(1, font.renderText("pp", spaced.settings().withLetterSpacing(0)).glyphs().size());

        RenderSettings settings = new RenderSettings(10, 4, 4, 1, 0, 0).withLetterSpacing(-0.25);
        assertEquals("2 gaps, -0.5 px in total.", ControlPanel.describeSpacing(font.renderText("ppp", settings)));
        assertEquals("Off. Nonzero spacing disables optional ligatures.",
                ControlPanel.describeSpacing(font.renderText("ppp", SETTINGS)));
    }

    @Test
    void otherFeaturesAreStillExplained() throws FontFormatException {
        ViewerFont font = TextRenderTest.font(600, new TestFont().ligature(PLAIN, PLAIN, PLAIN)
                .replace("smcp", 1, PLAIN));
        RenderSettings settings = new RenderSettings(10, 4, 4, 1, 0, 0, Kerning.NONE, Substitutions.STANDARD
                .withDiscretionaryLigatures(true).withLowercaseSmallCaps(true), Coloring.MONOCHROME);
        assertEquals("Standard and discretionary ligatures resume at zero spacing.\n"
                + "1 single glyph substituted (GSUB).",
                SubstitutionText.summary(font.renderText("s", settings.withLetterSpacing(1))));
    }

    @Test
    void advanceIsExplained() throws FontFormatException {
        ViewerFont font = font();
        assertEquals("Sum of the advance widths 12.00 px, kerning -1.00 px and letter spacing 0.50 px",
                MeasurementBar.describeAdvance(font.renderText("pp", SETTINGS.withLetterSpacing(0.5))));
        TextRender plain = font.renderText("pp", new RenderSettings(10, 4, 4, 1, 0, 0).withLetterSpacing(-0.5));
        assertEquals("Sum of the advance widths 12.00 px and letter spacing -0.50 px",
                MeasurementBar.describeAdvance(plain));
        assertEquals("Off. Only the letter spacing adjusts the advance widths.", ControlPanel.describeKerning(plain));
    }

    @Test
    void rulerAndSelectionIncludeTheSpacing() throws FontFormatException {
        ViewerFont font = TextRenderTest.kernedFont(1000, -300);
        // The kerning is from 7 to 10, and the spacing from 7 to 9 or to 5.
        for (double distance : new double[] { 2, -2 }) {
            TextRender render = font.renderText("pp", new RenderSettings(10, 1, 1, 1, 0, 0, Kerning.LEGACY)
                    .withLetterSpacing(distance));
            BufferedImage ruler = paint(render, OptionalInt.empty(), EnumSet.of(Overlay.LINE_ADVANCES));
            assertEquals(distance > 0, hasColor(ruler, 95, TextPainter.SPACING.getRGB()) // at 8.5
                    && hasColor(ruler, 95, TextPainter.KERNING.getRGB()));
            assertEquals(distance < 0, hasColor(ruler, 70, TextPainter.SPACING.getRGB())); // at 6
            assertFalse(hasColor(ruler, 105, TextPainter.SPACING.getRGB()));

            BufferedImage plain = paint(render, OptionalInt.empty(), EnumSet.noneOf(Overlay.class));
            BufferedImage selected = paint(render, OptionalInt.of(0), EnumSet.noneOf(Overlay.class));
            int y = 100 - 65; // above all ink
            int end = (int) (10 + 10 * (7 + distance));
            assertNotEquals(plain.getRGB(end - 3, y), selected.getRGB(end - 3, y));
            assertEquals(plain.getRGB(end + 3, y), selected.getRGB(end + 3, y));
        }
    }

    private static boolean hasColor(BufferedImage image, int x, int color) {
        for (int y = 0; y < SIZE; y++) {
            if (image.getRGB(x, y) == color) {
                return true;
            }
        }
        return false;
    }

    private static BufferedImage paint(TextRender render, OptionalInt selected, Set<Overlay> overlays) {
        BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Theme.PAPER);
        graphics.fillRect(0, 0, SIZE, SIZE);
        new TextScene(render, LineBackground.OFF, selected).paint(
                graphics, SIZE, SIZE, new Viewport(10, 10, 100), overlays, null);
        graphics.dispose();
        return image;
    }

    @Test
    void cachesAreReusedForOtherDistances() throws FontFormatException {
        RenderCache cache = new RenderCache();
        FontDesign design = FontDesign.ofDefault(font());
        RenderSettings settings = SETTINGS.withLetterSpacing(1);
        TextRender first = cache.line(design, Optional.empty(), SegmentedText.of("pp"), settings);
        for (double distance : new double[] { 2, -1, 0.3 }) {
            TextRender other = cache.line(
                    design, Optional.empty(), SegmentedText.of("pp"), settings.withLetterSpacing(distance));
            assertNotSame(first.line(), other.line());
            assertEquals(1, cache.plans().size());
        }
        // Colors alone still do not need another layout.
        TextRender last = cache.line(design, Optional.empty(), SegmentedText.of("pp"), settings);
        Coloring red = new Coloring(false, 0xFFFF0000, 0, 0);
        TextRender recolored = cache.line(design, Optional.empty(), SegmentedText.of("pp"), settings.withColoring(red));
        assertSame(last.line(), recolored.line());
        assertEquals(1, recolored.settings().letterSpacing());
    }
}
