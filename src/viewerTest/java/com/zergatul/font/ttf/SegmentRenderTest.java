package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines whose segments have their own colors. At 10 pixels per em, "p" is a square from 1, -2 to 6, 3, and "s" has a
 * layer with a square from 0, 0 to 5, 5 in the first color of the palette below the square of "p" in the foreground
 * color. All advances are 6, and two "p" are a ligature that looks like a single one.
 */
class SegmentRenderTest {

    private static final int SPACE = 1;
    private static final int PLAIN = 2;

    private static final int PALETTE = 0xFFFFFF00;
    private static final int OTHER_PALETTE = 0xFF00FFFF;
    private static final int TEXT = 0xFF102030;
    private static final int RED = 0xFFFF0000;
    private static final int GREEN = 0xFF00FF00;
    private static final int BLUE = 0xFF0000FF;

    private static final Coloring COLORS = new Coloring(true, TEXT, 0, 0, List.of(RED, GREEN, BLUE));

    private final RenderCache cache = new RenderCache();
    private final ViewerFont font = font();

    private static ViewerFont font() {
        TestFont font = new TestFont().map('p', 'p', PLAIN, 's', 's', SPACE).ligature(PLAIN, PLAIN, PLAIN).colors(
                new int[][] { { SPACE, 0, 2 } }, new int[][] { { 0, 0 }, { PLAIN, ColorLayer.FOREGROUND } },
                PALETTE, PALETTE, OTHER_PALETTE, OTHER_PALETTE);
        font.tables.put("hmtx", ByteBuffer.allocate(10).putShort(0, (short) 600));
        try {
            return font.open();
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }

    private static RenderSettings settings(Coloring coloring) {
        return new RenderSettings(10, 4, 4, 1, 0, 0, Kerning.NONE, Substitutions.STANDARD, coloring);
    }

    private TextRender render(RenderSettings settings, String... segments) throws FontFormatException {
        return cache.line(FontDesign.ofDefault(font), Optional.empty(), new SegmentedText(List.of(segments)), settings);
    }

    /** Returns the colors below the baseline of each glyph, where only the square of "p" is, even if it is hinted. */
    private static List<Integer> colors(TextRender render) {
        ColorImage image = render.image().orElseThrow();
        return render.glyphs().stream().map(glyph -> image.colorAt((int) glyph.x() + 4, 1)).toList();
    }

    @Test
    void segmentsHaveTheirOwnColors() throws FontFormatException {
        TextRender render = render(settings(COLORS), "p", "p", "pp", "", "ps");
        assertEquals(List.of(PLAIN, PLAIN, PLAIN, PLAIN, SPACE),
                render.glyphs().stream().map(glyph -> glyph.glyph().glyphId()).toList());
        // They start again after the last one, and an empty segment also counts.
        assertEquals(List.of(RED, GREEN, BLUE, GREEN, GREEN), colors(render));
        assertEquals(PALETTE, render.image().orElseThrow().colorAt(24, -4)); // The font decides about this layer.
        assertEquals(GREEN, render.colorsOf(render.glyphs().getLast()).foreground());
        assertEquals(List.of(PALETTE, GREEN), ColorText.describe(render, OptionalInt.of(4)).layers().stream()
                .map(ColorText.Layer::color).toList());
        assertEquals("1 of 5 glyphs uses color layers. The rest take the color of their segment.",
                ColorText.describe(render, OptionalInt.empty()).summary());

        // Without layers, everything takes the color of the segment.
        // Keep the empty outline of "s" inside the image so clipping cannot hide a stray color layer.
        TextRender monochrome = render(settings(new Coloring(false, TEXT, 0, 0, List.of(RED, GREEN))), "p", "psp");
        assertEquals(List.of(RED, GREEN, 0, GREEN), colors(monochrome));
    }

    @Test
    void segmentColorsAreIndependentOfFontLayersForHinting() throws FontFormatException {
        RenderSettings settings = settings(COLORS).withHinting(TextHinting.SAMPLES);
        String note = "Color layers are never hinted.";
        assertFalse(HintingText.summary(render(settings, "p", "p")).contains(note));
        assertTrue(HintingText.summary(render(settings, "p", "s")).contains(note));
        assertFalse(HintingText.summary(render(settings.withColoring(Coloring.MONOCHROME.withSegments(
                List.of(RED, GREEN))), "p", "s")).contains(note));
    }

    @Test
    void withoutColorsOfSegmentsTheLineIsAMask() throws FontFormatException {
        TextRender render = render(settings(COLORS.withSegments(List.of())), "p", "p");
        assertEquals(2, render.glyphs().size());
        assertTrue(render.image().isEmpty());
        assertTrue(render(settings(COLORS)).image().isEmpty()); // nothing to draw
        TextRender single = render(settings(COLORS), "pp");
        assertEquals(List.of(RED), colors(single));
        assertEquals("This glyph takes the color of its segment.",
                ColorText.describe(single, OptionalInt.empty()).summary());
    }

    @ParameterizedTest
    @EnumSource
    void otherColorsDoNotNeedAnotherLayout(TextHinting hinting) throws FontFormatException {
        RenderSettings settings = settings(COLORS).withHinting(hinting);
        TextRender first = render(settings, "ps", "p", "s");
        for (Coloring coloring : List.of(
                COLORS.withSegments(List.of(BLUE, 0x80FF0000)), new Coloring(true, RED, 1, 0, List.of(GREEN)),
                COLORS)) {
            RenderSettings changed = settings.withColoring(coloring);
            TextRender recolored = render(changed, "ps", "p", "s");
            assertSame(first.line(), recolored.line());
            assertSame(first.shapes(), recolored.shapes());
            assertEquals(changed, recolored.settings());
            assertSameImage(TextRender.create(FontDesign.ofDefault(font), Optional.empty(), first.text(), changed,
                    new CoverageMaskCache(0), new OutlineCache(0), new LayoutPlanCache(0), new HintCache(0, 0)),
                    recolored);
        }
        // The previous image can still be on the screen.
        assertEquals(List.of(RED, RED, GREEN, BLUE), colors(first));
    }

    /** The image must not depend on whether the masks are still there. */
    @ParameterizedTest
    @EnumSource
    void recoloringWorksWithoutCachedMasks(TextHinting hinting) throws FontFormatException {
        TextRender render = render(settings(COLORS).withHinting(hinting), "ps", "p");
        Coloring other = COLORS.withSegments(List.of(BLUE, GREEN));
        assertSameImage(render.recolored(other, cache.masks()), render.recolored(other, new CoverageMaskCache(0)));
    }

    @Test
    void plainLinesAreRecoloredAsWell() throws FontFormatException {
        TextRender first = render(settings(new Coloring(true, TEXT, 0, 0)), "pp");
        TextRender second = render(settings(new Coloring(true, RED, 0, 0)), "pp");
        assertSame(first.line(), second.line());
        assertSame(first.placed(), second.placed());
        assertEquals(RED, second.settings().coloring().foreground());
    }

    @Test
    void anythingElseNeedsAnotherLayout() throws FontFormatException {
        RenderSettings settings = settings(COLORS);
        TextRender first = render(settings, "p", "p");
        for (TextRender other : List.of(
                render(settings, "pp"), render(settings, "p", "p"), // Only the last line is kept.
                render(settings(new Coloring(false, TEXT, 0, 0, COLORS.segments())), "p", "p"),
                render(settings(COLORS.withSegments(List.of())), "p", "p"),
                render(settings.withHinting(TextHinting.SAMPLES), "p", "p"))) {
            assertNotSame(first.line(), other.line());
            first = other;
        }
        first = render(settings, "p", "p");
        assertSame(first.line(), render(settings, "p", "p").line());
        cache.forFonts(Set.of(font.face().key()));
        assertNotSame(first.line(), render(settings, "p", "p").line());
        TextRender last = render(settings, "p", "p");
        assertThrows(IllegalArgumentException.class,
                () -> last.recolored(COLORS.withSegments(List.of()), cache.masks()));
    }

    private static void assertSameImage(TextRender expected, TextRender actual) {
        assertArrayEquals(expected.image().orElseThrow().pixels(), actual.image().orElseThrow().pixels());
        assertEquals(expected.image().get().left(), actual.image().get().left());
        assertEquals(expected.image().get().top(), actual.image().get().top());
        assertEquals(expected.ink(), actual.ink());
    }
}
