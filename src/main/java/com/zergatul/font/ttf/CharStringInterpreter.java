package com.zergatul.font.ttf;

import java.util.SplittableRandom;

/**
 * Runs the Type 2 charstring of a glyph in a CFF version 1 table and collects its contours. An instance interprets a
 * single glyph, so nothing carries over from one to another.
 *
 * <p>Operators have to get the number of operands that the specification defines. Hints are only read as far as it
 * takes to find the end of hint masks. Data that is never reached, such as bytes after {@code endchar}, is not checked.
 *
 * <p>Numbers are calculated with double precision instead of being rounded to 16.16 like the operands in the data, but
 * results outside the range of this format are rejected, as the specification leaves them undefined. The current point
 * has no such limit.
 *
 * <p>Not supported are accented characters that {@code endchar} assembles from two other glyphs, the removed operators
 * for multiple master fonts, and those of CFF2.
 */
final class CharStringInterpreter {

    // limits of the specification
    static final int MAX_OPERANDS = 48;
    static final int MAX_NESTING = 10;
    static final int MAX_STEMS = 96;
    private static final int TRANSIENT_ARRAY_LENGTH = 32;

    static final int MAX_POINTS = OutlineResolver.MAX_POINTS;

    /**
     * Maximum number of operands and operators in a glyph, including those of subroutines each time they are called.
     * Without a limit, a few nested subroutines would be enough to keep the library busy forever.
     */
    static final int MAX_STEPS = 1 << 20;

    // Operators of two bytes start with 12.
    private static final int HSTEM = 1;
    private static final int VSTEM = 3;
    private static final int VMOVETO = 4;
    private static final int RLINETO = 5;
    private static final int HLINETO = 6;
    private static final int VLINETO = 7;
    private static final int RRCURVETO = 8;
    private static final int CALLSUBR = 10;
    private static final int RETURN = 11;
    private static final int ENDCHAR = 14;
    private static final int HSTEMHM = 18;
    private static final int HINTMASK = 19;
    private static final int CNTRMASK = 20;
    private static final int RMOVETO = 21;
    private static final int HMOVETO = 22;
    private static final int VSTEMHM = 23;
    private static final int RCURVELINE = 24;
    private static final int RLINECURVE = 25;
    private static final int VVCURVETO = 26;
    private static final int HHCURVETO = 27;
    private static final int CALLGSUBR = 29;
    private static final int VHCURVETO = 30;
    private static final int HVCURVETO = 31;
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
    private static final int HFLEX = 12 << 8 | 34;
    private static final int FLEX = 12 << 8 | 35;
    private static final int HFLEX1 = 12 << 8 | 36;
    private static final int FLEX1 = 12 << 8 | 37;

    private final CffSubrs globalSubrs;
    private final CffFontDict dict;

    private FontReader code; // charstring or subroutine being run
    private int offset; // start of the current operand or operator in it
    private int operator;
    private final FontReader[] callers = new FontReader[MAX_NESTING];
    private int depth;

    private final double[] stack = new double[MAX_OPERANDS];
    private int count;
    private final double[] transients = new double[TRANSIENT_ARRAY_LENGTH];
    private SplittableRandom random;

    private double width;
    private boolean widthRead;
    private int stems;
    private boolean masked;

    private final CharStringOutline.Builder outline = new CharStringOutline.Builder();
    private double x;
    private double y;

    private CharStringInterpreter(FontReader charString, CffSubrs globalSubrs, CffFontDict dict) {
        this.code = charString;
        this.globalSubrs = globalSubrs;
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
        return new CharStringInterpreter(charString, globalSubrs, dict).run();
    }

    private CharStringOutline run() throws FontFormatException {
        for (int step = 0; step < MAX_STEPS; step++) {
            offset = code.position();
            if (code.remaining() == 0) {
                throw code.error(offset, "ends without " + (depth == 0 ? "endchar" : "return or endchar"));
            }
            int first = code.readUInt8();
            if (first == 255) {
                push(code.readFixed());
                continue;
            }
            if (first >= 32 || first == 28) {
                push(CffDict.readNumber(code, first, offset)); // Dictionaries encode these numbers in the same way.
                continue;
            }
            operator = first == 12 ? first << 8 | code.readUInt8() : first;
            switch (operator) {
                case CALLSUBR -> call(dict.localSubrs());
                case CALLGSUBR -> call(globalSubrs);
                case RETURN -> {
                    if (depth == 0) {
                        throw error("return outside of a subroutine");
                    }
                    code = callers[--depth];
                }
                case ENDCHAR -> {
                    end();
                    return outline.build(width);
                }
                case HSTEM, VSTEM, HSTEMHM, VSTEMHM -> readStems();
                case HINTMASK, CNTRMASK -> {
                    readStems(); // The operator for vertical stems can be left out before a mask.
                    masked = true;
                    code.skip((stems + 7) / 8);
                }
                case RMOVETO, HMOVETO, VMOVETO -> move();
                case RLINETO, HLINETO, VLINETO, RRCURVETO, RCURVELINE, RLINECURVE, VVCURVETO, HHCURVETO, VHCURVETO,
                     HVCURVETO, HFLEX, FLEX, HFLEX1, FLEX1 -> {
                    if (outline.contourCount() == 0) {
                        throw error("path does not begin with a moveto operator");
                    }
                    draw();
                    count = 0;
                }
                default -> calculate();
            }
        }
        throw code.error("glyph has more than " + MAX_STEPS + " operands and operators");
    }

    // Subroutines share the operands, hints and current point with their callers.

    private void call(CffSubrs subrs) throws FontFormatException {
        int number = popInteger();
        if (depth == MAX_NESTING) {
            throw error("more than " + MAX_NESTING + " nested subroutines");
        }
        FontReader subr;
        try {
            subr = subrs.get(number);
        } catch (FontFormatException e) {
            throw error(e.getMessage());
        }
        callers[depth++] = code;
        code = subr;
    }

    // The first operator that is not a part of a calculation can have the width as an additional first operand.

    private void readWidth(boolean present) {
        if (!widthRead && present) {
            width = dict.nominalWidthX() + stack[0];
            System.arraycopy(stack, 1, stack, 0, --count);
        }
        widthRead = true;
    }

    private void end() throws FontFormatException {
        readWidth(count == 1 || count == 5);
        if (count == 4) {
            throw error("accented characters made of two other glyphs (seac) are not supported");
        }
        check(count == 0);
    }

    private void readStems() throws FontFormatException {
        readWidth(count % 2 == 1);
        check(count % 2 == 0);
        if (masked && count > 0) {
            throw error("stem hints after the first hint mask");
        }
        stems += count / 2;
        if (stems > MAX_STEMS) {
            throw error("more than " + MAX_STEMS + " stem hints");
        }
        count = 0;
    }

    private void move() throws FontFormatException {
        int expected = operator == RMOVETO ? 2 : 1;
        readWidth(count > expected);
        check(count == expected);
        checkPoints(1);
        // The previous contour ends here, but the position is still relative to its last point.
        x += operator == VMOVETO ? 0 : stack[0];
        y += operator == HMOVETO ? 0 : stack[count - 1];
        outline.moveTo(x, y);
        count = 0;
    }

    private void draw() throws FontFormatException {
        switch (operator) {
            case RLINETO -> {
                check(count >= 2 && count % 2 == 0);
                lines(0, count);
            }
            case HLINETO, VLINETO -> {
                check(count >= 1);
                for (int i = 0; i < count; i++) {
                    boolean horizontal = operator == HLINETO ^ i % 2 == 1;
                    line(horizontal ? stack[i] : 0, horizontal ? 0 : stack[i]);
                }
            }
            case RRCURVETO -> {
                check(count >= 6 && count % 6 == 0);
                curves(0, count);
            }
            case RCURVELINE -> {
                check(count >= 8 && count % 6 == 2);
                curves(0, count - 2);
                lines(count - 2, count);
            }
            case RLINECURVE -> {
                check(count >= 8 && count % 2 == 0);
                lines(0, count - 6);
                curves(count - 6, count);
            }
            case HHCURVETO, VVCURVETO -> parallelCurves();
            case HVCURVETO, VHCURVETO -> alternatingCurves();
            default -> flex();
        }
    }

    private void lines(int from, int to) throws FontFormatException {
        for (int i = from; i < to; i += 2) {
            line(stack[i], stack[i + 1]);
        }
    }

    private void curves(int from, int to) throws FontFormatException {
        for (int i = from; i < to; i += 6) {
            curve(stack[i], stack[i + 1], stack[i + 2], stack[i + 3], stack[i + 4], stack[i + 5]);
        }
    }

    /** Draws curves that start and end in the same direction, except that the very first one can start in any. */
    private void parallelCurves() throws FontFormatException {
        check(count >= 4 && count % 4 <= 1);
        double other = count % 4 == 1 ? stack[0] : 0;
        for (int i = count % 4; i < count; i += 4) {
            if (operator == HHCURVETO) {
                curve(stack[i], other, stack[i + 1], stack[i + 2], stack[i + 3], 0);
            } else {
                curve(other, stack[i], stack[i + 1], stack[i + 2], 0, stack[i + 3]);
            }
            other = 0;
        }
    }

    /**
     * Draws curves that start horizontally and end vertically or the other way around, and take turns with it. The very
     * last one can end in any direction.
     */
    private void alternatingCurves() throws FontFormatException {
        check(count >= 4 && count % 4 <= 1);
        boolean horizontal = operator == HVCURVETO;
        for (int i = 0; i + 4 <= count; i += 4) {
            double other = i + 5 == count ? stack[i + 4] : 0;
            if (horizontal) {
                curve(stack[i], 0, stack[i + 1], stack[i + 2], other, stack[i + 3]);
            } else {
                curve(0, stack[i], stack[i + 1], stack[i + 2], stack[i + 3], other);
            }
            horizontal = !horizontal;
        }
    }

    /** Draws two curves. They are never replaced by a line, which the specification allows at small sizes. */
    private void flex() throws FontFormatException {
        double startX = x;
        double startY = y;
        switch (operator) {
            case FLEX -> {
                check(count == 13); // The last one is the depth below which a line can be drawn.
                curves(0, 12);
            }
            case HFLEX -> {
                check(count == 7);
                curve(stack[0], 0, stack[1], stack[2], stack[3], 0);
                curveTo(x + stack[4], y, x + stack[4] + stack[5], startY, x + stack[4] + stack[5] + stack[6], startY);
            }
            case HFLEX1 -> {
                check(count == 9);
                curve(stack[0], stack[1], stack[2], stack[3], stack[4], 0);
                double controlX = x + stack[5] + stack[6];
                curveTo(x + stack[5], y, controlX, y + stack[7], controlX + stack[8], startY);
            }
            default -> {
                check(count == 11);
                curve(stack[0], stack[1], stack[2], stack[3], stack[4], stack[5]);
                double control1X = x + stack[6];
                double control1Y = y + stack[7];
                double control2X = control1X + stack[8];
                double control2Y = control1Y + stack[9];
                // The last operand is for the main direction. In the other one, the end is level with the start.
                // Compare displacements directly. Subtracting the origin after adding it can break a tie.
                double dx = stack[0] + stack[2] + stack[4] + stack[6] + stack[8];
                double dy = stack[1] + stack[3] + stack[5] + stack[7] + stack[9];
                boolean horizontal = Math.abs(dx) > Math.abs(dy);
                curveTo(control1X, control1Y, control2X, control2Y,
                        horizontal ? control2X + stack[10] : startX, horizontal ? startY : control2Y + stack[10]);
            }
        }
    }

    private void line(double dx, double dy) throws FontFormatException {
        checkPoints(1);
        x += dx;
        y += dy;
        outline.lineTo(x, y);
    }

    /** Draws a curve, with every point relative to the previous one. */
    private void curve(double dx1, double dy1, double dx2, double dy2, double dx3, double dy3)
            throws FontFormatException {
        double control1X = x + dx1;
        double control1Y = y + dy1;
        double control2X = control1X + dx2;
        double control2Y = control1Y + dy2;
        curveTo(control1X, control1Y, control2X, control2Y, control2X + dx3, control2Y + dy3);
    }

    private void curveTo(double control1X, double control1Y, double control2X, double control2Y, double endX,
                         double endY) throws FontFormatException {
        checkPoints(3);
        outline.cubicTo(control1X, control1Y, control2X, control2Y, endX, endY);
        x = endX;
        y = endY;
    }

    private void checkPoints(int added) throws FontFormatException {
        if (outline.pointCount() + added > MAX_POINTS) {
            throw error("glyph has more than " + MAX_POINTS + " points");
        }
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

    private void push(double value) throws FontFormatException {
        if (count == MAX_OPERANDS) {
            throw code.error(offset, "more than " + MAX_OPERANDS + " operands");
        }
        if (value < -32768 || value >= 32768) {
            throw error("result " + value + " is out of range");
        }
        stack[count++] = value;
    }

    private double pop() throws FontFormatException {
        check(count > 0);
        return stack[--count];
    }

    private int popInteger() throws FontFormatException {
        double value = pop();
        if (value != (int) value) {
            throw error("operand must be an integer, but it is " + value);
        }
        return (int) value;
    }

    private void check(boolean validCount) throws FontFormatException {
        if (!validCount) {
            throw error("invalid number of operands, there are " + count);
        }
    }

    /** Creates an error about the current operator. */
    private FontFormatException error(String message) {
        String name = operator >> 8 == 0 ? "" + operator : (operator >> 8) + " " + (operator & 0xFF);
        return code.error(offset, "operator " + name + ": " + message);
    }
}
