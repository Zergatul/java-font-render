package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Executes TrueType instructions for calculations, control flow, functions and the graphics state. Rendering does not
 * use it yet.
 *
 * <p>It behaves like version 35 of the interpreter in FreeType for monochrome glyphs ({@code FT_LOAD_TARGET_MONO}) with
 * square pixels, no transformation and the default instance of a variable font. This matters in the following cases:
 *
 * <ul>
 * <li>{@code GETINFO} only reports version 35. All other bits are 0, so there is no rotation, stretching, grayscale,
 *     ClearType or variation.
 * <li>{@code MPS} returns the pixels per em like {@code MPPEM}, and not a size in points.
 * <li>{@code GETVARIATION} is what the font defines with {@code IDEF}. The specification requires such a definition for
 *     interpreters without this instruction.
 * <li>The engine does not compensate any distance type, so {@code NROUND} does nothing.
 * <li>{@code SCANCTRL} ignores the conditions for rotated and stretched glyphs.
 * <li>{@code SANGW} and {@code AA} only remove their operand, because they are obsolete.
 * </ul>
 *
 * <p>Instructions that need points and {@code DEBUG} are not supported. They are an error when they are executed, but
 * not if they are skipped.
 *
 * <p>Too few operands and out-of-range indices are errors. Branches are checked as they are traversed, without a
 * separate validation pass over unreachable code.
 *
 * <p>An instance runs a single program. It never modifies its {@link HintState} and copies an array of it before the
 * first change, so a program that only reads does not copy anything.
 */
final class HintInterpreter {

    /**
     * Maximum amount of work for a program. Every instruction counts, whether it is executed or skipped as a part of a
     * condition or definition, including those of functions each time they are called. So do the pushed values, and the
     * elements that {@code MINDEX} moves. This limits loops of any kind.
     */
    static final int MAX_STEPS = 1 << 22;

    /** Maximum number of nested calls, which is the same as in FreeType. */
    static final int MAX_CALLS = 32;

    private static final int VERSION = 35; // of the interpreter
    private static final int MAX_FUNCTION_NUMBER = 0xFFFF;
    private static final int MAX_LOOP = 0xFFFF; // Larger numbers count as this one, as in FreeType.
    private static final int MAX_DELTA_SHIFT = 6;
    private static final int SELECTOR_COUNT = 3; // of INSTCTRL
    private static final int INITIAL_STACK = 64;

    private static final int SVTCA = 0x00;
    private static final int SPVTCA = 0x02;
    private static final int SFVTCA = 0x04;
    private static final int SPVFS = 0x0A;
    private static final int SFVFS = 0x0B;
    private static final int GPV = 0x0C;
    private static final int GFV = 0x0D;
    private static final int SFVTPV = 0x0E;
    private static final int SRP0 = 0x10;
    private static final int SRP1 = 0x11;
    private static final int SRP2 = 0x12;
    private static final int SZP0 = 0x13;
    private static final int SZP1 = 0x14;
    private static final int SZP2 = 0x15;
    private static final int SZPS = 0x16;
    private static final int SLOOP = 0x17;
    private static final int RTG = 0x18;
    private static final int RTHG = 0x19;
    private static final int SMD = 0x1A;
    private static final int ELSE = 0x1B;
    private static final int JMPR = 0x1C;
    private static final int SCVTCI = 0x1D;
    private static final int SSWCI = 0x1E;
    private static final int SSW = 0x1F;
    private static final int DUP = 0x20;
    private static final int POP = 0x21;
    private static final int CLEAR = 0x22;
    private static final int SWAP = 0x23;
    private static final int DEPTH = 0x24;
    private static final int CINDEX = 0x25;
    private static final int MINDEX = 0x26;
    private static final int LOOPCALL = 0x2A;
    private static final int CALL = 0x2B;
    private static final int FDEF = 0x2C;
    private static final int ENDF = 0x2D;
    private static final int RTDG = 0x3D;
    private static final int WS = 0x42;
    private static final int RS = 0x43;
    private static final int WCVTP = 0x44;
    private static final int RCVT = 0x45;
    private static final int MPPEM = 0x4B;
    private static final int MPS = 0x4C;
    private static final int FLIPON = 0x4D;
    private static final int FLIPOFF = 0x4E;
    private static final int LT = 0x50;
    private static final int LTEQ = 0x51;
    private static final int GT = 0x52;
    private static final int GTEQ = 0x53;
    private static final int EQ = 0x54;
    private static final int NEQ = 0x55;
    private static final int ODD = 0x56;
    private static final int EVEN = 0x57;
    private static final int IF = 0x58;
    private static final int EIF = 0x59;
    private static final int AND = 0x5A;
    private static final int OR = 0x5B;
    private static final int NOT = 0x5C;
    private static final int SDB = 0x5E;
    private static final int SDS = 0x5F;
    private static final int ADD = 0x60;
    private static final int SUB = 0x61;
    private static final int DIV = 0x62;
    private static final int MUL = 0x63;
    private static final int ABS = 0x64;
    private static final int NEG = 0x65;
    private static final int FLOOR = 0x66;
    private static final int CEILING = 0x67;
    private static final int ROUND = 0x68;
    private static final int NROUND = 0x6C;
    private static final int WCVTF = 0x70;
    private static final int DELTAC1 = 0x73;
    private static final int DELTAC2 = 0x74;
    private static final int DELTAC3 = 0x75;
    private static final int SROUND = 0x76;
    private static final int S45ROUND = 0x77;
    private static final int JROT = 0x78;
    private static final int JROF = 0x79;
    private static final int ROFF = 0x7A;
    private static final int RUTG = 0x7C;
    private static final int RDTG = 0x7D;
    private static final int SANGW = 0x7E;
    private static final int AA = 0x7F;
    private static final int SCANCTRL = 0x85;
    private static final int GETINFO = 0x88;
    private static final int IDEF = 0x89;
    private static final int ROLL = 0x8A;
    private static final int MAX = 0x8B;
    private static final int MIN = 0x8C;
    private static final int SCANTYPE = 0x8D;
    private static final int INSTCTRL = 0x8E;
    private static final int GETVARIATION = 0x91;

    enum Kind {
        FPGM("fpgm"), PREP("prep"), GLYPH("glyph program");

        private final String description;

        Kind(String description) {
            this.description = description;
        }
    }

    /**
     * Outcome of a program that reached its end.
     *
     * @param stack elements that are left, starting with the lowest one. They are not passed on to other programs.
     * @param steps amount of work, see {@link #MAX_STEPS}
     */
    record Result(HintState state, int[] stack, int steps) {}

    /** A function or an instruction of the font that is being executed, or the program itself if there is no caller. */
    private static final class Frame {

        private final Frame caller;
        private final HintFunction function;
        private final InstructionReader code;
        private int remainingCalls; // including the current one

        private Frame(Frame caller, HintFunction function, int calls) {
            this.caller = caller;
            this.function = function;
            this.code = new InstructionReader(function.program().bytes());
            this.remainingCalls = calls;
            code.seek(function.start());
        }
    }

    private final Kind kind;
    private final HintState state;

    private Frame frame;
    private int depth; // number of callers

    private int[] stack = new int[INITIAL_STACK]; // grows up to the limit
    private int count;
    private int steps;

    private HintFunction[] functions;
    private int functionCount;
    private HintFunction[] instructions;
    private int instructionCount;
    private int[] storage;
    private int[] controlValues;
    private final HintGraphics graphics; // unlike the arrays never shared with the state

    private HintInterpreter(Kind kind, HintProgram program, HintState state) {
        this.kind = kind;
        this.state = state;
        this.functions = state.functions;
        this.functionCount = state.functionCount;
        this.instructions = state.instructions;
        this.instructionCount = state.instructionCount;
        this.storage = state.storage;
        this.controlValues = state.controlValues;
        this.graphics = kind == Kind.GLYPH ? state.graphics.forGlyph() : new HintGraphics();
        this.frame = new Frame(null, new HintFunction(kind, program, 0, program.bytes().length), 1);
    }

    /**
     * Runs a program with an empty stack. {@code fpgm} and {@code prep} start with the default graphics state, and a
     * glyph with {@link HintGraphics#forGlyph()}.
     *
     * @throws FontFormatException if the program is malformed, exceeds a limit or executes an unsupported instruction.
     *                             The state is still the same then.
     */
    static Result run(Kind kind, HintProgram program, HintState state) throws FontFormatException {
        return new HintInterpreter(kind, program, state).run();
    }

    private Result run() throws FontFormatException {
        while (next()) { // Only the end of the program itself has no next instruction, because functions have ENDF.
            execute();
        }
        HintState result = new HintState(state.limits, functions, functionCount, instructions, instructionCount,
                storage, controlValues, graphics, state.scale, state.pixelsPerEm);
        return new Result(result, Arrays.copyOf(stack, count), steps);
    }

    /** Reads the next instruction, whether it will be executed or skipped. */
    private boolean next() throws FontFormatException {
        InstructionReader code = frame.code;
        if (!code.next()) {
            return false;
        }
        use(1 + code.valueCount());
        if (code.isTruncated()) {
            throw error("the program ends within its data");
        }
        // Only possible after a jump into the data of a push, since the definition was read in order.
        if (code.offset() < frame.function.end() && code.endOffset() > frame.function.end()) {
            throw error("the function ends within its data");
        }
        return true;
    }

    private void use(int work) throws FontFormatException {
        steps += work;
        if (steps > MAX_STEPS) {
            throw error("the program needs more than " + MAX_STEPS + " steps");
        }
    }

    private void execute() throws FontFormatException {
        InstructionReader code = frame.code;
        if (code.isPush()) {
            reserve(code.valueCount());
            for (int i = 0; i < code.valueCount(); i++) {
                stack[count++] = code.value(i);
            }
            return;
        }
        switch (code.opcode()) {
            case DUP -> copyElement(1);
            case POP -> pop();
            case CLEAR -> count = 0;
            case SWAP -> moveElement(2);
            case DEPTH -> push(count);
            case CINDEX -> copyElement(pop());
            case MINDEX -> moveElement(pop());
            case ROLL -> moveElement(3);

            case LT, LTEQ, GT, GTEQ, EQ, NEQ, AND, OR, ADD, SUB, DIV, MUL, MAX, MIN -> {
                int second = pop();
                int first = pop();
                push(calculate(code.opcode(), first, second));
            }
            case NOT -> push(pop() == 0 ? 1 : 0);
            case ABS -> push(Math.abs(pop()));
            case NEG -> push(-pop());
            case FLOOR -> push(F26Dot6.floor(pop()));
            case CEILING -> push(F26Dot6.ceiling(pop()));

            case RS -> push(storage[index("storage", storage)]);
            case WS -> {
                int value = pop();
                int index = index("storage", storage);
                if (storage == state.storage) {
                    storage = storage.clone();
                }
                storage[index] = value;
            }
            case RCVT -> push(controlValues[controlValueIndex()]);
            case WCVTP -> writeControlValue(pop());
            case WCVTF -> writeControlValue(F26Dot6.scale(pop(), state.scale));
            case DELTAC1 -> adjustControlValues(0);
            case DELTAC2 -> adjustControlValues(16);
            case DELTAC3 -> adjustControlValues(32);

            case SVTCA, SVTCA + 1 -> {
                setProjection(axis());
                graphics.freedom = axis();
            }
            case SPVTCA, SPVTCA + 1 -> setProjection(axis());
            case SFVTCA, SFVTCA + 1 -> graphics.freedom = axis();
            case SPVFS -> setProjection(popVector(graphics.projection));
            case SFVFS -> graphics.freedom = popVector(graphics.freedom);
            case SFVTPV -> graphics.freedom = graphics.projection;
            case GPV -> pushVector(graphics.projection);
            case GFV -> pushVector(graphics.freedom);

            // As in FreeType, only the lowest 16 bits of point numbers and the delta base count.
            case SRP0 -> graphics.rp0 = pop() & 0xFFFF;
            case SRP1 -> graphics.rp1 = pop() & 0xFFFF;
            case SRP2 -> graphics.rp2 = pop() & 0xFFFF;
            case SZP0 -> graphics.zp0 = popZone();
            case SZP1 -> graphics.zp1 = popZone();
            case SZP2 -> graphics.zp2 = popZone();
            case SZPS -> {
                int zone = popZone();
                graphics.zp0 = zone;
                graphics.zp1 = zone;
                graphics.zp2 = zone;
            }
            case SLOOP -> {
                int loop = pop();
                if (loop < 0) {
                    throw error("the loop count " + loop + " is negative");
                }
                graphics.loop = Math.min(loop, MAX_LOOP);
            }
            case SMD -> graphics.minimumDistance = pop();
            case SCVTCI -> graphics.controlValueCutIn = pop();
            case SSWCI -> graphics.singleWidthCutIn = pop();
            case SSW -> {
                checkSize();
                graphics.singleWidth = F26Dot6.scale(pop(), state.scale);
            }
            case FLIPON -> graphics.autoFlip = true;
            case FLIPOFF -> graphics.autoFlip = false;
            case SDB -> graphics.deltaBase = pop() & 0xFFFF;
            case SDS -> {
                int shift = pop();
                if (shift < 0 || shift > MAX_DELTA_SHIFT) {
                    throw error("the delta shift " + Integer.toUnsignedString(shift) + " exceeds the limit of "
                            + MAX_DELTA_SHIFT);
                }
                graphics.deltaShift = shift;
            }

            case RTHG -> graphics.rounding = HintRounding.TO_HALF_GRID;
            case RTG -> graphics.rounding = HintRounding.TO_GRID;
            case RTDG -> graphics.rounding = HintRounding.TO_DOUBLE_GRID;
            case RDTG -> graphics.rounding = HintRounding.DOWN_TO_GRID;
            case RUTG -> graphics.rounding = HintRounding.UP_TO_GRID;
            case ROFF -> graphics.rounding = HintRounding.OFF;
            case SROUND -> graphics.rounding = HintRounding.of(pop(), false);
            case S45ROUND -> graphics.rounding = HintRounding.of(pop(), true);
            case ROUND, ROUND + 1, ROUND + 2, ROUND + 3 -> push(graphics.rounding.round(pop()));
            case NROUND, NROUND + 1, NROUND + 2, NROUND + 3 -> push(pop());
            case ODD -> push((graphics.rounding.round(pop()) & F26Dot6.ONE) != 0 ? 1 : 0);
            case EVEN -> push((graphics.rounding.round(pop()) & F26Dot6.ONE) == 0 ? 1 : 0);

            case MPPEM, MPS -> {
                checkSize();
                push(state.pixelsPerEm);
            }
            case GETINFO -> push((pop() & 1) != 0 ? VERSION : 0);
            case SCANCTRL -> setScanControl(pop());
            case SCANTYPE -> {
                int type = pop();
                if (type >= 0) { // FreeType ignores others too.
                    graphics.scanType = type & 0xFFFF;
                }
            }
            case INSTCTRL -> {
                int selector = pop();
                setInstructControl(selector, pop());
            }
            case SANGW, AA -> pop();

            case IF -> {
                if (pop() == 0) {
                    skipBranch(true);
                }
            }
            case ELSE -> skipBranch(false); // The condition was true, and its branch ends here.
            case EIF -> {}
            case JMPR -> jump(pop());
            case JROT, JROF -> {
                boolean condition = pop() != 0;
                int distance = pop();
                if (condition == (code.opcode() == JROT)) {
                    jump(distance);
                }
            }

            case FDEF -> defineFunction(pop());
            case IDEF -> defineInstruction(pop());
            case ENDF -> endFunction();
            case CALL -> call(pop(), 1);
            case LOOPCALL -> {
                int number = pop();
                call(number, pop());
            }
            default -> executeUnknown(code.opcode());
        }
    }

    private int calculate(int opcode, int first, int second) throws FontFormatException {
        return switch (opcode) {
            case LT -> first < second ? 1 : 0;
            case LTEQ -> first <= second ? 1 : 0;
            case GT -> first > second ? 1 : 0;
            case GTEQ -> first >= second ? 1 : 0;
            case EQ -> first == second ? 1 : 0;
            case NEQ -> first != second ? 1 : 0;
            case AND -> first != 0 && second != 0 ? 1 : 0;
            case OR -> first != 0 || second != 0 ? 1 : 0;
            case ADD -> first + second;
            case SUB -> first - second;
            case DIV -> {
                if (second == 0) {
                    throw error("division by zero");
                }
                yield F26Dot6.divide(first, second);
            }
            case MUL -> F26Dot6.multiply(first, second);
            case MAX -> Math.max(first, second);
            case MIN -> Math.min(first, second);
            default -> throw new AssertionError(opcode);
        };
    }

    // Stack

    private void push(int value) throws FontFormatException {
        reserve(1);
        stack[count++] = value;
    }

    private int pop() throws FontFormatException {
        if (count == 0) {
            throw error("there are too few elements on the stack");
        }
        return stack[--count];
    }

    private void reserve(int added) throws FontFormatException {
        int required = count + added;
        int limit = state.maxStackElements();
        if (required > limit) {
            throw error("the stack would have more than " + limit + " elements");
        }
        if (required > stack.length) {
            stack = Arrays.copyOf(stack, Math.min(limit, Math.max(required, 2 * stack.length)));
        }
    }

    /** Pushes a copy of an element, where 1 is the top one. */
    private void copyElement(int position) throws FontFormatException {
        checkElement(position);
        push(stack[count - position]);
    }

    /** Moves an element to the top, where 1 is the top one. */
    private void moveElement(int position) throws FontFormatException {
        checkElement(position);
        use(position - 1);
        int index = count - position;
        int value = stack[index];
        System.arraycopy(stack, index + 1, stack, index, position - 1);
        stack[count - 1] = value;
    }

    private void checkElement(int position) throws FontFormatException {
        if (position < 1 || position > count) {
            throw error("there is no element " + position + " from the top, the stack has " + count);
        }
    }

    // Storage area and control values

    private void writeControlValue(int value) throws FontFormatException {
        setControlValue(controlValueIndex(), value);
    }

    private void setControlValue(int index, int value) {
        if (controlValues == state.controlValues) {
            controlValues = controlValues.clone();
        }
        controlValues[index] = value;
    }

    private int controlValueIndex() throws FontFormatException {
        checkControlValues();
        return index("cvt", controlValues);
    }

    private void checkControlValues() throws FontFormatException {
        // A function defined in fpgm can access the CVT when called from prep or a glyph.
        if (kind == Kind.FPGM) {
            throw error("control values are unavailable in fpgm");
        }
    }

    /** Pops exceptions for certain sizes and adds those for the current one to their control values. */
    private void adjustControlValues(int offset) throws FontFormatException {
        checkControlValues();
        int pairs = pop();
        if (pairs < 0 || pairs > count / 2) {
            throw error("there are too few elements on the stack for " + Integer.toUnsignedString(pairs) + " pairs");
        }
        int size = state.pixelsPerEm - graphics.deltaBase - offset;
        if (size < 0 || size > 15) { // The specification has 4 bits. No index is checked, as in FreeType.
            count -= 2 * pairs;
            return;
        }
        for (int i = 0; i < pairs; i++) {
            int index = index("cvt", controlValues);
            int exception = pop();
            if ((exception >> 4 & 15) == size) {
                int steps = (exception & 15) - 8; // There is no 0, so the upper half starts with 1.
                int change = (steps < 0 ? steps : steps + 1) * (F26Dot6.ONE >> graphics.deltaShift);
                setControlValue(index, controlValues[index] + change);
            }
        }
    }

    /** Pops an index and checks it. */
    private int index(String name, int[] values) throws FontFormatException {
        int index = pop();
        if (index < 0 || index >= values.length) {
            throw error(name + " index " + Integer.toUnsignedString(index) + " is out of range, there are "
                    + values.length + " values");
        }
        return index;
    }

    // Graphics state

    /** Returns the axis that the lowest bit of the opcode selects. */
    private HintVector axis() {
        return (frame.code.opcode() & 1) == 0 ? HintVector.Y_AXIS : HintVector.X_AXIS;
    }

    private void setProjection(HintVector vector) {
        graphics.projection = vector;
        graphics.dual = vector;
    }

    /** Pops the coordinates of a vector. If both are 0, the previous vector remains, as in FreeType. */
    private HintVector popVector(HintVector previous) throws FontFormatException {
        int y = (short) pop();
        int x = (short) pop();
        return x == 0 && y == 0 ? previous : HintVector.normalize(x, y);
    }

    private void pushVector(HintVector vector) throws FontFormatException {
        push(vector.x());
        push(vector.y());
    }

    private int popZone() throws FontFormatException {
        int zone = pop();
        if (zone != 0 && zone != 1) {
            throw error("zone " + Integer.toUnsignedString(zone) + " does not exist");
        }
        return zone;
    }

    private void checkSize() throws FontFormatException {
        if (kind == Kind.FPGM) {
            throw error("the size is unavailable in fpgm");
        }
    }

    private void setScanControl(int value) throws FontFormatException {
        int threshold = value & 0xFF;
        if (threshold == 0 || threshold == 0xFF) {
            graphics.scanControl = threshold != 0;
            return;
        }
        checkSize();
        if ((value & 0x100) != 0 && state.pixelsPerEm <= threshold) {
            graphics.scanControl = true;
        }
        if ((value & 0x800) != 0 && state.pixelsPerEm > threshold) {
            graphics.scanControl = false;
        }
    }

    /** Only prep can set size-wide flags. A glyph may select a ClearType option, ignored in monochrome. */
    private void setInstructControl(int selector, int value) throws FontFormatException {
        if (selector < 1 || selector > SELECTOR_COUNT) {
            throw error("selector " + Integer.toUnsignedString(selector) + " does not exist");
        }
        int flag = 1 << (selector - 1);
        if (value != 0 && value != flag) {
            throw error("the value for selector " + selector + " must be 0 or " + flag + ", but it is "
                    + Integer.toUnsignedString(value));
        }
        switch (kind) {
            case FPGM -> throw error("the flags are unavailable in fpgm");
            case PREP -> graphics.instructControl = graphics.instructControl & ~flag | value;
            case GLYPH -> {
                if (selector != 3) {
                    throw error("selector " + selector + " is only available in prep");
                }
            }
        }
    }

    // Control flow

    /** Moves to the end of the branch, which is after the matching {@code EIF} or, if it counts, {@code ELSE}. */
    private void skipBranch(boolean untilElse) throws FontFormatException {
        InstructionReader code = frame.code;
        int opcode = code.opcode();
        int offset = code.offset();
        int nested = 0;
        while (code.endOffset() < frame.function.end()) {
            next();
            switch (code.opcode()) {
                case IF -> nested++;
                case ELSE -> {
                    if (nested == 0 && untilElse) {
                        return;
                    }
                }
                case EIF -> {
                    if (nested-- == 0) {
                        return;
                    }
                }
                default -> {}
            }
        }
        throw error(opcode, offset, "there is no matching EIF");
    }

    /** Jumps relative to the current instruction. The end of the program or function is a valid target. */
    private void jump(int distance) throws FontFormatException {
        HintFunction function = frame.function;
        long target = (long) frame.code.offset() + distance;
        if (target < function.start() || target > function.end()) {
            throw error("the target " + target + " of the jump is outside of the "
                    + (frame.caller == null ? "program" : "function") + ", which is from " + function.start() + " to "
                    + function.end());
        }
        frame.code.seek((int) target);
    }

    // Functions and instructions of the font

    private void defineFunction(int number) throws FontFormatException {
        checkDefinition();
        if (number < 0 || number > MAX_FUNCTION_NUMBER) {
            throw error("function number " + Integer.toUnsignedString(number) + " exceeds the limit of "
                    + MAX_FUNCTION_NUMBER);
        }
        boolean isNew = number >= functions.length || functions[number] == null; // Fonts can replace functions.
        if (isNew && functionCount == state.maxFunctions()) {
            throw error("there are more than " + functionCount + " functions");
        }
        HintFunction function = readDefinition();
        if (number >= functions.length) {
            int doubled = Math.min(2 * functions.length, MAX_FUNCTION_NUMBER + 1);
            functions = Arrays.copyOf(functions, Math.max(number + 1, doubled));
        } else if (functions == state.functions) {
            functions = functions.clone();
        }
        functions[number] = function;
        functionCount += isNew ? 1 : 0;
    }

    /** Defines an instruction. It can have an opcode of the specification, but this has no effect. */
    private void defineInstruction(int opcode) throws FontFormatException {
        checkDefinition();
        if (opcode < 0 || opcode >= InstructionReader.OPCODE_COUNT) {
            throw error("opcode " + Integer.toUnsignedString(opcode) + " does not fit into a byte");
        }
        boolean isNew = instructions[opcode] == null;
        if (isNew && instructionCount == state.limits.maxInstructionDefs()) {
            throw error("there are more than " + instructionCount + " instruction definitions");
        }
        HintFunction instruction = readDefinition();
        if (instructions == state.instructions) {
            instructions = instructions.clone();
        }
        instructions[opcode] = instruction;
        instructionCount += isNew ? 1 : 0;
    }

    private void checkDefinition() throws FontFormatException {
        if (kind == Kind.GLYPH) {
            throw error("a glyph cannot define functions or instructions");
        }
        if (frame.caller != null) {
            throw error("a function cannot define another one");
        }
    }

    /** Skips the definition that starts after the current instruction. */
    private HintFunction readDefinition() throws FontFormatException {
        InstructionReader code = frame.code;
        int opcode = code.opcode();
        int offset = code.offset();
        int start = code.endOffset();
        do {
            if (!next()) {
                throw error(opcode, offset, "there is no ENDF");
            }
            if (code.opcode() == FDEF || code.opcode() == IDEF) {
                throw error("a function cannot contain another definition");
            }
        } while (code.opcode() != ENDF);
        return new HintFunction(kind, frame.function.program(), start, code.offset());
    }

    /** Executes an instruction that the font defines. */
    private void executeUnknown(int opcode) throws FontFormatException {
        boolean isDefined = InstructionReader.isDefined(opcode);
        boolean isReplaceable = !isDefined || opcode == GETVARIATION;
        if (!isReplaceable || instructions[opcode] == null) {
            throw error(isDefined ? "the instruction is not supported" : "the opcode is not defined");
        }
        enter(instructions[opcode], 1);
    }

    /** Calls a function. It has to exist even if the number of calls is 0 or negative, which does nothing. */
    private void call(int number, int calls) throws FontFormatException {
        if (number < 0 || number >= functions.length || functions[number] == null) {
            throw error("function " + Integer.toUnsignedString(number) + " is not defined");
        }
        if (calls > 0) {
            enter(functions[number], calls);
        }
    }

    private void enter(HintFunction function, int calls) throws FontFormatException {
        if (depth == MAX_CALLS) {
            throw error("there are more than " + MAX_CALLS + " nested calls");
        }
        depth++;
        frame = new Frame(frame, function, calls);
    }

    private void endFunction() throws FontFormatException {
        if (frame.caller == null) {
            throw error("there is no function to end");
        }
        if (--frame.remainingCalls > 0) {
            frame.code.seek(frame.function.start());
        } else {
            frame = frame.caller;
            depth--;
        }
    }

    /** Creates an error about the current instruction. */
    private FontFormatException error(String message) {
        return error(frame.code.opcode(), frame.code.offset(), message);
    }

    private FontFormatException error(int opcode, int offset, String message) {
        String caller = frame.caller == null ? "" : ", called by " + kind.description;
        return new FontFormatException(frame.function.source().description + ", byte " + offset + " ("
                + InstructionReader.mnemonic(opcode) + ")" + caller + ": " + message);
    }
}
