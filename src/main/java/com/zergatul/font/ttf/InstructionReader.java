package com.zergatul.font.ttf;

import java.util.Objects;

/**
 * Steps through TrueType instructions in the order in which they are stored, without executing them. This includes
 * instructions that are never reached. {@link HintInterpreter} uses {@link #seek} for a different order.
 *
 * <p>The data that follows a push instruction belongs to it. Every other opcode is a single byte, also if it is not
 * defined, because a font can define it itself with {@code IDEF}. So there is always a next instruction until the end
 * of the program. If a push needs more data than there is, it is {@linkplain #isTruncated truncated} and the last one.
 */
final class InstructionReader {

    static final int OPCODE_COUNT = 256;

    static final int NPUSHB = 0x40;
    static final int NPUSHW = 0x41;
    static final int PUSHB = 0xB0;
    static final int PUSHW = 0xB8;
    private static final int PUSH_END = 0xC0;

    /** First opcode of each instruction with its name and the number of bits that select a variant. */
    private static final String INSTRUCTIONS = """
            00 SVTCA 1, 02 SPVTCA 1, 04 SFVTCA 1, 06 SPVTL 1, 08 SFVTL 1, 0A SPVFS 0, 0B SFVFS 0, 0C GPV 0, 0D GFV 0,
            0E SFVTPV 0, 0F ISECT 0, 10 SRP0 0, 11 SRP1 0, 12 SRP2 0, 13 SZP0 0, 14 SZP1 0, 15 SZP2 0, 16 SZPS 0,
            17 SLOOP 0, 18 RTG 0, 19 RTHG 0, 1A SMD 0, 1B ELSE 0, 1C JMPR 0, 1D SCVTCI 0, 1E SSWCI 0, 1F SSW 0,
            20 DUP 0, 21 POP 0, 22 CLEAR 0, 23 SWAP 0, 24 DEPTH 0, 25 CINDEX 0, 26 MINDEX 0, 27 ALIGNPTS 0,
            29 UTP 0, 2A LOOPCALL 0, 2B CALL 0, 2C FDEF 0, 2D ENDF 0, 2E MDAP 1, 30 IUP 1, 32 SHP 1, 34 SHC 1,
            36 SHZ 1, 38 SHPIX 0, 39 IP 0, 3A MSIRP 1, 3C ALIGNRP 0, 3D RTDG 0, 3E MIAP 1, 40 NPUSHB 0, 41 NPUSHW 0,
            42 WS 0, 43 RS 0, 44 WCVTP 0, 45 RCVT 0, 46 GC 1, 48 SCFS 0, 49 MD 1, 4B MPPEM 0, 4C MPS 0, 4D FLIPON 0,
            4E FLIPOFF 0, 4F DEBUG 0, 50 LT 0, 51 LTEQ 0, 52 GT 0, 53 GTEQ 0, 54 EQ 0, 55 NEQ 0, 56 ODD 0, 57 EVEN 0,
            58 IF 0, 59 EIF 0, 5A AND 0, 5B OR 0, 5C NOT 0, 5D DELTAP1 0, 5E SDB 0, 5F SDS 0, 60 ADD 0, 61 SUB 0,
            62 DIV 0, 63 MUL 0, 64 ABS 0, 65 NEG 0, 66 FLOOR 0, 67 CEILING 0, 68 ROUND 2, 6C NROUND 2, 70 WCVTF 0,
            71 DELTAP2 0, 72 DELTAP3 0, 73 DELTAC1 0, 74 DELTAC2 0, 75 DELTAC3 0, 76 SROUND 0, 77 S45ROUND 0,
            78 JROT 0, 79 JROF 0, 7A ROFF 0, 7C RUTG 0, 7D RDTG 0, 7E SANGW 0, 7F AA 0, 80 FLIPPT 0, 81 FLIPRGON 0,
            82 FLIPRGOFF 0, 85 SCANCTRL 0, 86 SDPVTL 1, 88 GETINFO 0, 89 IDEF 0, 8A ROLL 0, 8B MAX 0, 8C MIN 0,
            8D SCANTYPE 0, 8E INSTCTRL 0, 91 GETVARIATION 0, B0 PUSHB 3, B8 PUSHW 3, C0 MDRP 5, E0 MIRP 5""";

    private static final String[] MNEMONICS = createMnemonics(); // null for opcodes that are not defined

    private final byte[] program;
    private int offset;
    private int opcode;
    private int dataOffset;
    private int declaredCount;
    private int valueCount;
    private boolean truncated;
    private int position; // of the next instruction

    /** Starts before the first instruction. The array is not copied. */
    InstructionReader(byte[] program) {
        this.program = program;
    }

    private static String[] createMnemonics() {
        String[] mnemonics = new String[OPCODE_COUNT];
        for (String instruction : INSTRUCTIONS.split(",\\s+")) {
            String[] parts = instruction.split(" ");
            int first = Integer.parseInt(parts[0], 16);
            int bits = Integer.parseInt(parts[2]);
            for (int variant = 0; variant < 1 << bits; variant++) {
                String flags = Integer.toBinaryString(1 << bits | variant).substring(1);
                mnemonics[first + variant] = bits == 0 ? parts[1] : parts[1] + "[" + flags + "]";
            }
        }
        return mnemonics;
    }

    /** Tells whether the OpenType specification defines the opcode. A font can define others with {@code IDEF}. */
    static boolean isDefined(int opcode) {
        return MNEMONICS[opcode] != null;
    }

    /**
     * Returns the name in the specification. If the opcode has variants, their bits follow in brackets, such as
     * {@code MIRP[01101]}. For {@code PUSHB} and {@code PUSHW}, they are the number of values minus one.
     */
    static String mnemonic(int opcode) {
        return isDefined(opcode) ? MNEMONICS[opcode] : String.format("undefined_%02X", opcode);
    }

    /**
     * Continues with the instruction at the given position, or at the end if this is the length of the program. Nothing
     * checks whether an instruction starts there.
     */
    void seek(int position) {
        this.position = Objects.checkIndex(position, program.length + 1);
    }

    /** Moves to the next instruction, or returns false at the end. */
    boolean next() {
        if (position == program.length) {
            return false;
        }
        offset = position++;
        opcode = Byte.toUnsignedInt(program[offset]);
        declaredCount = 0;
        valueCount = 0;
        truncated = false;
        if (isPush()) {
            readPush();
        }
        return true;
    }

    private void readPush() {
        if (opcode == NPUSHB || opcode == NPUSHW) {
            if (position == program.length) {
                truncated = true;
                return;
            }
            declaredCount = Byte.toUnsignedInt(program[position++]);
        } else {
            declaredCount = (opcode & 7) + 1;
        }
        dataOffset = position;
        int size = declaredCount * valueSize();
        int available = Math.min(size, program.length - position);
        truncated = available < size;
        valueCount = available / valueSize();
        position += available;
    }

    /** Returns the position of the opcode in the program. */
    int offset() {
        return offset;
    }

    /** Returns the position after the instruction and its data, or the target after {@link #seek}. */
    int endOffset() {
        return position;
    }

    int opcode() {
        return opcode;
    }

    boolean isPush() {
        return opcode == NPUSHB || opcode == NPUSHW || opcode >= PUSHB && opcode < PUSH_END;
    }

    /** Tells whether the number of pushed values is a part of the data and not of the opcode. */
    boolean hasCountByte() {
        return opcode == NPUSHB || opcode == NPUSHW;
    }

    /** Tells whether the program ends within the data of this push. */
    boolean isTruncated() {
        return truncated;
    }

    /** Returns the number of values that the instruction should push, or 0 if the program ends before the number. */
    int declaredCount() {
        return declaredCount;
    }

    /** Returns the number of complete values in the program, which is only lower than declared if it is truncated. */
    int valueCount() {
        return valueCount;
    }

    /** Returns a pushed value. Bytes are unsigned and words are signed. */
    int value(int index) {
        Objects.checkIndex(index, valueCount);
        if (valueSize() == 1) {
            return Byte.toUnsignedInt(program[dataOffset + index]);
        }
        int start = dataOffset + 2 * index;
        return program[start] << 8 | Byte.toUnsignedInt(program[start + 1]);
    }

    private int valueSize() {
        return opcode == NPUSHW || opcode >= PUSHW ? 2 : 1;
    }
}
