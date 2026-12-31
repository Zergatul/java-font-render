package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Tells whether the font of a run is hinted, if this was requested with {@link TextLine#hinted}.
 *
 * @param skipsGlyphs whether the font has disabled the programs of all glyphs at this size. They are still drawn like
 *                    hinted ones, with whole advance widths.
 * @param problem     reason why the run is laid out and drawn without hinting, or empty if it is hinted. Single glyphs
 *                    of a hinted run can still have their own {@link GridFit#problem}.
 */
record RunHinting(boolean skipsGlyphs, Optional<String> problem) {

    boolean isHinted() {
        return problem.isEmpty();
    }
}
