package com.zergatul.font.ttf;

import com.zergatul.font.ttf.MonochromeRasterizer.PixelBox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Preserves thin parts of a glyph for {@link MonochromeRasterizer}, by the rules of the TrueType specification and
 * FreeType's interpretation where it is vague.
 *
 * <p>A line through the centers of a row of pixels crosses a shape in spans, each from an edge that goes up to one that
 * goes down. A span is a drop-out if it is between two neighboring centers without meeting either. Then one of these two
 * pixels is filled, unless one of them already is. Which one depends on the {@link DropOutControl} of the contour:
 *
 * <ul>
 * <li>Simple rules choose the left one. Smart ones choose the one whose center is closer to the middle of the span, and
 *     the left one if the middle is less than 1/128 of a pixel closer to the right.
 * <li>If only the other pixel is between the outermost points of the glyph, this one is filled instead.
 * <li>A stub is a span next to where its two edges meet, such as the end of a stroke. If stubs are excluded, they are
 *     only filled if the outline extends at least half a pixel beyond the line, and the span is as wide.
 * </ul>
 *
 * <p>Afterward, the same applies to columns, where the lower pixel takes the place of the left one. Rows come first, so
 * what they fill can make a pixel in a column unnecessary.
 *
 * <p>Whether there is a drop-out is always decided without rounding. Only the choice between the two pixels and the
 * width of a stub use floating-point numbers. The result does not depend on the first point of a contour, unless several
 * of its edges meet at the same place, so that there is more than one way to pair them.
 */
final class DropOutFiller {

    private static final int PIXEL = GridPath.PIXEL;

    /** Much more than the rounding errors of a column and much less than any distance that matters. */
    private static final double TOLERANCE = 1e-6;
    /** Smallest distance from the left center to the middle of a span for which the right pixel is closer. */
    private static final double RIGHT_IS_CLOSER = 0.5 + 1.0 / PIXEL - TOLERANCE;
    private static final double WIDE_STUB = 0.5 - TOLERANCE;

    private DropOutFiller() {}

    static boolean isNeeded(HintedGlyph glyph) {
        for (int i = 0; i < glyph.contourCount(); i++) {
            if (glyph.dropOutControl(i) != DropOutControl.DISABLED) {
                return true;
            }
        }
        return false;
    }

    /**
     * Adds pixels to a mask that contains the whole outline.
     *
     * @param allowed part of the mask that can get additional pixels
     * @return the number of newly filled pixels across both sweeps
     */
    static int fill(HintedGlyph glyph, CoverageMask mask, PixelBox allowed) {
        int added = 0;
        for (boolean isVertical : new boolean[] { false, true }) {
            Sweep sweep = new Sweep(glyph, mask, allowed, isVertical);
            glyph.traceTo(sweep);
            sweep.run();
            added += sweep.added;
        }
        return added;
    }

    /** Part of a contour between two of its turning points. */
    private static final class Profile {

        private final int contour;
        private final DropOutControl control;
        private final int direction; // 1 if it goes up, or -1
        private final long startY;
        private long endY;
        // Rows whose centers it meets. There are none at first.
        private int firstRow = Integer.MAX_VALUE;
        private int lastRow = Integer.MIN_VALUE;
        private Profile next; // in the same contour, leaving out those without rows

        private Profile(int contour, DropOutControl control, int direction, long startY) {
            this.contour = contour;
            this.control = control;
            this.direction = direction;
            this.startY = startY;
        }

        private boolean isEmpty() {
            return firstRow > lastRow;
        }
    }

    /** Part of a contour as {@link GridPathSink} reports it. */
    private record Piece(GridPath path, int direction, long fromY, long toY) {}

    /** Rows of a profile where it follows one path. */
    private record Section(Profile profile, GridPath path, int firstRow, int lastRow) {}

    private record Crossing(Profile profile, int position, double column) {

        /** From left to right. The other criteria are for edges at the same place, whose order has to be reproducible. */
        private static final Comparator<Crossing> ORDER = Comparator.comparingInt(Crossing::position)
                .thenComparingLong(crossing -> Math.round(crossing.column / TOLERANCE))
                .thenComparingInt(crossing -> crossing.profile.contour)
                .thenComparingInt(crossing -> crossing.profile.firstRow)
                .thenComparingInt(crossing -> crossing.profile.lastRow);
    }

    /**
     * Goes through all rows of the mask, or through its columns as if they were rows. The origin of its grid is always
     * the lower left pixel, with both axes pointing away from it.
     */
    private static final class Sweep extends GridPathSink {

        private final HintedGlyph glyph;
        private final byte[] coverage;
        private final int width;
        private final int height;
        private final boolean isVertical;
        private final long originX;
        private final long originY;
        // Pixels of each row that can be added
        private final int firstAllowed;
        private final int lastAllowed;

        private int contour = -1;
        private final List<Piece> pieces = new ArrayList<>(); // of the current contour
        private final List<Section> sections = new ArrayList<>();
        private long crossings;
        private int added;

        private Sweep(HintedGlyph glyph, CoverageMask mask, PixelBox allowed, boolean isVertical) {
            this.glyph = glyph;
            this.coverage = mask.coverage();
            this.width = mask.width();
            this.height = mask.height();
            this.isVertical = isVertical;
            int bottom = mask.top() + height;
            originX = (long) mask.left() * PIXEL + PIXEL / 2;
            originY = (long) -bottom * PIXEL + PIXEL / 2;
            firstAllowed = isVertical ? bottom - allowed.bottom() : allowed.left() - mask.left();
            lastAllowed = (isVertical ? bottom - allowed.top() : allowed.right() - mask.left()) - 1;
        }

        @Override
        long gridX(double x, double y) {
            return isVertical ? up(y) : right(x);
        }

        @Override
        long gridY(double x, double y) {
            return isVertical ? right(x) : up(y);
        }

        private long right(double x) {
            return (long) (x * PIXEL) - originX;
        }

        private long up(double y) {
            return (long) (y * PIXEL) - originY;
        }

        @Override
        void beginContour() {
            contour++;
            pieces.clear();
        }

        @Override
        void addPath(GridPath path, int direction, long fromY, long toY, boolean turnsAtMax) {
            pieces.add(new Piece(path, direction, fromY, toY));
        }

        @Override
        void endContour() {
            DropOutControl control = glyph.dropOutControl(contour);
            // The first point can be in the middle of a profile, so begin where one starts.
            int start = 0;
            while (start < pieces.size()
                    && pieces.get(start).direction == pieces.get(Math.floorMod(start - 1, pieces.size())).direction) {
                start++;
            }
            List<Profile> profiles = new ArrayList<>();
            for (int i = 0; i < pieces.size(); i++) {
                Piece piece = pieces.get((start + i) % pieces.size());
                if (profiles.isEmpty() || profiles.getLast().direction != piece.direction) {
                    profiles.add(new Profile(contour, control, piece.direction, piece.fromY));
                }
                Profile profile = profiles.getLast();
                profile.endY = piece.toY;
                addSection(profile, piece);
            }
            connect(profiles);
        }

        /** Leaves out profiles between two rows. */
        private static void connect(List<Profile> profiles) {
            profiles.removeIf(Profile::isEmpty);
            for (int i = 0; i < profiles.size(); i++) {
                profiles.get(i).next = profiles.get((i + 1) % profiles.size());
            }
        }

        /** Unlike the edges of the shape, a profile includes both ends. It meets every row only once. */
        private void addSection(Profile profile, Piece piece) {
            int firstRow = (int) Math.ceilDiv(Math.min(piece.fromY, piece.toY), PIXEL);
            int lastRow = (int) Math.floorDiv(Math.max(piece.fromY, piece.toY), PIXEL);
            if (!profile.isEmpty()) {
                if (profile.direction > 0) {
                    firstRow = Math.max(firstRow, profile.lastRow + 1);
                } else {
                    lastRow = Math.min(lastRow, profile.firstRow - 1);
                }
            }
            if (firstRow <= lastRow) {
                crossings = MonochromeRasterizer.checkCrossings(crossings + lastRow - firstRow + 1);
                profile.firstRow = Math.min(profile.firstRow, firstRow);
                profile.lastRow = Math.max(profile.lastRow, lastRow);
                sections.add(new Section(profile, piece.path, firstRow, lastRow));
            }
        }

        private void run() {
            sections.sort(Comparator.comparingInt(Section::firstRow));
            List<Section> active = new ArrayList<>();
            List<Crossing> rising = new ArrayList<>();
            List<Crossing> falling = new ArrayList<>();
            int next = 0;
            int rows = isVertical ? width : height;
            for (int row = 0; row < rows; row++) {
                int currentRow = row;
                active.removeIf(section -> section.lastRow < currentRow);
                while (next < sections.size() && sections.get(next).firstRow == row) {
                    active.add(sections.get(next++));
                }
                rising.clear();
                falling.clear();
                for (Section section : active) {
                    Crossing crossing = new Crossing(
                            section.profile, section.path.position(row), section.path.column(row));
                    (section.profile.direction > 0 ? rising : falling).add(crossing);
                }
                rising.sort(Crossing.ORDER);
                falling.sort(Crossing.ORDER);
                // Everything between the first edges of both directions has a winding number other than zero, and so on.
                // A closed contour has as many of one as of the other.
                for (int i = 0; i < rising.size(); i++) {
                    fillDropOut(row, rising.get(i), falling.get(i));
                }
            }
        }

        private void fillDropOut(int row, Crossing rising, Crossing falling) {
            DropOutControl control = rising.profile.control; // Overlapping components can have different ones.
            if (control == DropOutControl.DISABLED
                    || rising.position != falling.position || (rising.position & 1) == 0) {
                return; // Otherwise, there is a center at one of the edges or between them.
            }
            double spanWidth = Math.abs(rising.column - falling.column);
            if (control.excludesStubs && isStub(row, rising.profile, falling.profile, spanWidth >= WIDE_STUB)) {
                return;
            }
            int left = rising.position >> 1;
            double middle = (rising.column + falling.column) / 2 - left;
            boolean isRight = control.smart && middle >= RIGHT_IS_CLOSER;
            int column = isRight ? left + 1 : left;
            int other = isRight ? left : left + 1;
            if (!isAllowed(column)) {
                column = other;
            } else if (isAllowed(other) && coverage[index(other, row)] != 0) {
                return;
            }
            if (isAllowed(column)) {
                int index = index(column, row);
                if (coverage[index] == 0) {
                    coverage[index] = (byte) 255;
                    added++;
                }
            }
        }

        /**
         * Tells whether the two edges meet beyond this row without another one, and not far enough away to be drawn.
         * Between them, the outline can still turn several times before it reaches a row. Then the end of the edge that
         * goes up decides, as in FreeType.
         */
        private static boolean isStub(int row, Profile rising, Profile falling, boolean isWide) {
            long y = (long) row * PIXEL;
            boolean isTop = rising.next == falling && row == rising.lastRow;
            boolean isBottom = falling.next == rising && row == rising.firstRow;
            return isTop && !(isWide && rising.endY - y >= PIXEL / 2)
                    || isBottom && !(isWide && y - rising.startY >= PIXEL / 2);
        }

        private boolean isAllowed(int column) {
            return column >= firstAllowed && column <= lastAllowed;
        }

        private int index(int column, int row) {
            int x = isVertical ? row : column;
            int y = isVertical ? column : row;
            return (height - 1 - y) * width + x;
        }
    }
}
