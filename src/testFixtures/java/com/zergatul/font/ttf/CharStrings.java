package com.zergatul.font.ttf;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/** Writes charstrings of both versions of CFF and formats the resulting outlines, both as text. */
final class CharStrings {

    private static final Map<String, String> OPERATORS = Map.ofEntries(
            Map.entry("hstem", "01"), Map.entry("vstem", "03"), Map.entry("vmoveto", "04"),
            Map.entry("rlineto", "05"), Map.entry("hlineto", "06"), Map.entry("vlineto", "07"),
            Map.entry("rrcurveto", "08"), Map.entry("callsubr", "0a"), Map.entry("return", "0b"),
            Map.entry("endchar", "0e"), Map.entry("vsindex", "0f"), Map.entry("blend", "10"),
            Map.entry("hstemhm", "12"), Map.entry("hintmask", "13"),
            Map.entry("cntrmask", "14"), Map.entry("rmoveto", "15"), Map.entry("hmoveto", "16"),
            Map.entry("vstemhm", "17"), Map.entry("rcurveline", "18"), Map.entry("rlinecurve", "19"),
            Map.entry("vvcurveto", "1a"), Map.entry("hhcurveto", "1b"), Map.entry("callgsubr", "1d"),
            Map.entry("vhcurveto", "1e"), Map.entry("hvcurveto", "1f"), Map.entry("dotsection", "0c00"),
            Map.entry("and", "0c03"), Map.entry("or", "0c04"), Map.entry("not", "0c05"), Map.entry("abs", "0c09"),
            Map.entry("add", "0c0a"), Map.entry("sub", "0c0b"), Map.entry("div", "0c0c"), Map.entry("neg", "0c0e"),
            Map.entry("eq", "0c0f"), Map.entry("drop", "0c12"), Map.entry("put", "0c14"), Map.entry("get", "0c15"),
            Map.entry("ifelse", "0c16"), Map.entry("random", "0c17"), Map.entry("mul", "0c18"),
            Map.entry("sqrt", "0c1a"), Map.entry("dup", "0c1b"), Map.entry("exch", "0c1c"),
            Map.entry("index", "0c1d"), Map.entry("roll", "0c1e"), Map.entry("hflex", "0c22"),
            Map.entry("flex", "0c23"), Map.entry("hflex1", "0c24"), Map.entry("flex1", "0c25"));

    private CharStrings() {}

    /**
     * Encodes a program whose parts are separated by spaces. Integers have the shortest form, numbers with a decimal
     * point are stored as 16.16, and {@code #} precedes raw data in hexadecimal digits, such as a hint mask.
     */
    static byte[] encode(String program) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        for (String token : program.trim().split("\\s+")) {
            if (token.isEmpty()) {
                continue;
            }
            if (token.startsWith("#")) {
                data.writeBytes(HexFormat.of().parseHex(token, 1, token.length()));
            } else if (OPERATORS.containsKey(token)) {
                data.writeBytes(HexFormat.of().parseHex(OPERATORS.get(token)));
            } else if (token.contains(".")) {
                data.write(255);
                writeBigEndian(data, Math.toIntExact(Math.round(Double.parseDouble(token) * 65536)), 4);
            } else {
                writeInteger(data, Integer.parseInt(token));
            }
        }
        return data.toByteArray();
    }

    private static void writeInteger(ByteArrayOutputStream data, int value) {
        if (value >= -107 && value <= 107) {
            data.write(value + 139);
        } else if (value >= 108 && value <= 1131) {
            writeBigEndian(data, value - 108 + (247 << 8), 2);
        } else if (value >= -1131 && value <= -108) {
            writeBigEndian(data, -value - 108 + (251 << 8), 2);
        } else if (value == (short) value) {
            data.write(28);
            writeBigEndian(data, value, 2);
        } else {
            throw new IllegalArgumentException(value + " does not fit into 16 bits");
        }
    }

    private static void writeBigEndian(ByteArrayOutputStream data, int value, int size) {
        for (int i = size - 1; i >= 0; i--) {
            data.write(value >> 8 * i);
        }
    }

    /** What a sink receives, with the letters M, L, Q, C and Z for the calls and all of their coordinates. */
    record Path(String commands, List<Double> coordinates) {

        static Path of(Outline outline) {
            StringBuilder commands = new StringBuilder();
            List<Double> coordinates = new ArrayList<>();
            outline.traceTo(new PathSink() {
                @Override
                public void moveTo(double x, double y) {
                    add('M', x, y);
                }

                @Override
                public void lineTo(double x, double y) {
                    add('L', x, y);
                }

                @Override
                public void quadTo(double controlX, double controlY, double x, double y) {
                    add('Q', controlX, controlY, x, y);
                }

                @Override
                public void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x,
                                    double y) {
                    add('C', control1X, control1Y, control2X, control2Y, x, y);
                }

                @Override
                public void closePath() {
                    add('Z');
                }

                private void add(char command, double... values) {
                    commands.append(command);
                    for (double value : values) {
                        coordinates.add(value);
                    }
                }
            });
            return new Path(commands.toString(), coordinates);
        }

        /** For example {@code M 0 0 L 10 0 Z}. Numbers are only written with decimals if they have any. */
        @Override
        public String toString() {
            StringBuilder text = new StringBuilder();
            int i = 0;
            for (char command : commands.toCharArray()) {
                text.append(text.isEmpty() ? "" : " ").append(command);
                int end = i + switch (command) {
                    case 'M', 'L' -> 2;
                    case 'Q' -> 4;
                    case 'C' -> 6;
                    default -> 0;
                };
                for (; i < end; i++) {
                    double value = coordinates.get(i);
                    text.append(' ').append(value == (long) value ? "" + (long) value : "" + value);
                }
            }
            return text.toString();
        }
    }
}
