package com.zergatul.font.ttf;

import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Four images of the same glyph, see {@link HintInspector}. All of them have the same size in pixels per em and their
 * origin at the corner between four pixels, so the same pixel is at the same position in each one.
 *
 * <p>The glyph is always that of the default instance, at a whole position and without color layers.
 *
 * @param images   this library without and with hinting, and then another renderer in monochrome and grayscale
 * @param unhinted outline of the font, or empty if there is none that can be painted
 * @param hinted   outline after this library has executed the instructions, or empty if there is none
 * @param area     contains all images, outlines, advances and the origin
 * @param note     explains a difference that does not come from the instructions, or empty
 */
record HintComparison(
        List<Image> images, Optional<Contours> unhinted, Optional<Contours> hinted, OutlineBounds area, String note) {

    /** Outlines and advances further away from the origin do not make the images smaller. Unit is the size. */
    private static final double MAX_DISTANCE = 4;

    enum Status {
        DRAWN,
        /** There is an image, but something is wrong with it. */
        WARNING,
        /** There is no image. */
        FAILED
    }

    /**
     * One of the images.
     *
     * @param mask    empty mask if there is nothing to draw
     * @param advance advance width in pixels, or empty if it is not known
     * @param detail  describes the image, or tells why there is none
     */
    record Image(String title, CoverageMask mask, Optional<Double> advance, String detail, Status status) {

        static Image drawn(String title, CoverageMask mask, Optional<Double> advance, String detail) {
            return new Image(title, mask, advance, describe(mask) + "\n" + detail, Status.DRAWN);
        }

        /** @param advance can be known even if there is no image */
        static Image failed(String title, Optional<Double> advance, String problem) {
            return new Image(title, CoverageMask.EMPTY, advance, problem, Status.FAILED);
        }

        /** Adds a problem that did not prevent the image. */
        Image withWarning(String problem) {
            return new Image(title, mask, advance, detail + "\n" + problem, Status.WARNING);
        }

        private static String describe(CoverageMask mask) {
            return mask.isEmpty() ? "No pixels" : String.format(Locale.US, "%d × %d px from x %d, y %d",
                    mask.width(), mask.height(), mask.left(), mask.top());
        }
    }

    /**
     * Outline to paint over the images.
     *
     * @param path   in pixels relative to the origin with y pointing down
     * @param bounds of the path
     */
    record Contours(Path2D path, int pointCount, OutlineBounds bounds) {

        /** Painting happens on the event thread, and up to four times for both outlines. */
        static final int MAX_POINTS = 25_000;

        /**
         * Returns the contours of an outline, or empty if there are none or too many points.
         *
         * @param scale pixels per unit of the outline
         */
        static Optional<Contours> of(Outline outline, double scale) {
            if (outline.pointCount() > MAX_POINTS) {
                return Optional.empty();
            }
            return outline.bounds().map(bounds -> new Contours(
                    new Path2D.Double(GlyphRender.path(outline), AffineTransform.getScaleInstance(scale, -scale)),
                    outline.pointCount(),
                    new OutlineBounds(scale * bounds.xMin(), -scale * bounds.yMax(),
                            scale * bounds.xMax(), -scale * bounds.yMin())));
        }
    }

    static HintComparison of(List<Image> images, Optional<Contours> unhinted, Optional<Contours> hinted,
                             int pixelsPerEm, String note) {
        return new HintComparison(
                List.copyOf(images), unhinted, hinted, area(images, unhinted, hinted, pixelsPerEm), note);
    }

    /** Returns how much wider the advance is than the unhinted one, or empty if one of them is not known. */
    Optional<Double> advanceChange(Image image) {
        return unhintedAdvance().flatMap(original -> image.advance.map(advance -> advance - original));
    }

    Optional<Double> unhintedAdvance() {
        return images.getFirst().advance;
    }

    private static OutlineBounds area(List<Image> images, Optional<Contours> unhinted, Optional<Contours> hinted,
                                      int pixelsPerEm) {
        double limit = MAX_DISTANCE * pixelsPerEm;
        double left = 0;
        double top = 0;
        double right = 0;
        double bottom = 0;
        for (Image image : images) {
            CoverageMask mask = image.mask;
            if (!mask.isEmpty()) {
                left = Math.min(left, mask.left());
                top = Math.min(top, mask.top());
                right = Math.max(right, mask.left() + mask.width());
                bottom = Math.max(bottom, mask.top() + mask.height());
            }
            // Advances are 16-bit numbers in font units, and instructions can move anything.
            double advance = Math.clamp(image.advance.orElse(0.0), -limit, limit);
            left = Math.min(left, advance);
            right = Math.max(right, advance);
        }
        for (Optional<Contours> contours : List.of(unhinted, hinted)) {
            if (contours.isPresent()) { // even if hidden, so that showing them does not move anything
                OutlineBounds bounds = contours.get().bounds;
                left = Math.min(left, Math.clamp(bounds.xMin(), -limit, limit));
                top = Math.min(top, Math.clamp(bounds.yMin(), -limit, limit));
                right = Math.max(right, Math.clamp(bounds.xMax(), -limit, limit));
                bottom = Math.max(bottom, Math.clamp(bounds.yMax(), -limit, limit));
            }
        }
        if (top == bottom) {
            top = -pixelsPerEm * 0.75;
        }
        // Whole pixels, because the images are.
        return new OutlineBounds(
                Math.floor(left) - 1, Math.floor(top) - 1, Math.ceil(right) + 1, Math.ceil(bottom) + 1);
    }
}
