package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Executes TrueType instructions for calculations, control flow, functions, the graphics state, and measuring and
 * moving points.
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
 * <li>The engine does not compensate any distance type, so {@code NROUND} does nothing, and the type in
 *     {@code MDRP} and {@code MIRP} has no effect.
 * <li>{@code SCANCTRL} ignores the conditions for rotated and stretched glyphs.
 * <li>{@code SANGW} and {@code AA} only remove their operand, because they are obsolete.
 * </ul>
 *
 * <p>As in FreeType, executing {@code DEBUG} is an error. Skipping it is allowed.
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
     * condition or definition, including those of functions each time they are called. So do the pushed values, the
     * elements that {@code MINDEX} moves, the points of instructions that use {@code SLOOP}, and all points of the
     * contours, zones or ranges that {@code IUP}, {@code SHC}, {@code SHZ}, {@code FLIPRGON} and {@code FLIPRGOFF} go
     * through. This limits loops of any kind. The programs of a composite glyph and its components share this amount.
     */
    static final int MAX_STEPS = 1 << 22;
    static final String COMPOSITE_STEP_ERROR =
            "this program and those of preceding components need more than " + MAX_STEPS + " steps";

    /** Maximum number of nested calls, which is the same as in FreeType. */
    static final int MAX_CALLS = 32;

    private static final int VERSION = 35; // of the interpreter
    private static final int MAX_FUNCTION_NUMBER = 0xFFFF;
    private static final int MAX_LOOP = 0xFFFF; // Larger numbers count as this one, as in FreeType.
    private static final int MAX_DELTA_SHIFT = 6;
    private static final int SELECTOR_COUNT = 3; // of INSTCTRL
    private static final int INITIAL_STACK = 64;
    private static final HintZone NO_POINTS = HintZone.of();

    private static final int SVTCA = 0x00;
    private static final int SPVTCA = 0x02;
    private static final int SFVTCA = 0x04;
    private static final int SPVTL = 0x06;
    private static final int SFVTL = 0x08;
    private static final int SPVFS = 0x0A;
    private static final int SFVFS = 0x0B;
    private static final int GPV = 0x0C;
    private static final int GFV = 0x0D;
    private static final int SFVTPV = 0x0E;
    private static final int ISECT = 0x0F;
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
    private static final int ALIGNPTS = 0x27;
    private static final int UTP = 0x29;
    private static final int LOOPCALL = 0x2A;
    private static final int CALL = 0x2B;
    private static final int FDEF = 0x2C;
    private static final int ENDF = 0x2D;
    private static final int MDAP = 0x2E;
    private static final int IUP = 0x30;
    private static final int SHP = 0x32;
    private static final int SHC = 0x34;
    private static final int SHZ = 0x36;
    private static final int SHPIX = 0x38;
    private static final int IP = 0x39;
    private static final int MSIRP = 0x3A;
    private static final int ALIGNRP = 0x3C;
    private static final int RTDG = 0x3D;
    private static final int MIAP = 0x3E;
    private static final int WS = 0x42;
    private static final int RS = 0x43;
    private static final int WCVTP = 0x44;
    private static final int RCVT = 0x45;
    private static final int GC = 0x46;
    private static final int SCFS = 0x48;
    private static final int MD = 0x49;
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
    private static final int DELTAP1 = 0x5D;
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
    private static final int DELTAP2 = 0x71;
    private static final int DELTAP3 = 0x72;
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
    private static final int FLIPPT = 0x80;
    private static final int FLIPRGON = 0x81;
    private static final int FLIPRGOFF = 0x82;
    private static final int SCANCTRL = 0x85;
    private static final int SDPVTL = 0x86;
    private static final int GETINFO = 0x88;
    private static final int IDEF = 0x89;
    private static final int ROLL = 0x8A;
    private static final int MAX = 0x8B;
    private static final int MIN = 0x8C;
    private static final int SCANTYPE = 0x8D;
    private static final int INSTCTRL = 0x8E;
    private static final int GETVARIATION = 0x91;
    private static final int MDRP = 0xC0;
    private static final int MIRP = 0xE0;

    // Flags in the opcodes of MDRP and MIRP. The two lowest bits are the distance type.
    private static final int VARIANTS = 0x1F;
    private static final int ROUNDS = 0x04; // For MIRP, this also enables the cut-in.
    private static final int KEEPS_MINIMUM_DISTANCE = 0x08;
    private static final int SETS_REFERENCE = 0x10;

    /** ISECT treats angles with an absolute cotangent of 19 or more as nearly parallel (within about 3 degrees). */
    private static final int MAX_COTANGENT = 19;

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
     * @param state  including the points of the twilight zone, see {@link HintState#twilight}
     * @param points those of the glyph, which are empty for other programs
     * @param stack  elements that are left, starting with the lowest one. They are not passed on to other programs.
     * @param steps  amount of work, see {@link #MAX_STEPS}. This includes the steps that the program started with.
     */
    record Result(HintState state, HintZone points, int[] stack, int steps) {}

    /**
     * How far {@code SHP}, {@code SHC} and {@code SHZ} move points.
     *
     * @param reference number of the reference point if it is in the zone of these points, or else -1
     */
    private record Shift(int x, int y, int reference) {}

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
    private final int previousSteps;
    private int steps; // including the previous ones

    private HintFunction[] functions;
    private int functionCount;
    private HintFunction[] instructions;
    private int instructionCount;
    private int[] storage;
    private int[] controlValues;
    private HintZone twilight;
    private final HintZone points; // of the glyph, never shared with the caller
    private final HintGraphics graphics; // unlike the arrays never shared with the state
    private HintMovement movement = HintMovement.of(HintVector.X_AXIS, HintVector.X_AXIS); // for the latest vectors

    private HintInterpreter(Kind kind, HintProgram program, HintState state, HintZone points, int previousSteps) {
        this.kind = kind;
        this.state = state;
        this.functions = state.functions;
        this.functionCount = state.functionCount;
        this.instructions = state.instructions;
        this.instructionCount = state.instructionCount;
        this.storage = state.storage;
        this.controlValues = state.controlValues;
        int twilightCount = kind == Kind.FPGM ? 0 : state.maxTwilightPoints(points.count());
        // There can also be fewer points than for a preceding component.
        this.twilight = twilightCount == state.twilight.count() ? state.twilight : state.twilight.copy(twilightCount);
        this.previousSteps = previousSteps;
        this.steps = previousSteps;
        this.points = points.copy();
        this.graphics = kind == Kind.GLYPH ? state.graphics.forGlyph() : new HintGraphics();
        this.frame = new Frame(null, new HintFunction(kind, program, 0, program.bytes().length), 1);
    }

    /**
     * Runs a program with an empty stack and without a glyph. {@code fpgm} and {@code prep} start with the default
     * graphics state, and a glyph with {@link HintGraphics#forGlyph()}.
     *
     * @throws FontFormatException if the program is malformed, exceeds a limit or executes an unsupported instruction.
     *                             The state is still the same then.
     */
    static Result run(Kind kind, HintProgram program, HintState state) throws FontFormatException {
        return new HintInterpreter(kind, program, state, NO_POINTS, 0).run();
    }

    /**
     * Runs the program of a glyph like {@link #run}, but with its points. They are copied, so the same ones can be used
     * again. The twilight zone of every glyph starts as {@code prep} has left it.
     *
     * @param points all points that the program can refer to, see {@link HintZone#glyph} for those of a font
     */
    static Result runGlyph(HintProgram program, HintState state, HintZone points) throws FontFormatException {
        return runGlyph(program, state, points, 0, new HintWork());
    }

    /**
     * Runs one of several programs for the same composite glyph.
     *
     * @param state         see {@link HintState#withChangesOf}
     * @param previousSteps work of the preceding programs, which counts towards {@link #MAX_STEPS}
     * @param work          receives the steps of this program alone, even if it fails
     */
    static Result runGlyph(HintProgram program, HintState state, HintZone points, int previousSteps, HintWork work)
            throws FontFormatException {
        HintInterpreter interpreter = new HintInterpreter(Kind.GLYPH, program, state, points, previousSteps);
        try {
            return interpreter.run();
        } finally {
            work.add(interpreter.steps - previousSteps);
        }
    }

    private Result run() throws FontFormatException {
        while (next()) { // Only the end of the program itself has no next instruction, because functions have ENDF.
            execute();
        }
        HintState result = new HintState(state.limits, functions, functionCount, instructions, instructionCount,
                storage, controlValues, twilight, state.twilightLimit(), graphics, state.scale, state.pixelsPerEm);
        return new Result(result, points, Arrays.copyOf(stack, count), steps);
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
            throw error(previousSteps == 0 ? "the program needs more than " + MAX_STEPS + " steps"
                    : COMPOSITE_STEP_ERROR);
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
            case SPVTL, SPVTL + 1 -> setProjection(popLine());
            case SFVTL, SFVTL + 1 -> graphics.freedom = popLine();
            case SDPVTL, SDPVTL + 1 -> setDualProjection();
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

            case GC, GC + 1 -> push(readCoordinate(code.opcode() == GC + 1));
            case SCFS -> writeCoordinate();
            case MD, MD + 1 -> push(measureDistance(code.opcode() == MD + 1));
            case MDAP, MDAP + 1 -> movePoint(code.opcode() == MDAP + 1);
            case MIAP, MIAP + 1 -> movePointToControlValue(code.opcode() == MIAP + 1);
            case MSIRP, MSIRP + 1 -> movePointFromReference(code.opcode() == MSIRP + 1);
            case SHP, SHP + 1 -> shiftPointsByReference();
            case SHC, SHC + 1 -> shiftContour();
            case SHZ, SHZ + 1 -> shiftZone();
            case SHPIX -> shiftPoints();
            case DELTAP1 -> adjustPoints(0);
            case DELTAP2 -> adjustPoints(16);
            case DELTAP3 -> adjustPoints(32);
            case ALIGNRP -> alignPoints();
            case ALIGNPTS -> alignPair();
            case ISECT -> movePointToIntersection();
            case IP -> interpolatePoints();
            case IUP, IUP + 1 -> interpolateUntouchedPoints(code.opcode() == IUP + 1);
            case UTP -> untouch();
            case FLIPPT -> flipPoints();
            case FLIPRGON -> setOnCurve(true);
            case FLIPRGOFF -> setOnCurve(false);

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
                    graphics.scanModeSet = true;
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
            default -> {
                switch (code.opcode() & ~VARIANTS) {
                    case MDRP -> movePointByOriginalDistance();
                    case MIRP -> movePointByControlValue();
                    default -> executeUnknown(code.opcode());
                }
            }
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
        for (int i = popExceptions(offset); i > 0; i--) {
            int index = index("cvt", controlValues);
            int change = popException(offset);
            if (change != 0) {
                setControlValue(index, controlValues[index] + change);
            }
        }
    }

    /**
     * Pops the number of exceptions and returns it. If none of them can apply to the current size, this also removes
     * them and returns 0. Then their indices are not checked, as in FreeType.
     */
    private int popExceptions(int offset) throws FontFormatException {
        int pairs = pop();
        if (pairs < 0 || pairs > count / 2) {
            throw error("there are too few elements on the stack for " + Integer.toUnsignedString(pairs) + " pairs");
        }
        int size = state.pixelsPerEm - graphics.deltaBase - offset;
        if (size < 0 || size > 15) { // The specification has 4 bits.
            count -= 2 * pairs;
            return 0;
        }
        return pairs;
    }

    /** Pops an exception and returns its change, or 0 if it is for another size. */
    private int popException(int offset) throws FontFormatException {
        int exception = pop();
        if ((exception >> 4 & 15) != state.pixelsPerEm - graphics.deltaBase - offset) {
            return 0;
        }
        int steps = (exception & 15) - 8; // There is no 0, so the upper half starts with 1.
        return (steps < 0 ? steps : steps + 1) * (F26Dot6.ONE >> graphics.deltaShift);
    }

    /** Pops an index and checks it. */
    private int index(String name, int[] values) throws FontFormatException {
        return checkIndex(name, values, pop());
    }

    private int checkIndex(String name, int[] values, int index) throws FontFormatException {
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

    /** Pops two points and returns the vector between their current positions. */
    private HintVector popLine() throws FontFormatException {
        int end = popPoint();
        int start = popPoint();
        HintZone endZone = checkPoint(graphics.zp2, end);
        HintZone startZone = checkPoint(graphics.zp1, start);
        return line(startZone.currentX[start] - endZone.currentX[end],
                startZone.currentY[start] - endZone.currentY[end], isPerpendicular());
    }

    /** Pops two points and sets the vectors for their current and their original positions. */
    private void setDualProjection() throws FontFormatException {
        int end = popPoint();
        int start = popPoint();
        HintZone endZone = checkPoint(graphics.zp2, end);
        HintZone startZone = checkPoint(graphics.zp1, start);
        int x = startZone.originalX[start] - endZone.originalX[end];
        int y = startZone.originalY[start] - endZone.originalY[end];
        graphics.dual = line(x, y, isPerpendicular());
        // As in FreeType, points with the same original position also disable the rotation of the current vector.
        graphics.projection = line(startZone.currentX[start] - endZone.currentX[end],
                startZone.currentY[start] - endZone.currentY[end], isPerpendicular() && (x != 0 || y != 0));
    }

    private boolean isPerpendicular() {
        return (frame.code.opcode() & 1) != 0;
    }

    /** If both points are at the same position, this is the x axis whether it should be perpendicular or not. */
    private static HintVector line(int x, int y, boolean isPerpendicular) {
        if (x == 0 && y == 0) {
            return HintVector.X_AXIS;
        }
        return isPerpendicular ? HintVector.normalize(-y, x) : HintVector.normalize(x, y); // counter-clockwise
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
            graphics.scanModeSet = true;
            return;
        }
        checkSize();
        boolean withinThreshold = state.pixelsPerEm <= threshold;
        if ((value & (withinThreshold ? 0x100 : 0x800)) != 0) {
            graphics.scanControl = withinThreshold;
            graphics.scanModeSet = true;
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

    // Points

    /** As in FreeType, only the lowest 16 bits count, except for {@code GC} and {@code IP}. */
    private int popPoint() throws FontFormatException {
        return pop() & 0xFFFF;
    }

    private void checkPoints() throws FontFormatException {
        if (kind == Kind.FPGM) {
            throw error("points are unavailable in fpgm");
        }
    }

    /** Returns the zone for reading after checking that it has the point. */
    private HintZone checkPoint(int zoneNumber, int point) throws FontFormatException {
        checkPoints();
        HintZone zone = zoneNumber == 0 ? twilight : points;
        if (point < 0 || point >= zone.count()) {
            throw error("point " + Integer.toUnsignedString(point) + " does not exist, the "
                    + (zoneNumber == 0 ? "twilight zone" : "glyph") + " has " + zone.count() + " points");
        }
        return zone;
    }

    /** Returns the zone for changing it. */
    private HintZone checkMovablePoint(int zoneNumber, int point) throws FontFormatException {
        checkPoint(zoneNumber, point);
        return movableZone(zoneNumber);
    }

    private HintZone movableZone(int zoneNumber) {
        if (zoneNumber != 0) {
            return points;
        }
        if (twilight == state.twilight) {
            twilight = twilight.copy();
        }
        return twilight;
    }

    /** Returns the current coordinate of a point along the projection vector. */
    private int project(HintZone zone, int point) {
        return graphics.projection.project(zone.currentX[point], zone.currentY[point]);
    }

    /** Returns the current distance of a point from another one along the projection vector. */
    private int measure(HintZone zone, int point, HintZone baseZone, int base) {
        return graphics.projection.project(zone.currentX[point] - baseZone.currentX[base],
                zone.currentY[point] - baseZone.currentY[base]);
    }

    /**
     * Returns the distance of two points in their original positions along the dual projection vector.
     *
     * @param isScaled false for measuring in the unscaled units of the glyph, which the twilight zone does not have
     */
    private int measureOriginal(HintZone zone, int point, HintZone baseZone, int base, boolean isScaled) {
        return isScaled
                ? graphics.dual.project(zone.originalX[point] - baseZone.originalX[base],
                        zone.originalY[point] - baseZone.originalY[base])
                : graphics.dual.project(zone.unscaledX[point] - baseZone.unscaledX[base],
                        zone.unscaledY[point] - baseZone.unscaledY[base]);
    }

    /** Returns the distance of two points in their original positions in pixels, rounded as rarely as possible. */
    private int measureOriginal(int zoneNumber, int point, int baseZoneNumber, int base) throws FontFormatException {
        HintZone zone = checkPoint(zoneNumber, point);
        HintZone baseZone = checkPoint(baseZoneNumber, base);
        boolean isScaled = zoneNumber == 0 || baseZoneNumber == 0;
        int distance = measureOriginal(zone, point, baseZone, base, isScaled);
        return isScaled ? distance : F26Dot6.scale(distance, points.scale);
    }

    /** Returns how to move points along the freedom vector by a distance along the projection vector. */
    private HintMovement movement() {
        if (movement.projection() != graphics.projection || movement.freedom() != graphics.freedom) {
            movement = HintMovement.of(graphics.projection, graphics.freedom);
        }
        return movement;
    }

    private void move(HintZone zone, int point, int distance) {
        movement().move(zone, point, distance);
    }

    /** Returns how many points the instruction pops, and resets this number for the next one. */
    private int takeLoop() throws FontFormatException {
        int loop = graphics.loop;
        if (loop > count) {
            throw error("there are too few elements on the stack for " + loop + " points");
        }
        use(loop);
        graphics.loop = 1;
        return loop;
    }

    private int readCoordinate(boolean isOriginal) throws FontFormatException {
        int point = pop();
        HintZone zone = checkPoint(graphics.zp2, point);
        return isOriginal ? graphics.dual.project(zone.originalX[point], zone.originalY[point]) : project(zone, point);
    }

    private void writeCoordinate() throws FontFormatException {
        int coordinate = pop();
        int point = popPoint();
        HintZone zone = checkMovablePoint(graphics.zp2, point);
        move(zone, point, coordinate - project(zone, point));
        if (graphics.zp2 == 0) {
            zone.resetOriginal(point); // not in the specification, but in the rasterizers of FreeType and Microsoft
        }
    }

    private int measureDistance(boolean isOriginal) throws FontFormatException {
        int start = popPoint();
        int end = popPoint();
        return isOriginal
                ? measureOriginal(graphics.zp0, end, graphics.zp1, start)
                : measure(checkPoint(graphics.zp0, end), end, checkPoint(graphics.zp1, start), start);
    }

    /** Touches a point without moving it, unless it should be rounded. */
    private void movePoint(boolean isRounded) throws FontFormatException {
        int point = popPoint();
        HintZone zone = checkMovablePoint(graphics.zp0, point);
        int position = project(zone, point);
        move(zone, point, isRounded ? graphics.rounding.round(position) - position : 0);
        graphics.rp0 = point;
        graphics.rp1 = point;
    }

    private void movePointToControlValue(boolean isRounded) throws FontFormatException {
        int target = controlValues[controlValueIndex()];
        int point = popPoint();
        HintZone zone = checkMovablePoint(graphics.zp0, point);
        if (graphics.zp0 == 0) {
            // This creates the point, wherever it was before. Its original position is never rounded.
            zone.place(point, graphics.freedom.multiplyX(target), graphics.freedom.multiplyY(target));
        }
        int position = project(zone, point);
        if (isRounded) {
            // Also in the twilight zone, where only different vectors can cause a large difference
            if (Math.abs(target - position) > graphics.controlValueCutIn) {
                target = position;
            }
            target = graphics.rounding.round(target);
        }
        move(zone, point, target - position);
        graphics.rp0 = point;
        graphics.rp1 = point;
    }

    /** Moves a point to a distance from the stack, relative to the first reference point. */
    private void movePointFromReference(boolean isNextReference) throws FontFormatException {
        int distance = pop();
        int point = popPoint();
        int reference = graphics.rp0;
        HintZone zone = checkMovablePoint(graphics.zp1, point); // first, because this can replace the twilight zone
        HintZone referenceZone = checkPoint(graphics.zp0, reference);
        if (graphics.zp1 == 0) { // This creates the point, wherever it was before.
            zone.place(point, movement().moveX(referenceZone.originalX[reference], distance),
                    movement().moveY(referenceZone.originalY[reference], distance));
        }
        move(zone, point, distance - measure(zone, point, referenceZone, reference));
        updateReferences(point, isNextReference);
    }

    /** Moves a point to its original distance from the first reference point, which the opcode can modify. */
    private void movePointByOriginalDistance() throws FontFormatException {
        int point = popPoint();
        int original = measureOriginal(graphics.zp1, point, graphics.zp0, graphics.rp0);
        int width = graphics.singleWidth;
        int cutIn = graphics.singleWidthCutIn;
        // Not the absolute difference as for MIRP, because FreeType gets other results if these overflow.
        if (cutIn > 0 && original < width + cutIn && original > width - cutIn) {
            original = original >= 0 ? width : -width; // This is also what the minimum distance takes the sign from.
        }
        movePointToDistance(point, original, original);
    }

    /** Moves a point to a distance from the first reference point that is a control value. */
    private void movePointByControlValue() throws FontFormatException {
        checkControlValues();
        int index = pop();
        // Not in the specification, but -1 stands for a distance of 0 in FreeType.
        int target = index == -1 ? 0 : controlValues[checkIndex("cvt", controlValues, index)];
        int point = popPoint();
        int reference = graphics.rp0;
        HintZone zone = checkMovablePoint(graphics.zp1, point);
        HintZone referenceZone = checkPoint(graphics.zp0, reference);
        if (Math.abs(target - graphics.singleWidth) < graphics.singleWidthCutIn) {
            target = target >= 0 ? graphics.singleWidth : -graphics.singleWidth;
        }
        if (graphics.zp1 == 0) { // This creates the point, wherever it was before.
            zone.place(point, referenceZone.originalX[reference] + graphics.freedom.multiplyX(target),
                    referenceZone.originalY[reference] + graphics.freedom.multiplyY(target));
        }
        // Unlike for MDRP, FreeType measures scaled positions.
        int original = measureOriginal(zone, point, referenceZone, reference, true);
        if (graphics.autoFlip && (original ^ target) < 0) {
            target = -target;
        }
        // Distances between different zones have no cut-in. This is not in the specification either.
        if ((frame.code.opcode() & ROUNDS) != 0 && graphics.zp0 == graphics.zp1
                && Math.abs(target - original) > graphics.controlValueCutIn) {
            target = original;
        }
        movePointToDistance(point, target, original);
    }

    /**
     * Does what {@code MDRP} and {@code MIRP} have in common after choosing the distance: rounding it, applying the
     * minimum distance, moving the point and updating the reference points.
     *
     * @param original distance whose sign the minimum distance has
     */
    private void movePointToDistance(int point, int distance, int original) throws FontFormatException {
        int opcode = frame.code.opcode();
        if ((opcode & ROUNDS) != 0) {
            distance = graphics.rounding.round(distance);
        }
        if ((opcode & KEEPS_MINIMUM_DISTANCE) != 0) {
            distance = original >= 0
                    ? Math.max(distance, graphics.minimumDistance) : Math.min(distance, -graphics.minimumDistance);
        }
        HintZone zone = checkMovablePoint(graphics.zp1, point);
        HintZone referenceZone = checkPoint(graphics.zp0, graphics.rp0);
        move(zone, point, distance - measure(zone, point, referenceZone, graphics.rp0));
        updateReferences(point, (opcode & SETS_REFERENCE) != 0);
    }

    /** Remembers the points of an instruction that has moved one relative to the first reference point. */
    private void updateReferences(int point, boolean isNextReference) {
        graphics.rp1 = graphics.rp0;
        graphics.rp2 = point;
        if (isNextReference) {
            graphics.rp0 = point;
        }
    }

    /** Moves points by a distance along the freedom vector itself, wherever the projection vector points. */
    private void shiftPoints() throws FontFormatException {
        int distance = pop();
        int x = graphics.freedom.multiplyX(distance);
        int y = graphics.freedom.multiplyY(distance);
        for (int i = takeLoop(); i > 0; i--) {
            int point = popPoint();
            shift(checkMovablePoint(graphics.zp2, point), point, x, y, true);
        }
    }

    /** Moves points as far as a reference point has moved. Unlike for contours and zones, it can be one of them. */
    private void shiftPointsByReference() throws FontFormatException {
        int loop = takeLoop();
        Shift shift = measureShift(); // also if there is nothing to move
        for (int i = 0; i < loop; i++) {
            int point = popPoint();
            shift(checkMovablePoint(graphics.zp2, point), point, shift.x, shift.y, true);
        }
    }

    /** Moves all points of a contour. As in FreeType, the whole twilight zone counts as a contour with the number 0. */
    private void shiftContour() throws FontFormatException {
        checkPoints();
        int contour = pop() & 0xFFFF;
        boolean isTwilight = graphics.zp2 == 0;
        int contourCount = isTwilight ? 1 : points.contourCount();
        if (contour >= contourCount) {
            throw error("contour " + contour + " does not exist, the " + (isTwilight ? "twilight zone" : "glyph")
                    + " has " + contourCount + (contourCount == 1 ? " contour" : " contours"));
        }
        if (isTwilight) {
            shiftRange(0, twilight.count(), true);
        } else {
            shiftRange(points.contourStart(contour), points.contourStart(contour + 1), true);
        }
    }

    /**
     * Moves all points of a zone without touching them, except for phantom points. As in FreeType, this is the zone of
     * {@code zp2} like for the other instructions, and the operand only has to be a valid zone.
     */
    private void shiftZone() throws FontFormatException {
        popZone();
        shiftRange(0, graphics.zp2 == 0 ? twilight.count() : points.outlineCount(), false);
    }

    /** Applies the reference point's displacement to [start, end), skipping the reference point itself. */
    private void shiftRange(int start, int end, boolean touches) throws FontFormatException {
        Shift shift = measureShift();
        use(end - start);
        HintZone zone = movableZone(graphics.zp2);
        for (int point = start; point < end; point++) {
            if (point != shift.reference) {
                shift(zone, point, shift.x, shift.y, touches);
            }
        }
    }

    /** Measures the movement of the reference point that the lowest bit of the opcode selects. */
    private Shift measureShift() throws FontFormatException {
        boolean isFirst = (frame.code.opcode() & 1) != 0;
        int zoneNumber = isFirst ? graphics.zp0 : graphics.zp1;
        int point = isFirst ? graphics.rp1 : graphics.rp2;
        HintZone zone = checkPoint(zoneNumber, point);
        int distance = graphics.projection.project(zone.currentX[point] - zone.originalX[point],
                zone.currentY[point] - zone.originalY[point]);
        HintMovement movement = movement();
        return new Shift(F26Dot6.scale(distance, movement.shiftX()), F26Dot6.scale(distance, movement.shiftY()),
                zoneNumber == graphics.zp2 ? point : -1);
    }

    /** Touches a point in the directions of the freedom vector alone, even if it does not move. */
    private void shift(HintZone zone, int point, int x, int y, boolean touches) {
        zone.currentX[point] += x;
        zone.currentY[point] += y;
        if (touches) {
            zone.touched[point] |= (byte) freedomFlags();
        }
    }

    /** Pops exceptions for certain sizes and moves the points of those for the current one. */
    private void adjustPoints(int offset) throws FontFormatException {
        checkPoints();
        for (int i = popExceptions(offset); i > 0; i--) {
            int point = popPoint();
            checkPoint(graphics.zp0, point);
            int change = popException(offset);
            if (change != 0) {
                move(checkMovablePoint(graphics.zp0, point), point, change);
            }
        }
    }

    /** Moves points to the same coordinate as the first reference point. */
    private void alignPoints() throws FontFormatException {
        int reference = graphics.rp0;
        checkPoint(graphics.zp0, reference); // also if there is nothing to align
        for (int i = takeLoop(); i > 0; i--) {
            int point = popPoint();
            HintZone zone = checkMovablePoint(graphics.zp1, point);
            // The zone of the reference point can be the one that is now a copy.
            move(zone, point, -measure(zone, point, checkPoint(graphics.zp0, reference), reference));
        }
    }

    /** Moves each point by half the projected distance towards the other, along the freedom vector. */
    private void alignPair() throws FontFormatException {
        int second = popPoint();
        int first = popPoint();
        HintZone firstZone = checkMovablePoint(graphics.zp1, first);
        HintZone secondZone = checkMovablePoint(graphics.zp0, second); // the same copy if both are temporary points
        int distance = measure(secondZone, second, firstZone, first) / 2; // An odd distance leaves a gap of 1/64.
        move(firstZone, first, distance);
        move(secondZone, second, -distance);
    }

    /**
     * Moves a point to the intersection of two lines, wherever the projection and freedom vectors point, and touches it
     * in both directions. If the lines are almost parallel, it moves to the middle of their four points instead.
     */
    private void movePointToIntersection() throws FontFormatException {
        int endB = popPoint();
        int startB = popPoint();
        int endA = popPoint();
        int startA = popPoint();
        int point = popPoint();
        HintZone zone = checkMovablePoint(graphics.zp2, point); // first, because this can replace the twilight zone
        checkPoint(graphics.zp1, startA);
        HintZone zoneA = checkPoint(graphics.zp1, endA);
        checkPoint(graphics.zp0, startB);
        HintZone zoneB = checkPoint(graphics.zp0, endB);
        int startX = zoneA.currentX[startA];
        int startY = zoneA.currentY[startA];
        int ax = zoneA.currentX[endA] - startX;
        int ay = zoneA.currentY[endA] - startY;
        int bx = zoneB.currentX[endB] - zoneB.currentX[startB];
        int by = zoneB.currentY[endB] - zoneB.currentY[startB];
        // Round each product separately. For very short lines, both products can vanish.
        int determinant = cross(ax, ay, bx, by);
        int dot = F26Dot6.multiply(ax, bx) + F26Dot6.multiply(ay, by);
        // Math.abs(Integer.MIN_VALUE) stays negative, so overflow in dot can admit a zero determinant.
        if (MAX_COTANGENT * Math.abs(determinant) > Math.abs(dot)) {
            int position = cross(zoneB.currentX[startB] - startX, zoneB.currentY[startB] - startY, bx, by);
            zone.currentX[point] = startX + F26Dot6.multiplyDivide(position, ax, determinant);
            zone.currentY[point] = startY + F26Dot6.multiplyDivide(position, ay, determinant);
        } else {
            zone.currentX[point] = (startX + zoneA.currentX[endA] + zoneB.currentX[startB] + zoneB.currentX[endB]) / 4;
            zone.currentY[point] = (startY + zoneA.currentY[endA] + zoneB.currentY[startB] + zoneB.currentY[endB]) / 4;
        }
        zone.touched[point] |= HintZone.TOUCHED_X | HintZone.TOUCHED_Y;
    }

    /** Returns the cross product of (bx, by) and (ax, ay) in this order as a 26.6 number. */
    private static int cross(int ax, int ay, int bx, int by) {
        return F26Dot6.multiply(ax, -by) + F26Dot6.multiply(ay, bx);
    }

    /** Moves points so that they are between the other two reference points like in their original positions. */
    private void interpolatePoints() throws FontFormatException {
        int loop = takeLoop();
        int base = graphics.rp1;
        int end = graphics.rp2;
        boolean isScaled = graphics.zp0 == 0 || graphics.zp1 == 0 || graphics.zp2 == 0;
        HintZone baseZone = checkPoint(graphics.zp0, base);
        HintZone endZone = graphics.zp1 == 0 ? twilight : points;
        int originalRange = 0;
        int currentRange = 0;
        if (end < endZone.count()) { // Popular fonts have others, so FreeType accepts them even in its strict mode.
            originalRange = measureOriginal(endZone, end, baseZone, base, isScaled);
            currentRange = measure(endZone, end, baseZone, base);
        }
        for (int i = 0; i < loop; i++) {
            int point = pop();
            HintZone zone = checkMovablePoint(graphics.zp2, point);
            baseZone = checkPoint(graphics.zp0, base); // It can be the zone that is now a copy.
            int distance = measureOriginal(zone, point, baseZone, base, isScaled);
            if (originalRange != 0) {
                distance = F26Dot6.multiplyDivide(distance, currentRange, originalRange);
            } // Otherwise, FreeType does not convert an unscaled distance, although it is used as a scaled one.
            move(zone, point, distance - measure(zone, point, baseZone, base));
        }
    }

    /** Applies to the glyph, whatever the zone pointers are. Without contours, such as in prep, nothing happens. */
    private void interpolateUntouchedPoints(boolean isHorizontal) throws FontFormatException {
        use(points.outlineCount());
        HintInterpolation.run(points, isHorizontal);
    }

    private void untouch() throws FontFormatException {
        int point = popPoint();
        HintZone zone = checkMovablePoint(graphics.zp0, point);
        zone.touched[point] &= (byte) ~freedomFlags();
    }

    /** Turns points on the curve into control points and vice versa. This is always for the glyph, like {@code IUP}. */
    private void flipPoints() throws FontFormatException {
        for (int i = takeLoop(); i > 0; i--) {
            int point = popPoint();
            checkPoint(1, point);
            points.onCurve[point] = !points.onCurve[point];
        }
    }

    /** Applies to all points of the glyph from the first to the last one. In the wrong order, there are none. */
    private void setOnCurve(boolean isOnCurve) throws FontFormatException {
        int last = popPoint();
        int first = popPoint();
        checkPoint(1, last);
        checkPoint(1, first);
        if (first <= last) {
            use(last - first + 1);
            Arrays.fill(points.onCurve, first, last + 1, isOnCurve);
        }
    }

    /** Returns the directions of the freedom vector alone, even if distances cannot move points along it. */
    private int freedomFlags() {
        return (graphics.freedom.x() != 0 ? HintZone.TOUCHED_X : 0)
                | (graphics.freedom.y() != 0 ? HintZone.TOUCHED_Y : 0);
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
