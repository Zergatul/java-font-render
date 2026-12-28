package com.zergatul.font.ttf;

import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * The parts of a CFF version 1 table that describe outlines. Type 2 charstrings are available as raw data and as
 * outlines, for which they are interpreted on every request. The Name and String INDEXes are skipped. Charset and
 * encoding offsets are not followed.
 *
 * <p>Everything here is in the units of the charstrings. {@link FontFace} returns outlines in font units instead, see
 * {@link CffGlyphOutline}.
 */
final class CffTable {

    static final String TAG = "CFF ";

    private static final int MAX_FONT_DICTS = 256; // FDSelect refers to them with a single byte.

    private final CffIndex charStrings;
    private final CffSubrs globalSubrs;
    private final boolean cidKeyed;
    private final CffFontDict[] fontDicts;
    private final byte[] selection; // index of the font dictionary of each glyph, only for CID-keyed fonts

    private CffTable(CffIndex charStrings, CffSubrs globalSubrs, boolean cidKeyed, CffFontDict[] fontDicts,
                     byte[] selection) {
        this.charStrings = charStrings;
        this.globalSubrs = globalSubrs;
        this.cidKeyed = cidKeyed;
        this.fontDicts = fontDicts;
        this.selection = selection;
    }

    /**
     * Reads the table of a font. The result refers to the data of the file without copying it.
     *
     * @throws FontFormatException if the font has no such table, or if it is malformed or not supported
     */
    static CffTable read(TableDirectory directory) throws FontFormatException {
        return read(directory.open(TAG), MaxpTable.readCff(directory.open(MaxpTable.TAG)));
    }

    /** Reads the table from a reader that is bounded to it, because offsets are relative to its start. */
    static CffTable read(FontReader table, MaxpTable maxp) throws FontFormatException {
        FontReader reader = table.sliceFrom(0, "table 'CFF '");
        int major = reader.readUInt8();
        if (major != 1) {
            throw reader.error(0, "unsupported major version " + major);
        }
        reader.skip(1); // Minor versions are compatible.
        int headerSize = reader.readUInt8();
        if (headerSize < 4) {
            throw reader.error(2, "invalid header size " + headerSize);
        }
        // The header's absolute offset size is independent of the size in each INDEX.
        int offsetSize = reader.readUInt8();
        if (offsetSize < 1 || offsetSize > 4) {
            throw reader.error(3, "invalid absolute offset size " + offsetSize);
        }
        reader.seek(headerSize);
        readSingle(reader, "Name INDEX");
        CffIndex topDicts = readSingle(reader, "Top DICT INDEX");
        CffIndex.read(reader, "String INDEX");
        CffSubrs globalSubrs = new CffSubrs(CffIndex.read(reader, "Global Subr INDEX"));

        CffDict topDict = CffDict.read(topDicts.get(0));
        return new Parser(table, reader.position(), topDict, globalSubrs, maxp.numGlyphs()).read();
    }

    /** OpenType does not allow font sets with several fonts. */
    private static CffIndex readSingle(FontReader reader, String name) throws FontFormatException {
        int start = reader.position();
        CffIndex index = CffIndex.read(reader, name);
        if (index.count() != 1) {
            throw reader.error(start, name + " must have exactly one entry, but it has " + index.count());
        }
        return index;
    }

    int numGlyphs() {
        return charStrings.count();
    }

    /** Tells whether glyphs can have different font dictionaries. */
    boolean isCidKeyed() {
        return cidKeyed;
    }

    /**
     * Returns an independent reader that is bounded to the Type 2 charstring of a glyph.
     *
     * @throws FontFormatException       if the location of the charstring is malformed
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    FontReader charString(int glyphId) throws FontFormatException {
        return charStrings.get(glyphId);
    }

    /**
     * Interprets the charstring of a glyph. A problem with it does not affect any others.
     *
     * @return the outline in units of the charstring. The matrix of the {@linkplain #fontDict font dictionary} is not
     *         applied.
     * @throws FontFormatException       if the charstring or a subroutine that it uses is malformed or not supported
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    CharStringOutline outline(int glyphId) throws FontFormatException {
        return CharStringInterpreter.interpret(charString(glyphId), globalSubrs, fontDict(glyphId));
    }

    CffSubrs globalSubrs() {
        return globalSubrs;
    }

    /**
     * Returns the font dictionary that applies to a glyph.
     *
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    CffFontDict fontDict(int glyphId) {
        Objects.checkIndex(glyphId, numGlyphs());
        return fontDicts[cidKeyed ? Byte.toUnsignedInt(selection[glyphId]) : 0];
    }

    /**
     * Reads what the Top DICT refers to.
     *
     * @param fixedEnd end of the structures at the start of the table. All others follow them and are found by offset.
     */
    private record Parser(
            FontReader table, int fixedEnd, CffDict topDict, CffSubrs globalSubrs, int numGlyphs) {

        CffTable read() throws FontFormatException {
            if (topDict.has(CffDict.SYNTHETIC_BASE)) {
                throw table.error("synthetic fonts are not supported");
            }
            if (topDict.has(CffDict.MULTIPLE_MASTER)) {
                throw table.error("multiple master fonts are not supported");
            }
            double type = topDict.number(CffDict.CHARSTRING_TYPE, 2);
            if (type != 2) {
                throw table.error("unsupported charstring type " + type);
            }
            CffIndex charStrings = CffIndex.read(open(topDict, CffDict.CHAR_STRINGS), "CharStrings INDEX");
            if (charStrings.count() != numGlyphs) {
                throw table.error("has " + charStrings.count() + " charstrings, but 'maxp' has "
                        + numGlyphs + " glyphs");
            }
            Optional<CffMatrix> matrix = topDict.fontMatrix();
            if (!topDict.isCidKeyed()) {
                CffFontDict fontDict = readPrivate(topDict, matrix.orElse(CffMatrix.DEFAULT));
                return new CffTable(charStrings, globalSubrs, false, new CffFontDict[] { fontDict }, null);
            }
            CffFontDict[] fontDicts = readFontDicts(matrix);
            return new CffTable(charStrings, globalSubrs, true, fontDicts, readSelection(fontDicts.length));
        }

        private CffFontDict[] readFontDicts(Optional<CffMatrix> topMatrix) throws FontFormatException {
            CffIndex index = CffIndex.read(open(topDict, CffDict.FD_ARRAY), "Font DICT INDEX");
            if (index.count() == 0 || index.count() > MAX_FONT_DICTS) {
                throw table.error("invalid number of font dictionaries " + index.count());
            }
            CffFontDict[] fontDicts = new CffFontDict[index.count()];
            for (int i = 0; i < fontDicts.length; i++) {
                CffDict dict = CffDict.read(index.get(i));
                Optional<CffMatrix> matrix = dict.fontMatrix();
                // Only matrices that are present are combined. The default value would scale the glyphs twice.
                CffMatrix combined = matrix.isPresent() && topMatrix.isPresent()
                        ? matrix.get().then(topMatrix.get())
                        : matrix.or(() -> topMatrix).orElse(CffMatrix.DEFAULT);
                if (!combined.isFinite()) {
                    throw table.error("font matrix of font dictionary " + i + " is too large");
                }
                fontDicts[i] = readPrivate(dict, combined);
            }
            return fontDicts;
        }

        private CffFontDict readPrivate(CffDict dict, CffMatrix matrix) throws FontFormatException {
            int size = dict.integer(CffDict.PRIVATE, 0, 2);
            int offset = dict.integer(CffDict.PRIVATE, 1, 2);
            if (size == 0) { // The font has only default values, and the offset has no meaning.
                return new CffFontDict(matrix, 0, 0, 0, CffSubrs.NONE);
            }
            checkOffset(offset, "Private");
            CffDict values = CffDict.read(table.slice(offset, size, "Private DICT"));
            CffSubrs localSubrs = CffSubrs.NONE;
            if (values.has(CffDict.SUBRS)) {
                // Unlike all other offsets, this one is relative to the Private DICT.
                int subrsOffset = values.integer(CffDict.SUBRS, 0, 1);
                if (subrsOffset < size) {
                    throw table.error("offset " + subrsOffset + " of local subroutines is inside the Private DICT");
                }
                localSubrs = new CffSubrs(CffIndex.read(
                        table.sliceFrom((long) offset + subrsOffset, "local subroutines"), "Local Subr INDEX"));
            }
            return new CffFontDict(matrix, values.number(CffDict.DEFAULT_WIDTH_X, 0),
                    values.number(CffDict.NOMINAL_WIDTH_X, 0), values.number(CffDict.INITIAL_RANDOM_SEED, 0),
                    localSubrs);
        }

        /** Returns the index of the font dictionary for every glyph. */
        private byte[] readSelection(int fontDictCount) throws FontFormatException {
            FontReader reader = open(topDict, CffDict.FD_SELECT);
            int format = reader.readUInt8();
            byte[] selection = switch (format) {
                case 0 -> reader.readBytes(numGlyphs);
                case 3 -> readRanges(reader);
                default -> throw reader.error(0, "unsupported format " + format);
            };
            for (int i = 0; i < numGlyphs; i++) {
                int index = Byte.toUnsignedInt(selection[i]);
                if (index >= fontDictCount) {
                    throw reader.error("glyph " + i + " uses font dictionary " + index
                            + ", but there are " + fontDictCount);
                }
            }
            return selection;
        }

        private byte[] readRanges(FontReader reader) throws FontFormatException {
            int count = reader.readUInt16();
            if (count == 0) {
                throw reader.error(1, "has no ranges");
            }
            int start = reader.readUInt16();
            if (start != 0) {
                throw reader.error(3, "first range must start at glyph 0, but it starts at " + start);
            }
            byte[] selection = new byte[numGlyphs];
            for (int i = 0; i < count; i++) {
                int index = reader.readUInt8();
                int position = reader.position();
                int end = reader.readUInt16(); // start of the next range, or the number of glyphs after the last one
                if (end <= start || end > numGlyphs) {
                    throw reader.error(position, "range " + i + " from glyph " + start + " has invalid end " + end
                            + ", there are " + numGlyphs + " glyphs");
                }
                Arrays.fill(selection, start, end, (byte) index);
                start = end;
            }
            if (start != numGlyphs) {
                throw reader.error("ranges end at glyph " + start + ", but there are " + numGlyphs + " glyphs");
            }
            return selection;
        }

        /** Returns a reader from the offset in the dictionary to the end of the table. */
        private FontReader open(CffDict dict, int operator) throws FontFormatException {
            int offset = dict.integer(operator, 0, 1);
            String name = CffDict.name(operator);
            checkOffset(offset, name);
            return table.sliceFrom(offset, name);
        }

        private void checkOffset(int offset, String name) throws FontFormatException {
            if (offset < fixedEnd || offset > table.length()) {
                throw table.error("offset " + offset + " of " + name + " is not between the end of the global "
                        + "subroutines at " + fixedEnd + " and the end of the table at " + table.length());
            }
        }
    }
}
