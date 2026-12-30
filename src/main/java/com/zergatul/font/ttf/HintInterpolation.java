package com.zergatul.font.ttf;

/**
 * Moves the untouched points of a glyph along one axis, so that the outline follows its touched points. This is what
 * {@code IUP} does, with the rounding of FreeType.
 *
 * <p>Each contour is a closed loop, which is divided into spans of untouched points between two touched ones. Their
 * original positions decide about the new ones, wherever they are now:
 *
 * <ul>
 * <li>Between the touched points, they are interpolated. The factor uses the unscaled positions for precision.
 * <li>Otherwise, they move as far as the touched point that is closer.
 * </ul>
 *
 * <p>With one touched point, its displacement is added to the current position of every other point in the contour.
 * A contour without touched points does not change. Interpolation never sets touch flags.
 */
final class HintInterpolation {

    private final int[] unscaled;
    private final int[] original;
    private final int[] current;
    private final byte[] touched;
    private final int flag;

    private HintInterpolation(HintZone zone, boolean isHorizontal) {
        this.unscaled = isHorizontal ? zone.unscaledX : zone.unscaledY;
        this.original = isHorizontal ? zone.originalX : zone.originalY;
        this.current = isHorizontal ? zone.currentX : zone.currentY;
        this.touched = zone.touched;
        this.flag = isHorizontal ? HintZone.TOUCHED_X : HintZone.TOUCHED_Y;
    }

    /** Modifies the current positions of the zone. Points without a contour, such as phantom points, do not matter. */
    static void run(HintZone zone, boolean isHorizontal) {
        HintInterpolation interpolation = new HintInterpolation(zone, isHorizontal);
        for (int contour = 0; contour < zone.contourCount(); contour++) {
            interpolation.moveContour(zone.contourStart(contour), zone.contourEnd(contour));
        }
    }

    private void moveContour(int start, int end) {
        int first = findTouched(start, end);
        if (first > end) {
            return;
        }
        int last = first;
        for (int next = findTouched(first + 1, end); next <= end; next = findTouched(next + 1, end)) {
            moveSpan(last + 1, next - 1, last, next);
            last = next;
        }
        if (last == first) {
            int distance = current[first] - original[first];
            for (int point = start; point <= end; point++) {
                current[point] += point == first ? 0 : distance;
            }
        } else { // Both parts of the span that contains the ends of the contour
            moveSpan(last + 1, end, last, first);
            moveSpan(start, first - 1, last, first);
        }
    }

    /** Returns the next touched point, or the one after the end if there is none. */
    private int findTouched(int point, int end) {
        while (point <= end && (touched[point] & flag) == 0) {
            point++;
        }
        return point;
    }

    /** Moves consecutive points. If both references have the same unscaled position, the order of them matters. */
    private void moveSpan(int start, int end, int before, int after) {
        if (start > end) {
            return; // Adjacent touched points have nothing to interpolate.
        }
        int lower = unscaled[before] <= unscaled[after] ? before : after;
        int upper = lower == before ? after : before;
        int range = unscaled[upper] - unscaled[lower];
        // Without a range, no other point can be between them.
        int factor = range == 0 ? 0 : F26Dot6.multiplyDivide(current[upper] - current[lower], Fixed.ONE, range);
        for (int point = start; point <= end; point++) {
            int position = original[point];
            if (position <= original[lower]) {
                position += current[lower] - original[lower];
            } else if (position >= original[upper]) {
                position += current[upper] - original[upper];
            } else {
                position = current[lower] + F26Dot6.scale(unscaled[point] - unscaled[lower], factor);
            }
            current[point] = position;
        }
    }
}
