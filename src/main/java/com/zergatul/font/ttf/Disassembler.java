package com.zergatul.font.ttf;

import java.util.Locale;

/**
 * Lists TrueType instructions as text, one per line with its decimal byte offset and hexadecimal opcode. Pushed values
 * follow the name, on several lines if there are many.
 */
final class Disassembler {

    private static final int VALUES_PER_LINE = 16;

    private Disassembler() {}

    /**
     * Lists the instructions from the start of the program.
     *
     * @param maxLines number of lines after which no other instruction is started. A last line then tells how much is
     *                 missing. An instruction can take up to 16 lines.
     */
    static String disassemble(byte[] program, int maxLines) {
        StringBuilder text = new StringBuilder();
        InstructionReader instruction = new InstructionReader(program);
        int lines = 0;
        while (instruction.endOffset() < program.length) {
            if (lines >= maxLines) {
                text.append(String.format(Locale.ROOT, "… stopped at byte %d of %d\n",
                        instruction.endOffset(), program.length));
                break;
            }
            instruction.next();
            lines += append(text, instruction);
        }
        return text.toString();
    }

    /** Returns the number of lines. */
    private static int append(StringBuilder text, InstructionReader instruction) {
        String prefix = String.format(Locale.ROOT, "%6d  %02X  %s", instruction.offset(), instruction.opcode(),
                InstructionReader.mnemonic(instruction.opcode()));
        text.append(prefix);
        int lines = 1;
        if (instruction.isPush()) {
            if (instruction.hasCountByte() && !(instruction.isTruncated() && instruction.declaredCount() == 0)) {
                text.append(" (").append(instruction.declaredCount()).append(')');
            }
            for (int i = 0; i < instruction.valueCount(); i++) {
                if (i > 0 && i % VALUES_PER_LINE == 0) {
                    text.append('\n').append(" ".repeat(13));
                    lines++;
                }
                text.append(' ').append(instruction.value(i));
            }
            if (instruction.isTruncated()) {
                text.append(instruction.declaredCount() == 0 ? "  ; truncated before the number of values"
                        : "  ; truncated after " + instruction.valueCount() + " of " + instruction.declaredCount()
                                + " values");
            }
        }
        text.append('\n');
        return lines;
    }
}
