package com.zergatul.font.ttf;

/**
 * Part of a program that a function consists of.
 *
 * @param start position after {@code FDEF}
 * @param end   position of {@code ENDF}
 */
record HintFunction(HintInterpreter.Kind source, HintProgram program, int start, int end) {}
