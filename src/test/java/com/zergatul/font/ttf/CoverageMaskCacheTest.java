package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static com.zergatul.font.ttf.CoverageMaskCache.ENTRY_BYTES;
import static org.junit.jupiter.api.Assertions.*;

/** Keys only differ in the glyph, unless noted otherwise. Every mask is a single row. */
class CoverageMaskCacheTest {

    private static final FontFace FACE = face();
    private static final FontFace OTHER = face();

    private final List<Integer> created = new ArrayList<>();

    private static FontFace face() {
        try {
            return FontFaceTest.face(TextLineTest.tables());
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }

    private static GlyphKey key(FontFace face, int glyphId) {
        return GlyphKey.of(face.defaultInstance(), glyphId, 1, GlyphPosition.unrestricted(0, 0),
                new ReferenceSupersamplingRasterizer(1));
    }

    private CoverageMask get(CoverageMaskCache cache, FontFace face, int glyphId, int size) {
        return cache.getOrCreate(key(face, glyphId), () -> {
            created.add(glyphId);
            return size == 0 ? CoverageMask.EMPTY : new CoverageMask(0, 0, size, 1, new byte[size]);
        });
    }

    @Test
    void returnsTheSameMask() {
        CoverageMaskCache cache = new CoverageMaskCache(10_000);
        CoverageMask mask = get(cache, FACE, 1, 100);
        assertSame(mask, get(cache, FACE, 1, 100));
        assertNotSame(mask, get(cache, OTHER, 1, 100));
        assertEquals(List.of(1, 1), created);
        assertEquals(2, cache.size());
        assertEquals(2 * (ENTRY_BYTES + 100), cache.bytes());
    }

    @Test
    void dropsTheMasksThatWereNotUsedForTheLongestTime() {
        CoverageMaskCache cache = new CoverageMaskCache(3 * (ENTRY_BYTES + 100));
        for (int glyphId : new int[] { 1, 2, 3, 1, 4 }) { // replaces 2
            get(cache, FACE, glyphId, 100);
        }
        assertEquals(3, cache.size());
        assertEquals(3 * (ENTRY_BYTES + 100), cache.bytes());
        created.clear();
        for (int glyphId : new int[] { 3, 1, 4, 2 }) { // replaces 3
            get(cache, FACE, glyphId, 100);
        }
        assertEquals(List.of(2), created);
        // A larger one replaces several of them.
        get(cache, FACE, 5, 2 * (ENTRY_BYTES + 100) - ENTRY_BYTES);
        assertEquals(2, cache.size());
        assertEquals(3 * (ENTRY_BYTES + 100), cache.bytes());
        created.clear();
        get(cache, FACE, 2, 100);
        get(cache, FACE, 5, 100);
        assertEquals(List.of(), created);
    }

    @Test
    void doesNotKeepMasksThatAreTooLarge() {
        CoverageMaskCache cache = new CoverageMaskCache(ENTRY_BYTES + 100);
        get(cache, FACE, 1, 100);
        assertEquals(101, get(cache, FACE, 2, 101).width());
        get(cache, FACE, 1, 100);
        get(cache, FACE, 2, 101);
        assertEquals(List.of(1, 2, 2), created);
        assertEquals(1, cache.size());

        CoverageMaskCache nothing = new CoverageMaskCache(0);
        assertEquals(1, get(nothing, FACE, 1, 1).width());
        assertNull(get(nothing, FACE, 1, 0));
        assertEquals(0, nothing.size());
        assertThrows(IllegalArgumentException.class, () -> new CoverageMaskCache(-1));
    }

    @Test
    void emptyMasksCountAsWell() {
        CoverageMaskCache cache = new CoverageMaskCache(2 * ENTRY_BYTES);
        for (int glyphId : new int[] { 1, 2, 1, 2, 3, 2 }) {
            assertNull(get(cache, FACE, glyphId, 0));
        }
        assertEquals(List.of(1, 2, 3), created);
        assertEquals(2, cache.size());
        assertEquals(2 * ENTRY_BYTES, cache.bytes());
    }

    @Test
    void deferredLookupDistinguishesMissingAndEmptyAndUpdatesRecency() {
        CoverageMaskCache cache = new CoverageMaskCache(2 * ENTRY_BYTES + 1);
        GlyphKey space = key(FACE, 1);
        assertTrue(cache.lookup(space).isEmpty());
        assertTrue(cache.store(space, CoverageMask.EMPTY));
        get(cache, FACE, 2, 1);
        assertTrue(cache.lookup(space).orElseThrow().isEmpty());
        CoverageMask dot = new CoverageMask(0, 0, 1, 1, new byte[] { -1 });
        assertTrue(cache.store(key(FACE, 3), dot));
        assertTrue(cache.lookup(key(FACE, 2)).isEmpty());
        assertSame(dot, get(cache, FACE, 3, 1));
        assertNull(get(cache, FACE, 1, 0));
        assertEquals(List.of(2), created);
        assertFalse(new CoverageMaskCache(0).store(space, CoverageMask.EMPTY));
    }

    @Test
    void removesTheMasksOfOneFont() {
        CoverageMaskCache cache = new CoverageMaskCache(10_000);
        for (int glyphId = 1; glyphId <= 3; glyphId++) {
            get(cache, FACE, glyphId, glyphId);
            get(cache, OTHER, glyphId, 10 * glyphId);
        }
        cache.removeIf(key -> key.face() == OTHER.key());
        assertEquals(3, cache.size());
        assertEquals(3 * ENTRY_BYTES + 6, cache.bytes());
        created.clear();
        get(cache, FACE, 1, 1);
        get(cache, OTHER, 1, 1);
        assertEquals(List.of(1), created);
        cache.clear();
        assertEquals(0, cache.size());
        assertEquals(0, cache.bytes());
    }

    @Test
    void failuresAreNotRemembered() {
        CoverageMaskCache cache = new CoverageMaskCache(10_000);
        assertEquals("rejected", assertThrows(IllegalArgumentException.class,
                () -> cache.getOrCreate(key(FACE, 1), () -> {
                    throw new IllegalArgumentException("rejected");
                })).getMessage());
        assertEquals(0, cache.bytes());
        assertEquals(5, get(cache, FACE, 1, 5).width());
    }

    /** An outline provider can draw glyphs with the same cache, even the one that it is asked for. */
    @Test
    void requestsCanBeNested() {
        CoverageMaskCache cache = new CoverageMaskCache(10_000);
        CoverageMask mask = cache.getOrCreate(key(FACE, 1), () -> {
            for (int glyphId = 1; glyphId <= 20; glyphId++) {
                get(cache, FACE, glyphId, 7);
            }
            return new CoverageMask(0, 0, 9, 1, new byte[9]);
        });
        assertEquals(20, cache.size());
        assertEquals(20 * ENTRY_BYTES + 19 * 7 + 9, cache.bytes());
        assertSame(mask, get(cache, FACE, 1, 7));
    }
}
