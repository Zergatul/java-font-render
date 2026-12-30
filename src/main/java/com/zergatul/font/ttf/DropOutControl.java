package com.zergatul.font.ttf;

/**
 * How {@link MonochromeRasterizer} preserves parts of a shape that are too thin to contain the center of a pixel. A font
 * selects this with {@code SCANCTRL} and {@code SCANTYPE}, separately for each size and glyph.
 */
enum DropOutControl {

    /** Thin parts can have gaps or vanish. */
    DISABLED("off", false, false),
    /** {@code SCANTYPE} 0: fills the pixel on the left or below. */
    SIMPLE_WITH_STUBS("simple, including stubs", false, false),
    /** {@code SCANTYPE} 1: like type 0, but not at the ends of strokes. */
    SIMPLE("simple, excluding stubs", false, true),
    /** {@code SCANTYPE} 4: fills the pixel that is closer to the middle of the part. */
    SMART_WITH_STUBS("smart, including stubs", true, false),
    /** {@code SCANTYPE} 5: like type 4, but not at the ends of strokes. */
    SMART("smart, excluding stubs", true, true);

    /** For the viewer. */
    final String description;
    /** Whether to prefer the closer one of two pixels. */
    final boolean smart;
    final boolean excludesStubs;

    DropOutControl(String description, boolean smart, boolean excludesStubs) {
        this.description = description;
        this.smart = smart;
        this.excludesStubs = excludesStubs;
    }

    /**
     * Returns what a program has selected. {@code SCANTYPE} alone does not turn it on. All types without a rule turn it
     * off, which are 2, 3, 6, 7 and everything above.
     */
    static DropOutControl of(HintGraphics graphics) {
        if (!graphics.scanControl) {
            return DISABLED;
        }
        return switch (graphics.scanType) {
            case 0 -> SIMPLE_WITH_STUBS;
            case 1 -> SIMPLE;
            case 4 -> SMART_WITH_STUBS;
            case 5 -> SMART;
            default -> DISABLED;
        };
    }
}
