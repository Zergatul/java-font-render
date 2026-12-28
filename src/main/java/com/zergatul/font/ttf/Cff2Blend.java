package com.zergatul.font.ttf;

/** The {@code blend} operator, which works in the same way for the dictionaries and charstrings of {@code CFF2}. */
final class Cff2Blend {

    /** Maximum number of operands in dictionaries and charstrings. */
    static final int MAX_OPERANDS = 513;

    private Cff2Blend() {}

    /**
     * Returns the factors for the deltas of a value.
     *
     * @param regions scalars of all regions, or null if the font has no variation store
     * @param vsindex list of regions to which the deltas apply
     */
    static double[] scalars(RegionScalars regions, int vsindex) throws FontFormatException {
        if (regions == null) {
            throw new FontFormatException("the font has no variation store");
        }
        return regions.get(vsindex);
    }

    /**
     * Replaces the topmost operands by blended values. These are the default values followed by the deltas of the first
     * one, those of the second one and so on.
     *
     * @param count   number of operands, without the number of values
     * @param values  number of values, which was the topmost operand
     * @param scalars factors for the deltas of each value
     * @return the new number of operands, of which the last ones are the results
     */
    static int apply(double[] operands, int count, double values, double[] scalars) throws FontFormatException {
        int blended = (int) values;
        if (values != blended) {
            throw new FontFormatException("the number of values must be an integer, but it is " + values);
        }
        if (blended < 0 || blended * (scalars.length + 1L) > count) {
            throw new FontFormatException("cannot blend " + blended + " values with deltas for " + scalars.length
                    + " regions, there are " + count + " operands");
        }
        int delta = count - blended * scalars.length;
        int end = delta;
        for (int i = end - blended; i < end; i++) {
            for (double scalar : scalars) {
                operands[i] += operands[delta++] * scalar;
            }
            if (!Double.isFinite(operands[i])) {
                throw new FontFormatException("blended value is too large");
            }
        }
        return end;
    }
}
