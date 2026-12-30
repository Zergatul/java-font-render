package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Executes TrueType instructions for calculations, control flow and functions. Rendering does not use it yet.
 *
 * <p>Instructions that need points or the graphics state are not supported, including {@code ROUND}, {@code ODD} and
 * {@code EVEN}, which depend on the round state. They are an error when they are executed, but not if they are skipped.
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

    private static final int MAX_FUNCTION_NUMBER = 0xFFFF;
    private static final int INITIAL_STACK = 64;

    private static final int ELSE = 0x1B;
    private static final int JMPR = 0x1C;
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
    private static final int WS = 0x42;
    private static final int RS = 0x43;
    private static final int WCVTP = 0x44;
    private static final int RCVT = 0x45;
    private static final int LT = 0x50;
    private static final int LTEQ = 0x51;
    private static final int GT = 0x52;
    private static final int GTEQ = 0x53;
    private static final int EQ = 0x54;
    private static final int NEQ = 0x55;
    private static final int IF = 0x58;
    private static final int EIF = 0x59;
    private static final int AND = 0x5A;
    private static final int OR = 0x5B;
    private static final int NOT = 0x5C;
    private static final int ADD = 0x60;
    private static final int SUB = 0x61;
    private static final int DIV = 0x62;
    private static final int MUL = 0x63;
    private static final int ABS = 0x64;
    private static final int NEG = 0x65;
    private static final int FLOOR = 0x66;
    private static final int CEILING = 0x67;
    private static final int WCVTF = 0x70;
    private static final int JROT = 0x78;
    private static final int JROF = 0x79;
    private static final int IDEF = 0x89;
    private static final int ROLL = 0x8A;
    private static final int MAX = 0x8B;
    private static final int MIN = 0x8C;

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

    /** A function that is being executed, or the program itself if there is no caller. */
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
    private int[] storage;
    private int[] controlValues;

    private HintInterpreter(Kind kind, HintProgram program, HintState state) {
        this.kind = kind;
        this.state = state;
        this.functions = state.functions;
        this.functionCount = state.functionCount;
        this.storage = state.storage;
        this.controlValues = state.controlValues;
        this.frame = new Frame(null, new HintFunction(kind, program, 0, program.bytes().length), 1);
    }

    /**
     * Runs a program with an empty stack.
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
        HintState result = new HintState(
                state.limits, functions, functionCount, storage, controlValues, state.scale);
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

            case FDEF -> define(pop());
            case ENDF -> endFunction();
            case CALL -> call(pop(), 1);
            case LOOPCALL -> {
                int number = pop();
                call(number, pop());
            }
            default -> throw error(InstructionReader.isDefined(code.opcode())
                    ? "the instruction is not supported" : "the opcode is not defined");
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
        int index = controlValueIndex();
        if (controlValues == state.controlValues) {
            controlValues = controlValues.clone();
        }
        controlValues[index] = value;
    }

    private int controlValueIndex() throws FontFormatException {
        // A function defined in fpgm can access the CVT when called from prep or a glyph.
        if (kind == Kind.FPGM) {
            throw error("control values are unavailable in fpgm");
        }
        return index("cvt", controlValues);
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

    // Functions

    private void define(int number) throws FontFormatException {
        if (kind == Kind.GLYPH) {
            throw error("a glyph cannot define functions");
        }
        if (frame.caller != null) {
            throw error("a function cannot define another one");
        }
        if (number < 0 || number > MAX_FUNCTION_NUMBER) {
            throw error("function number " + Integer.toUnsignedString(number) + " exceeds the limit of "
                    + MAX_FUNCTION_NUMBER);
        }
        boolean isNew = number >= functions.length || functions[number] == null; // Fonts can replace functions.
        if (isNew && functionCount == state.maxFunctions()) {
            throw error("there are more than " + functionCount + " functions");
        }
        InstructionReader code = frame.code;
        int offset = code.offset();
        int start = code.endOffset();
        do {
            if (!next()) {
                throw error(FDEF, offset, "there is no ENDF");
            }
            if (code.opcode() == FDEF || code.opcode() == IDEF) {
                throw error("a function cannot contain another definition");
            }
        } while (code.opcode() != ENDF);

        if (number >= functions.length) {
            int doubled = Math.min(2 * functions.length, MAX_FUNCTION_NUMBER + 1);
            functions = Arrays.copyOf(functions, Math.max(number + 1, doubled));
        } else if (functions == state.functions) {
            functions = functions.clone();
        }
        functions[number] = new HintFunction(kind, frame.function.program(), start, code.offset());
        functionCount += isNew ? 1 : 0;
    }

    /** Calls a function. It has to exist even if the number of calls is 0 or negative, which does nothing. */
    private void call(int number, int calls) throws FontFormatException {
        if (number < 0 || number >= functions.length || functions[number] == null) {
            throw error("function " + Integer.toUnsignedString(number) + " is not defined");
        }
        if (calls <= 0) {
            return;
        }
        if (depth == MAX_CALLS) {
            throw error("there are more than " + MAX_CALLS + " nested calls");
        }
        depth++;
        frame = new Frame(frame, functions[number], calls);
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
