package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Outlines and advance widths of the different glyphs of one line, each of which is only requested once, no matter how
 * often it occurs and in which runs. Everything that depends on the place in the line, such as positions and
 * characters, belongs to {@link TextLine.LineGlyph} instead.
 *
 * <p>Create an object for every layout and drop it afterward, so that nothing stays in memory except for the outlines
 * that the line uses, and those in an {@link OutlineCache} of the caller. A line does not depend on what this cache can
 * keep. A glyph is read when it is first requested, unless it is in the cache. If this fails, nothing is remembered,
 * and the next request tries again. An object must not be used by several threads.
 */
final class LayoutGlyphs {

    /**
     * What all occurrences of a glyph have in common, in units of its font. Glyph IDs are only comparable within a
     * face, and their outlines and metrics within an instance.
     */
    static final class Entry {

        private final FontInstance instance;
        private final int glyphId;
        private final FaceOutline outline;
        private final OutlineCache.CachedGlyph cached; // null for a layout without a shared cache
        private int advanceWidth = -1; // never negative once it is known

        private Entry(FontInstance instance, int glyphId, OutlineCache cache) throws FontFormatException {
            this.instance = instance;
            this.glyphId = glyphId;
            cached = cache == null ? null : cache.glyph(instance, glyphId);
            outline = cached == null ? instance.outline(glyphId) : cached.outline();
        }

        /** Returns the outline relative to the glyph origin. This is always the same object. */
        FaceOutline outline() {
            return outline;
        }

        /**
         * Returns the advance width without any adjustments, see {@link FontInstance#metrics(FaceOutline)}. It is
         * determined on the first request, so outlines can be checked before without regard to the metrics.
         *
         * @throws FontFormatException if the font has no usable horizontal metrics
         */
        int advanceWidth() throws FontFormatException {
            if (advanceWidth < 0) {
                advanceWidth = (cached == null ? instance.metrics(outline) : cached.metrics())
                        .orElseThrow(() -> new FontFormatException("Font has no usable horizontal metrics"))
                        .advanceWidth();
            }
            return advanceWidth;
        }
    }

    private final OutlineCache cache;

    // Hash table with linear probing, which avoids a key and a node for every glyph. Nothing is ever removed.
    private Entry[] entries = new Entry[16]; // The length is a power of two, and at least half of it is null.
    private int count;

    /** Reads every glyph of the line from its font. */
    LayoutGlyphs() {
        cache = null;
    }

    /** @param cache has glyphs of earlier lines, and receives those of this one */
    LayoutGlyphs(OutlineCache cache) {
        this.cache = Objects.requireNonNull(cache, "cache");
    }

    /**
     * Returns a glyph. If this is the first request for it, its outline comes from the cache or is read.
     *
     * @param glyphId glyph after substitutions
     * @throws FontFormatException       if the glyph is malformed, see {@link FontInstance#outline(int)}
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    Entry get(FontInstance instance, int glyphId) throws FontFormatException {
        Entry entry = entries[slot(instance, glyphId)];
        if (entry == null) {
            entry = new Entry(instance, glyphId, cache);
            add(entry);
        }
        return entry;
    }

    private void add(Entry entry) {
        if (2 * (count + 1) > entries.length) {
            Entry[] smaller = entries;
            entries = new Entry[2 * smaller.length];
            for (Entry existing : smaller) {
                if (existing != null) {
                    entries[slot(existing.instance, existing.glyphId)] = existing;
                }
            }
        }
        entries[slot(entry.instance, entry.glyphId)] = entry;
        count++;
    }

    /** Returns the place of a glyph in the table, or the one where it belongs if it is not there. */
    private int slot(FontInstance instance, int glyphId) {
        int hash = 31 * instance.hashCode() + glyphId;
        int mask = entries.length - 1;
        int slot = (hash ^ (hash >>> 16)) & mask;
        while (entries[slot] != null && (entries[slot].glyphId != glyphId || entries[slot].instance != instance)) {
            slot = (slot + 1) & mask;
        }
        return slot;
    }
}
