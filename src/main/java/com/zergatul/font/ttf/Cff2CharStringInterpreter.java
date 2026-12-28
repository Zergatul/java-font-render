package com.zergatul.font.ttf;

/**
 * Runs the charstring of a glyph in a {@code CFF2} table and returns the outline of one instance.
 *
 * <p>These charstrings have no width, and neither they nor their subroutines have an operator at the end. In addition to
 * the shared operators, there are {@code vsindex}, which selects a list of variation regions, and {@code blend}, which
 * adds the deltas of these regions to operands. As the specification requires, all other operators are ignored together
 * with their operands. This includes those that only version 1 has, such as {@code endchar} and calculations.
 */
final class Cff2CharStringInterpreter extends CharStringInterpreter {

    private static final int VSINDEX = 15;
    private static final int BLEND = 16;
    private static final int MAX_LENGTH = 65535;

    private final Cff2FontDict dict;
    private final RegionScalars regions; // null if the font has no variation store
    private double[] scalars; // for the deltas of each value, once they are known

    private Cff2CharStringInterpreter(FontReader charString, CffSubrs globalSubrs, Cff2FontDict dict,
                                      RegionScalars regions) {
        super(charString, globalSubrs, dict.localSubrs(), Cff2Blend.MAX_OPERANDS, Integer.MAX_VALUE);
        this.dict = dict;
        this.regions = regions;
    }

    /**
     * Returns the outline of a glyph, whose width is NaN.
     *
     * @param charString reader at the start of the charstring, which is bounded to it
     * @param dict       font dictionary of this glyph, with its local subroutines
     * @param regions    scalars of all variation regions, which select the instance, or null if the font has no
     *                   variation store
     * @throws FontFormatException if the charstring is malformed or exceeds a limit
     */
    static CharStringOutline interpret(FontReader charString, CffSubrs globalSubrs, Cff2FontDict dict,
                                       RegionScalars regions) throws FontFormatException {
        if (charString.length() > MAX_LENGTH) {
            throw charString.error("length " + charString.length() + " exceeds the limit of " + MAX_LENGTH + " bytes");
        }
        return new Cff2CharStringInterpreter(charString, globalSubrs, dict, regions).run();
    }

    @Override
    boolean endData() throws FontFormatException {
        if (depth > 0) {
            returnToCaller();
            return false;
        }
        if (count > 0) {
            throw code.error(code.position(), "ends with operands that have no operator");
        }
        return true;
    }

    @Override
    boolean executeOther() throws FontFormatException {
        switch (operator) {
            case VSINDEX -> {
                if (scalars != null) {
                    throw error("vsindex is repeated or follows a blended value");
                }
                int index = popInteger();
                check(count == 0);
                scalars = scalars(index);
            }
            case BLEND -> blend();
            default -> count = 0;
        }
        return false;
    }

    private void blend() throws FontFormatException {
        if (scalars == null) {
            scalars = scalars(dict.vsindex());
        }
        int values = popInteger();
        try {
            count = Cff2Blend.apply(stack, count, values, scalars);
        } catch (FontFormatException e) {
            throw error(e.getMessage());
        }
        for (int i = count - values; i < count; i++) {
            checkRange(stack[i]);
        }
    }

    private double[] scalars(int vsindex) throws FontFormatException {
        try {
            return Cff2Blend.scalars(regions, vsindex);
        } catch (FontFormatException e) {
            throw error(e.getMessage());
        }
    }

    @Override
    void readWidth(boolean present) {} // An additional operand is an error.

    @Override
    double width() {
        return Double.NaN;
    }
}
