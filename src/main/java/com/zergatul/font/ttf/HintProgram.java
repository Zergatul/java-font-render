package com.zergatul.font.ttf;

/**
 * TrueType instructions as stored in the font, see {@link InstructionReader}.
 *
 * @param fileOffset position of the first byte in the file
 * @param bytes      not copied by this record, so they must not be modified. Empty for a program without instructions.
 */
record HintProgram(long fileOffset, byte[] bytes) {

    static final HintProgram EMPTY = new HintProgram(0, new byte[0]);
}
