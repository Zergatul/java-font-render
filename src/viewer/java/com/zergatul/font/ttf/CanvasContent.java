package com.zergatul.font.ttf;

import java.awt.Graphics2D;
import java.awt.Point;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Rendered pixels with everything needed to paint them and their overlays. All positions are in canvas pixels unless
 * noted otherwise.
 */
interface CanvasContent {

    /** Smallest distance in screen units between the fitted content and the sides of the canvas. */
    int FIT_MARGIN = 36;

    PlacedMask placed();

    /** Returns the reason why there is no mask although there should be one. */
    Optional<String> problem();

    /** Returns the area to show when fitting the view. */
    OutlineBounds viewArea();

    /** Describes a position in terms of the content, for the line below the canvas. */
    String describe(double x, double y);

    /**
     * Paints everything on a background that is already filled with {@link Theme#PAPER}.
     *
     * @param hovered pixel to highlight, or null
     */
    void paint(Graphics2D graphics, int width, int height, Viewport viewport, Set<Overlay> overlays, Point hovered);

    /** Shows all content on a screen area of the given size. */
    default Viewport fit(double width, double height) {
        return Viewport.fit(viewArea(), width, height, FIT_MARGIN);
    }

    /** Shows one screen unit per pixel, with the content in the center. */
    default Viewport actualSize(double width, double height) {
        OutlineBounds area = viewArea();
        return new Viewport(
                1,
                Math.round((width - area.xMin() - area.xMax()) / 2),
                Math.round((height - area.yMin() - area.yMax()) / 2));
    }

    /** Returns the coverage of any canvas pixel, or empty if the content was not rendered. */
    default OptionalInt coverageAt(int x, int y) {
        if (problem().isPresent()) {
            return OptionalInt.empty();
        }
        CoverageMask mask = placed().mask();
        long column = (long) x - placed().left();
        long row = (long) y - placed().top();
        if (column < 0 || row < 0 || column >= mask.width() || row >= mask.height()) {
            return OptionalInt.of(0);
        }
        return OptionalInt.of(Byte.toUnsignedInt(mask.coverage()[(int) (row * mask.width() + column)]));
    }
}
