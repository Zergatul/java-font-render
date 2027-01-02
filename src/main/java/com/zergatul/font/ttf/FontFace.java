package com.zergatul.font.ttf;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.ObjIntConsumer;

/**
 * A single face of a font file, such as the bold one of a family. It does not depend on a size. Create a
 * {@link ScaledFont} to use it for text.
 *
 * <p>Faces come from {@link FontFile#face} and compare by identity. The face of a variable font stands for its default
 * settings. {@link #axes()} and {@link #namedInstances()} describe the others, and {@link #instance(VariationSettings)}
 * selects them.
 *
 * <p>A face is immutable, and several threads can use it at the same time. It has the data of the whole file in memory.
 */
public final class FontFace {

    // All measurements are in font units.
    //
    // "head", "maxp" and the tables with outlines are required. Other tables that are missing or malformed only make
    // their own data unavailable. Glyphs are parsed on every request, so a malformed one does not affect the others.
    //
    // Outlines come from "glyf", "CFF" or "CFF2". If one of the latter two is malformed or not supported, the face
    // still provides everything else, see checkOutlines. An application that can read the outlines in another way can
    // supply them, see withOutlines.
    //
    // The face itself uses the default settings of a variable font. The method "variations" describes the others, and
    // "instance" provides outlines, horizontal metrics and positioning at the selected settings, also for lines.

    enum OutlineFormat { TRUETYPE, CFF, CFF2 }

    /** Stands for one face in a cache without keeping the font in memory. Only the same object is equal. */
    static final class Key {
        private Key() {}
    }

    private final Key key = new Key();
    private final int unitsPerEm;
    private final int numGlyphs;
    private final TableDirectory directory; // only for tables that nothing else needs
    private final OutlineFormat outlineFormat;
    private final Optional<GlyfTable> glyf; // only for TrueType outlines
    private final boolean hasGvar; // even if it is malformed, or if there are no axes
    private final Optional<GvarTable> gvar; // only for TrueType outlines with axes
    private final Optional<String> gvarProblem; // why such outlines cannot vary although there is a table
    private final Optional<CharStringTable> charStrings; // for CFF and CFF2, unless malformed or not supported
    private final Optional<String> outlineProblem; // why the font itself cannot supply outlines
    private final Optional<OutlineProvider> provider; // never for TrueType outlines, replaces those of the font
    private final Optional<CmapTable> cmap;
    private final Optional<HmtxTable> hmtx;
    private final Optional<KernTable> kern;
    private final Optional<LayoutTable> gpos;
    private final Optional<LayoutTable> gsub;
    private final Optional<GdefTable> gdef;
    private final Optional<CpalTable> cpal;
    private final Optional<ColrTable> colr; // only if it has layers that can be drawn
    private final LineMetrics lineMetrics;
    private final int horizontalHeight;
    private final Optional<String> fullName;
    private final Optional<FontVariations> variations;
    private final Optional<String> variationProblem; // why there are axes, but no usable ones
    private final Optional<HvarTable> hvar;
    private final Optional<String> hvarProblem; // why a font with axes and metrics cannot adjust them
    private final Optional<ItemVariationStore> gposVariationStore; // for the axes of the font
    private final Optional<String> gposVariationProblem; // why a font with axes and GPOS has a store, but no usable one
    private final FontInstance defaultInstance;

    private FontFace(TableDirectory directory) throws FontFormatException {
        this.directory = directory;
        HeadTable head = HeadTable.read(directory.open(HeadTable.TAG));
        FontReader profile = directory.open(MaxpTable.TAG);
        MaxpTable maxp = directory.isCff() ? MaxpTable.readCff(profile) : MaxpTable.read(profile);
        unitsPerEm = head.unitsPerEm();
        numGlyphs = maxp.numGlyphs();
        if (directory.isCff()) {
            glyf = Optional.empty();
            // Version 2 takes precedence. If it is malformed, the outlines of version 1 would hide the problem.
            outlineFormat = directory.find(Cff2Table.TAG).isPresent() ? OutlineFormat.CFF2 : OutlineFormat.CFF;
            FontReader table = directory.open(outlineFormat == OutlineFormat.CFF2 ? Cff2Table.TAG : CffTable.TAG);
            CharStringTable parsed = null;
            String problem = null;
            try {
                parsed = outlineFormat == OutlineFormat.CFF2 ? Cff2Table.read(table, maxp) : CffTable.read(table, maxp);
            } catch (FontFormatException e) {
                problem = e.getMessage(); // An application can still have its own outlines.
            }
            charStrings = Optional.ofNullable(parsed);
            outlineProblem = Optional.ofNullable(problem);
        } else {
            FontReader glyfReader = directory.open(GlyfTable.TAG);
            LocaTable loca = LocaTable.read(directory.open(LocaTable.TAG), head, maxp, glyfReader.length());
            outlineFormat = OutlineFormat.TRUETYPE;
            glyf = Optional.of(new GlyfTable(glyfReader, loca));
            charStrings = Optional.empty();
            outlineProblem = Optional.empty();
        }
        hasGvar = glyf.isPresent() && directory.find(GvarTable.TAG).isPresent();
        provider = Optional.empty();
        cmap = optional(() -> CmapTable.read(directory.open(CmapTable.TAG), maxp));
        Optional<HheaTable> hhea = optional(() -> HheaTable.read(directory.open(HheaTable.TAG)));
        hmtx = hhea.flatMap(table -> optional(
                () -> HmtxTable.read(directory.open(HmtxTable.TAG), table, maxp)));
        // The specification does not allow this table together with CFF outlines.
        kern = directory.isCff()
                ? Optional.empty()
                : optional(() -> KernTable.read(directory.open(KernTable.TAG)));
        gpos = optional(() -> LayoutTable.read(directory.open(LayoutTable.GPOS_TAG)));
        gsub = optional(() -> LayoutTable.read(directory.open(LayoutTable.GSUB_TAG)));
        gdef = optional(() -> GdefTable.read(directory.open(GdefTable.TAG)));
        cpal = optional(() -> CpalTable.read(directory.open(CpalTable.TAG)));
        // Without palettes, the specification requires that the layers are ignored, even if all use the foreground.
        colr = directory.isCff() ? Optional.empty() : cpal.flatMap(palettes -> optional(() -> ColrTable.read(
                directory.open(ColrTable.TAG), maxp.numGlyphs(), palettes.entryCount())))
                .filter(table -> !table.isEmpty());
        Optional<Os2Table> os2 = optional(() -> Os2Table.read(directory.open(Os2Table.TAG)));
        lineMetrics = LineMetrics.select(os2, hhea, unitsPerEm);
        horizontalHeight = hhea.map(table -> table.ascender() - table.descender())
                .filter(height -> height > 0).orElse(lineMetrics.ascender() - lineMetrics.descender());
        Optional<NameTable> names = optional(() -> NameTable.read(directory.open(NameTable.TAG)));
        fullName = names.flatMap(NameTable::fullName);
        FontVariations designSpace = null;
        String problem = null;
        try {
            designSpace = FvarTable.hasAxes(directory) ? FontVariations.read(directory, names) : null;
        } catch (FontFormatException e) {
            problem = e.getMessage(); // The default instance does not need them.
        }
        variations = Optional.ofNullable(designSpace);
        variationProblem = Optional.ofNullable(problem);
        GvarTable outlineVariations = null;
        problem = null;
        if (hasGvar && designSpace != null) {
            try {
                outlineVariations = GvarTable.read(
                        directory.open(GvarTable.TAG), designSpace.axes().size(), numGlyphs);
            } catch (FontFormatException e) {
                problem = e.getMessage(); // The default instance does not need it.
            }
        }
        gvar = Optional.ofNullable(outlineVariations);
        gvarProblem = Optional.ofNullable(problem);
        HvarTable metricVariations = null;
        problem = null;
        if (hmtx.isPresent() && designSpace != null) {
            try {
                if (directory.find(HvarTable.TAG).isPresent()) {
                    metricVariations = HvarTable.read(directory.open(HvarTable.TAG), designSpace.axes().size());
                } else {
                    problem = "the font has no '" + HvarTable.TAG + "' table";
                }
            } catch (FontFormatException e) {
                problem = e.getMessage(); // Outlines of other instances do not need it.
            }
        }
        hvar = Optional.ofNullable(metricVariations);
        hvarProblem = Optional.ofNullable(problem);
        ItemVariationStore positionVariations = null;
        problem = null;
        if (gpos.isPresent() && designSpace != null) {
            if (gdef.isEmpty() && directory.find(GdefTable.TAG).isPresent()) {
                problem = "the '" + GdefTable.TAG + "' table is malformed or not supported";
            } else if (gdef.isPresent()) {
                positionVariations = gdef.get().variationStore().orElse(null);
                problem = gdef.get().variationProblem().orElse(null);
            }
            int axisCount = designSpace.axes().size();
            // As in HVAR, a store without any regions can be for no axes.
            if (positionVariations != null && positionVariations.regionCount() > 0
                    && positionVariations.axisCount() != axisCount) {
                problem = GdefTable.TAG + ": there are regions for " + positionVariations.axisCount()
                        + " axes, but the font has " + axisCount;
                positionVariations = null;
            }
        }
        gposVariationStore = Optional.ofNullable(positionVariations);
        gposVariationProblem = Optional.ofNullable(problem);
        defaultInstance = createDefaultInstance();
    }

    private FontFace(FontFace face, OutlineProvider provider) {
        directory = face.directory;
        unitsPerEm = face.unitsPerEm;
        numGlyphs = face.numGlyphs;
        outlineFormat = face.outlineFormat;
        glyf = face.glyf;
        hasGvar = face.hasGvar;
        gvar = face.gvar;
        gvarProblem = face.gvarProblem;
        charStrings = face.charStrings;
        outlineProblem = face.outlineProblem;
        this.provider = Optional.of(provider);
        cmap = face.cmap;
        hmtx = face.hmtx;
        kern = face.kern;
        gpos = face.gpos;
        gsub = face.gsub;
        gdef = face.gdef;
        cpal = face.cpal;
        colr = face.colr;
        lineMetrics = face.lineMetrics;
        horizontalHeight = face.horizontalHeight;
        fullName = face.fullName;
        variations = face.variations;
        variationProblem = face.variationProblem;
        hvar = face.hvar;
        hvarProblem = face.hvarProblem;
        gposVariationStore = face.gposVariationStore;
        gposVariationProblem = face.gposVariationProblem;
        defaultInstance = createDefaultInstance();
    }

    /** Called at the end of a constructor. */
    private FontInstance createDefaultInstance() {
        return FontInstance.ofDefault(this, variations.map(FontVariations::defaultCoordinates)
                .orElseGet(NormalizedCoordinates::new));
    }

    static FontFace read(TableDirectory directory) throws FontFormatException {
        return new FontFace(directory);
    }

    /**
     * Returns a face with the same tables that takes its CFF or CFF2 outlines from the application. This one stays as
     * it is, and both count as different fonts. Use the same instance everywhere to keep characters in one run.
     *
     * <p>This is not necessary for most fonts, but allows an application to handle those that the library does not
     * support. It replaces all outlines of the font. If the provider fails for a glyph, the one of the font is not used
     * either.
     *
     * <p>With them, the face supports everything that only takes outlines and metrics, such as lines of text. It still
     * has neither {@link #glyph descriptions} of glyphs, nor color layers or legacy kerning.
     *
     * @throws IllegalStateException if the face has TrueType outlines, which are always read from the font
     */
    FontFace withOutlines(OutlineProvider provider) {
        Objects.requireNonNull(provider, "provider");
        if (glyf.isPresent()) {
            throw new IllegalStateException("The face has its own " + outlineFormat + " outlines");
        }
        return new FontFace(this, provider);
    }

    /**
     * Returns the object that stands for this face in the keys of a {@link GlyphCache} and an {@link OutlineCache}. It
     * is always the same one, also for all instances. A face {@linkplain #withOutlines with other outlines} has its
     * own.
     */
    Key key() {
        return key;
    }

    int horizontalHeight() {
        return horizontalHeight;
    }

    int unitsPerEm() {
        return unitsPerEm;
    }

    int numGlyphs() {
        return numGlyphs;
    }

    OutlineFormat outlineFormat() {
        return outlineFormat;
    }

    /**
     * Reads the TrueType instructions and everything else that hinting needs, and runs {@code fpgm}. The face does not
     * keep the result, see {@link HintCache}. It belongs to the default instance.
     *
     * @throws FontFormatException if the face cannot be hinted, see {@link HintedFace#read}
     */
    HintedFace hintedFace() throws FontFormatException {
        return HintedFace.read(directory);
    }

    /** {@return the preferred full name, or empty if the font has no usable one} */
    public Optional<String> fullName() {
        return fullName;
    }

    /**
     * {@return the axes of a variable font in their order, or an empty list for any other font} The list is
     * unmodifiable. It is also empty if the axes are malformed. In this case, {@link #instance(VariationSettings)}
     * reports the problem as soon as any value is selected.
     */
    public List<VariationAxis> axes() {
        return variations.map(FontVariations::axes).orElse(List.of());
    }

    /**
     * {@return the named instances that a variable font lists, or an empty list if there are none} The list is
     * unmodifiable. It is in the order of the font and can have duplicates. The default settings do not have to be
     * among them. If the axes are malformed, it is empty.
     */
    public List<NamedInstance> namedInstances() {
        return variations.map(FontVariations::instances).orElse(List.of());
    }

    /**
     * {@return the number of palettes to choose from with {@link TextOptions#withPalette}, or 0 if the font has no
     * color glyphs that can be drawn} The first one is the default, and most fonts have no other.
     */
    public int paletteCount() {
        return hasColorGlyphs() ? cpal.orElseThrow().paletteCount() : 0;
    }

    /**
     * Returns the axes and named instances of a variable font, or empty if the font is not variable or has no usable
     * {@code fvar} table. The face itself always uses the default instance, see {@link #instance(VariationSettings)}
     * for others.
     */
    Optional<FontVariations> variations() {
        return variations;
    }

    /**
     * Returns the instance with everything as in the face itself, which is always the same object. Unlike the other
     * instances, it exists even if the face has no usable outlines. Only reading them fails then.
     */
    FontInstance defaultInstance() {
        return defaultInstance;
    }

    /**
     * Selects the settings of a variable font. The face itself and its other instances stay as they are.
     *
     * <p>Values are limited to the range of their axis, and ignored for axes that the font does not have. A font that
     * is not variable ignores all of them. The same settings can therefore be used for several fonts, whether they are
     * variable or not. If all axes end up at their default, this is always the same object.
     *
     * <p>If the font only lacks usable data for its advance widths or positions, these stay as in the default settings,
     * while the outlines still change. If a single glyph is malformed at these settings, layouts with this glyph fail.
     *
     * @param settings values for any number of axes
     * @return the face with these settings
     * @throws FontFormatException if the font has no usable outlines, if values are selected but the axes are
     *                             malformed, or if any axis is not at its default and the mapping of its values or the
     *                             variations of the outlines are malformed or not supported
     */
    public FontInstance instance(VariationSettings settings) throws FontFormatException {
        Objects.requireNonNull(settings, "settings");
        if (variationProblem.isPresent() && !settings.values().isEmpty()) {
            throw new FontFormatException(variationProblem.get());
        }
        return instance(variations.isPresent()
                ? variations.get().normalize(settings) : new NormalizedCoordinates());
    }

    /**
     * Selects the settings of a named instance. Unlike {@link VariationSettings}, these can have different values for
     * several axes with the same tag. Values out of range are limited in the same way.
     *
     * @param index index in {@link #namedInstances()}
     * @return the face with the settings of this named instance
     * @throws FontFormatException       for the same reasons as {@link #instance(VariationSettings)}
     * @throws IndexOutOfBoundsException if there is no such named instance, or if the font is not variable
     */
    public FontInstance namedInstance(int index) throws FontFormatException {
        Objects.checkIndex(index, namedInstances().size());
        return instance(variations.orElseThrow().normalizeInstance(index));
    }

    /**
     * Returns the outlines, metrics and positioning at a position in the design space, for example that of a
     * {@linkplain FontVariations#normalizeInstance named instance}.
     *
     * <p>At the default position, they are those of the face. {@code CFF2} and {@code glyf} with {@code gvar} support
     * all others. The outlines of {@code CFF}, of {@code glyf} without {@code gvar} and of {@code CFF2} without a
     * variation store never vary, so they are the same everywhere.
     *
     * <p>Horizontal metrics vary if the font has a usable {@code HVAR} table, or if they can be derived from
     * {@code gvar}, see {@link MetricVariations}. Without either, they are those of the default instance, while the
     * outlines stay available, see {@link #advanceVariationProblem}. The same applies to the values in {@code GPOS} and
     * their data in {@code GDEF}, see {@link #gposVariationProblem}.
     *
     * @param coordinates coordinates that were calculated for this font. If it is not variable, there are none.
     * @throws FontFormatException      for the same reasons as {@link #checkOutlines}, or if the position is not the
     *                                  default one, and the outlines come from a {@link #withOutlines provider}, have a
     *                                  malformed {@code gvar} table, or are for another number of axes than
     *                                  {@code fvar}
     * @throws IllegalArgumentException if the coordinates are for another number of axes than the font has
     */
    FontInstance instance(NormalizedCoordinates coordinates) throws FontFormatException {
        checkCoordinates(coordinates);
        checkOutlines();
        if (coordinates.isDefault()) {
            return defaultInstance;
        }
        if (provider.isPresent()) {
            throw new FontFormatException("the application only provides outlines of the default instance");
        }
        if (gvarProblem.isPresent()) {
            throw new FontFormatException(gvarProblem.get());
        }
        Optional<GvarMetrics> trueType = gvar.map(table -> table.metrics(glyf.orElseThrow(), coordinates));
        MetricVariations metrics = MetricVariations.of(coordinates, hvar, storedAdvanceProblem(), trueType);
        return FontInstance.of(this, coordinates, charStrings.orElse(null) instanceof Cff2Table table
                ? Optional.of(table.instance(coordinates)) : Optional.empty(), trueType, metrics,
                positioningAt(coordinates));
    }

    private void checkCoordinates(NormalizedCoordinates coordinates) {
        int axisCount = variations.map(designSpace -> designSpace.axes().size()).orElse(0);
        if (coordinates.axisCount() != axisCount) {
            throw new IllegalArgumentException("There are coordinates for " + coordinates.axisCount()
                    + " axes, but the font has " + axisCount);
        }
    }

    /**
     * Returns the adjustments of the values in {@code GPOS} at a position in the design space. This does not depend on
     * whether the library supports the outlines there. At the default position, or without any usable data, nothing is
     * adjusted.
     *
     * <p>The result can be used for everything that the methods for {@code GPOS} return, see
     * {@link GposPositioning#at}. {@link FontInstance} does this for its own position.
     *
     * @param coordinates coordinates that were calculated for this font
     * @throws IllegalArgumentException if the coordinates are for another number of axes than the font has
     */
    GposVariations gposVariations(NormalizedCoordinates coordinates) throws FontFormatException {
        checkCoordinates(coordinates);
        return coordinates.isDefault() ? GposVariations.NONE : positioningAt(coordinates);
    }

    /** Whether GPOS has a usable variation store. Individual lookups can still have fixed values. */
    boolean hasVaryingPositioning() {
        return gposVariationStore.isPresent() && gposVariationStore.get().regionCount() > 0;
    }

    private GposVariations positioningAt(NormalizedCoordinates coordinates) throws FontFormatException {
        return hasVaryingPositioning() ? GposVariations.of(gposVariationStore.get().scalars(coordinates))
                : GposVariations.NONE;
    }

    /**
     * Explains why other {@linkplain #instance(NormalizedCoordinates) instances} have the advance widths of the
     * default one, for example because the {@code HVAR} table is missing or malformed. The result is empty if the font
     * can adjust them, or if it is not variable. A usable {@code gvar} table can replace the other one. Left side
     * bearings are optional in {@code HVAR}, and data of single glyphs can still be malformed, see
     * {@link InstanceMetrics}.
     */
    Optional<String> advanceVariationProblem() {
        return gvar.isPresent() && hasMetrics() ? Optional.empty() : storedAdvanceProblem();
    }

    /** Explains the same without regard to {@code gvar}. */
    private Optional<String> storedAdvanceProblem() {
        if (hvar.isPresent()) {
            try {
                hvar.get().checkAdvanceWidths();
                return Optional.empty();
            } catch (FontFormatException e) {
                return Optional.of(e.getMessage());
            }
        }
        return variations.isPresent() && hmtx.isEmpty()
                ? Optional.of("the font has no usable horizontal metrics") : hvarProblem;
    }

    /**
     * Explains why kerning, marks and other values in {@code GPOS} are those of the default instance everywhere, which
     * is the case if their data in {@code GDEF} is malformed or for other axes. The result is empty if this data is
     * usable, or if the font has none, because nothing is supposed to vary then. Data of single values can still be
     * malformed, which only affects these.
     */
    Optional<String> gposVariationProblem() {
        return gposVariationProblem;
    }

    /**
     * Tells whether the outlines depend on the position in the design space, as far as the tables of the font show. This
     * includes variations that are malformed, for which {@link #instance(NormalizedCoordinates)} fails.
     */
    boolean hasVaryingOutlines() {
        if (provider.isPresent()) {
            return false;
        }
        return glyf.isPresent() ? hasGvar : charStrings.orElse(null) instanceof Cff2Table table
                && table.variationStore().filter(store -> store.regionCount() > 0).isPresent();
    }

    /**
     * Tells whether horizontal metrics can vary, either through {@code HVAR} or together with TrueType outlines. They
     * can do so even when the outlines are static.
     */
    boolean hasVaryingMetrics() {
        return hvar.filter(HvarTable::hasVariations).isPresent() || gvar.isPresent() && hasMetrics();
    }

    /** Tells whether the font has a supported Unicode mapping. Without one, every character maps to glyph 0. */
    boolean hasCharacterMap() {
        return cmap.isPresent();
    }

    /** Returns the glyph ID of a Unicode code point, or 0 (.notdef) if the font does not have the character. */
    int glyphId(int codePoint) {
        return cmap.isPresent() ? cmap.get().glyphId(codePoint) : 0;
    }

    /**
     * Returns the glyph of a character that is followed by a variation selector. If the font does not support the
     * sequence, this is the glyph of the character alone.
     */
    VariationGlyph variation(int codePoint, int selector) {
        return cmap.map(table -> table.variation(codePoint, selector))
                .orElseGet(() -> new VariationGlyph(Variation.Support.UNSUPPORTED, 0));
    }

    /**
     * Returns a glyph description as stored in the font, without resolving its components. Only TrueType outlines have
     * one.
     *
     * @throws FontFormatException       if the glyph is malformed, or if the face does not have TrueType outlines
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    Glyph glyph(int glyphId) throws FontFormatException {
        Objects.checkIndex(glyphId, numGlyphs);
        return glyf.orElseThrow(() -> new FontFormatException(
                "glyphs with " + outlineFormat + " outlines have no TrueType description")).glyph(glyphId);
    }

    /**
     * Returns the outline of a glyph in font units. This is a {@link GlyphOutline} with all components combined for
     * TrueType outlines and for those of a {@link #withOutlines provider}, and a {@link CffGlyphOutline} with the
     * original cubic curves of {@code CFF} and {@code CFF2}.
     *
     * @throws FontFormatException       if the glyph is malformed, or for the same reasons as {@link #checkOutlines}
     * @throws IndexOutOfBoundsException if the font has no such glyph
     * @throws IllegalStateException     if the provider returns the outline of another glyph
     */
    FaceOutline outline(int glyphId) throws FontFormatException {
        Objects.checkIndex(glyphId, numGlyphs);
        checkOutlines();
        if (provider.isEmpty()) {
            return glyf.isPresent()
                    ? glyf.get().outline(glyphId)
                    : CffGlyphOutline.read(charStrings.orElseThrow(), glyphId, unitsPerEm);
        }
        GlyphOutline outline = provider.get().outline(glyphId);
        if (outline.metricsGlyphId() != glyphId) { // CFF glyphs always have their own metrics.
            throw new IllegalStateException(
                    "Outline of glyph " + outline.metricsGlyphId() + " was provided for glyph " + glyphId);
        }
        return outline;
    }

    /**
     * Returns the horizontal metrics of a glyph, or empty if the font has no usable ones. A component of a composite
     * glyph can provide them, see {@link GlyphOutline#metricsGlyphId()}.
     *
     * <p>This resolves a TrueType outline to find that component. Use {@link #metrics(FaceOutline)} if it is already
     * known. CFF outlines are not read, because their widths do not count.
     *
     * @throws FontFormatException       if the font has metrics, but the TrueType glyph is malformed
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    Optional<GlyphMetrics> metrics(int glyphId) throws FontFormatException {
        Objects.checkIndex(glyphId, numGlyphs);
        return hasMetrics() ? ownMetrics(metricsGlyphId(glyphId)) : Optional.empty();
    }

    /**
     * Returns the metrics that apply to an outline of this face, or empty if the font has no usable ones. They are
     * always those of the default instance, even if the outline is from another one. Use
     * {@link FontInstance#metrics(FaceOutline)} for that.
     */
    Optional<GlyphMetrics> metrics(FaceOutline outline) {
        return ownMetrics(outline.metricsGlyphId());
    }

    /** Tells whether the font has usable horizontal metrics. */
    boolean hasMetrics() {
        return hmtx.isPresent();
    }

    /** Returns the metrics that the font stores for a glyph, even if a component provides those that apply to it. */
    Optional<GlyphMetrics> ownMetrics(int glyphId) {
        return hmtx.map(table -> table.metrics(glyphId));
    }

    /**
     * Returns the glyph whose own metrics apply to a glyph. This resolves a TrueType outline.
     *
     * @throws FontFormatException if the TrueType glyph is malformed
     */
    int metricsGlyphId(int glyphId) throws FontFormatException {
        // CFF glyphs always have their own metrics.
        return glyf.isPresent() ? glyf.get().outline(glyphId).metricsGlyphId() : glyphId;
    }

    /**
     * Checks that the face has outlines, which come from the font or from a {@link #withOutlines provider}. Without
     * them, only {@link #outline} and everything that needs it fail. Single glyphs can be malformed in any case.
     *
     * @throws FontFormatException with the reason, if the {@code CFF} or {@code CFF2} table is malformed or not
     *                             supported
     */
    void checkOutlines() throws FontFormatException {
        if (!hasOutlines()) {
            throw new FontFormatException(outlineProblem.orElseThrow());
        }
    }

    private boolean hasOutlines() {
        return outlineProblem.isEmpty() || provider.isPresent();
    }

    /**
     * Tells whether lines can be laid out with this face, which takes horizontal metrics and
     * {@linkplain #checkOutlines outlines}. Single glyphs can still be malformed.
     */
    boolean supportsTextLines() {
        return hasOutlines() && hasMetrics();
    }

    /**
     * Tells whether the font has pairs in a usable legacy {@code kern} table. Kerning in {@code GPOS} does not count,
     * see {@link #gposKerning}.
     */
    boolean hasLegacyKerning() {
        return kern.isPresent() && !kern.get().isEmpty();
    }

    /**
     * Returns the adjustment of the distance between two adjacent glyphs from the legacy {@code kern} table, or 0 if
     * there is none. Negative values move the glyphs closer together.
     *
     * <p>The table refers to the glyphs themselves, not to components that provide their metrics.
     *
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    int legacyKerning(int leftGlyphId, int rightGlyphId) {
        return legacyKerning(leftGlyphId, rightGlyphId, KernTable.NO_TRACE);
    }

    /**
     * Returns the same as {@link #legacyKerning(int, int)}.
     *
     * @param trace receives the value of every subtable that lists the pair, in the order of application
     */
    int legacyKerning(int leftGlyphId, int rightGlyphId, ObjIntConsumer<PairAdjustment.LegacySource> trace) {
        Objects.checkIndex(leftGlyphId, numGlyphs);
        Objects.checkIndex(rightGlyphId, numGlyphs);
        return kern.isPresent() ? kern.get().adjustment(leftGlyphId, rightGlyphId, trace) : 0;
    }

    /**
     * Reads the kerning in {@code GPOS} for a script and language. The result is empty if the font has none that
     * is supported, or if it is malformed. It is read again on every call.
     *
     * @param script   see {@link LayoutTable#languageSystem}, which also describes the fallbacks
     * @param language see {@link LayoutTable#languageSystem}
     * @throws IllegalArgumentException if a tag is not valid
     */
    Optional<GposPositioning> gposKerning(String script, String language) {
        LayoutTable.parseTag(script); // also without a table
        LayoutTable.parseTag(language);
        return gpos.flatMap(table -> optional(() -> GposPositioning.readKerning(table, gdef, script, language)))
                .flatMap(kerning -> kerning);
    }

    /**
     * Reads the features in {@code GPOS} that belong to the selected substitutions, without the kerning. The result is
     * empty if the font has none that are supported, or if they are malformed. They are read again on every call, and
     * do not depend on {@link #gsubSubstitution(String, String, Substitutions)} or {@link #gposKerning}.
     *
     * @param script   see {@link LayoutTable#languageSystem}, which also describes the fallbacks
     * @param language see {@link LayoutTable#languageSystem}
     * @throws IllegalArgumentException if a tag is not valid
     */
    Optional<GposPositioning> gposPositioning(String script, String language, Substitutions requested) {
        LayoutTable.parseTag(script); // also without a table
        LayoutTable.parseTag(language);
        return gpos.flatMap(table -> optional(
                        () -> GposPositioning.readFeatures(table, gdef, script, language, requested)))
                .flatMap(positioning -> positioning);
    }

    /**
     * Reads the {@code mark} feature in {@code GPOS}, which attaches marks to base glyphs and to the components of
     * ligatures. The result is empty if the font has no such attachments that are supported, or if they are malformed.
     * It is read again on every call, and does not depend on the kerning and other features. If only one of both kinds
     * is malformed, the result still has the other one.
     *
     * @param script   see {@link LayoutTable#languageSystem}, which also describes the fallbacks
     * @param language see {@link LayoutTable#languageSystem}
     * @throws IllegalArgumentException if a tag is not valid
     */
    Optional<GposPositioning> gposMarks(String script, String language) {
        LayoutTable.parseTag(script); // also without a table
        LayoutTable.parseTag(language);
        return gpos.flatMap(table -> GposPositioning.combine(
                optional(() -> GposPositioning.readMarks(table, gdef, script, language)).flatMap(marks -> marks),
                optional(() -> GposPositioning.readLigatureMarks(table, gdef, script, language, false))
                        .flatMap(marks -> marks)));
    }

    /**
     * Reads the {@code mkmk} feature in {@code GPOS}, which attaches marks to other marks. Like {@link #gposMarks}, the
     * result can be empty, and is read again on every call. Neither depends on the other. If this feature stacks marks,
     * any attachments to ligatures in it are included, unless they are malformed.
     *
     * @param script   see {@link LayoutTable#languageSystem}, which also describes the fallbacks
     * @param language see {@link LayoutTable#languageSystem}
     * @throws IllegalArgumentException if a tag is not valid
     */
    Optional<GposPositioning> gposStackedMarks(String script, String language) {
        LayoutTable.parseTag(script); // also without a table
        LayoutTable.parseTag(language);
        Optional<GposPositioning> stacked = gpos.flatMap(table -> optional(
                () -> GposPositioning.readStackedMarks(table, gdef, script, language)).flatMap(marks -> marks));
        return stacked.isEmpty() ? stacked : GposPositioning.combine(stacked, gpos.flatMap(table -> optional(
                () -> GposPositioning.readLigatureMarks(table, gdef, script, language, true)).flatMap(marks -> marks)));
    }

    /**
     * Reads the substitutions of {@link Substitutions#STANDARD}, see
     * {@link #gsubSubstitution(String, String, Substitutions)}.
     */
    Optional<GsubSubstitution> gsubSubstitution(String script, String language) {
        return gsubSubstitution(script, language, Substitutions.STANDARD);
    }

    /**
     * Reads the selected substitutions in {@code GSUB} for a script and language. The result is empty if the font has
     * none that are supported, or if they are malformed. They are read again on every call.
     *
     * <p>If only some of the selected features are missing, the result has the others, see
     * {@link GsubSubstitution#features()}.
     *
     * @param script   see {@link LayoutTable#languageSystem}, which also describes the fallbacks
     * @param language see {@link LayoutTable#languageSystem}
     * @throws IllegalArgumentException if a tag is not valid
     */
    Optional<GsubSubstitution> gsubSubstitution(String script, String language, Substitutions requested) {
        LayoutTable.parseTag(script); // also without a table
        LayoutTable.parseTag(language);
        return gsub.flatMap(table -> optional(
                        () -> GsubSubstitution.read(table, gdef, numGlyphs, script, language, requested)))
                .flatMap(substitution -> substitution);
    }

    /**
     * Returns the directory of glyph positioning features, or empty if the font has no usable one. Parts of it are read
     * on request, so they can turn out to be malformed later.
     */
    Optional<LayoutTable> gpos() {
        return gpos;
    }

    /**
     * Tells whether the font has any glyphs with color layers that can be drawn, see {@link ColrTable}. This takes
     * usable palettes and TrueType outlines.
     */
    boolean hasColorGlyphs() {
        return colr.isPresent();
    }

    /**
     * Returns the layers of a glyph for drawing it in color. This works for every glyph, see {@link ColorGlyph}.
     * Outlines are not read until they are needed.
     *
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    ColorGlyph colorGlyph(int glyphId) {
        return colorGlyph(glyphId, null);
    }

    /** Returns the same as {@link #colorGlyph(int)}, given the outline of the glyph itself if it is already known. */
    ColorGlyph colorGlyph(int glyphId, FaceOutline outline) {
        return defaultInstance.colorGlyph(glyphId, outline);
    }

    /** Returns the color layers of a glyph, which are the same in every instance, or an empty list without any. */
    List<ColorLayer> colorLayers(int glyphId) {
        Objects.checkIndex(glyphId, numGlyphs);
        return colr.map(table -> table.layers(glyphId)).orElse(List.of());
    }

    /**
     * Returns a glyph for drawing it as text. It always consists of its own outline in the foreground color, even if
     * the font has color layers for it. If this outline is empty, there is nothing to draw.
     *
     * @param outline outline of the glyph if it is already known, or null
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    ColorGlyph textGlyph(int glyphId, FaceOutline outline) {
        return defaultInstance.textGlyph(glyphId, outline);
    }

    /** Returns the color palettes, or empty if the font has no usable ones. */
    Optional<CpalTable> palettes() {
        return cpal;
    }

    /** Returns the default line metrics. They are always available, see {@link LineMetrics} for their source. */
    LineMetrics lineMetrics() {
        return lineMetrics;
    }

    private static <T> Optional<T> optional(TableParser<T> parser) {
        try {
            return Optional.of(parser.parse());
        } catch (FontFormatException _) {
            return Optional.empty();
        }
    }

    private interface TableParser<T> {
        T parse() throws FontFormatException;
    }
}
