package com.zergatul.font.ttf;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * A single face opened in the viewer.
 *
 * <p>Without a supported character mapping glyphs can still be selected by ID, and without metrics they are shown
 * without an advance. The library reads all outlines, see {@link FontFace#outline}.
 */
final class ViewerFont {

    private static final int NO_CODE_POINT = -1;
    private static final int PREFERRED_CODE_POINT = 'g'; // has curves, a counter and a descender

    private final ViewerFile file;
    private final int faceIndex;
    private final FontFace face;
    private final FontAxes axes;
    private final int[] codePoints; // the lowest one of each glyph
    private final GlyphSelection initialSelection;

    /** Reads the font and prepares lookups. This can take a while for large fonts. */
    static ViewerFont open(Path path) throws IOException {
        return new ViewerFile(path, Files.readAllBytes(path)).firstReadableFace();
    }

    /** @param face has outlines, also if they are not TrueType ones */
    ViewerFont(ViewerFile file, int faceIndex, FontFace face) {
        this.file = file;
        this.faceIndex = faceIndex;
        this.face = face;
        axes = FontAxes.read(face);
        codePoints = findCodePoints();
        initialSelection = findInitialSelection();
    }

    /**
     * Opens a font that can supply characters missing from another one. In a collection, this is the first face that is
     * suitable, see {@link ViewerFile#firstFallbackFace()}.
     */
    static ViewerFont openFallback(Path path) throws IOException {
        return new ViewerFile(path, Files.readAllBytes(path)).firstFallbackFace();
    }

    Path path() {
        return file.path();
    }

    ViewerFile file() {
        return file;
    }

    int faceIndex() {
        return faceIndex;
    }

    FontFace face() {
        return face;
    }

    /**
     * Prepares reading the instructions, which only the hinting window uses.
     *
     * @throws FontFormatException if the font does not have TrueType outlines
     */
    TrueTypeHints hints() throws FontFormatException {
        return file.hints(faceIndex);
    }

    /**
     * Prepares executing the instructions, which only the hinting window does. Nothing is cached.
     *
     * @throws FontFormatException if the font does not have TrueType outlines, or cannot be hinted at all
     */
    HintedFace hintedFace() throws FontFormatException {
        return file.hintedFace(faceIndex);
    }

    /** Returns the axes of the font, which are empty if it is not variable. */
    FontAxes axes() {
        return axes;
    }

    String name() {
        return face.fullName().orElseGet(() -> path().getFileName().toString());
    }

    int unitsPerEm() {
        return face.unitsPerEm();
    }

    int numGlyphs() {
        return face.numGlyphs();
    }

    boolean hasCharacters() {
        return face.hasCharacterMap();
    }

    /** Reads a glyph of the default instance. */
    GlyphData glyph(int glyphId) throws FontFormatException {
        return GlyphData.read(axes.instance(axes.defaults()), glyphId, new OutlineCache(0));
    }

    /** Draws a glyph of the default instance without regard to any variation selector. */
    GlyphRender render(int glyphId, RenderSettings settings) throws FontFormatException {
        return render(glyphId, false, axes.defaults(), settings, new CoverageMaskCache(0), new OutlineCache(0));
    }

    /** Draws the selected glyph of the default instance. */
    GlyphRender render(GlyphSelection selection, RenderSettings settings) throws FontFormatException {
        return render(selection, axes.defaults(), settings);
    }

    /** Draws the selected glyph without keeping anything. */
    GlyphRender render(GlyphSelection selection, List<Double> axisValues, RenderSettings settings)
            throws FontFormatException {
        return render(selection, axisValues, settings, new CoverageMaskCache(0), new OutlineCache(0));
    }

    /**
     * Draws the selected glyph. It has no color layers if the selection requests text presentation.
     *
     * @param axisValues value for each of the {@link #axes}, in their order
     * @param masks      has masks from earlier renders
     * @param outlines   has outlines and metrics from earlier renders. Color layers do not use it.
     */
    GlyphRender render(
            GlyphSelection selection, List<Double> axisValues, RenderSettings settings,
            GlyphCache<CoverageMask> masks, OutlineCache outlines) throws FontFormatException {
        return render(selection.glyphId(), selection.isText(), axisValues, settings, masks, outlines);
    }

    private GlyphRender render(int glyphId, boolean isText, List<Double> axisValues, RenderSettings settings,
            GlyphCache<CoverageMask> masks, OutlineCache outlines) throws FontFormatException {
        FontInstance instance = axes.instance(axisValues);
        ScaledFont font = new ScaledFont(instance, settings.pixelsPerEm());
        GlyphData glyph = GlyphData.read(instance, glyphId, outlines);
        ColorGlyph color = isText
                ? instance.textGlyph(glyphId, glyph.outline()) : instance.colorGlyph(glyphId, glyph.outline());
        try {
            return GlyphRender.createAtScale(glyph, color, font.scale(), settings, masks);
        } catch (FontFormatException e) { // The outline itself has already been read.
            throw new FontFormatException("its color layers cannot be drawn: " + e.getMessage()
                    + ". Choose Monochrome to show the glyph without them");
        }
    }

    /** Returns the number of palettes that color glyphs can use, or 0 if there are no such glyphs. */
    int paletteCount() {
        return face.hasColorGlyphs() ? face.palettes().map(CpalTable::paletteCount).orElse(0) : 0;
    }

    /** Lays out and draws a line of the default instance without a fallback font. */
    TextRender renderText(String text, RenderSettings settings) throws FontFormatException {
        return renderText(text, settings, Optional.empty());
    }

    /** Lays out and draws a line of the default instances of both fonts, see {@link TextRender#create}. */
    TextRender renderText(String text, RenderSettings settings, Optional<ViewerFont> fallback)
            throws FontFormatException {
        return TextRender.create(FontDesign.ofDefault(this), fallback.map(FontDesign::ofDefault), text, settings);
    }

    /** Returns a glyph worth showing first, preferably a common letter. */
    GlyphSelection initialSelection() {
        return initialSelection;
    }

    /** Selects the glyph of a character, or .notdef if the font does not have the character. */
    GlyphSelection selectCodePoint(int codePoint) {
        return new GlyphSelection(glyphId(codePoint), OptionalInt.of(codePoint));
    }

    /**
     * Selects the glyph of a character with a variation selector. If the font does not support the sequence, this is
     * the glyph of the character.
     *
     * @param selector empty to select only the character
     */
    GlyphSelection selectCharacter(int codePoint, OptionalInt selector) {
        if (selector.isEmpty()) {
            return selectCodePoint(codePoint);
        }
        VariationGlyph glyph = face.variation(codePoint, selector.getAsInt());
        return new GlyphSelection(glyph.glyphId(), OptionalInt.of(codePoint),
                Optional.of(new Variation(selector.getAsInt(), glyph.support())));
    }

    /**
     * Selects a glyph of a line that comes from this font. It is the same glyph, including its variation. The result of
     * a substitution is selected by its ID, because the characters of the line map to other glyphs.
     */
    GlyphSelection select(TextLine.LineGlyph glyph) {
        if (glyph.isSubstituted()) {
            return new GlyphSelection(glyph.glyphId(), selectGlyph(glyph.glyphId()).codePoint(), Optional.empty(),
                    glyph.isText());
        }
        // An unpaired surrogate is not a character that could be selected.
        return Character.getType(glyph.codePoint()) == Character.SURROGATE
                ? selectGlyph(glyph.glyphId())
                : new GlyphSelection(glyph.glyphId(), OptionalInt.of(glyph.codePoint()), glyph.variation());
    }

    /** Selects a glyph together with the lowest code point mapped to it, if there is one. */
    GlyphSelection selectGlyph(int glyphId) {
        int codePoint = codePoints[glyphId];
        return new GlyphSelection(
                glyphId, codePoint == NO_CODE_POINT ? OptionalInt.empty() : OptionalInt.of(codePoint));
    }

    /**
     * Finds the closest mapped code point after the given one, or before it if the direction is negative.
     * Any starting point is allowed, such as -1 to find the first one.
     */
    OptionalInt nextCodePoint(int codePoint, int direction) {
        int step = direction < 0 ? -1 : 1;
        for (int next = codePoint + step; next >= 0 && next <= Character.MAX_CODE_POINT; next += step) {
            if (glyphId(next) != 0) {
                return OptionalInt.of(next);
            }
        }
        return OptionalInt.empty();
    }

    private int glyphId(int codePoint) {
        return face.glyphId(codePoint);
    }

    private int[] findCodePoints() {
        int[] result = new int[numGlyphs()];
        Arrays.fill(result, NO_CODE_POINT);
        if (hasCharacters()) {
            for (int codePoint = 0; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
                int glyphId = glyphId(codePoint);
                if (glyphId != 0 && result[glyphId] == NO_CODE_POINT) {
                    result[glyphId] = codePoint;
                }
            }
        }
        return result;
    }

    private GlyphSelection findInitialSelection() {
        if (glyphId(PREFERRED_CODE_POINT) != 0) {
            return selectCodePoint(PREFERRED_CODE_POINT);
        }
        // Fonts usually begin with a few glyphs for missing and control characters. Prefer one with a character.
        int fallback = 0;
        for (int glyphId = 1; glyphId < Math.min(numGlyphs(), 1000); glyphId++) {
            if (hasContours(glyphId)) {
                if (!hasCharacters() || codePoints[glyphId] != NO_CODE_POINT) {
                    return selectGlyph(glyphId);
                }
                fallback = fallback == 0 ? glyphId : fallback;
            }
        }
        return selectGlyph(fallback);
    }

    private boolean hasContours(int glyphId) {
        try {
            return glyph(glyphId).outline().contourCount() > 0;
        } catch (FontFormatException _) {
            return false;
        }
    }
}
