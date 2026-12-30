package com.zergatul.font.ttf;

/**
 * Part of a program that a function consists of, or an instruction that the font defines.
 *
 * @param start position after {@code FDEF} or {@code IDEF}
 * @param end   position of {@code ENDF}
 */
record HintFunction(HintInterpreter.Kind source, HintProgram program, int start, int end) {}
