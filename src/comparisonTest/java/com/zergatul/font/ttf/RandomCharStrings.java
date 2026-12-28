package com.zergatul.font.ttf;

import com.zergatul.font.ttf.CffBuilder.Font;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * Generates CFF tables with valid charstrings. They use everything that fontTools can interpret, so {@code div} is the
 * only operator for calculations. Parts of the programs are moved to subroutines, regardless of where they begin or
 * end, so that these can contain any number of operands and operators and call others.
 *
 * <p>For {@code CFF2}, some operands of all operators are blended, and there are neither calculations nor widths.
 */
final class RandomCharStrings {

    private static final int MAX_NESTING = 10;
    private static final int MAX_OPERANDS = 45; // leaves room for the second operand of div and the number of a call

    /** @param nesting number of nested subroutines that it calls */
    private record Token(String text, int nesting) {}

    /** Global or local subroutines. Each one is used once. */
    private static final class Subrs {

        final String operator;
        final byte[][] data;
        final int bias;
        final List<Integer> unused = new ArrayList<>();

        Subrs(String operator, int count, Random random, boolean cff2) {
            this.operator = operator;
            data = new byte[count][];
            Arrays.fill(data, CharStrings.encode(cff2 ? "" : "return"));
            bias = count < 1240 ? 107 : count < 33900 ? 1131 : 32768;
            for (int i = 0; i < count; i++) {
                unused.add(i);
            }
            Collections.shuffle(unused, random);
        }
    }

    private final Random random;
    private List<Token> program;
    private boolean widthPending;

    private boolean cff2;
    private int regionCount; // number of deltas for each blended value

    /** How often each operator was used, and each bias and level of nesting. */
    final Map<String, Integer> usage = new TreeMap<>();

    RandomCharStrings(Random random) {
        this.random = random;
    }

    /** @param matrices supplies the matrices of the font and its dictionaries, or null for those without one */
    CffBuilder table(Supplier<Number[]> matrices) {
        boolean cid = random.nextBoolean();
        Subrs global = subrs("callgsubr");
        Subrs[] local = new Subrs[cid ? 1 + random.nextInt(4) : 1];
        Arrays.setAll(local, _ -> subrs("callsubr"));
        byte[][] glyphs = new byte[1 + random.nextInt(12)][];
        byte[] selection = new byte[1 + glyphs.length];
        for (int i = 0; i < glyphs.length; i++) {
            int font = random.nextInt(local.length);
            selection[1 + i] = (byte) font;
            writeProgram();
            moveToSubrs(global, local[font]);
            glyphs[i] = encode(program);
        }
        Font[] fonts = new Font[local.length];
        Arrays.setAll(fonts, i -> new Font()
                .value(CffBuilder.DEFAULT_WIDTH_X, random.nextInt(2000))
                .value(CffBuilder.NOMINAL_WIDTH_X, random.nextInt(-500, 2000)).subrs(local[i].data));
        CffBuilder builder = new CffBuilder(glyphs).offsetSize(3).globalSubrs(global.data);
        Number[] matrix = matrices.get();
        if (matrix != null) {
            builder.top(CffBuilder.FONT_MATRIX, matrix);
        }
        if (!cid) {
            return builder.font(fonts[0]);
        }
        for (Font font : fonts) {
            Number[] own = matrices.get();
            if (own != null) {
                font.dict(CffBuilder.FONT_MATRIX, own);
            }
        }
        return builder.cid(selection, fonts);
    }

    /** Creates a table with one to three axes, of which some regions affect the default instance. */
    Cff2Builder cff2Table() {
        cff2 = true;
        int axisCount = 1 + random.nextInt(3);
        double[][] regions = new double[1 + random.nextInt(8)][];
        Arrays.setAll(regions, _ -> randomRegion(axisCount));
        int[][] data = new int[1 + random.nextInt(4)][];
        Arrays.setAll(data, _ -> random.ints(random.nextInt(7), 0, regions.length).toArray());

        Subrs global = subrs("callgsubr");
        Subrs[] local = new Subrs[1 + random.nextInt(4)];
        Arrays.setAll(local, _ -> subrs("callsubr"));
        int[] vsindexes = random.ints(local.length, 0, data.length).toArray();
        byte[][] glyphs = new byte[1 + random.nextInt(12)][];
        int[] selection = new int[glyphs.length];
        for (int i = 0; i < glyphs.length; i++) {
            int font = random.nextInt(local.length);
            selection[i] = font;
            boolean override = random.nextInt(3) == 0;
            int vsindex = override ? random.nextInt(data.length) : vsindexes[font];
            regionCount = data[vsindex].length;
            writeProgram();
            if (override) {
                count("vsindex");
                program.addAll(0, List.of(new Token("" + vsindex, 0), new Token("vsindex", 0)));
            }
            moveToSubrs(global, local[font]);
            glyphs[i] = encode(program);
        }
        Cff2Builder.Font[] fonts = new Cff2Builder.Font[local.length];
        for (int i = 0; i < fonts.length; i++) {
            regionCount = data[vsindexes[i]].length;
            fonts[i] = new Cff2Builder.Font().subrs(local[i].data);
            if (vsindexes[i] != 0 || random.nextBoolean()) {
                fonts[i].value(Cff2Builder.VSINDEX, vsindexes[i]);
            }
            writeHintValues(fonts[i]);
        }
        Cff2Builder builder = new Cff2Builder(glyphs).offsetSize(3).headerSize(5 + random.nextInt(3))
                .globalSubrs(global.data).store(Cff2Builder.store(axisCount, regions, data));
        if (random.nextBoolean()) {
            double scale = 1.0 / random.nextInt(16, 16385);
            builder.top(CffBuilder.FONT_MATRIX, scale, 0, 0, scale, 0, 0);
        }
        return builder.fonts(fonts.length == 1 && random.nextBoolean() ? null : select(selection), fonts);
    }

    /** Most regions are on one side of an axis. Others ignore it, for one of the possible reasons. */
    private double[] randomRegion(int axisCount) {
        boolean ignored = random.nextInt(4) == 0; // for all axes, so the deltas also apply to the default instance
        double[] region = new double[3 * axisCount];
        for (int i = 0; i < region.length; i += 3) {
            double[] v = random.ints(3, 1, 16385).sorted().mapToDouble(value -> value / 16384.0).toArray();
            double[] axis = switch (ignored ? 2 + random.nextInt(4) : random.nextInt(6)) {
                case 0 -> v;
                case 1 -> new double[] { -v[2], -v[1], -v[0] };
                case 2 -> new double[3];
                case 3 -> new double[] { -1, 0, 1 };
                case 4 -> new double[] { -v[0], v[1], v[2] }; // extends to both sides
                default -> new double[] { v[2], v[1], v[0] }; // in the wrong order
            };
            System.arraycopy(axis, 0, region, i, 3);
        }
        return region;
    }

    /** Appends operators for hints to a Private DICT. All of their operands together can be blended, or a part. */
    private void writeHintValues(Cff2Builder.Font font) {
        int[] operators = { 6, 7, 8, 9, 10, 11, 0x0C09, 0x0C0A, 0x0C0B, 0x0C0C, 0x0C0D, 0x0C11, 0x0C12 };
        for (int operator : operators) {
            if (random.nextInt(3) == 0) {
                continue;
            }
            boolean list = operator < 10 || operator == 0x0C0C || operator == 0x0C0D;
            boolean blendable = list ? operator != 8 && operator != 9 : operator == 10 || operator == 11;
            List<Number> operands = new ArrayList<>();
            for (int rest = list ? 2 * (1 + random.nextInt(6)) : 1; rest > 0; ) {
                int values = blendable && random.nextBoolean() ? 1 + random.nextInt(rest) : 0;
                if (values == 0) {
                    operands.add(randomValue());
                    rest--;
                    continue;
                }
                for (int i = values * (1 + regionCount); i > 0; i--) {
                    operands.add(randomValue());
                }
                operands.add(values);
                font.value(Cff2Builder.BLEND, operands.toArray(Number[]::new));
                count("blend in dictionaries");
                operands.clear();
                rest -= values;
            }
            font.value(operator, operands.toArray(Number[]::new));
        }
    }

    private Number randomValue() {
        return random.nextInt(4) == 0 ? (Number) (random.nextInt(-4000, 4000) / 8.0) : random.nextInt(-200, 800);
    }

    /** Writes {@code FDSelect} in one of its three formats. */
    private byte[] select(int[] selection) {
        int format = new int[] { 0, 3, 4 }[random.nextInt(3)];
        count("FDSelect " + format);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(format);
        if (format == 0) {
            Arrays.stream(selection).forEach(data::write);
            return data.toByteArray();
        }
        int size = format == 3 ? 2 : 4;
        writeInt(data, selection.length, size); // a range for each glyph
        for (int i = 0; i < selection.length; i++) {
            writeInt(data, i, size);
            writeInt(data, selection[i], size / 2);
        }
        writeInt(data, selection.length, size);
        return data.toByteArray();
    }

    private static void writeInt(ByteArrayOutputStream data, int value, int size) {
        for (int i = size - 1; i >= 0; i--) {
            data.write(value >> 8 * i);
        }
    }

    private Subrs subrs(String operator) {
        int kind = random.nextInt(60);
        int count = kind == 0 ? 33900 : kind < 6 ? 1240 + random.nextInt(3) : random.nextInt(60);
        return new Subrs(operator, count, random, cff2);
    }

    private void writeProgram() {
        program = new ArrayList<>();
        widthPending = !cff2 && random.nextBoolean();
        int stems = random.nextInt(3) == 0 ? 0 : random.nextInt(random.nextBoolean() ? 10 : 90);
        boolean masks = random.nextBoolean();
        int horizontal = random.nextInt(stems + 1);
        writeStems(masks ? "hstemhm" : "hstem", horizontal, false);
        writeStems(masks ? "vstemhm" : "vstem", stems - horizontal, masks && random.nextBoolean());
        if (masks) {
            writeMask(stems); // directly after the stems, whose operator can be missing
        }
        for (int contours = random.nextInt(5); contours > 0; contours--) {
            switch (random.nextInt(3)) {
                case 0 -> write("rmoveto", 2);
                case 1 -> write("hmoveto", 1);
                default -> write("vmoveto", 1);
            }
            for (int segments = random.nextInt(8); segments > 0; segments--) {
                if (masks && random.nextInt(4) == 0) {
                    writeMask(stems);
                }
                writeSegments();
            }
        }
        if (!cff2) {
            write("endchar", 0);
        }
    }

    private void writeStems(String operator, int count, boolean withoutOperator) {
        while (count > 0) {
            int part = Math.min(count, 1 + random.nextInt((MAX_OPERANDS - 1) / 2));
            count -= part;
            write(withoutOperator && count == 0 ? "" : operator, 2 * part);
        }
    }

    private void writeMask(int stems) {
        StringBuilder mask = new StringBuilder("#");
        for (int i = 0; i < (stems + 7) / 8; i++) {
            mask.append("%02x".formatted(random.nextInt(256)));
        }
        String operator = random.nextInt(4) == 0 ? "cntrmask" : "hintmask";
        write("", 0);
        count(operator);
        program.add(new Token(operator + " " + mask, 0)); // Both have to stay together.
    }

    private void writeSegments() {
        if (cff2 && random.nextInt(10) == 0) {
            count("more than 48 operands");
            write("rlineto", 2 * (25 + random.nextInt(230)));
            return;
        }
        switch (random.nextInt(14)) {
            case 0 -> write("rlineto", 2 * (1 + random.nextInt(random.nextBoolean() ? 3 : 22)));
            case 1 -> write("hlineto", 1 + random.nextInt(random.nextBoolean() ? 4 : 44));
            case 2 -> write("vlineto", 1 + random.nextInt(random.nextBoolean() ? 4 : 44));
            case 3 -> write("rrcurveto", 6 * (1 + random.nextInt(7)));
            case 4 -> write("rcurveline", 6 * (1 + random.nextInt(7)) + 2);
            case 5 -> write("rlinecurve", 2 * (1 + random.nextInt(19)) + 6);
            case 6 -> write("hhcurveto", 4 * (1 + random.nextInt(11)) + random.nextInt(2));
            case 7 -> write("vvcurveto", 4 * (1 + random.nextInt(11)) + random.nextInt(2));
            case 8 -> write("hvcurveto", 4 * (1 + random.nextInt(11)) + random.nextInt(2));
            case 9 -> write("vhcurveto", 4 * (1 + random.nextInt(11)) + random.nextInt(2));
            case 10 -> write("flex", 13);
            case 11 -> write("hflex", 7);
            case 12 -> write("hflex1", 9);
            default -> write("flex1", 11);
        }
    }

    /** Appends an operator with random operands, after the width if this is the first one. */
    private void write(String operator, int operands) {
        for (int i = widthPending ? -1 : 0; i < operands; i++) {
            // One operand is for the number of values, and another one for the number of a subroutine.
            int room = (511 - i) / (1 + regionCount);
            if (cff2 && room > 0 && random.nextInt(4) == 0) {
                int values = 1 + random.nextInt(Math.min(room, operands - i));
                for (int j = values * (1 + regionCount); j > 0; j--) {
                    writeNumber();
                }
                add(values);
                count("blend");
                program.add(new Token("blend", 0));
                i += values - 1;
                continue;
            }
            writeNumber();
        }
        widthPending = false;
        if (!operator.isEmpty()) {
            count(operator);
            program.add(new Token(operator, 0));
        }
    }

    /** Uses all encodings, even if there is a shorter one. */
    private void writeNumber() {
        switch (random.nextInt(cff2 ? 7 : 8)) {
            case 0, 1, 2 -> add(random.nextInt(-107, 108));
            case 3, 4 -> add(random.nextInt(-1131, 1132));
            case 5 -> program.add(new Token("#1c%04x".formatted(random.nextInt(-3000, 3000) & 0xFFFF), 0));
            case 6 -> program.add(new Token("#ff%08x".formatted(random.nextInt(-3000 << 16, 3000 << 16)), 0));
            default -> {
                add(random.nextInt(-3000, 3000));
                add(random.nextInt(1, 300) * (random.nextBoolean() ? 1 : -1));
                count("div");
                program.add(new Token("div", 0));
            }
        }
    }

    private void add(int number) {
        program.add(new Token("" + number, 0));
    }

    private void moveToSubrs(Subrs global, Subrs local) {
        for (int i = random.nextInt(40); i > 0; i--) {
            Subrs subrs = random.nextBoolean() ? global : local;
            // Long parts are likely to contain calls, and short ones to be anywhere in between.
            int length = random.nextInt(random.nextBoolean() ? 8 : Math.max(1, program.size())) % (program.size() + 1);
            int from = random.nextInt(program.size() - length + 1);
            List<Token> part = program.subList(from, from + length);
            int nesting = 1 + part.stream().mapToInt(Token::nesting).max().orElse(0);
            if (subrs.unused.isEmpty() || nesting > MAX_NESTING) {
                continue;
            }
            int index = subrs.unused.removeLast();
            boolean ends = !part.isEmpty() && from + length == program.size();
            List<Token> subr = new ArrayList<>(part);
            if (!cff2 && (!ends || random.nextBoolean())) { // It cannot be reached after endchar.
                subr.add(new Token("return", 0));
            }
            subrs.data[index] = encode(subr);
            part.clear();
            // Later parts can separate the number from the operator.
            program.addAll(from, List.of(
                    new Token("" + (index - subrs.bias), 0), new Token(subrs.operator, nesting)));
            count(subrs.operator);
            count("bias " + subrs.bias);
            count("nesting " + nesting);
        }
    }

    private static byte[] encode(List<Token> tokens) {
        return CharStrings.encode(String.join(" ", tokens.stream().map(Token::text).toList()));
    }

    private void count(String feature) {
        usage.merge(feature, 1, Integer::sum);
    }
}
