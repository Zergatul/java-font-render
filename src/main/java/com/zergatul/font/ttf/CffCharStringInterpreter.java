package com.zergatul.font.ttf;

import java.util.SplittableRandom;

/**
 * Runs the Type 2 charstring of a glyph in a CFF version 1 table. Besides the shared operators, these can contain a
 * width and calculations.
 *
 * <p>Not supported are accented characters that {@code endchar} assembles from two other glyphs, the removed operators
 * for multiple master fonts, and those of CFF2.
 */
final class CffCharStringInterpreter extends CharStringInterpreter {

    // limits of the specification
    private static final int MAX_OPERANDS = 48;
    private static final int MAX_STEMS = 96;
    private static final int TRANSIENT_ARRAY_LENGTH = 32;

    // Operators of two bytes start with 12.
    private static final int RETURN = 11;
    private static final int ENDCHAR = 14;
    private static final int DOTSECTION = 12 << 8;
    private static final int AND = 12 << 8 | 3;
    private static final int OR = 12 << 8 | 4;
    private static final int NOT = 12 << 8 | 5;
    private static final int ABS = 12 << 8 | 9;
    private static final int ADD = 12 << 8 | 10;
    private static final int SUB = 12 << 8 | 11;
    private static final int DIV = 12 << 8 | 12;
    private static final int NEG = 12 << 8 | 14;
    private static final int EQ = 12 << 8 | 15;
    private static final int DROP = 12 << 8 | 18;
    private static final int PUT = 12 << 8 | 20;
    private static final int GET = 12 << 8 | 21;
    private static final int IFELSE = 12 << 8 | 22;
    private static final int RANDOM = 12 << 8 | 23;
    private static final int MUL = 12 << 8 | 24;
    private static final int SQRT = 12 << 8 | 26;
    private static final int DUP = 12 << 8 | 27;
    private static final int EXCH = 12 << 8 | 28;
    private static final int INDEX = 12 << 8 | 29;
    private static final int ROLL = 12 << 8 | 30;

    private final CffFontDict dict;

    private final double[] transients = new double[TRANSIENT_ARRAY_LENGTH];
    private SplittableRandom random;

    private double width;
    private boolean widthRead;

    private CffCharStringInterpreter(FontReader charString, CffSubrs globalSubrs, CffFontDict dict) {
        super(charString, globalSubrs, dict.localSubrs(), MAX_OPERANDS, MAX_STEMS);
        this.dict = dict;
        this.width = dict.defaultWidthX();
    }

    /**
     * Returns the outline of a glyph.
     *
     * @param charString reader at the start of the charstring, which is bounded to it
     * @param dict       font dictionary of this glyph, with its local subroutines
     * @throws FontFormatException if the charstring is malformed, exceeds a limit or uses an unsupported operator
     */
    static CharStringOutline interpret(FontReader charString, CffSubrs globalSubrs, CffFontDict dict)
            throws FontFormatException {
        return new CffCharStringInterpreter(charString, globalSubrs, dict).run();
    }

    @Override
    boolean endData() throws FontFormatException {
        throw code.error(code.position(), "ends without " + (depth == 0 ? "endchar" : "return or endchar"));
    }

    @Override
    boolean executeOther() throws FontFormatException {
        switch (operator) {
            case RETURN -> {
                if (depth == 0) {
                    throw error("return outside of a subroutine");
                }
                returnToCaller();
            }
            case ENDCHAR -> {
                end();
                return true;
            }
            default -> calculate();
        }
        return false;
    }

    // The first operator that is not a part of a calculation can have the width as an additional first operand.

    @Override
    void readWidth(boolean present) {
        if (!widthRead && present) {
            width = dict.nominalWidthX() + stack[0];
            System.arraycopy(stack, 1, stack, 0, --count);
        }
        widthRead = true;
    }

    @Override
    double width() {
        return width;
    }

    private void end() throws FontFormatException {
        readWidth(count == 1 || count == 5);
        if (count == 4) {
            throw error("accented characters made of two other glyphs (seac) are not supported");
        }
        check(count == 0);
    }

    /** Runs an operator that only affects operands. */
    private void calculate() throws FontFormatException {
        switch (operator) {
            case DOTSECTION -> {} // deprecated hint without operands
            case AND -> {
                double b = pop();
                double a = pop();
                push(a != 0 && b != 0);
            }
            case OR -> {
                double b = pop();
                double a = pop();
                push(a != 0 || b != 0);
            }
            case NOT -> push(pop() == 0);
            case EQ -> push(pop() == pop());
            case ABS -> push(Math.abs(pop()));
            case NEG -> push(0 - pop()); // no negative zero
            case ADD -> push(pop() + pop());
            case SUB -> {
                double b = pop();
                push(pop() - b);
            }
            case MUL -> push(pop() * pop());
            case DIV -> {
                double b = pop();
                double a = pop();
                if (b == 0) {
                    throw error("division by zero");
                }
                push(a / b);
            }
            case SQRT -> {
                double a = pop();
                if (a < 0) {
                    throw error("square root of " + a);
                }
                push(Math.sqrt(a));
            }
            case RANDOM -> {
                if (random == null) {
                    random = new SplittableRandom(Double.doubleToLongBits(dict.initialRandomSeed()));
                }
                push((random.nextInt(65536) + 1) / 65536.0); // positive 16.16 values up to and including 1
            }
            case DROP -> pop();
            case DUP -> {
                double a = pop();
                push(a);
                push(a);
            }
            case EXCH -> {
                double b = pop();
                double a = pop();
                push(b);
                push(a);
            }
            case INDEX -> {
                int i = Math.max(0, popInteger()); // Negative values stand for the top operand.
                if (i >= count) {
                    throw error("operand " + i + " from the top does not exist, there are " + count);
                }
                push(stack[count - 1 - i]);
            }
            case ROLL -> roll();
            case PUT -> {
                int i = popTransientIndex();
                transients[i] = pop();
            }
            case GET -> push(transients[popTransientIndex()]); // 0 without an earlier put, which is not defined
            case IFELSE -> {
                double right = pop();
                double left = pop();
                double otherwise = pop();
                double value = pop();
                push(left <= right ? value : otherwise);
            }
            default -> throw error("unsupported operator");
        }
    }

    private void roll() throws FontFormatException {
        int shift = popInteger();
        int size = popInteger();
        if (size < 0 || size > count) {
            throw error("cannot roll " + size + " operands, there are " + count);
        }
        double[] rolled = new double[size];
        for (int i = 0; i < size; i++) {
            rolled[Math.floorMod(i + shift, size)] = stack[count - size + i];
        }
        System.arraycopy(rolled, 0, stack, count - size, size);
    }

    private int popTransientIndex() throws FontFormatException {
        int index = popInteger();
        if (index < 0 || index >= TRANSIENT_ARRAY_LENGTH) {
            throw error("invalid index " + index + " in the transient array");
        }
        return index;
    }

    private void push(boolean value) throws FontFormatException {
        push(value ? 1 : 0);
    }
}
