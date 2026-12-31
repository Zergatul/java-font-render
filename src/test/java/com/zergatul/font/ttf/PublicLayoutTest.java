package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** The public methods compared to the internal ones that they stand for. */
class PublicLayoutTest {

    private static final String TEXT = "jbb fj b\u0301\u0301h?\uD83D\uDE00";
    private static final int COLOR = 0xC0102030;

    @Test
    void sameAsWithExplicitArguments() throws FontFormatException {
        ScaledFont font = new ScaledFont(face(FontData.text()), 21.5);
        FontFace small = face(FontData.characters("h", 32));
        TextLine line = font.layout(TEXT, TextOptions.DEFAULT.withFallback(List.of(small)));
        TextLine expected = TextLine.layOut(font,
                FontFallback.of(small).with(FallbackStrategy.COMBINING_SEQUENCE), TEXT, new LayoutSettings(
                        Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.GPOS_STACKED, "latn", "dflt", 0),
                PairAdjustment.NO_TRACE, new LayoutPlanCache(0), Optional.empty());
        assertEquals(expected.advanceWidth(), line.advanceWidth());
        assertEquals(expected.glyphs().stream().map(glyph -> List.of(
                        glyph.glyphId(), glyph.originX(), glyph.yPlacement(), glyph.font())).toList(),
                line.glyphs().stream().map(glyph -> List.of(
                        glyph.glyphId(), glyph.originX(), glyph.yPlacement(), glyph.font())).toList());

        PlacedTextLine placed = expected.place(3.4, -5.6, new SubpixelPositioning(4, 1));
        ColorImage image = ColorImage.covering(placed.bounds());
        placed.draw(new ReferenceSupersamplingRasterizer(8), new GlyphColors(COLOR), (_, layer) -> image.draw(layer));
        PlacedTextLine actual = line.place(3.4, -5.6);
        assertEquals(placed.bounds(), actual.bounds());
        ColorImage drawn = ColorImage.covering(actual.bounds());
        actual.drawTo(drawn, COLOR);
        assertArrayEquals(image.pixels(), drawn.pixels());
    }

    /** Tests and the viewer depend on the overload without any features. */
    @Test
    void shortInternalOverloadHasNoFeatures() throws FontFormatException {
        ScaledFont font = new ScaledFont(face(FontData.text()), 16);
        assertEquals(12, TextLine.layOut(font, "bb").advanceWidth());
        assertEquals(10, font.layout("bb").advanceWidth());
        assertEquals(7, TextLine.layOut(font, "fj").advanceWidth());
        assertEquals(6, font.layout("fj").advanceWidth());
    }

    @Test
    void hintedLinesKeepTheOptions() throws FontFormatException {
        TextOptions options = TextOptions.DEFAULT.withSubpixelSteps(2).withSamples(3);
        TextLine line = HintedLineTest.font(16).layout("b", options);
        assertEquals(new LineRendering(new SubpixelPositioning(2, 1), new ReferenceSupersamplingRasterizer(3)),
                line.rendering());
        TextLine hinted = line.hinted(new HintCache(1, 1 << 20));
        assertTrue(hinted.isHinted());
        assertEquals(line.rendering(), hinted.rendering());
    }

    /** They could not space the characters of such a ligature, but the ones that the font requires stay. */
    @Test
    void disabledLigaturesKeepRequiredSubstitutions() {
        Substitutions disabled = TextOptions.DEFAULT.withLigatures(false).settings().substitutions();
        assertEquals(Substitutions.STANDARD.withoutOptionalLigatures(), disabled);
        assertNotEquals(Substitutions.NONE, disabled);
        // Other choices do not bring back the internal one without required substitutions.
        assertEquals(disabled, TextOptions.DEFAULT.withSmallCaps(SmallCaps.ALL).withLigatures(false)
                .withSmallCaps(SmallCaps.NONE).settings().substitutions());
    }

    private static FontFace face(byte[] data) throws FontFormatException {
        return FontFile.parse(data).face(0);
    }
}
