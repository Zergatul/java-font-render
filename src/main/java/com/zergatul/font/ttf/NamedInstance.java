package com.zergatul.font.ttf;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Position in the design space of a variable font that has a name, such as "Bold Condensed". This only describes it.
 * {@link FontFace#namedInstance(int)} creates the {@link FontInstance} for drawing text.
 *
 * <p>Named instances are immutable and compare by value.
 */
public final class NamedInstance {

    private final int nameId;
    private final Optional<String> name;
    private final OptionalInt postScriptNameId;
    private final Optional<String> postScriptName;
    private final List<Double> values;

    /**
     * @param nameId           ID of the subfamily name in the {@code name} table
     * @param name             preferred subfamily name, or empty if the font has none, or if the ID is not valid for
     *                         this
     * @param postScriptNameId ID of the PostScript name in the {@code name} table, or empty if the font does not
     *                         specify one
     * @param postScriptName   preferred PostScript name as stored, or empty for the same reasons as {@code name}
     * @param values           values for all axes in their order
     */
    NamedInstance(
            int nameId, Optional<String> name, OptionalInt postScriptNameId, Optional<String> postScriptName,
            List<Double> values) {
        this.nameId = nameId;
        this.name = Objects.requireNonNull(name, "name");
        this.postScriptNameId = Objects.requireNonNull(postScriptNameId, "postScriptNameId");
        this.postScriptName = Objects.requireNonNull(postScriptName, "postScriptName");
        this.values = List.copyOf(values);
    }

    /**
     * {@return the name for display, preferably in English, or empty if the font has no usable one} It does not include
     * the name of the family. Several instances can have the same one.
     */
    public Optional<String> name() {
        return name;
    }

    /** {@return the PostScript name as stored in the font, or empty if it has no usable one} */
    public Optional<String> postScriptName() {
        return postScriptName;
    }

    /**
     * {@return the values for all axes in the order of {@link FontFace#axes()}} They are on the user scales and as
     * stored in the font, so they can be out of range. The list is unmodifiable.
     */
    public List<Double> values() {
        return values;
    }

    int nameId() {
        return nameId;
    }

    OptionalInt postScriptNameId() {
        return postScriptNameId;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof NamedInstance that
                && nameId == that.nameId
                && name.equals(that.name)
                && postScriptNameId.equals(that.postScriptNameId)
                && postScriptName.equals(that.postScriptName)
                && values.equals(that.values);
    }

    @Override
    public int hashCode() {
        return Objects.hash(nameId, name, postScriptNameId, postScriptName, values);
    }

    @Override
    public String toString() {
        return "NamedInstance[nameId=" + nameId + ", name=" + name + ", postScriptNameId=" + postScriptNameId
                + ", postScriptName=" + postScriptName + ", values=" + values + "]";
    }
}
