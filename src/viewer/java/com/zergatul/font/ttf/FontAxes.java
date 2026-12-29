package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Axes of a font as far as the viewer can use them. It is immutable.
 *
 * <p>The selected position is a list with a value on the user scale for every axis, in the order of the font. Unlike
 * {@link VariationSettings}, this can represent every named instance, even if several axes have the same tag.
 */
final class FontAxes {

    private static final int MAX_LISTED_TAGS = 6;

    /**
     * Named position to choose from.
     *
     * @param index  position in the list, which distinguishes instances with the same name and values
     * @param values value for each axis, limited to its range
     */
    record Instance(int index, String label, List<Double> values) {

        /** Combo boxes use this to select an entry by typing. */
        @Override
        public String toString() {
            return label;
        }
    }

    private final FontFace face;
    private final List<VariationAxis> axes;
    private final Optional<String> problem;
    private final List<Double> defaults;
    private final List<Instance> instances;

    private FontAxes(FontFace face, List<VariationAxis> axes, Optional<String> problem) {
        this.face = face;
        this.axes = axes;
        this.problem = problem;
        defaults = axes.stream().map(VariationAxis::defaultValue).toList();
        instances = isAdjustable() ? readInstances(face.variations().orElseThrow().instances()) : List.of();
    }

    /** Reads the axes of a face with outlines, and finds out whether they can be changed. */
    static FontAxes read(FontFace face) {
        List<VariationAxis> axes = face.variations().map(FontVariations::axes).orElse(List.of());
        return new FontAxes(face, axes, findProblem(face, axes));
    }

    /** Explains why other instances than the default one are not available, or would look the same. */
    private static Optional<String> findProblem(FontFace face, List<VariationAxis> axes) {
        try {
            if (axes.isEmpty()) {
                // This only fails if the font declares axes that cannot be read. All others ignore the value.
                face.instance(VariationSettings.DEFAULT.with("wght", 0));
                return Optional.empty();
            }
            if (!face.hasVaryingOutlines() && !face.hasVaryingMetrics() && !face.hasVaryingPositioning()) {
                return Optional.of("the outlines, horizontal metrics and positions of this font do not vary");
            }
            face.variations().orElseThrow().checkMapping();
            if (face.outlineFormat() == FontFace.OutlineFormat.TRUETYPE && face.hasVaryingOutlines()) {
                // The library does, but the controls and their descriptions are only made for CFF2 so far.
                return Optional.of("variations of TrueType outlines ('gvar') are not supported by the viewer yet");
            }
            // The remaining problems do not depend on the position, as long as it is not the default one.
            int[] coordinates = new int[axes.size()];
            coordinates[0] = NormalizedCoordinates.ONE;
            face.instance(new NormalizedCoordinates(coordinates));
            return Optional.empty();
        } catch (FontFormatException e) {
            return Optional.of(e.getMessage());
        }
    }

    private List<Instance> readInstances(List<NamedInstance> named) {
        List<Instance> result = new ArrayList<>();
        for (NamedInstance instance : named) {
            List<Double> values = new ArrayList<>();
            for (int i = 0; i < axes.size(); i++) {
                values.add(limit(i, instance.values().get(i)));
            }
            int number = result.size() + 1;
            String name = instance.name().or(instance::postScriptName).orElse("Instance " + number);
            result.add(new Instance(number, name + (values.equals(defaults) ? " (default)" : ""), List.copyOf(values)));
        }
        if (!result.isEmpty() && result.stream().noneMatch(instance -> instance.values().equals(defaults))) {
            result.addFirst(new Instance(0, "Default", defaults)); // It always exists, but fonts do not have to list it.
        }
        return List.copyOf(result);
    }

    /** Tells whether the font declares any axes, even if they are malformed or not supported. */
    boolean isVariable() {
        return !axes.isEmpty() || problem.isPresent();
    }

    /** Tells whether other instances than the default one can be shown. */
    boolean isAdjustable() {
        return !axes.isEmpty() && problem.isEmpty();
    }

    /** Explains why a variable font is not {@linkplain #isAdjustable adjustable}, or returns an empty text. */
    String explanation() {
        if (problem.isEmpty()) {
            return "";
        }
        if (axes.isEmpty()) {
            return "The axes of this font cannot be read: " + problem.get() + ". This is the default instance.";
        }
        String tags = String.join(", ", axes.stream().limit(MAX_LISTED_TAGS).map(VariationAxis::tag).toList());
        return "Only the default instance is available: " + problem.get() + ". Axes: " + tags
                + (axes.size() > MAX_LISTED_TAGS ? " and " + (axes.size() - MAX_LISTED_TAGS) + " more" : "") + ".";
    }

    /** Tells what the axes change, given that the font is {@linkplain #isAdjustable adjustable}. */
    String effect() {
        if (!face.hasVaryingOutlines() && !face.hasVaryingMetrics()) {
            return "Only kerning and marks in text lines can change.";
        }
        Optional<String> problem = face.advanceVariationProblem();
        String effect;
        if (!face.hasMetrics()) {
            effect = "Only the outline changes. This font has no usable horizontal metrics.";
        } else if (problem.isPresent()) {
            effect = "Using the default advance (" + problem.get() + ").";
        } else if (!face.hasVaryingOutlines()) {
            effect = "Spacing can change while the outline stays fixed.";
        } else {
            effect = face.hasVaryingMetrics() ? "The outline and its advance can change." : "Only the outline changes.";
        }
        return effect + face.gposVariationProblem()
                .map(reason -> " Kerning and marks in text lines keep their default positions (" + reason + ").")
                .orElse(face.hasVaryingPositioning() ? " Kerning and marks in text lines can change too." : "");
    }

    List<VariationAxis> axes() {
        return axes;
    }

    /**
     * Returns the instances to choose from. Unless the font has no named ones or is not adjustable, this includes the
     * default one.
     */
    List<Instance> instances() {
        return instances;
    }

    /** Returns the position of the default instance. */
    List<Double> defaults() {
        return defaults;
    }

    /** Returns another position with a different value for one axis, which is limited to its range. */
    List<Double> with(List<Double> values, int axis, double value) {
        List<Double> changed = new ArrayList<>(values);
        changed.set(axis, limit(axis, value));
        return List.copyOf(changed);
    }

    /** Rounds to a 16.16 number like the library, so that equal positions have equal values. */
    private double limit(int index, double value) {
        VariationAxis axis = axes.get(index);
        return Math.clamp(Fixed.toDouble(Fixed.of(value)), axis.minValue(), axis.maxValue());
    }

    /**
     * Returns the shortest decimal number that stands for the same 16.16 number, such as 0.3 instead of 0.300003. It
     * has up to five decimals, and different 16.16 numbers keep their order.
     */
    static double shortest(double value) {
        int fixed = Fixed.of(value);
        for (int scale = 1; scale < 100_000; scale *= 10) {
            double rounded = (double) Math.round(value * scale) / scale;
            if (Fixed.of(rounded) == fixed) {
                return rounded;
            }
        }
        return Math.round(value * 100_000) / 100_000.0;
    }

    /**
     * Returns the outlines, metrics and positioning at a position.
     *
     * @throws FontFormatException if it is not the default one, and the font is not {@linkplain #isAdjustable
     *                             adjustable}
     */
    FontInstance instance(List<Double> values) throws FontFormatException {
        return axes.isEmpty() ? face.instance(VariationSettings.DEFAULT)
                : face.instance(face.variations().orElseThrow().normalize(values));
    }
}
