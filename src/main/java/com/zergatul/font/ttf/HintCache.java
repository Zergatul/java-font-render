package com.zergatul.font.ttf;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Keeps what the TrueType programs of fonts have left behind, so that {@link TextLine#hinted} does not run them again
 * for every line: {@code fpgm} for each face, {@code prep} for each size and the hinted outlines of glyphs. Those that
 * have not been used for the longest time are dropped first.
 *
 * <p>The programs always give the same result, so failures are remembered as well, together with their work. A line
 * therefore does not depend on what is in the cache.
 *
 * <p><b>It keeps the data of its fonts in memory</b>, unlike an {@link OutlineCache}. Use {@link #removeIf} when a font
 * is closed. It must not be used by several threads at the same time.
 */
final class HintCache {

    /** Estimated size of an entry in addition to its arrays or text. */
    static final int ENTRY_BYTES = 256;

    /**
     * Result of running programs, or the reason why there is none.
     *
     * @param problem not empty if and only if there is no value
     * @param steps   work for a glyph, even if it failed, see {@link HintWork}. It does not matter for anything else.
     */
    record Attempt<T>(Optional<T> value, String problem, long steps) {

        private interface Step<T> {
            T run(HintWork work) throws FontFormatException;
        }

        private static <T> Attempt<T> of(Step<T> step) {
            HintWork work = new HintWork();
            try {
                T value = step.run(work);
                return new Attempt<>(Optional.of(value), "", work.steps());
            } catch (FontFormatException e) {
                return new Attempt<>(Optional.empty(), e.getMessage(), work.steps());
            }
        }
    }

    private record SizeKey(FontFace.Key face, int pixelsPerEm) {}

    private record GlyphKey(SizeKey size, int glyphId) {}

    private final int maxSizes;
    private final long maxGlyphBytes;
    // All of them are ordered by the last use.
    private final Map<FontFace.Key, Attempt<HintedFace>> faces = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<SizeKey, Attempt<HintedSize>> sizes = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<GlyphKey, Attempt<HintedGlyph>> glyphs = new LinkedHashMap<>(16, 0.75f, true);
    private long glyphBytes;

    /**
     * Creates an empty cache. With zeros it keeps nothing, but every line still runs each program only once.
     *
     * @param maxSizes      number of sizes, where each face counts on its own. It is also the limit for faces.
     * @param maxGlyphBytes limit for all glyphs together, including {@link #ENTRY_BYTES} for each. Larger ones are not
     *                      kept.
     */
    HintCache(int maxSizes, long maxGlyphBytes) {
        if (maxSizes < 0 || maxGlyphBytes < 0) {
            throw new IllegalArgumentException(
                    "The size of the cache is negative: " + maxSizes + ", " + maxGlyphBytes);
        }
        this.maxSizes = maxSizes;
        this.maxGlyphBytes = maxGlyphBytes;
    }

    /**
     * Returns a face at a size, and runs {@code fpgm} and {@code prep} if necessary.
     *
     * @throws IllegalArgumentException if the size is not from 1 to {@value HintFont#MAX_PIXELS_PER_EM}
     */
    Attempt<HintedSize> size(FontFace face, int pixelsPerEm) {
        SizeKey key = new SizeKey(face.key(), pixelsPerEm);
        Attempt<HintedSize> size = sizes.get(key);
        if (size == null) {
            Attempt<HintedFace> hinted = face(face);
            size = hinted.value().isEmpty()
                    ? new Attempt<>(Optional.empty(), hinted.problem(), 0)
                    : Attempt.of(_ -> hinted.value().get().atSize(pixelsPerEm));
            keep(sizes, key, size);
        }
        return size;
    }

    private Attempt<HintedFace> face(FontFace face) {
        Attempt<HintedFace> hinted = faces.get(face.key());
        if (hinted == null) {
            hinted = Attempt.of(_ -> face.hintedFace());
            keep(faces, face.key(), hinted);
        }
        return hinted;
    }

    private <K, V> void keep(Map<K, V> entries, K key, V value) {
        if (maxSizes == 0) {
            return;
        }
        if (entries.size() == maxSizes) {
            entries.remove(entries.keySet().iterator().next());
        }
        entries.put(key, value);
    }

    /**
     * Returns a hinted glyph, and runs its programs if necessary.
     *
     * @param size of the same face, see {@link #size}
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    Attempt<HintedGlyph> glyph(FontFace face, HintedSize size, int glyphId) {
        GlyphKey key = new GlyphKey(new SizeKey(face.key(), size.state.pixelsPerEm), glyphId);
        Attempt<HintedGlyph> glyph = glyphs.get(key);
        if (glyph == null) {
            glyph = Attempt.of(work -> size.glyph(glyphId, work));
            add(key, glyph);
        }
        return glyph;
    }

    private void add(GlyphKey key, Attempt<HintedGlyph> glyph) {
        long bytes = bytes(glyph);
        if (bytes > maxGlyphBytes) {
            return; // It would only displace all others.
        }
        glyphs.put(key, glyph);
        glyphBytes += bytes;
        Iterator<Attempt<HintedGlyph>> oldest = glyphs.values().iterator();
        while (glyphBytes > maxGlyphBytes) {
            glyphBytes -= bytes(oldest.next());
            oldest.remove();
        }
    }

    private static long bytes(Attempt<HintedGlyph> glyph) {
        return ENTRY_BYTES + glyph.value().map(HintedGlyph::arrayBytes).orElse(0L)
                + (long) Character.BYTES * glyph.problem().length();
    }

    /** Returns the number of faces, including those that cannot be hinted. */
    int faceCount() {
        return faces.size();
    }

    /** Returns the number of sizes, including those that failed. */
    int sizeCount() {
        return sizes.size();
    }

    /** Returns the number of glyphs, including those that failed. */
    int glyphCount() {
        return glyphs.size();
    }

    /** Returns the estimated size of all glyphs, which never exceeds the limit. */
    long glyphBytes() {
        return glyphBytes;
    }

    /** Drops everything of the matching faces, for example {@code key -> key == face.key()} for a closed font. */
    void removeIf(Predicate<FontFace.Key> filter) {
        Objects.requireNonNull(filter, "filter");
        faces.keySet().removeIf(filter);
        sizes.keySet().removeIf(key -> filter.test(key.face));
        glyphs.entrySet().removeIf(entry -> {
            boolean isRemoved = filter.test(entry.getKey().size.face);
            if (isRemoved) {
                glyphBytes -= bytes(entry.getValue());
            }
            return isRemoved;
        });
    }

    void clear() {
        faces.clear();
        sizes.clear();
        glyphs.clear();
        glyphBytes = 0;
    }
}
