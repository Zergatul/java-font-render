package com.zergatul.font.ttf;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Keeps masks in memory up to a fixed size, and drops those first that have not been used for the longest time. Masks
 * without pixels are remembered too. Only {@link #getOrCreate} returns null for them.
 *
 * <p>It must not be used by several threads at the same time. Dropped masks stay valid for everyone who still has
 * them. All users share the arrays, so these must not be modified.
 */
final class CoverageMaskCache implements GlyphCache<CoverageMask> {

    /**
     * Estimated size of an entry in addition to its pixels and coordinates. It also limits the number of masks that are
     * empty or have only a few pixels.
     */
    static final int ENTRY_BYTES = 256;

    private final long maxBytes;
    private final Map<GlyphKey, CoverageMask> masks = new LinkedHashMap<>(16, 0.75f, true); // by the last use
    private long bytes;

    /**
     * Creates an empty cache.
     *
     * @param maxBytes limit for all entries together, including {@link #ENTRY_BYTES} for each. A larger mask is
     *                 returned without keeping it, so 0 keeps nothing.
     */
    CoverageMaskCache(long maxBytes) {
        if (maxBytes < 0) {
            throw new IllegalArgumentException("The size of the cache is negative: " + maxBytes);
        }
        this.maxBytes = maxBytes;
    }

    @Override
    public CoverageMask getOrCreate(GlyphKey key, Supplier<CoverageMask> rasterize) {
        CoverageMask mask = masks.get(key);
        if (mask == null) {
            mask = rasterize.get(); // not in computeIfAbsent, because an outline provider can draw other glyphs
            store(key, mask);
        }
        return mask.isEmpty() ? null : mask;
    }

    /**
     * Looks up a key without rasterizing, for a {@link DeferredMask}. A miss returns an empty optional. A finished
     * mask without pixels is present and counts as used, so the caller need not request it again.
     */
    Optional<CoverageMask> lookup(GlyphKey key) {
        return Optional.ofNullable(masks.get(key));
    }

    /**
     * Stores a finished mask on the thread that owns this cache. The mask must be the result for this key.
     * Returns false if it is too large to keep, so the caller can handle it separately.
     */
    boolean store(GlyphKey key, CoverageMask mask) {
        long size = size(key, mask);
        if (size > maxBytes) {
            return false; // It would only displace all others.
        }
        CoverageMask previous = masks.put(key, mask);
        bytes += size - (previous == null ? 0 : size(key, previous));
        Iterator<Map.Entry<GlyphKey, CoverageMask>> oldest = masks.entrySet().iterator();
        while (bytes > maxBytes) {
            Map.Entry<GlyphKey, CoverageMask> entry = oldest.next();
            bytes -= size(entry.getKey(), entry.getValue());
            oldest.remove();
        }
        return true;
    }

    private static long size(GlyphKey key, CoverageMask mask) {
        return ENTRY_BYTES + (long) Short.BYTES * key.coordinates().axisCount() + mask.coverage().length;
    }

    /** Returns the number of masks, including those without pixels. */
    int size() {
        return masks.size();
    }

    /** Returns the estimated size of all entries, which never exceeds the limit. */
    long bytes() {
        return bytes;
    }

    /**
     * Drops all masks whose key matches. For example, {@code key -> key.face() == face.key()} drops those of a font
     * that was closed. This is not necessary, because they are never mistaken for those of another one.
     */
    void removeIf(Predicate<GlyphKey> filter) {
        masks.entrySet().removeIf(entry -> {
            boolean isRemoved = filter.test(entry.getKey());
            if (isRemoved) {
                bytes -= size(entry.getKey(), entry.getValue());
            }
            return isRemoved;
        });
    }

    void clear() {
        masks.clear();
        bytes = 0;
    }
}
