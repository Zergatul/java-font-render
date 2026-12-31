package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** What a public cache keeps. Tests of the public API make sure that this does not affect any line. */
class LayoutCacheTest {

    private static final TextOptions OPTIONS = TextOptions.DEFAULT;

    private final LayoutCache cache = new LayoutCache();

    @Test
    void sharesPlansAndOutlines() throws FontFormatException {
        FontFace face = face(FontData.text());
        TextLine first = new ScaledFont(face, 16).layout("bj", OPTIONS, cache);
        assertEquals(1, cache.plans().size());
        assertEquals(2, cache.outlines().size());
        LayoutPlan plan = cache.plans().plan(face, OPTIONS.settings());
        var positioning = plan.positioning(); // already known

        TextLine second = new ScaledFont(face, 20).layout(
                new SegmentedText(List.of("j", "b")), OPTIONS.withSamples(2).withSubpixelSteps(1), cache);
        assertSame(first.glyphs().getFirst().outline(), second.glyphs().getLast().outline());
        assertSame(plan, cache.plans().plan(face, OPTIONS.settings()));
        assertSame(positioning, plan.positioning());
        assertEquals(1, cache.plans().size());
        assertEquals(2, cache.outlines().size());

        // All letter spacings share a plan with disabled ligatures.
        for (TextOptions options : List.of(OPTIONS.withLigatures(false), OPTIONS.withLetterSpacing(1),
                OPTIONS.withLetterSpacing(-0.5))) {
            first.font().layout("b", options, cache);
            assertEquals(2, cache.plans().size());
        }
        first.font().layout("b", OPTIONS.withKerning(false), cache);
        assertEquals(3, cache.plans().size());
        assertEquals(2, cache.outlines().size());
    }

    @Test
    void removesSingleFaces() throws FontFormatException {
        FontFace face = face(FontData.text());
        FontFace small = face(FontData.characters("h", 32));
        ScaledFont font = new ScaledFont(face, 16);
        TextOptions options = OPTIONS.withFallback(List.of(small));
        font.layout("bjh", options, cache);
        assertEquals(List.of(2, 3), List.of(cache.plans().size(), cache.outlines().size()));

        cache.remove(face(FontData.text())); // another object
        assertEquals(List.of(2, 3), List.of(cache.plans().size(), cache.outlines().size()));
        cache.remove(face);
        assertEquals(List.of(1, 1), List.of(cache.plans().size(), cache.outlines().size()));
        cache.remove(small);
        assertEquals(List.of(0, 0), List.of(cache.plans().size(), cache.outlines().size()));
        assertEquals(0, cache.outlines().bytes());

        font.layout("bjh", options, cache);
        assertEquals(List.of(2, 3), List.of(cache.plans().size(), cache.outlines().size()));
        cache.clear();
        assertEquals(List.of(0, 0), List.of(cache.plans().size(), cache.outlines().size()));
    }

    @Test
    void bothPartsAreBounded() throws FontFormatException {
        LayoutCache tiny = new LayoutCache(2, 1500);
        LayoutCache none = new LayoutCache(0, 0);
        List<FontFace> faces = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            faces.add(face(FontData.text()));
        }
        for (FontFace face : faces) {
            for (LayoutCache each : List.of(cache, tiny, none)) {
                new ScaledFont(face, 16).layout("bjf ?", OPTIONS, each);
            }
            assertTrue(tiny.outlines().bytes() <= 1500);
        }
        assertEquals(8, cache.plans().size());
        assertEquals(5 * 10, cache.outlines().size());
        assertEquals(2, tiny.plans().size());
        assertTrue(tiny.outlines().size() > 0);
        assertEquals(List.of(0, 0), List.of(none.plans().size(), none.outlines().size()));
        // The latest ones are left.
        tiny.remove(faces.get(9));
        tiny.remove(faces.get(8));
        assertEquals(0, tiny.plans().size());
    }

    @Test
    void explicitPlanAndOutlineLimitsDoNotAddAHintCacheBudget() throws FontFormatException {
        FontFace face = face(FontData.styled('e'));
        ScaledFont font = new ScaledFont(face, 20);
        TextOptions options = OPTIONS.withHinting(Hinting.MONOCHROME);
        for (LayoutCache limited : List.of(new LayoutCache(0, 0), new LayoutCache(1, 2048))) {
            TextLine line = font.layout("a", options, limited);
            assertTrue(line.glyphs().getFirst().hinted().isPresent());
            assertEquals(List.of(0, 0, 0), counts(limited));
        }
    }

    @Test
    void keepsHintedGlyphsOnlyIfTheyAreNeeded() throws FontFormatException {
        FontFace face = face(FontData.styled('e'));
        FontFace other = face(FontData.styled('h'));
        TextOptions hinted = OPTIONS.withHinting(Hinting.ANTIALIASED).withFallback(List.of(other));
        ScaledFont font = new ScaledFont(face, 20);
        font.layout("ab", OPTIONS, cache);
        assertEquals(0, cache.hints().faceCount());

        TextLine first = font.layout("aba", hinted, cache);
        TextLine second = font.layout("ba", hinted.withHinting(Hinting.MONOCHROME), cache); // the same outlines
        assertSame(first.glyphs().getFirst().hinted().orElseThrow(), second.glyphs().getLast().hinted().orElseThrow());
        assertEquals(List.of(1, 1, 2), counts(cache));
        new ScaledFont(face, 21).layout("ah", hinted, cache); // "h" comes from the other face
        new ScaledFont(face, 21.5).layout("ah", hinted, cache); // not hinted
        assertEquals(List.of(2, 3, 4), counts(cache));
        cache.remove(face);
        assertEquals(List.of(1, 1, 1), counts(cache));
        cache.clear();
        assertEquals(List.of(0, 0, 0), counts(cache));

        LayoutCache tiny = new LayoutCache(8, 1 << 20, 2, 1000);
        LayoutCache none = new LayoutCache(8, 1 << 20, 0, 0);
        for (int size = 10; size < 30; size++) {
            for (LayoutCache each : List.of(cache, tiny, none)) {
                new ScaledFont(face, size).layout("ab!=| x", hinted, each);
            }
            assertTrue(tiny.hints().glyphBytes() <= 1000);
        }
        assertEquals(List.of(1, 8), counts(cache).subList(0, 2));
        assertEquals(List.of(1, 2), counts(tiny).subList(0, 2));
        assertEquals(List.of(0, 0, 0), counts(none));
    }

    /** Returns the numbers of faces, sizes and glyphs. */
    private static List<Integer> counts(LayoutCache cache) {
        HintCache hints = cache.hints();
        return List.of(hints.faceCount(), hints.sizeCount(), hints.glyphCount());
    }

    private static FontFace face(byte[] data) throws FontFormatException {
        return FontFile.parse(data).face(0);
    }
}
