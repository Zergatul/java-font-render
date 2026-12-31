package com.zergatul.font.ttf;

import java.util.Optional;
import java.util.Set;

/**
 * Masks, outlines, lookups and hinted glyphs that the viewer keeps between renders, so that changing the text, the
 * colors or the overlays does not rasterize the same glyphs again, and changing the size does not read them again.
 * Single glyphs and lines share the masks and outlines. All caches have their own limit and do not depend on each
 * other. Only the rendering thread uses this object, so nothing is synchronized.
 *
 * <p>The last line is kept as a whole, because other colors do not even need another layout.
 */
final class RenderCache {

    /** Enough for thousands of glyphs at common sizes. The largest masks are not kept at all. */
    static final long MAX_BYTES = 64L << 20;

    /** Enough for thousands of glyphs of common fonts, and for several of the most complex ones that are possible. */
    static final long MAX_OUTLINE_BYTES = 16L << 20;

    /** Enough to go back and forth between two selections of features, each with a fallback font. */
    static final int MAX_PLANS = 4;

    /** Enough to compare several sizes of a font and its fallback. */
    static final int MAX_HINTED_SIZES = 16;

    /** Enough for thousands of hinted glyphs of common fonts. */
    static final long MAX_HINTED_BYTES = 16L << 20;

    private final CoverageMaskCache masks = new CoverageMaskCache(MAX_BYTES);
    private final OutlineCache outlines = new OutlineCache(MAX_OUTLINE_BYTES);
    private final LayoutPlanCache plans = new LayoutPlanCache(MAX_PLANS);
    private final HintCache hints = new HintCache(MAX_HINTED_SIZES, MAX_HINTED_BYTES);
    private Set<FontFace.Key> fonts = Set.of();
    private Line last; // null if there is none

    /** Line together with everything that it was created from, apart from its settings. */
    private record Line(FontDesign primary, Optional<FontDesign> fallback, TextRender render) {

        boolean differsOnlyInColors(
                FontDesign primary, Optional<FontDesign> fallback, SegmentedText text, RenderSettings settings) {
            RenderSettings own = render.settings();
            return this.primary.equals(primary) && this.fallback.equals(fallback) && render.text().equals(text)
                    && own.coloring().differsOnlyInColors(settings.coloring())
                    && own.equals(settings.withColoring(own.coloring()));
        }
    }

    /**
     * Returns this object for the next render, and drops everything of fonts that are no longer open. The masks of
     * other sizes, positions and axis values stay until there is not enough space, and so do the outlines and the
     * lookups of other features.
     *
     * @param fonts all open fonts, even if this render does not use them
     */
    RenderCache forFonts(Set<FontFace.Key> fonts) {
        if (!this.fonts.equals(fonts)) {
            masks.removeIf(key -> !fonts.contains(key.face()));
            outlines.removeIf(face -> !fonts.contains(face));
            plans.removeIf(face -> !fonts.contains(face));
            hints.removeIf(face -> !fonts.contains(face));
            last = null;
            this.fonts = fonts;
        }
        return this;
    }

    /**
     * Returns the same as {@link TextRender#create}. If only colors have changed since the last line, this one is drawn
     * again without another layout.
     */
    TextRender line(
            FontDesign primary, Optional<FontDesign> fallback, SegmentedText text, RenderSettings settings)
            throws FontFormatException {
        Line previous = last;
        last = null; // also if this fails, so that nothing keeps an earlier line
        TextRender render = previous != null && previous.differsOnlyInColors(primary, fallback, text, settings)
                ? previous.render.recolored(settings.coloring(), masks)
                : TextRender.create(primary, fallback, text, settings, masks, outlines, plans, hints);
        last = new Line(primary, fallback, render);
        return render;
    }

    CoverageMaskCache masks() {
        return masks;
    }

    OutlineCache outlines() {
        return outlines;
    }

    LayoutPlanCache plans() {
        return plans;
    }

    HintCache hints() {
        return hints;
    }
}
