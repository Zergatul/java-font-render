package com.zergatul.font.ttf;

import java.lang.ref.SoftReference;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * The {@code CFF2} table at one position in the design space of the font, which is that of the default instance unless
 * {@link #instance} selects another one. Charstrings are available as raw data and as outlines, for which they are
 * interpreted on every request.
 *
 * <p>Everything here is in the units of the charstrings. {@link FontFace} returns outlines in font units instead, see
 * {@link CffGlyphOutline}.
 *
 * <p>The structure of the table is checked up front. Font dictionaries are read when a glyph first needs them, so a
 * malformed one only affects its own glyphs.
 */
final class Cff2Table implements CharStringTable {

    static final String TAG = "CFF2";

    private static final int MAX_FONT_DICTS = 0x10000; // FDSelect refers to them with two bytes.

    private final CffOffsets offsets;
    private final CffMatrix fontMatrix;
    private final CffIndex charStrings;
    private final CffSubrs globalSubrs;
    private final ItemVariationStore store; // null if the font has none
    private final CffIndex fontDicts;
    private final FdSelect selection; // null if the only font dictionary applies to all glyphs
    private final RegionScalars scalars; // the only thing that depends on the position, null without a store
    private final Cff2Table defaultInstance; // can be this one
    // Many font dictionaries can refer to the same or overlapping Private DICT bytes. Keeping every decoded
    // copy alive could require several GB even for a small font. Allow the VM to reclaim unused dictionaries.
    private final AtomicReferenceArray<SoftReference<Cff2FontDict>> parsedFontDicts;

    private Cff2Table(CffOffsets offsets, CffDict topDict, CffSubrs globalSubrs, int numGlyphs)
            throws FontFormatException {
        this.offsets = offsets;
        this.globalSubrs = globalSubrs;
        fontMatrix = readMatrix(offsets.table(), topDict);
        charStrings = CffIndex.readCff2(offsets.open(topDict, CffDict.CHAR_STRINGS), "CharStrings INDEX");
        if (charStrings.count() != numGlyphs) {
            throw offsets.table().error("has " + charStrings.count() + " charstrings, but 'maxp' has "
                    + numGlyphs + " glyphs");
        }
        store = topDict.has(CffDict.VARIATION_STORE)
                ? readStore(offsets.open(topDict, CffDict.VARIATION_STORE)) : null;
        scalars = store == null ? null : store.defaultScalars();
        defaultInstance = this;
        fontDicts = CffIndex.readCff2(offsets.open(topDict, CffDict.FD_ARRAY), "Font DICT INDEX");
        if (fontDicts.count() == 0 || fontDicts.count() > MAX_FONT_DICTS) {
            throw offsets.table().error("invalid number of font dictionaries " + fontDicts.count());
        }
        parsedFontDicts = new AtomicReferenceArray<>(fontDicts.count());
        // It is not necessary for a single font dictionary, but some fonts have it nevertheless.
        selection = fontDicts.count() > 1 || topDict.has(CffDict.FD_SELECT)
                ? FdSelect.read(offsets.open(topDict, CffDict.FD_SELECT), numGlyphs, fontDicts.count(), true) : null;
    }

    private Cff2Table(Cff2Table defaultInstance, RegionScalars scalars) {
        this.defaultInstance = defaultInstance;
        this.scalars = scalars;
        offsets = defaultInstance.offsets;
        fontMatrix = defaultInstance.fontMatrix;
        charStrings = defaultInstance.charStrings;
        globalSubrs = defaultInstance.globalSubrs;
        store = defaultInstance.store;
        fontDicts = defaultInstance.fontDicts;
        selection = defaultInstance.selection;
        parsedFontDicts = new AtomicReferenceArray<>(fontDicts.count()); // Their values can vary.
    }

    /**
     * Reads the table of a font. The result refers to the data of the file without copying it.
     *
     * @throws FontFormatException if the font has no such table, or if it is malformed or not supported
     */
    static Cff2Table read(TableDirectory directory) throws FontFormatException {
        return read(directory.open(TAG), MaxpTable.readCff(directory.open(MaxpTable.TAG)));
    }

    /** Reads the table from a reader that is bounded to it, because offsets are relative to its start. */
    static Cff2Table read(FontReader table, MaxpTable maxp) throws FontFormatException {
        FontReader reader = table.sliceFrom(0, "table 'CFF2'");
        int major = reader.readUInt8();
        if (major != 2) {
            throw reader.error(0, "unsupported major version " + major);
        }
        reader.skip(1); // Minor versions are compatible.
        int headerSize = reader.readUInt8();
        if (headerSize < 5) {
            throw reader.error(2, "invalid header size " + headerSize);
        }
        int topDictSize = reader.readUInt16();
        reader.seek(headerSize);
        CffDict topDict = CffDict.readCff2(reader.readSlice(topDictSize, "Top DICT"));
        CffSubrs globalSubrs = new CffSubrs(CffIndex.readCff2(reader, "Global Subr INDEX"));
        return new Cff2Table(new CffOffsets(table, reader.position()), topDict, globalSubrs, maxp.numGlyphs());
    }

    /** Only a scale is allowed, unlike in version 1. */
    private static CffMatrix readMatrix(FontReader table, CffDict topDict) throws FontFormatException {
        CffMatrix matrix = topDict.fontMatrix().orElse(CffMatrix.DEFAULT);
        double scale = matrix.a();
        if (scale <= 0 || matrix.d() != scale
                || matrix.b() != 0 || matrix.c() != 0 || matrix.tx() != 0 || matrix.ty() != 0) {
            throw table.error("FontMatrix must be a positive scale, but it is " + matrix);
        }
        return matrix;
    }

    private static ItemVariationStore readStore(FontReader reader) throws FontFormatException {
        int length = reader.readUInt16();
        // Larger stores do not fit into this field. Fonts with these have the maximum value, as written by fontTools.
        long available = length == 0xFFFF ? reader.remaining() : length;
        return ItemVariationStore.read(reader.readSlice(available, "item variation store"));
    }

    /**
     * Returns the same table at another position in the design space. It shares the parsed structure, but neither of
     * them affects the other. Without a variation store, nothing varies, and the position does not matter.
     *
     * @param coordinates position for the axes of the font, regardless of that of this table
     * @throws FontFormatException if the variation store is for another number of axes. The default instance can be
     *                             used nevertheless.
     */
    Cff2Table instance(NormalizedCoordinates coordinates) throws FontFormatException {
        return store == null || coordinates.isDefault()
                ? defaultInstance : new Cff2Table(defaultInstance, store.scalars(coordinates));
    }

    @Override
    public int numGlyphs() {
        return charStrings.count();
    }

    /** Returns the scale from the units of charstrings to text space, where 1 is the size of an em. */
    CffMatrix fontMatrix() {
        return fontMatrix;
    }

    /** Returns the same for every glyph of the font. */
    @Override
    public CffMatrix fontMatrix(int glyphId) {
        Objects.checkIndex(glyphId, numGlyphs());
        return fontMatrix;
    }

    CffSubrs globalSubrs() {
        return globalSubrs;
    }

    /** Returns the variation regions, which only fonts with variations have. */
    Optional<ItemVariationStore> variationStore() {
        return Optional.ofNullable(store);
    }

    /**
     * Returns an independent reader that is bounded to the charstring of a glyph. It is empty for a glyph that draws
     * nothing.
     *
     * @throws FontFormatException       if the location of the charstring is malformed
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    FontReader charString(int glyphId) throws FontFormatException {
        return charStrings.get(glyphId);
    }

    /**
     * Returns the font dictionary that applies to a glyph. All glyphs with the same dictionary share the result.
     *
     * @throws FontFormatException       if the dictionary is malformed
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    Cff2FontDict fontDict(int glyphId) throws FontFormatException {
        Objects.checkIndex(glyphId, numGlyphs());
        return cachedFontDict(selection == null ? 0 : selection.get(glyphId));
    }

    private Cff2FontDict cachedFontDict(int index) throws FontFormatException {
        SoftReference<Cff2FontDict> entry = parsedFontDicts.get(index);
        Cff2FontDict cached = entry == null ? null : entry.get();
        if (cached != null) {
            return cached;
        }
        Cff2FontDict parsed = readFontDict(index);
        SoftReference<Cff2FontDict> replacement = new SoftReference<>(parsed);
        while (true) {
            SoftReference<Cff2FontDict> previous = parsedFontDicts.compareAndExchange(index, entry, replacement);
            if (previous == entry) {
                return parsed;
            }
            // Another thread filled the slot. Share its result if it is still available.
            cached = previous.get();
            if (cached != null) {
                return cached;
            }
            entry = previous;
        }
    }

    private Cff2FontDict readFontDict(int index) throws FontFormatException {
        CffDict fontDict = CffDict.readCff2(fontDicts.get(index));
        CffDict privateDict = CffDict.readCff2Private(offsets.openPrivate(fontDict), scalars);
        if (defaultInstance != this) {
            // Only values can vary. Even a font that blends the offset of its subroutines cannot move them.
            Cff2FontDict shared = defaultInstance.cachedFontDict(index);
            return new Cff2FontDict(privateDict, shared.vsindex(), shared.localSubrs());
        }
        Optional<FontReader> subrs = offsets.openLocalSubrs(fontDict, privateDict);
        CffSubrs localSubrs = subrs.isPresent()
                ? new CffSubrs(CffIndex.readCff2(subrs.get(), "Local Subr INDEX")) : CffSubrs.NONE;
        return new Cff2FontDict(privateDict, privateDict.vsindex(), localSubrs);
    }

    /**
     * Interprets the charstring of a glyph. A problem with it does not affect any others.
     *
     * @return the outline of this instance in units of the charstring, without a width. The
     *         {@linkplain #fontMatrix() matrix} is not applied.
     * @throws FontFormatException       if the charstring, its font dictionary or a subroutine that it uses is
     *                                   malformed
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    @Override
    public CharStringOutline outline(int glyphId) throws FontFormatException {
        return Cff2CharStringInterpreter.interpret(charString(glyphId), globalSubrs, fontDict(glyphId), scalars);
    }
}
