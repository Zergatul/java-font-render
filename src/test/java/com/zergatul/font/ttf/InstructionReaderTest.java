package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class InstructionReaderTest {

    @Test
    void namesVariantsByTheirBits() {
        assertEquals("SVTCA[0]", InstructionReader.mnemonic(0x00));
        assertEquals("SVTCA[1]", InstructionReader.mnemonic(0x01));
        assertEquals("ROUND[10]", InstructionReader.mnemonic(0x6A));
        assertEquals("NROUND[11]", InstructionReader.mnemonic(0x6F));
        assertEquals("MD[1]", InstructionReader.mnemonic(0x4A));
        assertEquals("SDPVTL[1]", InstructionReader.mnemonic(0x87));
        assertEquals("PUSHB[111]", InstructionReader.mnemonic(0xB7));
        assertEquals("PUSHW[000]", InstructionReader.mnemonic(0xB8));
        assertEquals("MDRP[00000]", InstructionReader.mnemonic(0xC0));
        assertEquals("MIRP[01101]", InstructionReader.mnemonic(0xED));
        assertEquals("MIRP[11111]", InstructionReader.mnemonic(0xFF));
        assertEquals("ADD", InstructionReader.mnemonic(0x60));
        assertEquals("GETVARIATION", InstructionReader.mnemonic(0x91));
    }

    @Test
    void reservedOpcodesAreNotDefined() {
        List<Integer> reserved = new ArrayList<>(List.of(0x28, 0x7B, 0x83, 0x84, 0x8F, 0x90));
        IntStream.range(0x92, 0xB0).forEach(reserved::add);
        assertEquals(reserved, IntStream.range(0, InstructionReader.OPCODE_COUNT)
                .filter(opcode -> !InstructionReader.isDefined(opcode)).boxed().toList());
        assertEquals("undefined_7B", InstructionReader.mnemonic(0x7B));
    }

    @Test
    void namesAreUnique() {
        assertEquals(InstructionReader.OPCODE_COUNT, IntStream.range(0, InstructionReader.OPCODE_COUNT)
                .mapToObj(InstructionReader::mnemonic).distinct().count());
    }

    @Test
    void onlyPushesHaveData() {
        for (int opcode = 0; opcode < InstructionReader.OPCODE_COUNT; opcode++) {
            InstructionReader reader = reader(opcode, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
            assertTrue(reader.next());
            int size = opcode == 0x40 ? 4 : opcode == 0x41 ? 6
                    : opcode >= 0xB0 && opcode < 0xB8 ? opcode - 0xB0 + 2
                    : opcode >= 0xB8 && opcode < 0xC0 ? 2 * (opcode - 0xB8) + 3 : 1;
            assertEquals(size, reader.endOffset(), InstructionReader.mnemonic(opcode));
            assertEquals(size > 1, reader.isPush());
        }
    }

    @Test
    void bytesAreUnsignedAndWordsAreSigned() {
        InstructionReader reader = reader(
                0xB1, 0xFF, 0x60, 0xB9, 0xFF, 0xFE, 0x7F, 0xFF, 0x40, 2, 128, 0, 0x41, 1, 0x80, 0x00, 0x60);
        assertPush(reader, 0, 255, 0x60);
        assertPush(reader, 3, -2, 32767);
        assertPush(reader, 8, 128, 0);
        assertPush(reader, 12, -32768);
        assertTrue(reader.next());
        assertEquals(16, reader.offset());
        assertEquals(0x60, reader.opcode());
        assertThrows(IndexOutOfBoundsException.class, () -> reader.value(0)); // The previous one is gone.
        assertFalse(reader.next());
        assertFalse(reader.next());
    }

    @Test
    void readsAnyDeclaredCount() {
        int[] program = new int[2 + 255 * 2 + 3];
        program[0] = 0x41;
        program[1] = 255;
        program[512] = 0x40; // pushes nothing
        InstructionReader reader = reader(program);
        assertTrue(reader.next());
        assertEquals(255, reader.valueCount());
        assertFalse(reader.isTruncated());
        assertTrue(reader.next());
        assertEquals(512, reader.offset());
        assertEquals(0, reader.valueCount());
        assertFalse(reader.isTruncated());
        assertEquals(514, reader.endOffset());
    }

    @Test
    void truncatedPushIsTheLastInstruction() {
        assertTruncated(0, 0, 0x40);
        assertTruncated(0, 0, 0x41);
        assertTruncated(2, 1, 0x40, 2, 7);
        assertTruncated(3, 1, 0x41, 3, 0, 7, 0); // ends within the second word
        assertTruncated(8, 0, 0xB7);
        assertTruncated(1, 0, 0xB8, 0);
    }

    @Test
    void emptyProgramHasNoInstructions() {
        assertFalse(reader().next());
        assertEquals("", Disassembler.disassemble(new byte[0], 10));
    }

    @Test
    void listsInstructions() {
        assertEquals("""
                     0  B8  PUSHW[000] -2
                     3  40  NPUSHB (3) 1 2 255
                     8  40  NPUSHB (0)
                    10  28  undefined_28
                    11  C1  MDRP[00001]
                    12  41  NPUSHW (2) 5  ; truncated after 1 of 2 values
                """, disassemble(100, 0xB8, 0xFF, 0xFE, 0x40, 3, 1, 2, 255, 0x40, 0, 0x28, 0xC1, 0x41, 2, 0, 5, 9));
        assertEquals("     0  40  NPUSHB  ; truncated before the number of values\n", disassemble(100, 0x40));
    }

    @Test
    void wrapsLongPushes() {
        int[] program = new int[2 + 33];
        program[0] = 0x40;
        program[1] = 33;
        String[] lines = disassemble(100, program).split("\n");
        assertEquals(3, lines.length);
        assertEquals("              0", lines[2]);
    }

    @Test
    void listingIsLimited() {
        byte[] program = new byte[10_000_000];
        String[] lines = Disassembler.disassemble(program, 3).split("\n");
        assertEquals(4, lines.length);
        assertEquals("… stopped at byte 3 of 10000000", lines[3]);
        assertEquals(3, disassemble(3, 0, 0, 0).split("\n").length); // Nothing is missing.
    }

    private static void assertPush(InstructionReader reader, int offset, int... values) {
        assertTrue(reader.next());
        assertEquals(offset, reader.offset());
        assertTrue(reader.isPush());
        assertFalse(reader.isTruncated());
        assertEquals(values.length, reader.declaredCount());
        assertArrayEquals(values, IntStream.range(0, reader.valueCount()).map(reader::value).toArray());
    }

    private static void assertTruncated(int declaredCount, int valueCount, int... program) {
        InstructionReader reader = reader(program);
        assertTrue(reader.next());
        assertTrue(reader.isTruncated());
        assertEquals(declaredCount, reader.declaredCount());
        assertEquals(valueCount, reader.valueCount());
        assertEquals(program.length, reader.endOffset());
        assertFalse(reader.next());
    }

    private static InstructionReader reader(int... program) {
        return new InstructionReader(HintFontBuilder.bytes(program));
    }

    private static String disassemble(int maxLines, int... program) {
        return Disassembler.disassemble(HintFontBuilder.bytes(program), maxLines);
    }
}
