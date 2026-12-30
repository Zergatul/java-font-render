package com.zergatul.font.ttf;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Keeps outlines and horizontal metrics in memory up to a fixed size, so that several lines and single glyphs do not
 * read them again. Those that have not been used for the longest time are dropped first. Pass it to
 * {@link TextLine#layOut(ScaledFont, String, Kerning, Substitutions, MarkPositioning, OutlineCache)}, or request single
 * glyphs with {@link #glyph}.
 *
 * <p>Everything is in font units, so all sizes, positions and colors share it. It only depends on the face, the
 * position in the design space and the final glyph ID. Another {@link FontInstance} of the same face at an equal
 * position therefore uses the same entries. Kerning, attachments and other positions are never kept, and neither are
 * color layers. Masks have their own cache, see {@link GlyphCache}.
 *
 * <p>The cache does not refer to any font, instance or {@link OutlineProvider}. Failures are not remembered, so a
 * malformed glyph fails on every request, as it does without a cache.
 *
 * <p>It must not be used by several threads at the same time. Dropped outlines stay valid for everyone who still has
 * them, such as lines, which can take more memory than the limit in total.
 */
final class OutlineCache {

    /**
     * Estimated size of an entry in addition to its arrays, coordinates and texts. It also limits the number of
     * outlines that are empty or have only a few points.
     */
    static final int ENTRY_BYTES = 512;

    private record Key(FontFace.Key face, NormalizedCoordinates coordinates, int glyphId) {}

    /** What the cache keeps. Nothing in it refers to the font. */
    private static final class Entry {

        private final FaceOutline outline; // can have the metrics of an instance that no longer exists
        private Optional<InstanceMetrics> metrics; // null until they are requested
        private long bytes;

        private Entry(Key key, FaceOutline outline) {
            this.outline = outline;
            bytes = ENTRY_BYTES + (long) Short.BYTES * key.coordinates.axisCount() + outline.arrayBytes();
        }
    }

    /**
     * Glyph of one instance. It refers to the font, so do not keep it any longer than necessary. The outline and the
     * metrics do not. It stays usable after the cache has dropped the glyph.
     */
    final class CachedGlyph {

        private final FontInstance instance;
        private final Key key;
        private final Entry entry;
        private final FaceOutline outline;

        private CachedGlyph(FontInstance instance, Key key, Entry entry) {
            this.instance = instance;
            this.key = key;
            this.entry = entry;
            outline = instance.adopt(entry.outline);
        }

        /** Returns the outline as from {@link FontInstance#outline(int)}. This is always the same object. */
        FaceOutline outline() {
            return outline;
        }

        /**
         * Returns the metrics as from {@link FontInstance#metrics(FaceOutline)}, or empty if the font has no usable
         * ones. They are determined on the first request.
         */
        Optional<InstanceMetrics> metrics() {
            if (entry.metrics == null) {
                entry.metrics = instance.metrics(outline);
                entry.metrics.ifPresent(metrics -> grow(key, entry, textBytes(metrics)));
            }
            return entry.metrics;
        }
    }

    private final long maxBytes;
    private final Map<Key, Entry> entries = new LinkedHashMap<>(16, 0.75f, true); // by the last use
    private long bytes;

    /**
     * Creates an empty cache.
     *
     * @param maxBytes limit for all entries together, including {@link #ENTRY_BYTES} for each. A larger outline is
     *                 returned without keeping it, so 0 keeps nothing.
     */
    OutlineCache(long maxBytes) {
        if (maxBytes < 0) {
            throw new IllegalArgumentException("The size of the cache is negative: " + maxBytes);
        }
        this.maxBytes = maxBytes;
    }

    /**
     * Returns a glyph, and reads its outline if it is not in the cache.
     *
     * @param glyphId glyph after substitutions
     * @throws FontFormatException       if the glyph is malformed, see {@link FontInstance#outline(int)}
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    CachedGlyph glyph(FontInstance instance, int glyphId) throws FontFormatException {
        Key key = new Key(instance.face().key(), instance.coordinates(), glyphId);
        Entry entry = entries.get(key);
        if (entry == null) {
            // Not in computeIfAbsent, because an outline provider can throw checked exceptions and use this cache.
            entry = new Entry(key, instance.outline(glyphId));
            add(key, entry);
        }
        return new CachedGlyph(instance, key, entry);
    }

    private void add(Key key, Entry entry) {
        if (entry.bytes > maxBytes) {
            return; // It would only displace all others.
        }
        Entry previous = entries.put(key, entry);
        bytes += entry.bytes - (previous == null ? 0 : previous.bytes);
        trim();
    }

    /** Counts what was added to an entry, unless it has been dropped or replaced in the meantime. */
    private void grow(Key key, Entry entry, long added) {
        // A get would mark a newer entry for the same key as recently used even if this one was evicted.
        if (added == 0 || !entries.remove(key, entry)) {
            return;
        }
        bytes -= entry.bytes;
        entry.bytes += added;
        add(key, entry);
    }

    private void trim() {
        if (bytes <= maxBytes) {
            return;
        }
        Iterator<Entry> oldest = entries.values().iterator();
        while (bytes > maxBytes) {
            bytes -= oldest.next().bytes;
            oldest.remove();
        }
    }

    /**
     * Returns the size of the explanations, which only exist if the font cannot adjust a metric. Several glyphs can
     * share them, but they count for each one.
     */
    private static long textBytes(InstanceMetrics metrics) {
        return (long) Character.BYTES * (metrics.advanceProblem().map(String::length).orElse(0)
                + metrics.leftSideBearingProblem().map(String::length).orElse(0));
    }

    /** Returns the number of glyphs, including those with empty outlines. */
    int size() {
        return entries.size();
    }

    /** Returns the estimated size of all entries, which never exceeds the limit. */
    long bytes() {
        return bytes;
    }

    /**
     * Drops the glyphs of all matching faces, at every position in their design spaces. For example,
     * {@code key -> key == face.key()} drops those of a font that was closed. This is not necessary, because they are
     * never mistaken for those of another one.
     */
    void removeIf(Predicate<FontFace.Key> filter) {
        Objects.requireNonNull(filter, "filter");
        entries.entrySet().removeIf(entry -> {
            boolean isRemoved = filter.test(entry.getKey().face);
            if (isRemoved) {
                bytes -= entry.getValue().bytes;
            }
            return isRemoved;
        });
    }

    void clear() {
        entries.clear();
        bytes = 0;
    }
}
