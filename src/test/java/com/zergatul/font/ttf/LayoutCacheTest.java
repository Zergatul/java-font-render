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

    private static FontFace face(byte[] data) throws FontFormatException {
        return FontFile.parse(data).face(0);
    }
}
