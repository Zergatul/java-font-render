package com.zergatul.font.ttf;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Translates TrueType programs from names of instructions, each followed by the data that belongs to it. {@code PUSHB}
 * and {@code PUSHW} select the variant for the number of values, and {@code x7B} is a byte as it is. Bits in brackets
 * select other variants, such as {@code SVTCA[1]}. Without them, all bits are 0.
 */
final class HintAssembler {

    private static final Map<String, Integer> OPCODES = new HashMap<>();

    static {
        for (int opcode = InstructionReader.OPCODE_COUNT - 1; opcode >= 0; opcode--) {
            String mnemonic = InstructionReader.mnemonic(opcode);
            OPCODES.put(mnemonic, opcode);
            OPCODES.put(mnemonic.replaceAll("\\[.*", ""), opcode); // The first variant wins.
        }
    }

    private HintAssembler() {}

    static HintProgram program(String text) {
        return new HintProgram(0, HintFontBuilder.bytes(bytes(text)));
    }

    /** Returns unsigned bytes. */
    static int[] bytes(String text) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        String[] tokens = text.isBlank() ? new String[0] : text.trim().split("\\s+");
        for (int i = 0; i < tokens.length; i++) {
            String name = tokens[i];
            if (name.startsWith("x")) {
                bytes.write(Integer.parseInt(name.substring(1), 16));
                continue;
            }
            int first = i + 1;
            while (i + 1 < tokens.length && tokens[i + 1].matches("-?\\d+")) {
                i++;
            }
            int[] values = Arrays.stream(tokens, first, i + 1).mapToInt(Integer::parseInt).toArray();
            write(bytes, name, values);
        }
        byte[] result = bytes.toByteArray();
        int[] unsigned = new int[result.length];
        Arrays.setAll(unsigned, i -> Byte.toUnsignedInt(result[i]));
        return unsigned;
    }

    private static void write(ByteArrayOutputStream bytes, String name, int[] values) {
        int count = values.length;
        boolean hasCount = name.startsWith("NPUSH");
        boolean isPush = hasCount || name.startsWith("PUSH");
        check(isPush ? hasCount ? count < 256 : count >= 1 && count <= 8 : count == 0, name);
        check(OPCODES.containsKey(name), name);
        bytes.write(OPCODES.get(name) + (isPush && !hasCount ? count - 1 : 0));
        if (hasCount) {
            bytes.write(count);
        }
        for (int value : values) {
            if (name.endsWith("W")) {
                check(value == (short) value, name);
                bytes.write(value >> 8);
            } else {
                check(value == (value & 0xFF), name);
            }
            bytes.write(value);
        }
    }

    private static void check(boolean isValid, String name) {
        if (!isValid) {
            throw new IllegalArgumentException("Invalid name or data: " + name);
        }
    }
}
