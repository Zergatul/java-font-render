package com.zergatul.font.ttf;

/**
 * Runs the charstring of a glyph and collects its contours. This class has everything that both versions of CFF share,
 * which are the operators for paths, hints and subroutines. An instance interprets a single glyph, so nothing carries
 * over from one to another.
 *
 * <p>Operators have to get the number of operands that the specification defines. Hints are only read as far as it
 * takes to find the end of hint masks. Data that is never reached is not checked.
 *
 * <p>Numbers are calculated with double precision instead of being rounded to 16.16 like the operands in the data, but
 * results outside the range of this format are rejected, as the specification leaves them undefined. The current point
 * has no such limit.
 */
abstract sealed class CharStringInterpreter permits CffCharStringInterpreter, Cff2CharStringInterpreter {

    static final int MAX_NESTING = 10; // limit of the specification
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
    private static final int HFLEX = 12 << 8 | 34;
    private static final int FLEX = 12 << 8 | 35;
    private static final int HFLEX1 = 12 << 8 | 36;
    private static final int FLEX1 = 12 << 8 | 37;

    private final CffSubrs globalSubrs;
    private final CffSubrs localSubrs;
    private final int maxStems;

    FontReader code; // charstring or subroutine being run
    private int offset; // start of the current operand or operator in it
    int operator;
    private final FontReader[] callers = new FontReader[MAX_NESTING];
    int depth;

    final double[] stack;
    int count;

    private int stems;
    private boolean masked;

    private final CharStringOutline.Builder outline = new CharStringOutline.Builder();
    private double x;
    private double y;

    CharStringInterpreter(FontReader charString, CffSubrs globalSubrs, CffSubrs localSubrs, int maxOperands,
                          int maxStems) {
        this.code = charString;
        this.globalSubrs = globalSubrs;
        this.localSubrs = localSubrs;
        this.stack = new double[maxOperands];
        this.maxStems = maxStems;
    }

    /** Handles the end of the data of the charstring or a subroutine. Returns true if this is the end of the glyph. */
    abstract boolean endData() throws FontFormatException;

    /** Runs an operator that only exists in one of the versions. Returns true if it is the end of the glyph. */
    abstract boolean executeOther() throws FontFormatException;

    /** Removes the width from the operands. Called before the first operator that is not a part of a calculation. */
    abstract void readWidth(boolean present);

    /** Returns the width at the end of the glyph, or NaN if this version has none. */
    abstract double width();

    /**
     * Returns the outline of the glyph.
     *
     * @throws FontFormatException if the charstring is malformed, exceeds a limit or uses an unsupported operator
     */
    final CharStringOutline run() throws FontFormatException {
        for (int step = 0; step < MAX_STEPS; step++) {
            offset = code.position();
            if (code.remaining() == 0) {
                if (endData()) {
                    return outline.build(width());
                }
                continue;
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
                case CALLSUBR -> call(localSubrs);
                case CALLGSUBR -> call(globalSubrs);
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
                default -> {
                    if (executeOther()) {
                        return outline.build(width());
                    }
                }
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

    final void returnToCaller() {
        code = callers[--depth];
    }

    private void readStems() throws FontFormatException {
        readWidth(count % 2 == 1);
        check(count % 2 == 0);
        if (masked && count > 0) {
            throw error("stem hints after the first hint mask");
        }
        stems += count / 2;
        if (stems > maxStems) {
            throw error("more than " + maxStems + " stem hints");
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

    final void push(double value) throws FontFormatException {
        if (count == stack.length) {
            throw code.error(offset, "more than " + stack.length + " operands");
        }
        checkRange(value);
        stack[count++] = value;
    }

    final void checkRange(double value) throws FontFormatException {
        if (value < -32768 || value >= 32768) {
            throw error("result " + value + " is out of range");
        }
    }

    final double pop() throws FontFormatException {
        check(count > 0);
        return stack[--count];
    }

    final int popInteger() throws FontFormatException {
        double value = pop();
        if (value != (int) value) {
            throw error("operand must be an integer, but it is " + value);
        }
        return (int) value;
    }

    final void check(boolean validCount) throws FontFormatException {
        if (!validCount) {
            throw error("invalid number of operands, there are " + count);
        }
    }

    /** Creates an error about the current operator. */
    final FontFormatException error(String message) {
        String name = operator >> 8 == 0 ? "" + operator : (operator >> 8) + " " + (operator & 0xFF);
        return code.error(offset, "operator " + name + ": " + message);
    }
}
