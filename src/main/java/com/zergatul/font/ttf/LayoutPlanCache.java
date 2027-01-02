package com.zergatul.font.ttf;

import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.SequencedMap;
import java.util.function.Predicate;

/**
 * Keeps the lookups of a limited number of {@linkplain LayoutPlan plans}, so that lines with other texts do not read
 * them again. Those that have not been used for the longest time are dropped first. Pass it to
 * {@link TextLine#layOut(ScaledFont, String, LayoutSettings, LayoutPlanCache, java.util.Optional)}.
 *
 * <p>There is one plan for each face and {@link LayoutSettings}, where the amount of letter spacing does not matter. It
 * only decides whether there are optional ligatures, see {@link LayoutSettings#forLookups()}. Whether digits are kerned
 * does not matter either. A fallback font gets its own when a line uses it for the first time. All sizes and instances
 * of a face share a plan, while the values that vary are still determined for each instance. The rules are applied again
 * to every line. The cache keeps neither texts nor results.
 *
 * <p>Unlike an {@link OutlineCache}, which is independent of this one, it keeps the faces and the data of their fonts in
 * memory. Call {@link #removeIf} when a font is closed, or drop the cache together with its fonts.
 *
 * <p>It must not be used by several threads at the same time, which applies to the whole layout.
 */
final class LayoutPlanCache {

    private record Key(FontFace.Key face, LayoutSettings settings) {}

    private final int maxPlans;
    private final SequencedMap<Key, LayoutPlan> plans = new LinkedHashMap<>(16, 0.75f, true); // by the last use

    /**
     * Creates an empty cache.
     *
     * @param maxPlans limit for the number of plans. With 0, every line reads the lookups again, but still only once for
     *                 each of its faces. The size of a plan depends on the font, and is only limited by what
     *                 {@link GsubSubstitution} and {@link GposPositioning} accept.
     */
    LayoutPlanCache(int maxPlans) {
        if (maxPlans < 0) {
            throw new IllegalArgumentException("The number of plans is negative: " + maxPlans);
        }
        this.maxPlans = maxPlans;
    }

    /** Returns the plan of a face, which does not read anything until it is used. It stays usable after it is dropped. */
    LayoutPlan plan(FontFace face, LayoutSettings settings) {
        if (maxPlans == 0) {
            return new LayoutPlan(face, settings);
        }
        Key key = new Key(face.key(), settings.forLookups());
        LayoutPlan plan = plans.get(key);
        if (plan == null) {
            plan = new LayoutPlan(face, settings);
            if (plans.size() == maxPlans) {
                plans.pollFirstEntry();
            }
            plans.put(key, plan);
        }
        return plan;
    }

    int size() {
        return plans.size();
    }

    /**
     * Drops the plans of all matching faces. For example, {@code key -> key == face.key()} drops those of a font that
     * was closed. Otherwise, its data stays in memory until other plans replace them.
     */
    void removeIf(Predicate<FontFace.Key> filter) {
        Objects.requireNonNull(filter, "filter");
        plans.keySet().removeIf(key -> filter.test(key.face));
    }

    void clear() {
        plans.clear();
    }
}
