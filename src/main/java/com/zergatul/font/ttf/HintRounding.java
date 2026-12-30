package com.zergatul.font.ttf;

/**
 * State of the instructions that round distances, in units of 1/64 of a pixel. Distances are rounded to the sum of the
 * phase and a multiple of the period.
 *
 * <p>Negative distances are rounded like positive ones, with the opposite sign. So {@link #DOWN_TO_GRID} is towards
 * zero and {@link #UP_TO_GRID} away from it. Rounding never changes the sign. Where it would, the result is the phase
 * with the original sign, and 0 counts as positive. All of this is the same as in FreeType, including overflows.
 *
 * @param threshold  what is added before rounding down to a multiple of the period
 * @param isDiagonal whether the period is a multiple of half the square root of 2 instead of a power of 2
 */
record HintRounding(int period, int phase, int threshold, boolean isDiagonal) {

    static final HintRounding TO_HALF_GRID = new HintRounding(64, 32, 32, false);
    static final HintRounding TO_GRID = new HintRounding(64, 0, 32, false);
    static final HintRounding TO_DOUBLE_GRID = new HintRounding(32, 0, 16, false);
    static final HintRounding DOWN_TO_GRID = new HintRounding(64, 0, 0, false);
    static final HintRounding UP_TO_GRID = new HintRounding(64, 0, 63, false);
    static final HintRounding OFF = new HintRounding(1, 0, 0, false);

    private static final int GRID_PERIOD = 0x4000; // 1 in 2.14
    private static final int DIAGONAL_GRID_PERIOD = 0x2D41; // half the square root of 2

    /**
     * Returns the state for {@code SROUND} or {@code S45ROUND}.
     *
     * @param selector only the lowest 8 bits count: 2 for the period, 2 for the phase and 4 for the threshold. The
     *                 reserved period is the same as that of the grid. A phase is always relative to the period.
     */
    static HintRounding of(int selector, boolean isDiagonal) {
        int gridPeriod = isDiagonal ? DIAGONAL_GRID_PERIOD : GRID_PERIOD;
        int period = switch (selector >> 6 & 3) {
            case 0 -> gridPeriod / 2;
            case 2 -> gridPeriod * 2;
            default -> gridPeriod;
        };
        int phase = period * (selector >> 4 & 3) / 4;
        int threshold = (selector & 15) == 0 ? period - 1 : ((selector & 15) - 4) * period / 8;
        // Each of them loses its lowest bits separately, so a diagonal period is 22, 45 or 90.
        return new HintRounding(period >> 8, phase >> 8, threshold >> 8, isDiagonal);
    }

    int round(int distance) {
        if (distance >= 0) {
            int rounded = roundDown(distance + (threshold - phase)) + phase;
            return rounded < 0 ? phase : rounded;
        }
        int rounded = -roundDown(threshold - phase - distance) - phase;
        return rounded > 0 ? -phase : rounded;
    }

    /** The results only differ for negative values, which FreeType divides towards zero. */
    private int roundDown(int value) {
        return isDiagonal ? value / period * period : value & -period;
    }
}
