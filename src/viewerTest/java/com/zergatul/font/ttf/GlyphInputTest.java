package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
