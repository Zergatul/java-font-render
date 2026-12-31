package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintCache.Attempt;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** The fonts have three boxes, the last of which has a program that fails after a few steps. */
class HintCacheTest {

    private static final int BROKEN = 2;

    private static FontFace face(String prep) throws FontFormatException {
        byte[] data = new HintFontBuilder().table("prep", HintAssembler.bytes(prep))
                .box(0, 500, 700, HintAssembler.bytes("PUSHB 1 POP")).box(100, 300, 500)
                .box(0, 100, 100, HintAssembler.bytes("PUSHB 1 POP POP")).build();
        return new FontFile(new FontReader(data)).face(0);
    }

    private static HintedSize size(HintCache cache, FontFace face, int pixelsPerEm) {
        return cache.size(face, pixelsPerEm).value().orElseThrow();
    }

    @Test
    void remembersSizesAndGlyphs() throws FontFormatException {
        HintCache cache = new HintCache(4, 1 << 16);
        FontFace face = face("");
        HintedSize size = size(cache, face, 10);
        assertSame(size, size(cache, face, 10));
        assertNotSame(size, size(cache, face, 11));
        Attempt<HintedGlyph> glyph = cache.glyph(face, size, 0);
        assertSame(glyph, cache.glyph(face, size, 0));
        assertEquals("", glyph.problem());
        assertTrue(glyph.steps() > 0);
        assertEquals(size.glyph(0).advanceWidth(), glyph.value().orElseThrow().advanceWidth());
        assertNotSame(glyph, cache.glyph(face, size(cache, face, 11), 0));
        assertNotSame(glyph, cache.glyph(face, size, 1));
        assertEquals(List.of(1, 2, 3), List.of(cache.faceCount(), cache.sizeCount(), cache.glyphCount()));
        // Another face with the same data is not the same.
        assertNotSame(size, size(cache, face(""), 10));
        assertEquals(2, cache.faceCount());
    }

    @Test
    void remembersFailuresWithTheirWork() throws FontFormatException {
        HintCache cache = new HintCache(4, 1 << 16);
        FontFace face = face("");
        Attempt<HintedGlyph> glyph = cache.glyph(face, size(cache, face, 10), BROKEN);
        assertEquals(Optional.empty(), glyph.value());
        assertTrue(glyph.problem().contains("glyph 2"), glyph.problem());
        assertTrue(glyph.steps() > 0);
        assertSame(glyph, cache.glyph(face, size(cache, face, 10), BROKEN));

        FontFace broken = face("POP");
        Attempt<HintedSize> size = cache.size(broken, 10);
        assertEquals(Optional.empty(), size.value());
        assertTrue(size.problem().contains("prep"), size.problem());
        assertSame(size, cache.size(broken, 10));
        assertThrows(IndexOutOfBoundsException.class, () -> cache.glyph(face, size(cache, face, 10), 3));
        assertThrows(IllegalArgumentException.class, () -> cache.size(face, 0));
        assertEquals(1, cache.glyphCount());
    }

    @Test
    void dropsTheLeastRecentlyUsed() throws FontFormatException {
        FontFace face = face("");
        HintCache cache = new HintCache(2, 1 << 16);
        HintedSize ten = size(cache, face, 10);
        HintedSize eleven = size(cache, face, 11);
        assertSame(ten, size(cache, face, 10));
        size(cache, face, 12);
        assertEquals(2, cache.sizeCount());
        assertSame(ten, size(cache, face, 10));
        assertNotSame(eleven, size(cache, face, 11));

        cache.glyph(face, ten, 0);
        long bytes = cache.glyphBytes();
        assertTrue(bytes > HintCache.ENTRY_BYTES);
        HintCache small = new HintCache(2, 2 * bytes);
        Attempt<HintedGlyph> first = small.glyph(face, ten, 0);
        Attempt<HintedGlyph> second = small.glyph(face, ten, 1);
        assertSame(first, small.glyph(face, ten, 0));
        small.glyph(face, eleven, 0);
        assertEquals(2, small.glyphCount());
        assertEquals(2 * bytes, small.glyphBytes());
        assertSame(first, small.glyph(face, ten, 0));
        assertNotSame(second, small.glyph(face, ten, 1));
    }

    @Test
    void canKeepNothing() throws FontFormatException {
        FontFace face = face("");
        HintCache cache = new HintCache(0, 0);
        HintedSize size = size(cache, face, 10);
        assertNotSame(size, size(cache, face, 10));
        assertNotSame(cache.glyph(face, size, 0), cache.glyph(face, size, 0));
        assertEquals(List.of(0, 0, 0, 0L),
                List.of(cache.faceCount(), cache.sizeCount(), cache.glyphCount(), cache.glyphBytes()));
        assertThrows(IllegalArgumentException.class, () -> new HintCache(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> new HintCache(0, -1));
    }

    @Test
    void removesFonts() throws FontFormatException {
        HintCache cache = new HintCache(8, 1 << 16);
        FontFace first = face("");
        FontFace second = face("");
        for (FontFace face : List.of(first, second)) {
            for (int glyphId = 0; glyphId < 3; glyphId++) {
                cache.glyph(face, size(cache, face, 10), glyphId);
            }
        }
        long bytes = cache.glyphBytes();
        HintedSize kept = size(cache, second, 10);
        cache.removeIf(key -> key == first.key());
        assertEquals(List.of(1, 1, 3, bytes / 2),
                List.of(cache.faceCount(), cache.sizeCount(), cache.glyphCount(), cache.glyphBytes()));
        assertSame(kept, size(cache, second, 10));
        cache.clear();
        assertEquals(List.of(0, 0, 0, 0L),
                List.of(cache.faceCount(), cache.sizeCount(), cache.glyphCount(), cache.glyphBytes()));
    }
}
