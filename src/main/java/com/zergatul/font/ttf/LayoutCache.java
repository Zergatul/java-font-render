package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Keeps what layouts read from fonts, so that further ones do not read it again. This is useful for text that changes
 * often, such as a counter. Pass the same cache to {@link ScaledFont#layout(String, TextOptions, LayoutCache)} every
 * time. It never affects the result. If the text stays the same, keep the {@link TextLine} instead.
 *
 * <p>There are three independent parts, each with its own limit. What has not been used for the longest time is dropped
 * first.
 * <ul>
 * <li><em>Plans</em> are the rules for ligatures, digits, small capitals, kerning and marks. There is one for each face
 *     and combination of the options for these features, the script and the language, also for fallback fonts that a
 *     line uses. Letter spacing counts as turning ligatures off. Sizes, the settings of a variable font and all other
 *     options share a plan.
 * <li><em>Outlines</em> are the shapes of glyphs and their advance widths. All sizes and options share them, but
 *     different settings of a variable font do not.
 * <li><em>Hinted glyphs</em> are only needed with {@link TextOptions#withHinting}. Each size of a face has its own,
 *     together with the results of the instructions that prepare the font and the size. Without a cache, every layout
 *     runs all of these instructions again.
 * </ul>
 *
 * <p>Neither texts nor lines are kept, and no masks either. The cache belongs to the application. Lines do not refer to
 * it, and stay usable after anything is dropped.
 *
 * <p><strong>Plans and hinted glyphs keep the whole font in memory.</strong> When you no longer need a font,
 * {@linkplain #remove remove} it, or drop the cache together with its fonts.
 *
 * <p>A cache must not be used by several threads at the same time, which includes the whole layout. Give each thread its
 * own. They can still share the fonts, options and lines.
 */
public final class LayoutCache {

    private static final int DEFAULT_PLANS = 8;
    private static final long DEFAULT_OUTLINE_BYTES = 8 << 20;
    private static final int DEFAULT_HINTED_SIZES = 8;
    private static final long DEFAULT_HINTED_BYTES = 4 << 20;

    private final LayoutPlanCache plans;
    private final OutlineCache outlines;
    private final HintCache hints;

    /**
     * Creates an empty cache for 8 plans, 8 MiB of outlines, and 8 sizes with 4 MiB of hinted glyphs. These limits may
     * change in later versions.
     */
    public LayoutCache() {
        this(DEFAULT_PLANS, DEFAULT_OUTLINE_BYTES, DEFAULT_HINTED_SIZES, DEFAULT_HINTED_BYTES);
    }

    /**
     * Caches only plans and outlines. A limit of 0 disables that part of the cache. To also keep hinting results
     * between layouts, use {@link #LayoutCache()} or {@link #LayoutCache(int, long, int, long)}.
     *
     * @param maxPlans        largest number of plans. Allow one for every face and combination of options that is in
     *                        regular use. The size of a plan depends on the font.
     * @param maxOutlineBytes largest size of all outlines together, which is an estimate and includes at least 512
     *                        bytes for each glyph. Outlines that lines still use can take more memory in total.
     * @throws IllegalArgumentException if a limit is negative
     */
    public LayoutCache(int maxPlans, long maxOutlineBytes) {
        this(maxPlans, maxOutlineBytes, 0, 0);
    }

    /**
     * Creates an empty cache with other limits. With 0, nothing of this kind is kept between layouts.
     *
     * @param maxPlans        largest number of plans, see {@link #LayoutCache(int, long)}
     * @param maxOutlineBytes largest size of all outlines together, see {@link #LayoutCache(int, long)}
     * @param maxHintedSizes  largest number of sizes that are prepared for hinting, where every face counts on its own.
     *                        Allow one for each that is in regular use.
     * @param maxHintedBytes  largest size of all hinted glyphs together, which is an estimate like that for outlines,
     *                        with at least 256 bytes for each glyph
     * @throws IllegalArgumentException if a limit is negative
     */
    public LayoutCache(int maxPlans, long maxOutlineBytes, int maxHintedSizes, long maxHintedBytes) {
        plans = new LayoutPlanCache(maxPlans);
        outlines = new OutlineCache(maxOutlineBytes);
        hints = new HintCache(maxHintedSizes, maxHintedBytes);
    }

    LayoutPlanCache plans() {
        return plans;
    }

    OutlineCache outlines() {
        return outlines;
    }

    HintCache hints() {
        return hints;
    }

    /**
     * Drops everything of one face, at all sizes and settings and also as a fallback font. The cache then no longer
     * keeps the face in memory, while other faces stay as they are. The face can be used again, which reads it again.
     *
     * @param face the face to forget. Nothing happens if the cache does not have it.
     */
    public void remove(FontFace face) {
        Objects.requireNonNull(face, "face");
        plans.removeIf(key -> key == face.key());
        outlines.removeIf(key -> key == face.key());
        hints.removeIf(key -> key == face.key());
    }

    /** Drops everything. The cache can be used again. */
    public void clear() {
        plans.clear();
        outlines.clear();
        hints.clear();
    }
}
