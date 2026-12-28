package com.zergatul.font.ttf;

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
    private final FdSelect selection; // only for CID-keyed fonts

    private CffTable(CffIndex charStrings, CffSubrs globalSubrs, boolean cidKeyed, CffFontDict[] fontDicts,
                     FdSelect selection) {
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
        CffOffsets offsets = new CffOffsets(table, reader.position());
        return new Parser(table, offsets, topDict, globalSubrs, maxp.numGlyphs()).read();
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
        return CffCharStringInterpreter.interpret(charString(glyphId), globalSubrs, fontDict(glyphId));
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
        return fontDicts[cidKeyed ? selection.get(glyphId) : 0];
    }

    /** Reads what the Top DICT refers to. */
    private record Parser(
            FontReader table, CffOffsets offsets, CffDict topDict, CffSubrs globalSubrs, int numGlyphs) {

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
            CffIndex charStrings = CffIndex.read(offsets.open(topDict, CffDict.CHAR_STRINGS), "CharStrings INDEX");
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
            FdSelect selection = FdSelect.read(
                    offsets.open(topDict, CffDict.FD_SELECT), numGlyphs, fontDicts.length, false);
            return new CffTable(charStrings, globalSubrs, true, fontDicts, selection);
        }

        private CffFontDict[] readFontDicts(Optional<CffMatrix> topMatrix) throws FontFormatException {
            CffIndex index = CffIndex.read(offsets.open(topDict, CffDict.FD_ARRAY), "Font DICT INDEX");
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
            CffDict values = CffDict.read(offsets.openPrivate(dict));
            Optional<FontReader> subrs = offsets.openLocalSubrs(dict, values);
            CffSubrs localSubrs = subrs.isPresent()
                    ? new CffSubrs(CffIndex.read(subrs.get(), "Local Subr INDEX")) : CffSubrs.NONE;
            return new CffFontDict(matrix, values.number(CffDict.DEFAULT_WIDTH_X, 0),
                    values.number(CffDict.NOMINAL_WIDTH_X, 0), values.number(CffDict.INITIAL_RANDOM_SEED, 0),
                    localSubrs);
        }
    }
}
