package com.zergatul.font.ttf;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes CFF version 1 tables. Everything that is not set has its default value and is left out.
 *
 * <p>Additional operators are appended to the dictionaries. The last occurrence of an operator counts, so tests can use
 * them to replace those that the builder writes, such as offsets.
 */
final class CffBuilder {

    static final int CHAR_STRINGS = 17;
    static final int PRIVATE = 18;
    static final int SUBRS = 19;
    static final int DEFAULT_WIDTH_X = 20;
    static final int NOMINAL_WIDTH_X = 21;
    static final int CHARSTRING_TYPE = 0x0C06;
    static final int FONT_MATRIX = 0x0C07;
    static final int INITIAL_RANDOM_SEED = 0x0C13;
    static final int ROS = 0x0C1E;
    static final int FD_ARRAY = 0x0C24;
    static final int FD_SELECT = 0x0C25;

    /** Private DICT with its local subroutines. In a CID-keyed font, it also stands for the Font DICT. */
    static final class Font {

        private final ByteArrayOutputStream dict = new ByteArrayOutputStream(); // only for CID-keyed fonts
        private final ByteArrayOutputStream values = new ByteArrayOutputStream();
        private byte[][] subrs = {};

        /** Appends an operator to the Font DICT, which only CID-keyed fonts have. */
        Font dict(int operator, Number... operands) {
            write(dict, operator, operands);
            return this;
        }

        /** Appends an operator to the Private DICT. */
        Font value(int operator, Number... operands) {
            write(values, operator, operands);
            return this;
        }

        Font subrs(byte[]... subrs) {
            this.subrs = subrs;
            return this;
        }
    }

    private final ByteArrayOutputStream topDict = new ByteArrayOutputStream();
    private final byte[][] charStrings;
    private byte[][] globalSubrs = {};
    private int headerSize = 4;
    private int offsetSize = 2;
    private byte[] charStringsIndex;
    private List<Font> fonts = List.of(new Font());
    private byte[] selection; // only for CID-keyed fonts

    CffBuilder(byte[]... charStrings) {
        this.charStrings = charStrings;
    }

    /** Appends an operator to the Top DICT. */
    CffBuilder top(int operator, Number... operands) {
        write(topDict, operator, operands);
        return this;
    }

    CffBuilder globalSubrs(byte[]... subrs) {
        globalSubrs = subrs;
        return this;
    }

    CffBuilder headerSize(int size) {
        headerSize = size;
        return this;
    }

    /** Sets the size of the offsets in every INDEX. */
    CffBuilder offsetSize(int size) {
        offsetSize = size;
        return this;
    }

    /** Replaces the INDEX with the charstrings by raw data. */
    CffBuilder charStringsIndex(byte[] index) {
        charStringsIndex = index;
        return this;
    }

    CffBuilder font(Font font) {
        fonts = List.of(font);
        return this;
    }

    /** Makes the font CID-keyed. */
    CffBuilder cid(byte[] selection, Font... fonts) {
        this.selection = selection;
        this.fonts = List.of(fonts);
        return this;
    }

    /** Returns the number of charstrings, without those of {@link #charStringsIndex}. */
    int glyphCount() {
        return charStrings.length;
    }

    byte[] build() {
        byte[] top = topDict(0, 0, 0, 0, 0);
        int offset = fixedPart(top).length;
        int selectionOffset = offset;
        int charStringsOffset = selectionOffset + (selection == null ? 0 : selection.length);
        byte[] glyphs = charStringsIndex == null ? index(offsetSize, charStrings) : charStringsIndex;
        int privateOffset = charStringsOffset + glyphs.length;

        ByteArrayOutputStream privates = new ByteArrayOutputStream();
        List<byte[]> dicts = new ArrayList<>();
        int size = 0;
        int position = 0;
        for (Font font : fonts) {
            position = privateOffset + privates.size();
            ByteArrayOutputStream values = new ByteArrayOutputStream();
            if (font.subrs.length > 0) {
                writeInt32(values, 6 + font.values.size());
                values.write(SUBRS);
            }
            values.writeBytes(font.values.toByteArray());
            size = values.size();
            privates.writeBytes(values.toByteArray());
            if (font.subrs.length > 0) {
                privates.writeBytes(index(offsetSize, font.subrs));
            }
            ByteArrayOutputStream dict = new ByteArrayOutputStream();
            writeInt32(dict, size);
            writeInt32(dict, position);
            dict.write(PRIVATE);
            dict.writeBytes(font.dict.toByteArray());
            dicts.add(dict.toByteArray());
        }

        ByteArrayOutputStream table = new ByteArrayOutputStream();
        table.writeBytes(fixedPart(topDict(
                charStringsOffset, size, position, privateOffset + privates.size(), selectionOffset)));
        if (selection != null) {
            table.writeBytes(selection);
        }
        table.writeBytes(glyphs);
        table.writeBytes(privates.toByteArray());
        if (selection != null) {
            table.writeBytes(index(offsetSize, dicts.toArray(byte[][]::new)));
        }
        return table.toByteArray();
    }

    /** The size does not depend on the arguments. */
    private byte[] topDict(int charStrings, int privateSize, int privateOffset, int fontDicts, int selection) {
        ByteArrayOutputStream dict = new ByteArrayOutputStream();
        if (this.selection != null) {
            write(dict, ROS, 391, 392, 0); // refers to the two strings
            writeInt32(dict, fontDicts);
            writeOperator(dict, FD_ARRAY);
            writeInt32(dict, selection);
            writeOperator(dict, FD_SELECT);
        } else {
            writeInt32(dict, privateSize);
            writeInt32(dict, privateOffset);
            writeOperator(dict, PRIVATE);
        }
        writeInt32(dict, charStrings);
        writeOperator(dict, CHAR_STRINGS);
        dict.writeBytes(topDict.toByteArray());
        return dict.toByteArray();
    }

    private byte[] fixedPart(byte[] topDict) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.writeBytes(new byte[] { 1, 0, (byte) headerSize, 4 });
        data.writeBytes(new byte[Math.max(0, headerSize - 4)]);
        data.writeBytes(index(offsetSize, ascii("Test")));
        data.writeBytes(index(offsetSize, topDict));
        data.writeBytes(index(offsetSize, ascii("Adobe"), ascii("Identity")));
        data.writeBytes(index(offsetSize, globalSubrs));
        return data.toByteArray();
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }

    static byte[] index(int offsetSize, byte[]... objects) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        writeBigEndian(data, objects.length, 2);
        if (objects.length > 0) {
            data.write(offsetSize);
            int offset = 1;
            writeBigEndian(data, offset, offsetSize);
            for (byte[] object : objects) {
                offset += object.length;
                if (offsetSize < 4 && offset >>> 8 * offsetSize != 0) {
                    throw new IllegalArgumentException(offset + " needs more than " + offsetSize + " bytes");
                }
                writeBigEndian(data, offset, offsetSize);
            }
            for (byte[] object : objects) {
                data.writeBytes(object);
            }
        }
        return data.toByteArray();
    }

    /** Encodes a dictionary with a single operator. */
    static byte[] dict(int operator, Number... operands) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        write(data, operator, operands);
        return data.toByteArray();
    }

    private static void write(ByteArrayOutputStream dict, int operator, Number... operands) {
        for (Number operand : operands) {
            if (operand instanceof Integer value) {
                writeInteger(dict, value);
            } else {
                writeReal(dict, operand.toString());
            }
        }
        writeOperator(dict, operator);
    }

    private static void writeOperator(ByteArrayOutputStream dict, int operator) {
        if (operator > 0xFF) {
            dict.write(operator >> 8);
        }
        dict.write(operator);
    }

    /** Uses the shortest form. */
    private static void writeInteger(ByteArrayOutputStream dict, int value) {
        if (value >= -107 && value <= 107) {
            dict.write(value + 139);
        } else if (value >= 108 && value <= 1131) {
            writeBigEndian(dict, value - 108 + (247 << 8), 2);
        } else if (value >= -1131 && value <= -108) {
            writeBigEndian(dict, -value - 108 + (251 << 8), 2);
        } else if (value == (short) value) {
            dict.write(28);
            writeBigEndian(dict, value, 2);
        } else {
            writeInt32(dict, value);
        }
    }

    private static void writeInt32(ByteArrayOutputStream dict, int value) {
        dict.write(29);
        writeBigEndian(dict, value, 4);
    }

    private static void writeReal(ByteArrayOutputStream dict, String value) {
        StringBuilder nibbles = new StringBuilder();
        for (char c : value.replace("E-", "c").toCharArray()) {
            nibbles.append(switch (c) {
                case '.' -> 'a';
                case 'E' -> 'b';
                case '-' -> 'e';
                default -> c;
            });
        }
        nibbles.append(nibbles.length() % 2 == 0 ? "ff" : "f");
        dict.write(30);
        for (int i = 0; i < nibbles.length(); i += 2) {
            dict.write(Integer.parseInt(nibbles.substring(i, i + 2), 16));
        }
    }

    private static void writeBigEndian(ByteArrayOutputStream data, int value, int size) {
        for (int i = size - 1; i >= 0; i--) {
            data.write(value >> 8 * i);
        }
    }
}
