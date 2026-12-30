package com.zergatul.font.ttf;

import com.zergatul.font.ttf.TrueTypeHints.GlyphKind;
import com.zergatul.font.ttf.TrueTypeHints.GlyphProgram;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;
import java.util.stream.IntStream;

/**
 * Counts the TrueType instructions that fonts contain. The programs are only read in the order in which they are
 * stored, so the numbers do not tell how often an instruction runs, or whether it can be reached at all.
 *
 * <p>Every face counts on its own, also if the faces of a collection share a program.
 */
final class HintCensus {

    enum ProgramKind { FPGM, PREP, GLYPH }

    /** Totals for all programs of one kind. Those without any bytes do not count. */
    static final class Programs {

        private final long[] opcodes = new long[InstructionReader.OPCODE_COUNT];
        private long count;
        private long repeated;
        private long bytes;
        private long largest;
        private long instructions;
        private long pushedValues;
        private long truncated;

        long count() {
            return count;
        }

        /** Programs whose bytes were already counted for an earlier face of the same collection. */
        long repeated() {
            return repeated;
        }

        long bytes() {
            return bytes;
        }

        long instructions() {
            return instructions;
        }

        long pushedValues() {
            return pushedValues;
        }

        /** Programs that end within the data of a push. */
        long truncated() {
            return truncated;
        }

        long opcodeCount(int opcode) {
            return opcodes[opcode];
        }
    }

    private static final int MAX_PROBLEMS = 200;

    private final Programs[] programs = new Programs[ProgramKind.values().length];
    private final int[] facesUsing = new int[InstructionReader.OPCODE_COUNT];
    private HintLimits largestLimits; // null until a font has any
    private final List<String> problems = new ArrayList<>(); // only the first ones
    private long problemCount;
    private int files;
    private int faces;
    private int trueTypeFaces;
    private int cffFaces;
    private int hintedFaces;
    private long glyphs;
    private long simplePrograms;
    private long compositePrograms;
    private long malformedGlyphs;

    HintCensus() {
        for (int i = 0; i < programs.length; i++) {
            programs[i] = new Programs();
        }
    }

    /**
     * Counts all faces of a file. Whatever is malformed becomes a {@linkplain #problems problem}, and does not affect
     * the rest.
     *
     * @param name describes the file in problems
     */
    void add(String name, byte[] data) {
        files++;
        FontFile file;
        try {
            file = new FontFile(new FontReader(data));
            ViewerFile.checkFaceCount(file);
        } catch (FontFormatException e) {
            addProblem(name, e.getMessage());
            return;
        }
        Set<Long> knownPrograms = new HashSet<>();
        for (int i = 0; i < file.faceCount(); i++) {
            String faceName = file.faceCount() == 1 ? name : name + ", face " + i;
            faces++;
            try {
                TableDirectory directory = file.directory(i);
                if (directory.isCff()) {
                    cffFaces++;
                } else {
                    new FaceScan(faceName, TrueTypeHints.open(directory), knownPrograms).run();
                }
            } catch (FontFormatException e) {
                addProblem(faceName, e.getMessage());
            }
        }
    }

    /** Remembers something that could not be counted. */
    void addProblem(String name, String message) {
        problemCount++;
        if (problems.size() < MAX_PROBLEMS) {
            problems.add(name + ": " + message);
        }
    }

    private final class FaceScan {

        private final String name;
        private final TrueTypeHints hints;
        private final Set<Long> knownPrograms; // of the file, by their offset
        private final boolean[] used = new boolean[InstructionReader.OPCODE_COUNT];
        private boolean hinted;

        private FaceScan(String name, TrueTypeHints hints, Set<Long> knownPrograms) {
            this.name = name;
            this.hints = hints;
            this.knownPrograms = knownPrograms;
        }

        private void run() {
            trueTypeFaces++;
            attempt(() -> addLimits(hints.limits()));
            attempt(() -> add(ProgramKind.FPGM, "fpgm", hints.fontProgram()));
            attempt(() -> add(ProgramKind.PREP, "prep", hints.controlValueProgram()));
            attempt(this::addGlyphs);
            for (int opcode = 0; opcode < used.length; opcode++) {
                facesUsing[opcode] += used[opcode] ? 1 : 0;
            }
            hintedFaces += hinted ? 1 : 0;
        }

        private void addGlyphs() throws FontFormatException {
            int count = hints.numGlyphs();
            glyphs += count;
            int malformed = 0;
            String firstProblem = null;
            for (int glyphId = 0; glyphId < count; glyphId++) {
                try {
                    GlyphProgram glyph = hints.glyph(glyphId);
                    if (add(ProgramKind.GLYPH, "glyph " + glyphId, glyph.program())) {
                        if (glyph.kind() == GlyphKind.COMPOSITE) {
                            compositePrograms++;
                        } else {
                            simplePrograms++;
                        }
                    }
                } catch (FontFormatException e) {
                    malformed++;
                    firstProblem = firstProblem == null ? e.getMessage() : firstProblem;
                }
            }
            if (malformed > 0) {
                malformedGlyphs += malformed;
                addProblem(name, malformed + " of " + count + " glyphs are malformed, the first one is "
                        + firstProblem);
            }
        }

        /** Returns whether there are any instructions. */
        private boolean add(ProgramKind kind, String description, Optional<HintProgram> program) {
            if (program.isEmpty() || program.get().bytes().length == 0) {
                return false;
            }
            hinted = true;
            byte[] bytes = program.get().bytes();
            Programs total = programs[kind.ordinal()];
            total.count++;
            total.repeated += knownPrograms.add(program.get().fileOffset()) ? 0 : 1;
            total.bytes += bytes.length;
            total.largest = Math.max(total.largest, bytes.length);
            InstructionReader instruction = new InstructionReader(bytes);
            while (instruction.next()) {
                total.instructions++;
                total.opcodes[instruction.opcode()]++;
                total.pushedValues += instruction.valueCount();
                used[instruction.opcode()] = true;
                if (instruction.isTruncated()) {
                    total.truncated++;
                    addProblem(name, description + " ends within the data of the push at byte " + instruction.offset());
                }
            }
            return true;
        }

        private void attempt(Step step) {
            try {
                step.run();
            } catch (FontFormatException e) {
                addProblem(name, e.getMessage());
            }
        }

        private interface Step {
            void run() throws FontFormatException;
        }
    }

    private void addLimits(HintLimits limits) {
        HintLimits before = largestLimits == null ? limits : largestLimits;
        ToIntFunction<ToIntFunction<HintLimits>> max =
                limit -> Math.max(limit.applyAsInt(before), limit.applyAsInt(limits));
        largestLimits = new HintLimits(
                max.applyAsInt(HintLimits::maxZones), max.applyAsInt(HintLimits::maxTwilightPoints),
                max.applyAsInt(HintLimits::maxStorage), max.applyAsInt(HintLimits::maxFunctionDefs),
                max.applyAsInt(HintLimits::maxInstructionDefs), max.applyAsInt(HintLimits::maxStackElements),
                max.applyAsInt(HintLimits::maxSizeOfInstructions));
    }

    Programs programs(ProgramKind kind) {
        return programs[kind.ordinal()];
    }

    /** Returns the number of faces with this opcode in any of their programs. */
    int facesUsing(int opcode) {
        return facesUsing[opcode];
    }

    /** Returns the first problems. There can be {@linkplain #problemCount() more}. */
    List<String> problems() {
        return List.copyOf(problems);
    }

    long problemCount() {
        return problemCount;
    }

    /** Returns the number of faces whose tables were found, even if some of them are malformed. */
    int readableFaces() {
        return trueTypeFaces + cffFaces;
    }

    /** Describes everything. The columns of the opcode table are separated by spaces and its numbers have no commas. */
    String report() {
        StringBuilder text = new StringBuilder();
        line(text, "Static census of TrueType instructions. Programs are read, but not executed.");
        line(text, "");
        line(text, "files   %d", files);
        line(text, "faces   %d: %d TrueType, %d of them with instructions, %d CFF, %d unreadable",
                faces, trueTypeFaces, hintedFaces, cffFaces, faces - readableFaces());
        line(text, "glyphs  %d TrueType: %d simple and %d composite ones have their own instructions, %d malformed",
                glyphs, simplePrograms, compositePrograms, malformedGlyphs);
        HintLimits limits = largestLimits;
        if (limits != null) {
            line(text, "largest limits in maxp: %d zones, %d twilight points, %d storage, %d functions, "
                            + "%d instruction definitions, %d stack, %d bytes per glyph",
                    limits.maxZones(), limits.maxTwilightPoints(), limits.maxStorage(), limits.maxFunctionDefs(),
                    limits.maxInstructionDefs(), limits.maxStackElements(), limits.maxSizeOfInstructions());
        }
        line(text, "");
        line(text, "%-22s %12s %12s %12s %12s", "", "fpgm", "prep", "glyphs", "total");
        row(text, "nonempty programs", total -> total.count);
        row(text, "shared in collections", total -> total.repeated);
        row(text, "bytes", total -> total.bytes);
        line(text, "%-22s %12d %12d %12d", "largest program",
                programs[0].largest, programs[1].largest, programs[2].largest);
        row(text, "instructions", total -> total.instructions);
        row(text, "pushed values", total -> total.pushedValues);
        row(text, "undefined opcodes", total -> IntStream.range(0, InstructionReader.OPCODE_COUNT)
                .filter(opcode -> !InstructionReader.isDefined(opcode)).mapToLong(total::opcodeCount).sum());
        row(text, "truncated programs", total -> total.truncated);
        line(text, "");
        appendOpcodes(text);
        if (problemCount > 0) {
            line(text, "");
            line(text, "%d problems%s:", problemCount,
                    problemCount > problems.size() ? ", the first " + problems.size() + " are" : "");
            problems.forEach(problem -> text.append("  ").append(problem).append('\n'));
        }
        return text.toString();
    }

    private void appendOpcodes(StringBuilder text) {
        line(text, "%-6s %-13s %12s %12s %12s %12s %8s", "opcode", "name", "fpgm", "prep", "glyphs", "total", "faces");
        IntStream.range(0, InstructionReader.OPCODE_COUNT).boxed().filter(opcode -> total(opcode) > 0)
                .sorted(Comparator.<Integer>comparingLong(this::total).reversed())
                .forEach(opcode -> line(text, "%-6s %-13s %12d %12d %12d %12d %8d",
                        String.format("%02X", opcode), InstructionReader.mnemonic(opcode), programs[0].opcodes[opcode],
                        programs[1].opcodes[opcode], programs[2].opcodes[opcode], total(opcode), facesUsing[opcode]));
        String unused = IntStream.range(0, InstructionReader.OPCODE_COUNT)
                .filter(opcode -> InstructionReader.isDefined(opcode) && total(opcode) == 0)
                .mapToObj(InstructionReader::mnemonic).reduce((left, right) -> left + " " + right).orElse("none");
        line(text, "");
        line(text, "Defined, but not found: %s", unused);
    }

    private long total(int opcode) {
        return programs[0].opcodes[opcode] + programs[1].opcodes[opcode] + programs[2].opcodes[opcode];
    }

    private void row(StringBuilder text, String label, ToLongFunction<Programs> value) {
        long fpgm = value.applyAsLong(programs[0]);
        long prep = value.applyAsLong(programs[1]);
        long glyph = value.applyAsLong(programs[2]);
        line(text, "%-22s %12d %12d %12d %12d", label, fpgm, prep, glyph, fpgm + prep + glyph);
    }

    private static void line(StringBuilder text, String format, Object... values) {
        text.append(String.format(Locale.ROOT, format, values).stripTrailing()).append('\n');
    }
}
