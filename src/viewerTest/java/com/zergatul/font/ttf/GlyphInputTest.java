package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlyphInputTest {

    @Test
    void acceptsSingleCharacters() {
        assertEquals('g', GlyphInput.parseCodePoint("g"));
        assertEquals('g', GlyphInput.parseCodePoint("  g "));
        assertEquals('7', GlyphInput.parseCodePoint("7"));
        assertEquals('U', GlyphInput.parseCodePoint("U"));
        assertEquals(' ', GlyphInput.parseCodePoint(" "));
        assertEquals(0x1F600, GlyphInput.parseCodePoint("\uD83D\uDE00"));
    }

    @Test
    void acceptsCodePoints() {
        assertEquals('A', GlyphInput.parseCodePoint("U+0041"));
        assertEquals('A', GlyphInput.parseCodePoint(" u+41 "));
        assertEquals(0x1F600, GlyphInput.parseCodePoint("U+1f600"));
        assertEquals(0x10FFFF, GlyphInput.parseCodePoint("U+10FFFF"));
        assertEquals(0, GlyphInput.parseCodePoint("U+0"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "   ", "ab", "e\u0301", "U+", "U+XYZ", "U+-1", "U+110000", "U+FFFFFFFF", "U+123456789",
            "U+D800", "U+DFFF", "\uD800" })
    void rejectsEverythingElse(String text) {
        String message = assertThrows(
                IllegalArgumentException.class, () -> GlyphInput.parseCodePoint(text)).getMessage();
        assertTrue(message.endsWith("."), message);
    }

    @Test
    void acceptsVariationSelectorsAfterACharacter() {
        assertInput(0x2764, 0xFE0F, "\u2764\uFE0F");
        assertInput(0x2764, 0xFE0E, "  \u2764\uFE0E ");
        assertInput(' ', 0xFE0F, " \uFE0F");
        assertInput(0x20B9F, 0xE0100, "\uD842\uDF9F\uDB40\uDD00");
        assertInput(0x2764, 0xFE0F, "U+2764 U+FE0F");
        assertInput(0x20B9F, 0xE01EF, " u+20b9f  u+e01ef ");
        assertEquals(new GlyphInput.Input('g', OptionalInt.empty()), GlyphInput.parseCharacter(" g "));
        assertEquals(new GlyphInput.Input(0x2764, OptionalInt.empty()), GlyphInput.parseCharacter("U+2764"));
        assertEquals(new GlyphInput.Input(0xFE0F, OptionalInt.empty()), GlyphInput.parseCharacter("\uFE0F"));
    }

    private static void assertInput(int codePoint, int selector, String text) {
        assertEquals(new GlyphInput.Input(codePoint, OptionalInt.of(selector)), GlyphInput.parseCharacter(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "ab", "e\u0301", "\u2764\uFE0F\uFE0F", "\uFE0F\uFE0E", "\uD83D\uFE0F", "U+2764 U+0041",
            "U+FE0F U+FE0F", "U+D800 U+FE0F", "U+2764 U+", "U+2764 U+FE0F U+FE0F", "U+2764 \uFE0F" })
    void rejectsOtherSequences(String text) {
        String message = assertThrows(
                IllegalArgumentException.class, () -> GlyphInput.parseCharacter(text)).getMessage();
        assertTrue(message.endsWith("."), message);
    }

    @Test
    void describesVariations() {
        Optional<Variation> variation = Optional.of(new Variation(0xFE0E, Variation.Support.UNSUPPORTED));
        assertEquals("\u2764\uFE0E U+2764 U+FE0E", GlyphInput.describe(0x2764, variation));
        assertEquals("\u2764 U+2764", GlyphInput.describe(0x2764, Optional.empty()));
        assertEquals("U+0020 U+FE0E", GlyphInput.describe(' ', variation));
        String text = GlyphInput.explain(variation.get());
        assertTrue(text.contains("does not list") && text.contains("color layers"), text);
        assertTrue(!GlyphInput.explain(new Variation(0xFE0F, Variation.Support.DEFAULT)).contains("color layers"));
    }

    @Test
    void acceptsExistingGlyphIds() {
        assertEquals(0, GlyphInput.parseGlyphId("0", 10));
        assertEquals(9, GlyphInput.parseGlyphId(" 9 ", 10));
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "10", "-1", "1.5", "a", "99999999999999999999" })
    void rejectsOtherGlyphIds(String text) {
        assertThrows(IllegalArgumentException.class, () -> GlyphInput.parseGlyphId(text, 10));
    }
}
