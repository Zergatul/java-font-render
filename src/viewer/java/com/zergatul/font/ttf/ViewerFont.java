package com.zergatul.font.ttf;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * A single face opened in the viewer.
 *
 * <p>Only the tables needed for outlines are required. Without a supported character mapping glyphs can still be
 * selected by ID, and without metrics they are shown without an advance.
 */
final class ViewerFont {

    private static final int NO_CODE_POINT = -1;
    private static final int PREFERRED_CODE_POINT = 'g'; // has curves, a counter and a descender

    private final ViewerFile file;
    private final int faceIndex;
    private final String name;
    private final HeadTable head;
    private final GlyphSource glyphs;
    private final int numGlyphs;
    private final Optional<CmapTable> cmap;
    private final int[] codePoints; // the lowest one of each glyph
    private final GlyphSelection initialSelection;

    /** Reads the font and prepares lookups. This can take a while for large fonts. */
    static ViewerFont open(Path path) throws IOException {
        return new ViewerFile(path, Files.readAllBytes(path)).firstReadableFace();
    }

    ViewerFont(ViewerFile file, int faceIndex, TableDirectory directory) throws FontFormatException {
        this.file = file;
        this.faceIndex = faceIndex;
        head = HeadTable.read(directory.open(HeadTable.TAG));
        FontReader profile = directory.open(MaxpTable.TAG);
        MaxpTable maxp = directory.isCff() ? MaxpTable.readCff(profile) : MaxpTable.read(profile);
        numGlyphs = maxp.numGlyphs();
        var hmtx = optional(() -> HmtxTable.read(
                directory.open(HmtxTable.TAG), HheaTable.read(directory.open(HheaTable.TAG)), maxp));
        if (directory.isCff()) {
            String tag = directory.find("CFF2").isPresent() ? "CFF2" : "CFF ";
            directory.open(tag);
            var font = file.cffFont(faceIndex, numGlyphs, head.unitsPerEm());
            glyphs = id -> CffOutline.read(font, id, tag.strip(), hmtx);
        } else {
            FontReader glyfReader = directory.open(GlyfTable.TAG);
            LocaTable loca = LocaTable.read(directory.open(LocaTable.TAG), head, maxp, glyfReader.length());
            GlyfTable glyf = new GlyfTable(glyfReader, loca);
            glyphs = id -> GlyphData.read(glyf, hmtx, id);
        }
        cmap = optional(() -> CmapTable.read(directory.open(CmapTable.TAG), maxp));
        name = optional(() -> NameTable.read(directory.open(NameTable.TAG)))
                .flatMap(NameTable::fullName)
                .orElseGet(() -> path().getFileName().toString());
        codePoints = findCodePoints();
        initialSelection = findInitialSelection();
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

    String name() {
        return name;
    }

    int unitsPerEm() {
        return head.unitsPerEm();
    }

    int numGlyphs() {
        return numGlyphs;
    }

    boolean hasCharacters() {
        return cmap.isPresent();
    }

    GlyphData glyph(int glyphId) throws FontFormatException {
        return glyphs.read(glyphId);
    }

    /** Returns a glyph worth showing first, preferably a common letter. */
    GlyphSelection initialSelection() {
        return initialSelection;
    }

    /** Selects the glyph of a character, or .notdef if the font does not have the character. */
    GlyphSelection selectCodePoint(int codePoint) {
        return new GlyphSelection(glyphId(codePoint), OptionalInt.of(codePoint));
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
        return cmap.map(table -> table.glyphId(codePoint)).orElse(0);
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

    private static <T> Optional<T> optional(TableParser<T> parser) {
        try {
            return Optional.of(parser.parse());
        } catch (FontFormatException _) {
            return Optional.empty();
        }
    }

    private interface GlyphSource {
        GlyphData read(int glyphId) throws FontFormatException;
    }

    private interface TableParser<T> {
        T parse() throws FontFormatException;
    }
}
