package com.zergatul.font.ttf;

import java.util.Arrays;

/**
 * Contours of a glyph in a {@code CFF} or {@code CFF2} table, with the lines and cubic curves of its charstring.
 *
 * <p>Coordinates and the width are unhinted and in the units of the charstring. The matrix of the font is not applied,
 * see {@link CffGlyphOutline} for that. Each moveto starts a contour, even if no segment follows it.
 */
final class CharStringOutline implements Outline {

    private static final byte MOVE = 0;
    private static final byte LINE = 1;
    private static final byte CURVE = 2;

    private final byte[] commands; // Every MOVE begins a contour.
    private final double[] coordinates; // one point for each command, or three for a curve
    private final int contourCount;
    private final double width;

    private CharStringOutline(byte[] commands, double[] coordinates, int contourCount, double width) {
        this.commands = commands;
        this.coordinates = coordinates;
        this.contourCount = contourCount;
        this.width = width;
    }

    @Override
    public int contourCount() {
        return contourCount;
    }

    /** Returns the number of points on contours and control points, as far as the charstring contains them. */
    @Override
    public int pointCount() {
        return coordinates.length / 2;
    }

    /** Returns the size of the commands and coordinates in bytes. */
    long arrayBytes() {
        return commands.length + (long) Double.BYTES * coordinates.length;
    }

    /**
     * Returns the advance width that the charstring specifies, or the default one of its font dictionary. OpenType
     * takes the advance width from {@code hmtx} instead. Charstrings of {@code CFF2} have no width, so it is NaN.
     */
    double width() {
        return width;
    }

    /**
     * Passes every contour to the sink as one closed path, in the original order and direction.
     *
     * <p>Nothing is simplified or added. A contour can have no segments, a segment can end where it starts, and the
     * line that closes a contour is only reported if the charstring draws it.
     */
    void traceTo(CubicPathSink sink) {
        int i = 0;
        boolean open = false;
        for (byte command : commands) {
            switch (command) {
                case MOVE -> {
                    if (open) {
                        sink.closePath();
                    }
                    open = true;
                    sink.moveTo(coordinates[i++], coordinates[i++]);
                }
                case LINE -> sink.lineTo(coordinates[i++], coordinates[i++]);
                default -> sink.cubicTo(coordinates[i++], coordinates[i++], coordinates[i++], coordinates[i++],
                        coordinates[i++], coordinates[i++]);
            }
        }
        if (open) {
            sink.closePath();
        }
    }

    @Override
    public void traceTo(PathSink sink) {
        traceTo((CubicPathSink) sink);
    }

    /** Collects contours. Each one ends where the next one begins. */
    static final class Builder {

        private byte[] commands = new byte[32];
        private int commandCount;
        private double[] coordinates = new double[128];
        private int coordinateCount;
        private int contourCount;

        int pointCount() {
            return coordinateCount / 2;
        }

        int contourCount() {
            return contourCount;
        }

        void moveTo(double x, double y) {
            add(MOVE);
            add(x, y);
            contourCount++;
        }

        void lineTo(double x, double y) {
            add(LINE);
            add(x, y);
        }

        void cubicTo(double control1X, double control1Y, double control2X, double control2Y, double x, double y) {
            add(CURVE);
            add(control1X, control1Y);
            add(control2X, control2Y);
            add(x, y);
        }

        CharStringOutline build(double width) {
            return new CharStringOutline(Arrays.copyOf(commands, commandCount),
                    Arrays.copyOf(coordinates, coordinateCount), contourCount, width);
        }

        private void add(byte command) {
            if (commandCount == commands.length) {
                commands = Arrays.copyOf(commands, commandCount * 2);
            }
            commands[commandCount++] = command;
        }

        private void add(double x, double y) {
            if (coordinateCount == coordinates.length) {
                coordinates = Arrays.copyOf(coordinates, coordinateCount * 2);
            }
            coordinates[coordinateCount++] = x;
            coordinates[coordinateCount++] = y;
        }
    }
}
