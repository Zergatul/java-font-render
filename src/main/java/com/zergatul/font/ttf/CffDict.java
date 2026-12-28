package com.zergatul.font.ttf;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * DICT structure of CFF version 1, which maps operators to lists of numbers. Its syntax is checked completely. The
 * meaning of operators does not matter, so unknown ones are accepted. If an operator is repeated, the last one counts,
 * as in FreeType and fontTools.
 */
final class CffDict {

    // Operators of two bytes start with 12.
    static final int CHAR_STRINGS = 17;
    static final int PRIVATE = 18;
    static final int SUBRS = 19;
    static final int DEFAULT_WIDTH_X = 20;
    static final int NOMINAL_WIDTH_X = 21;
    static final int CHARSTRING_TYPE = 12 << 8 | 6;
    static final int FONT_MATRIX = 12 << 8 | 7;
    static final int INITIAL_RANDOM_SEED = 12 << 8 | 19;
    static final int SYNTHETIC_BASE = 12 << 8 | 20;
    static final int MULTIPLE_MASTER = 12 << 8 | 24; // removed from later versions of the specification
    static final int ROS = 12 << 8 | 30;
    static final int FD_ARRAY = 12 << 8 | 36;
    static final int FD_SELECT = 12 << 8 | 37;

    /**
     * Real ones have a few hundred bytes. All Private DICTs of a CID-keyed font can share the same bytes, so without a
     * limit a font could make the library read a large file 256 times.
     */
    static final int MAX_LENGTH = 0xFFFF;

    private static final int MAX_OPERANDS = 48;
    private static final String[] NIBBLES = {
            "0", "1", "2", "3", "4", "5", "6", "7", "8", "9", ".", "E", "E-", null, "-"
    };

    private final FontReader data; // only for error messages
    private final Map<Integer, double[]> operators;

    private CffDict(FontReader data, Map<Integer, double[]> operators) {
        this.data = data;
        this.operators = operators;
    }

    /** Reads a dictionary that takes up all of the reader. */
    static CffDict read(FontReader reader) throws FontFormatException {
        if (reader.length() > MAX_LENGTH) {
            throw reader.error("length " + reader.length() + " exceeds the limit of " + MAX_LENGTH + " bytes");
        }
        Map<Integer, double[]> operators = new HashMap<>();
        double[] operands = new double[MAX_OPERANDS]; // The range of integers is small enough to be exact.
        int count = 0;
        while (reader.remaining() > 0) {
            int offset = reader.position();
            int first = reader.readUInt8();
            if (first <= 21) {
                int operator = first == 12 ? first << 8 | reader.readUInt8() : first;
                double[] values = new double[count];
                System.arraycopy(operands, 0, values, 0, count);
                operators.put(operator, values);
                count = 0;
                continue;
            }
            double value = readNumber(reader, first, offset);
            if (count == MAX_OPERANDS) {
                throw reader.error(offset, "more than " + MAX_OPERANDS + " operands");
            }
            operands[count++] = value;
        }
        if (count > 0) {
            throw reader.error("ends with operands that have no operator");
        }
        return new CffDict(reader, operators);
    }

    /**
     * Reads the rest of a number.
     *
     * @param first  its first byte
     * @param offset position of this byte for error messages
     */
    static double readNumber(FontReader reader, int first, int offset) throws FontFormatException {
        if (first >= 32 && first <= 246) {
            return first - 139;
        }
        if (first >= 247 && first <= 250) {
            return (first - 247) * 256 + reader.readUInt8() + 108;
        }
        if (first >= 251 && first <= 254) {
            return -(first - 251) * 256 - reader.readUInt8() - 108;
        }
        return switch (first) {
            case 28 -> reader.readInt16();
            case 29 -> reader.readInt32();
            case 30 -> readReal(reader, offset);
            default -> throw reader.error(offset, "reserved byte " + first);
        };
    }

    /** Reads a decimal number with one character per nibble, which ends with nibble 15. */
    private static double readReal(FontReader reader, int offset) throws FontFormatException {
        StringBuilder text = new StringBuilder();
        while (true) {
            int pair = reader.readUInt8();
            for (int nibble : new int[] { pair >> 4, pair & 15 }) {
                if (nibble == 15) {
                    return parseReal(reader, text.toString(), offset);
                }
                if (NIBBLES[nibble] == null) {
                    throw reader.error(offset, "reserved nibble " + nibble + " in a real number");
                }
                text.append(NIBBLES[nibble]);
            }
        }
    }

    private static double parseReal(FontReader reader, String text, int offset) throws FontFormatException {
        double value;
        try {
            value = Double.parseDouble(text); // The possible characters rule out special values and hexadecimal ones.
        } catch (NumberFormatException _) {
            value = Double.NaN;
        }
        if (!Double.isFinite(value)) {
            throw reader.error(offset, "invalid real number");
        }
        return value;
    }

    boolean has(int operator) {
        return operators.containsKey(operator);
    }

    /** Registry, ordering and supplement identify a CID-keyed font. The strings themselves are not needed. */
    boolean isCidKeyed() throws FontFormatException {
        if (!has(ROS)) {
            return false;
        }
        operands(ROS, 3);
        return true;
    }

    /** Returns the only operand of an operator, or a default value if the operator is missing. */
    double number(int operator, double defaultValue) throws FontFormatException {
        return has(operator) ? operands(operator, 1)[0] : defaultValue;
    }

    /** Returns an operand that has to be an integer, such as an offset or a size. */
    int integer(int operator, int index, int count) throws FontFormatException {
        double value = operands(operator, count)[index];
        if (value != (int) value) {
            throw data.error(name(operator) + " must be an integer, but it is " + value);
        }
        return (int) value;
    }

    Optional<CffMatrix> fontMatrix() throws FontFormatException {
        if (!has(FONT_MATRIX)) {
            return Optional.empty();
        }
        double[] values = operands(FONT_MATRIX, 6);
        return Optional.of(new CffMatrix(values[0], values[1], values[2], values[3], values[4], values[5]));
    }

    private double[] operands(int operator, int count) throws FontFormatException {
        double[] values = operators.get(operator);
        if (values == null) {
            throw data.error(name(operator) + " is missing");
        }
        if (values.length != count) {
            throw data.error(name(operator) + " must have " + count + " operands, but it has " + values.length);
        }
        return values;
    }

    static String name(int operator) {
        return switch (operator) {
            case CHAR_STRINGS -> "CharStrings";
            case PRIVATE -> "Private";
            case SUBRS -> "Subrs";
            case DEFAULT_WIDTH_X -> "defaultWidthX";
            case NOMINAL_WIDTH_X -> "nominalWidthX";
            case CHARSTRING_TYPE -> "CharstringType";
            case FONT_MATRIX -> "FontMatrix";
            case INITIAL_RANDOM_SEED -> "initialRandomSeed";
            case ROS -> "ROS";
            case FD_ARRAY -> "FDArray";
            case FD_SELECT -> "FDSelect";
            default -> "operator " + operator;
        };
    }
}
