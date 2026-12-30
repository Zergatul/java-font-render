package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Reads the hinting data of a face with TrueType outlines for diagnostics, {@link HintFont} and {@link HintedFace}.
 * Nothing is executed here, and rendering does not use this class.
 *
 * <p>It is separate from {@link FontFace}, so that opening a font never reads this data. Every method reads its own
 * table when it is called, so one that is malformed does not affect the others. An optional table that the font does
 * not have is empty, while a malformed one is an error.
 *
 * <p>The glyph locations are kept after the first glyph. Until {@link #outlines} has returned once, an instance must
 * not be used by several threads at once.
 */
final class TrueTypeHints {

    static final String CVT_TAG = "cvt ";
    static final String FPGM_TAG = "fpgm";
    static final String PREP_TAG = "prep";

    private static final int GLYPH_HEADER_SIZE = 10;
    private static final int ARG_1_AND_2_ARE_WORDS = 0x0001;
    private static final int WE_HAVE_A_SCALE = 0x0008;
    private static final int MORE_COMPONENTS = 0x0020;
    private static final int WE_HAVE_AN_X_AND_Y_SCALE = 0x0040;
    private static final int WE_HAVE_A_TWO_BY_TWO = 0x0080;
    private static final int WE_HAVE_INSTRUCTIONS = 0x0100;

    enum GlyphKind { EMPTY, SIMPLE, COMPOSITE }

    /**
     * Instructions of a glyph.
     *
     * @param program only its own instructions, never those of its components. Empty if the description has no place
     *                for them, unlike a program without any bytes.
     */
    record GlyphProgram(GlyphKind kind, Optional<HintProgram> program) {}

    /**
     * Control values in font units, for the default instance of a variable font.
     *
     * @param values          not copied, so they must not be modified
     * @param hasTrailingByte whether the table has an odd length, so that the last byte is not a part of any value
     */
    record ControlValues(short[] values, boolean hasTrailingByte) {}

    private final TableDirectory directory;
    private LocaTable loca; // null until the first glyph is requested
    private FontReader glyf;

    private TrueTypeHints(TableDirectory directory) {
        this.directory = directory;
    }

    /**
     * Prepares reading without accessing any table.
     *
     * @throws FontFormatException if the face has CFF outlines. Their hints are not TrueType instructions.
     */
    static TrueTypeHints open(TableDirectory directory) throws FontFormatException {
        if (directory.isCff()) {
            throw new FontFormatException("The font has CFF outlines, which do not use TrueType instructions");
        }
        return new TrueTypeHints(directory);
    }

    HintLimits limits() throws FontFormatException {
        return HintLimits.read(directory.open(MaxpTable.TAG));
    }

    /** Returns the size of the em square in {@code head}, which control values are relative to. */
    int unitsPerEm() throws FontFormatException {
        return HeadTable.read(directory.open(HeadTable.TAG)).unitsPerEm();
    }

    Optional<ControlValues> controlValues() throws FontFormatException {
        return controlValues(Integer.MAX_VALUE);
    }

    /** Check the interpreter's limit before allocating the array. Diagnostics may read larger tables. */
    Optional<ControlValues> controlValues(int maxValues) throws FontFormatException {
        if (directory.find(CVT_TAG).isEmpty()) {
            return Optional.empty();
        }
        FontReader table = directory.open(CVT_TAG);
        int count = table.length() / 2;
        if (count > maxValues) {
            throw new FontFormatException("cvt has " + count + " values, but at most " + maxValues + " are supported");
        }
        short[] values = new short[count];
        for (int i = 0; i < values.length; i++) {
            values[i] = (short) table.readInt16();
        }
        return Optional.of(new ControlValues(values, table.remaining() > 0));
    }

    /** Returns the font program, which defines functions. It runs once for the font. */
    Optional<HintProgram> fontProgram() throws FontFormatException {
        return program(FPGM_TAG);
    }

    /** Returns the control value program, which runs whenever the size changes. */
    Optional<HintProgram> controlValueProgram() throws FontFormatException {
        return program(PREP_TAG);
    }

    private Optional<HintProgram> program(String tag) throws FontFormatException {
        Optional<TableRecord> record = directory.find(tag);
        if (record.isEmpty()) {
            return Optional.empty();
        }
        FontReader table = directory.open(tag);
        return Optional.of(new HintProgram(record.get().offset(), table.readBytes(table.length())));
    }

    int numGlyphs() throws FontFormatException {
        return locations().numGlyphs();
    }

    /** Returns the descriptions of all glyphs, which use the same locations as {@link #glyph}. */
    GlyfTable outlines() throws FontFormatException {
        LocaTable loca = locations();
        return new GlyfTable(glyf, loca);
    }

    /**
     * Reads the instructions of a glyph. The rest of the description is only read as far as necessary to find them, so
     * they are also available for some glyphs whose outline is malformed.
     *
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    GlyphProgram glyph(int glyphId) throws FontFormatException {
        LocaTable loca = locations();
        int length = loca.length(glyphId);
        if (length == 0) {
            return new GlyphProgram(GlyphKind.EMPTY, Optional.empty());
        }
        FontReader glyph = glyf.slice(loca.offset(glyphId), length, "glyph " + glyphId);
        int contourCount = glyph.readInt16();
        glyph.skip(GLYPH_HEADER_SIZE - 2);
        boolean hasInstructions;
        if (contourCount < 0) {
            hasInstructions = skipComponents(glyph);
        } else {
            glyph.skip(2L * contourCount);
            // As in SimpleGlyph, a header without contours can stand alone.
            hasInstructions = contourCount > 0 || glyph.remaining() >= 2;
        }
        Optional<HintProgram> program = Optional.empty();
        if (hasInstructions) {
            int size = glyph.readUInt16();
            long offset = directory.find(GlyfTable.TAG).orElseThrow().offset()
                    + loca.offset(glyphId) + glyph.position();
            program = Optional.of(new HintProgram(offset, glyph.readBytes(size)));
        }
        return new GlyphProgram(contourCount < 0 ? GlyphKind.COMPOSITE : GlyphKind.SIMPLE, program);
    }

    /** Returns whether instructions follow. As in {@link CompositeGlyph}, any of the components can declare them. */
    private static boolean skipComponents(FontReader glyph) throws FontFormatException {
        boolean hasInstructions = false;
        int flags;
        do {
            int position = glyph.position();
            flags = glyph.readUInt16();
            int size = 2 + ((flags & ARG_1_AND_2_ARE_WORDS) != 0 ? 4 : 2); // glyph ID and arguments
            size += switch (flags & (WE_HAVE_A_SCALE | WE_HAVE_AN_X_AND_Y_SCALE | WE_HAVE_A_TWO_BY_TWO)) {
                case 0 -> 0;
                case WE_HAVE_A_SCALE -> 2;
                case WE_HAVE_AN_X_AND_Y_SCALE -> 4;
                case WE_HAVE_A_TWO_BY_TWO -> 8;
                default -> throw glyph.error(position, "a component has conflicting scale flags");
            };
            glyph.skip(size);
            hasInstructions |= (flags & WE_HAVE_INSTRUCTIONS) != 0;
        } while ((flags & MORE_COMPONENTS) != 0);
        return hasInstructions;
    }

    private LocaTable locations() throws FontFormatException {
        if (loca == null) {
            HeadTable head = HeadTable.read(directory.open(HeadTable.TAG));
            MaxpTable maxp = MaxpTable.read(directory.open(MaxpTable.TAG));
            glyf = directory.open(GlyfTable.TAG);
            loca = LocaTable.read(directory.open(LocaTable.TAG), head, maxp, glyf.length());
        }
        return loca;
    }
}
