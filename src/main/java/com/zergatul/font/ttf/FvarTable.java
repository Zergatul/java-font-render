package com.zergatul.font.ttf;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Axes and named instances of a variable font from the {@code fvar} table.
 *
 * <p>Other tables refer to axes by their index, so a single malformed one makes the entire table unusable. Reserved
 * fields and flags are ignored.
 *
 * @param axes      at least one axis in the order of the font
 * @param instances named instances in the order of the font, including any duplicates
 */
record FvarTable(List<VariationAxis> axes, List<NamedInstance> instances) {

    static final String TAG = "fvar";

    private static final int HEADER_SIZE = 16;
    private static final int AXIS_SIZE = 20;
    private static final int HIDDEN_AXIS = 0x0001;

    private static final int SUBFAMILY = 2;
    private static final int POSTSCRIPT_NAME = 6;
    private static final int TYPOGRAPHIC_SUBFAMILY = 17;
    private static final int NO_NAME = 0xFFFF;

    private static void readVersion(FontReader table) throws FontFormatException {
        int majorVersion = table.readUInt16();
        int minorVersion = table.readUInt16();
        if (majorVersion != 1) { // Minor versions are backward compatible.
            throw table.error(0, "unsupported version " + majorVersion + "." + minorVersion);
        }
    }

    /**
     * Reads the table from a reader positioned at its start.
     *
     * @param names preferred name for each ID, see {@link NameTable#findAll}
     */
    static FvarTable read(FontReader table, Map<Integer, String> names) throws FontFormatException {
        readVersion(table);
        int axesOffset = table.readUInt16();
        table.skip(2); // reserved
        int axisCount = table.readUInt16();
        int axisSize = table.readUInt16();
        int instanceCount = table.readUInt16();
        int instanceSize = table.readUInt16();
        if (axesOffset < HEADER_SIZE) {
            throw table.error(4, "offset " + axesOffset + " of the axes points into the header");
        }
        if (axisCount == 0) { // The specification requires that the font is not treated as a variable one.
            throw table.error(8, "there are no axes");
        }
        // Later minor versions can extend the records, so their sizes can be greater than the known fields.
        if (axisSize < AXIS_SIZE) {
            throw table.error(10, "invalid axis size " + axisSize);
        }
        if (instanceCount > 0 && instanceSize < 4 + 4 * axisCount) {
            throw table.error(14, "invalid instance size " + instanceSize + " for " + axisCount + " axes");
        }
        FontReader axisRecords = table.slice(axesOffset, (long) axisCount * axisSize, "variation axes");
        FontReader instanceRecords = table.slice(
                (long) axesOffset + axisRecords.length(), (long) instanceCount * instanceSize, "named instances");

        List<VariationAxis> axes = new ArrayList<>(axisCount);
        for (int i = 0; i < axisCount; i++) {
            axes.add(readAxis(axisRecords.readSlice(axisSize, "variation axis " + i), names));
        }
        List<NamedInstance> instances = new ArrayList<>(instanceCount);
        for (int i = 0; i < instanceCount; i++) {
            instances.add(readInstance(
                    instanceRecords.readSlice(instanceSize, "named instance " + i), axisCount, names));
        }
        return new FvarTable(List.copyOf(axes), List.copyOf(instances));
    }

    /**
     * Tells whether a font declares any axes. The specification requires that all others are not treated as variable.
     *
     * @throws FontFormatException if the header is truncated or its version is not supported
     */
    static boolean hasAxes(TableDirectory directory) throws FontFormatException {
        if (directory.find(TAG).isEmpty()) {
            return false;
        }
        FontReader header = directory.open(TAG).readSlice(HEADER_SIZE, "fvar header");
        readVersion(header); // Only version 1 defines an axis count at this offset.
        header.seek(8);
        return header.readUInt16() > 0;
    }

    private static VariationAxis readAxis(FontReader record, Map<Integer, String> names) throws FontFormatException {
        String tag = record.readTag();
        try {
            LayoutTable.parseTag(tag); // Every axis must be selectable through VariationSettings.
        } catch (IllegalArgumentException e) {
            throw record.error(0, "axis tag must contain only printable ASCII characters");
        }
        double minValue = record.readFixed();
        double defaultValue = record.readFixed();
        double maxValue = record.readFixed();
        if (minValue > defaultValue || defaultValue > maxValue) {
            throw record.error(4, "values " + minValue + ", " + defaultValue + " and " + maxValue
                    + " are not in ascending order");
        }
        boolean hidden = (record.readUInt16() & HIDDEN_AXIS) != 0;
        int nameId = record.readUInt16();
        return new VariationAxis(tag, minValue, defaultValue, maxValue, hidden, nameId,
                isFontSpecific(nameId) ? Optional.ofNullable(names.get(nameId)) : Optional.empty());
    }

    private static NamedInstance readInstance(FontReader record, int axisCount, Map<Integer, String> names)
            throws FontFormatException {
        int nameId = record.readUInt16();
        record.skip(2); // flags, all of which are reserved
        List<Double> values = new ArrayList<>(axisCount);
        for (int i = 0; i < axisCount; i++) {
            values.add(record.readFixed());
        }
        int postScriptNameId = record.remaining() >= 2 ? record.readUInt16() : NO_NAME; // an optional field
        boolean isName = isFontSpecific(nameId) || nameId == SUBFAMILY || nameId == TYPOGRAPHIC_SUBFAMILY;
        boolean isPostScriptName = isFontSpecific(postScriptNameId) || postScriptNameId == POSTSCRIPT_NAME;
        return new NamedInstance(
                nameId, isName ? Optional.ofNullable(names.get(nameId)) : Optional.empty(),
                postScriptNameId == NO_NAME ? OptionalInt.empty() : OptionalInt.of(postScriptNameId),
                isPostScriptName ? Optional.ofNullable(names.get(postScriptNameId)) : Optional.empty(), values);
    }

    /** Tells whether an ID has no predefined meaning. A reference to another one can select unrelated text. */
    private static boolean isFontSpecific(int nameId) {
        return nameId > 255 && nameId < 32768;
    }
}
