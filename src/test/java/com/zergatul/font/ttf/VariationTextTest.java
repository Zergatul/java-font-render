package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TextLine.LineGlyph;
import com.zergatul.font.ttf.Variation.Support;
import com.zergatul.font.ttf.VariationSequencesTest.Selector;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.zergatul.font.ttf.GlyphPositioning.UNRESTRICTED;
import static com.zergatul.font.ttf.GposKerningTest.gpos;
import static com.zergatul.font.ttf.GposKerningTest.pairs;
import static com.zergatul.font.ttf.LayoutTableTest.lookup;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines with variation selectors. The fonts have the glyphs of {@link TextLineTest} at one pixel per unit: 1 is a box
 * from 1, 0 to 5, 8 with an advance of 6, 2 a hook from -2, -3 to 2, 6 with an advance of 3, 6 a box from 0, 0 to 9, 8
 * with an advance of 4, and 9 a box from 0, 0 to 10, 10 with an advance of 12.
 */
class VariationTextTest {

    private static final int BOX = 1;
    private static final int HOOK = 2;
    private static final int WIDE = 6;
    private static final int EMOJI = 9;

    private static final String TEXT_SELECTOR = "\uFE0E";
    private static final String EMOJI_SELECTOR = "\uFE0F";
    private static final String SUPPLEMENTARY_SELECTOR = "\uDB40\uDD00"; // U+E0100

    private static final int HEART = 0x2764;
    private static final int GRIN = 0x1F600;
    private static final String GRIN_TEXT = "\uD83D\uDE00";

    private static final int RED = 0xFFFF0000;
    private static final int TEXT = 0xFF102030;

    /** Shows the heart as a box. Selector 16 keeps it, selector 17 is a hook, and selector 15 is not listed. */
    private static final FontFace FACE = face(new int[][] { { 'b', BOX }, { HEART, BOX }, { GRIN, EMOJI } },
            new Selector(0xFE0F, new int[][] { { HEART, 0 }, { GRIN, 0 } }, null),
            new Selector(0xE0100, null, new int[][] { { HEART, HOOK }, { GRIN, WIDE } }));

    /** Has the same characters, but no sequences. */
    private static final FontFace PLAIN = face(new int[][] { { 'b', BOX }, { HEART, WIDE }, { GRIN, WIDE } });

    // Layout

    @Test
    void combinesCharactersWithSelectors() throws FontFormatException {
        TextLine line = layOut(FACE, "❤❤" + EMOJI_SELECTOR + "❤" + SUPPLEMENTARY_SELECTOR + GRIN_TEXT + EMOJI_SELECTOR
                + GRIN_TEXT + SUPPLEMENTARY_SELECTOR + "b");
        assertGlyphs(line,
                new Expected(HEART, 0, null, 0, BOX, 0),
                new Expected(HEART, 0xFE0F, Support.DEFAULT, 1, BOX, 6),
                new Expected(HEART, 0xE0100, Support.ALTERNATE, 3, HOOK, 12),
                new Expected(GRIN, 0xFE0F, Support.DEFAULT, 6, EMOJI, 15),
                new Expected(GRIN, 0xE0100, Support.ALTERNATE, 9, WIDE, 27),
                new Expected('b', 0, null, 13, BOX, 31));
        assertEquals(37, line.advanceWidth());
        assertEquals(1, line.runs().size());
        assertEquals(FACE.outline(HOOK).bounds(), line.glyphs().get(2).outline().bounds());
    }

    @Test
    void unsupportedSequencesShowTheCharacter() throws FontFormatException {
        for (FontFace face : List.of(FACE, PLAIN)) {
            TextLine line = layOut(face, "❤" + TEXT_SELECTOR + "b" + EMOJI_SELECTOR + "?" + EMOJI_SELECTOR);
            assertGlyphs(line,
                    new Expected(HEART, 0xFE0E, Support.UNSUPPORTED, 0, face.glyphId(HEART), 0),
                    new Expected('b', 0xFE0F, Support.UNSUPPORTED, 2, BOX, line.glyphs().get(1).x()),
                    new Expected('?', 0xFE0F, Support.UNSUPPORTED, 4, 0, line.glyphs().get(2).x()));
        }
    }

    @Test
    void ignoresSelectorsWithoutACharacter() throws FontFormatException {
        for (String selector : List.of(EMOJI_SELECTOR, SUPPLEMENTARY_SELECTOR, TEXT_SELECTOR + EMOJI_SELECTOR)) {
            TextLine line = layOut(FACE, selector);
            assertEquals(List.of(), line.glyphs());
            assertEquals(List.of(), line.runs());
            assertEquals(0, line.advanceWidth());
            int start = selector.length();
            assertGlyphs(layOut(FACE, selector + "bb"),
                    new Expected('b', 0, null, start, BOX, 0), new Expected('b', 0, null, start + 1, BOX, 6));
        }
        // The first selector counts, even if only a later one is supported.
        assertGlyphs(layOut(FACE, "❤" + TEXT_SELECTOR + EMOJI_SELECTOR + SUPPLEMENTARY_SELECTOR + "b"),
                new Expected(HEART, 0xFE0E, Support.UNSUPPORTED, 0, BOX, 0), new Expected('b', 0, null, 5, BOX, 6));
    }

    @Test
    void unpairedSurrogatesDoNotTakeSelectors() throws FontFormatException {
        FontFallback unexpected = codePoint -> fail("asked for " + codePoint);
        TextLine line = layOut(FACE, unexpected,
                "\uD83D" + EMOJI_SELECTOR + "\uDE00" + SUPPLEMENTARY_SELECTOR + "b\uDB40");
        assertGlyphs(line,
                new Expected(0xD83D, 0, null, 0, 0, 0),
                new Expected(0xDE00, 0, null, 2, 0, 5),
                new Expected('b', 0, null, 5, BOX, 10),
                new Expected(0xDB40, 0, null, 6, 0, 16));
    }

    @Test
    void selectorsStillAllowNoControlCharacters() {
        assertThrows(IllegalArgumentException.class, () -> layOut(FACE, "❤" + EMOJI_SELECTOR + "\n"));
        assertThrows(IllegalArgumentException.class, () -> layOut(FACE, "\n" + EMOJI_SELECTOR));
    }

    @Test
    void kerningUsesTheChosenGlyphs() throws FontFormatException {
        Map<String, byte[]> tables = tables(new int[][] { { 'b', BOX }, { HEART, BOX } },
                new Selector(0xE0100, null, new int[][] { { HEART, HOOK } }));
        tables.put("GPOS", gpos(lookup(2, 0, pairs(BOX, HOOK, -2))));
        tables.put("kern", KernTableTest.table(KernTableTest.pairs(1, BOX, BOX, -1, HOOK, BOX, -3)));
        ScaledFont font = new ScaledFont(face(tables), 16);
        // The ignored selectors do not separate any glyphs either.
        String text = "b" + EMOJI_SELECTOR + EMOJI_SELECTOR + "❤" + SUPPLEMENTARY_SELECTOR + "b❤";
        List<PairAdjustment> trace = new ArrayList<>();
        TextLine gpos = TextLine.layOut(font, text, Kerning.GPOS, "latn", "dflt", trace::add);
        assertEquals(List.of(-2, 0, 0, 0), gpos.glyphs().stream().map(LineGlyph::kerning).toList());
        assertEquals(List.of(0), trace.stream().map(PairAdjustment::left).toList()); // indices of glyphs
        TextLine legacy = TextLine.layOut(font, text, Kerning.LEGACY);
        assertEquals(List.of(0, -3, -1, 0), legacy.glyphs().stream().map(LineGlyph::kerning).toList());
    }

    // Fallback

    @Test
    void prefersFontsThatSupportTheSequence() throws FontFormatException {
        // All fonts have the character, but only the last one has the sequence.
        TextLine line = layOut(PLAIN, FontFallback.of(PLAIN, FACE),
                "❤❤" + EMOJI_SELECTOR + "❤" + TEXT_SELECTOR + "b" + EMOJI_SELECTOR);
        assertEquals(List.of(PLAIN, FACE, PLAIN, PLAIN), faces(line));
        assertGlyphs(line,
                new Expected(HEART, 0, null, 0, WIDE, 0),
                new Expected(HEART, 0xFE0F, Support.DEFAULT, 1, BOX, 0),
                new Expected(HEART, 0xFE0E, Support.UNSUPPORTED, 3, WIDE, 0),
                new Expected('b', 0xFE0F, Support.UNSUPPORTED, 5, BOX, 4));
        assertEquals(3, line.runs().size());
        assertEquals(4 + 6 + 4 + 6, line.advanceWidth());

        FontFallback unexpected = codePoint -> fail("asked for " + codePoint);
        assertEquals(List.of(FACE), faces(layOut(FACE, unexpected, "❤" + EMOJI_SELECTOR)));
    }

    @Test
    void unsupportedSequencesUseTheFirstFontWithTheCharacter() throws FontFormatException {
        FontFace empty = face(new int[][] { { 'b', BOX } });
        FontFace second = face(new int[][] { { HEART, HOOK } });
        assertEquals(List.of(PLAIN, PLAIN),
                faces(layOut(empty, FontFallback.of(empty, PLAIN, second), "❤❤" + TEXT_SELECTOR)));
        TextLine missing = layOut(empty, FontFallback.of(empty), "❤" + EMOJI_SELECTOR);
        assertEquals(List.of(empty), faces(missing));
        assertGlyphs(missing, new Expected(HEART, 0xFE0F, Support.UNSUPPORTED, 0, 0, 0));
    }

    @Test
    void skipsUnusableFonts() throws FontFormatException {
        Selector selector = new Selector(0xFE0F, null, new int[][] { { HEART, HOOK } });
        Map<String, byte[]> withoutMetrics = tables(new int[][] { { HEART, BOX } }, selector);
        withoutMetrics.remove("hmtx");
        FontFace unusable = face(withoutMetrics);
        assertTrue(unusable.variation(HEART, 0xFE0F).isSupported());
        // The glyph does not exist in this one.
        FontFace broken = face(new int[][] { { HEART, BOX } },
                new Selector(0xFE0F, null, new int[][] { { HEART, 10 } }));
        FontFace usable = face(new int[][] { { 'b', BOX } }, selector); // has only the sequence
        TextLine line = layOut(PLAIN, FontFallback.of(unusable, broken, usable), "❤" + EMOJI_SELECTOR);
        assertEquals(List.of(usable), faces(line));
        assertEquals(HOOK, line.glyphs().getFirst().glyphId());
    }

    @Test
    void asksOncePerSequenceAndOnlyAsFarAsNecessary() throws FontFormatException {
        List<String> events = new ArrayList<>();
        FontFace[] faces = { PLAIN, FACE, PLAIN };
        FontFallback lazy = codePoint -> {
            events.add(Integer.toHexString(codePoint));
            return () -> Arrays.stream(new int[] { 0, 1, 2 }).mapToObj(i -> {
                events.add("load " + i);
                return faces[i];
            }).iterator();
        };
        String text = "❤❤" + EMOJI_SELECTOR + "❤" + TEXT_SELECTOR;
        TextLine line = layOut(PLAIN, lazy, text + text);
        assertEquals(List.of("2764", "load 0", "load 1", "2764", "load 0", "load 1", "load 2"), events);
        assertEquals(List.of(PLAIN, FACE, PLAIN, PLAIN, FACE, PLAIN), faces(line));
    }

    // Colors

    @Test
    void textPresentationDoesNotUseColorLayers() throws FontFormatException {
        // The heart has one red layer, which is wider than its own outline and extends below.
        ScaledFont font = new ScaledFont(colored(), 16);
        PlacedTextLine line = TextLine.layOut(font, "❤❤" + TEXT_SELECTOR + "❤" + EMOJI_SELECTOR)
                .place(0, 0, UNRESTRICTED);
        List<LayerMask> masks = new ArrayList<>();
        line.draw(new ReferenceSupersamplingRasterizer(4), new GlyphColors(TEXT), (_, mask) -> masks.add(mask));
        assertEquals(List.of(RED, TEXT, RED), masks.stream().map(LayerMask::color).toList());
        assertEquals(List.of(HOOK, BOX, HOOK), masks.stream().map(mask -> mask.layer().glyphId()).toList());
        assertEquals(List.of(true, false, true),
                line.glyphs().stream().map(glyph -> glyph.glyph().colorGlyph().isColored()).toList());
        assertEquals(List.of(false, true, false),
                line.glyphs().stream().map(glyph -> glyph.glyph().isText()).toList());
        assertEquals(18, line.line().advanceWidth()); // of the glyph itself in all cases
    }

    /** All glyphs have the same ID, so their bounds must not be mixed up. */
    @Test
    void colorBoundsDependOnThePresentation() throws FontFormatException {
        ScaledFont font = new ScaledFont(colored(), 16);
        PixelBounds text = new PixelBounds(1, -8, 5, 0);
        PixelBounds emoji = new PixelBounds(-2, -6, 2, 3);
        String[] texts = { "❤" + TEXT_SELECTOR, "❤" + EMOJI_SELECTOR, "❤" };
        PixelBounds[] expected = { text, emoji, emoji };
        for (int i = 0; i < texts.length; i++) {
            for (int j = 0; j < texts.length; j++) {
                PlacedTextLine line = TextLine.layOut(font, texts[i] + texts[j]).place(0, 0, UNRESTRICTED);
                PixelBounds second = new PixelBounds(expected[j].left() + 6, expected[j].top(),
                        expected[j].right() + 6, expected[j].bottom());
                assertEquals(Optional.of(expected[i].union(second)), line.colorInkBounds());
                assertEquals(Optional.of(new PixelBounds(1, -8, 11, 0)), line.inkBounds());
            }
        }
    }

    private static FontFace colored() throws FontFormatException {
        Map<String, byte[]> tables = tables(new int[][] { { HEART, BOX } });
        tables.put("COLR", ColrTableTest.table(0, new int[][] { { BOX, 0, 1 } }, new int[][] { { HOOK, 0 } }));
        tables.put("CPAL", CpalTableTest.table(0, 1, new int[] { 0 }, RED));
        return FontFaceTest.face(tables);
    }

    @Test
    void textPresentationAlsoAppliesToFallbackFonts() throws FontFormatException {
        TextLine line = layOut(face(new int[][] { { 'b', BOX } }), FontFallback.of(colored()), "❤" + TEXT_SELECTOR);
        LineGlyph glyph = line.glyphs().getFirst();
        assertEquals(BOX, glyph.glyphId());
        assertTrue(glyph.font().face().colorGlyph(BOX).isColored());
        assertFalse(glyph.colorGlyph().isColored());
    }

    @Test
    void malformedSequencesDoNotAffectTheText() throws FontFormatException {
        byte[] subtable = VariationSequencesTest.subtable(new Selector(0xFE0F, new int[][] { { HEART, 0 } }, null));
        ByteBuffer.wrap(subtable).putInt(6, 1000); // number of selectors
        Map<String, byte[]> tables = tables(new int[][] { { HEART, BOX } });
        tables.put("cmap", VariationSequencesTest.cmap(tables.get("cmap"), subtable));
        assertGlyphs(layOut(face(tables), "❤" + EMOJI_SELECTOR),
                new Expected(HEART, 0xFE0F, Support.UNSUPPORTED, 0, BOX, 0));
    }

    /** One glyph of a line, where the selector is 0 and the support is null if there is no variation. */
    private record Expected(int codePoint, int selector, Support support, int textIndex, int glyphId, long x) {}

    private static void assertGlyphs(TextLine line, Expected... expected) {
        assertEquals(Arrays.asList(expected), line.glyphs().stream().map(glyph -> new Expected(
                glyph.codePoint(), glyph.variation().map(Variation::selector).orElse(0),
                glyph.variation().map(Variation::support).orElse(null),
                glyph.textIndex(), glyph.glyphId(), glyph.x())).toList());
    }

    private static List<FontFace> faces(TextLine line) {
        return line.glyphs().stream().map(glyph -> glyph.font().face()).toList();
    }

    private static TextLine layOut(FontFace face, String text) throws FontFormatException {
        return layOut(face, FontFallback.NONE, text);
    }

    private static TextLine layOut(FontFace face, FontFallback fallback, String text) throws FontFormatException {
        return TextLine.layOut(new ScaledFont(face, 16), fallback, text, Kerning.NONE);
    }

    private static Map<String, byte[]> tables(int[][] characters, Selector... selectors) {
        Map<String, byte[]> tables = TextLineTest.tables();
        byte[] cmap = TextLineTest.cmap(characters);
        tables.put("cmap", selectors.length == 0
                ? cmap : VariationSequencesTest.cmap(cmap, VariationSequencesTest.subtable(selectors)));
        return tables;
    }

    private static FontFace face(int[][] characters, Selector... selectors) {
        return face(tables(characters, selectors));
    }

    private static FontFace face(Map<String, byte[]> tables) {
        try {
            return FontFaceTest.face(tables);
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }
}
