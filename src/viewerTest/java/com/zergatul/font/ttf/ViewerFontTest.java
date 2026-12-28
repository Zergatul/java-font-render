package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ViewerFontTest {

    @Test
    void selectsByCodePoint() throws FontFormatException {
        ViewerFont font = new TestFont().map('A', 'A', 2, 0x1F600, 0x1F600, 1).open();
        assertEquals(new GlyphSelection(2, OptionalInt.of('A')), font.selectCodePoint('A'));
        assertEquals(new GlyphSelection(1, OptionalInt.of(0x1F600)), font.selectCodePoint(0x1F600));
        assertFalse(font.selectCodePoint('A').isMissing());

        GlyphSelection missing = font.selectCodePoint('B');
        assertEquals(new GlyphSelection(0, OptionalInt.of('B')), missing);
        assertTrue(missing.isMissing());
    }

    @Test
    void selectsByGlyphIdWithItsLowestCodePoint() throws FontFormatException {
        ViewerFont font = new TestFont().map('A', 'A', 2, 'a', 'a', 2).open();
        assertEquals(new GlyphSelection(2, OptionalInt.of('A')), font.selectGlyph(2));
        assertEquals(new GlyphSelection(3, OptionalInt.empty()), font.selectGlyph(3));
        // Choosing .notdef deliberately is not a missing character.
        assertFalse(font.selectGlyph(0).isMissing());
    }

    @Test
    void navigatesBetweenMappedCodePoints() throws FontFormatException {
        ViewerFont font = new TestFont().map('A', 'B', 1, 0x1F600, 0x1F600, 2).open();
        assertEquals(OptionalInt.of('A'), font.nextCodePoint(-1, 1));
        assertEquals(OptionalInt.of('B'), font.nextCodePoint('A', 1));
        assertEquals(OptionalInt.of(0x1F600), font.nextCodePoint('B', 1));
        assertEquals(OptionalInt.empty(), font.nextCodePoint(0x1F600, 1));
        assertEquals(OptionalInt.of('B'), font.nextCodePoint(0x1F600, -1));
        assertEquals(OptionalInt.empty(), font.nextCodePoint('A', -1));
    }

    @Test
    void startsWithALetterOrTheFirstVisibleGlyph() throws FontFormatException {
        assertEquals(new GlyphSelection(2, OptionalInt.of('g')),
                new TestFont().map('g', 'g', 2).open().initialSelection());
        assertEquals(new GlyphSelection(2, OptionalInt.of('B')),
                new TestFont().map('A', 'B', 1).open().initialSelection());
        assertEquals(new GlyphSelection(2, OptionalInt.empty()), new TestFont().open().initialSelection());
    }

    @Test
    void toleratesMissingOptionalTables() throws FontFormatException {
        TestFont builder = new TestFont();
        builder.tables.remove("hmtx");
        ViewerFont font = builder.open();
        assertFalse(font.hasCharacters());
        assertTrue(font.selectCodePoint('A').isMissing());
        assertEquals("test.ttf", font.name());
        assertEquals(Optional.empty(), font.glyph(2).metrics());
    }

    @Test
    void requiresOutlines() {
        TestFont builder = new TestFont();
        builder.tables.remove("glyf");
        assertThrows(FontFormatException.class, builder::open);
    }

    @Test
    void scalesTheMaskAndOverlayUsingTheFacesUnitsPerEm() throws FontFormatException {
        ViewerFont font = new TestFont().open();
        GlyphRender render = font.render(2, new RenderSettings(20, 4, 1, 1, 0, 0));
        assertEquals(0.02, render.scale());
        assertEquals(2, render.placed().left());
        assertEquals(-6, render.placed().top());
        assertEquals(10, render.placed().mask().width());
        assertEquals(10, render.placed().mask().height());
        assertEquals(2, render.toCanvasX(100));
        assertEquals(-6, render.toCanvasY(300));
    }

    @Test
    void readsGlyphs() throws FontFormatException {
        ViewerFont font = new TestFont().open();
        GlyphData square = font.glyph(2);
        assertEquals("simple", square.kind());
        assertEquals(Optional.of(new OutlineBounds(100, -200, 600, 300)), square.bounds());
        assertEquals(Optional.of(new GlyphBounds(100, -200, 600, 300)), square.declaredBounds());
        assertEquals(new GlyphMetrics(600, 0), square.metrics().orElseThrow().values());

        GlyphData empty = font.glyph(1);
        assertEquals("empty", empty.kind());
        assertEquals(Optional.empty(), empty.bounds());
        assertEquals(Optional.empty(), empty.declaredBounds());

        // A malformed glyph does not affect the others.
        assertThrows(FontFormatException.class, () -> font.glyph(3));
    }
}
