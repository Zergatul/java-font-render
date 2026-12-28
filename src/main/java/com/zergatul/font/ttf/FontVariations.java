package com.zergatul.font.ttf;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntToDoubleFunction;

/**
 * Design space of a variable font: its axes, its named instances, and the conversion of their values into the
 * {@linkplain NormalizedCoordinates coordinates} that all other tables use. It does not depend on the type of the
 * outlines, and is immutable.
 *
 * <p>The axes come from {@code fvar}, without which a font is not variable. The optional {@code avar} table affects the
 * coordinates. If it is malformed or has an unsupported version, everything else stays available, but the coordinates
 * cannot be calculated except for those of the default instance, see {@link #checkMapping}. Ignoring the table would
 * silently select a different design.
 */
final class FontVariations {

    private final FvarTable fvar;
    private final Optional<AvarTable> avar;
    private final Optional<String> mappingProblem; // why there is a table, but no usable one
    private final NormalizedCoordinates defaultCoordinates;

    private FontVariations(FvarTable fvar, Optional<AvarTable> avar, Optional<String> mappingProblem) {
        this.fvar = fvar;
        this.avar = avar;
        this.mappingProblem = mappingProblem;
        defaultCoordinates = new NormalizedCoordinates(new int[fvar.axes().size()]);
    }

    /**
     * Reads the tables of a variable font.
     *
     * @param names source of the names for axes and instances, or empty if the font has no usable one
     * @throws FontFormatException if {@code fvar} is missing, malformed or without any axes
     */
    static FontVariations read(TableDirectory directory, Optional<NameTable> names) throws FontFormatException {
        FvarTable fvar = FvarTable.read(
                directory.open(FvarTable.TAG), names.map(NameTable::findAll).orElse(Map.of()));
        if (directory.find(AvarTable.TAG).isEmpty()) {
            return new FontVariations(fvar, Optional.empty(), Optional.empty());
        }
        try {
            AvarTable avar = AvarTable.read(directory.open(AvarTable.TAG), fvar.axes().size());
            return new FontVariations(fvar, Optional.of(avar), Optional.empty());
        } catch (FontFormatException e) {
            return new FontVariations(fvar, Optional.empty(), Optional.of(e.getMessage()));
        }
    }

    /** Returns the axes in the order of the font, which is also that of all coordinates. There is at least one. */
    List<VariationAxis> axes() {
        return fvar.axes();
    }

    /**
     * Returns the named instances that the font lists, in their order. The font does not have to list the default
     * instance, which always exists. Several instances can have the same values or names.
     */
    List<NamedInstance> instances() {
        return fvar.instances();
    }

    /** Returns the coordinates of the default instance, which are all 0. */
    NormalizedCoordinates defaultCoordinates() {
        return defaultCoordinates;
    }

    /**
     * Checks that coordinates can be calculated for the whole design space, and not only for the default instance.
     *
     * @throws FontFormatException with the reason, if the {@code avar} table is malformed or not supported
     */
    void checkMapping() throws FontFormatException {
        if (mappingProblem.isPresent()) {
            throw new FontFormatException(mappingProblem.get());
        }
    }

    /**
     * Returns the coordinates for the selected values. Each of them is limited to the range of its axis. If several
     * axes have the same tag, the value applies to all of them.
     *
     * @throws FontFormatException for the same reasons as {@link #checkMapping}, unless all axes are at their default
     */
    NormalizedCoordinates normalize(VariationSettings settings) throws FontFormatException {
        return normalize(i -> {
            VariationAxis axis = axes().get(i);
            return settings.values().getOrDefault(axis.tag(), axis.defaultValue());
        });
    }

    /**
     * Returns the coordinates for a value on the user scale of every axis, in their order. Unlike
     * {@link VariationSettings}, this can select different values for several axes with the same tag. Each of them is
     * limited to the range of its axis.
     *
     * @throws FontFormatException      see {@link #normalize(VariationSettings)}
     * @throws IllegalArgumentException if there are values for another number of axes, or if one is not finite
     */
    NormalizedCoordinates normalize(List<Double> values) throws FontFormatException {
        if (values.size() != axes().size()) {
            throw new IllegalArgumentException(
                    "There are values for " + values.size() + " axes, but the font has " + axes().size());
        }
        return normalize((IntToDoubleFunction) values::get);
    }

    /**
     * Returns the coordinates of a named instance. Its values are limited to the ranges of their axes, too.
     *
     * @param index index in {@link #instances}
     * @throws FontFormatException       see {@link #normalize(VariationSettings)}
     * @throws IndexOutOfBoundsException if there is no such instance
     */
    NormalizedCoordinates normalizeInstance(int index) throws FontFormatException {
        return normalize(instances().get(index).values());
    }

    /**
     * Follows the steps of the specification with 16.16 numbers. Only the results are rounded to 2.14.
     *
     * @param values value on the user scale for the index of an axis
     */
    private NormalizedCoordinates normalize(IntToDoubleFunction values) throws FontFormatException {
        int[] coordinates = new int[axes().size()];
        boolean isDefault = true;
        for (int i = 0; i < coordinates.length; i++) {
            coordinates[i] = axes().get(i).normalize(values.applyAsDouble(i));
            isDefault &= coordinates[i] == 0;
        }
        if (isDefault) {
            return defaultCoordinates; // This is the design without variations, whatever the mapping is.
        }
        checkMapping();
        for (int i = 0; i < coordinates.length; i++) {
            int mapped = avar.isPresent() ? avar.get().map(i, coordinates[i]) : coordinates[i];
            coordinates[i] = (mapped + 2) >> 2; // The specification requires ties to go to the greater number.
        }
        return new NormalizedCoordinates(coordinates);
    }
}
