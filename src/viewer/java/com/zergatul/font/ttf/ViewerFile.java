package com.zergatul.font.ttf;

import java.awt.Font;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Holds the file across face changes. Opening faces and decoding names run on the font loader thread. */
final class ViewerFile {

    private final Path path;
    private final byte[] bytes;
    private final FontFile file;
    private final List<String> faces;
    private Font[] awtFonts; // only loaded for CFF2 outlines

    ViewerFile(Path path, byte[] bytes) throws FontFormatException {
        this.path = path;
        this.bytes = bytes;
        file = new FontFile(new FontReader(bytes));
        if (file.faceCount() > 4096) {
            throw new FontFormatException("Too many faces for the viewer (" + file.faceCount() + ")");
        }
        List<String> labels = new ArrayList<>();
        if (file.faceCount() > 1) {
            for (int i = 0; i < file.faceCount(); i++) {
                String label = "Face " + (i + 1);
                try {
                    var name = NameTable.read(file.directory(i).open(NameTable.TAG)).fullName();
                    if (name.isPresent()) {
                        label += " · " + name.get();
                    }
                } catch (FontFormatException _) {
                    // Keep the original index even if the name or the whole face is unreadable.
                }
                labels.add(label);
            }
        }
        faces = List.copyOf(labels);
    }

    Path path() {
        return path;
    }

    List<String> faceLabels() {
        return faces;
    }

    ViewerFont firstReadableFace() throws FontFormatException {
        FontFormatException first = null;
        for (int i = 0; i < file.faceCount(); i++) {
            try {
                return openFace(i);
            } catch (FontFormatException e) {
                if (first == null) {
                    first = e;
                }
            }
        }
        throw first;
    }

    /**
     * Opens the first face that the library can take characters of a line from. The library would silently skip any
     * other, so a file without one is an error here.
     */
    ViewerFont firstFallbackFace() throws FontFormatException {
        FontFormatException first = null;
        for (int i = 0; i < file.faceCount(); i++) {
            try {
                FontFace face = face(i);
                if (face.supportsTextLines() && face.hasCharacterMap()) {
                    return new ViewerFont(this, i, face);
                }
            } catch (FontFormatException e) {
                if (first == null) {
                    first = e;
                }
            }
        }
        throw first != null ? first : new FontFormatException(
                "a fallback font needs horizontal metrics and a Unicode mapping");
    }

    ViewerFont openFace(int index) throws FontFormatException {
        return new ViewerFont(this, index, face(index));
    }

    /**
     * Reads a face, which always has outlines. The library reads everything except those of CFF2, which come from AWT.
     * If it cannot read the outlines of any other font, this is an error. AWT never replaces them.
     */
    private FontFace face(int index) throws FontFormatException {
        FontFace face = file.face(index);
        if (face.outlineFormat() == FontFace.OutlineFormat.CFF2) {
            return face.withOutlines(CffOutline.provider(cff2Font(index, face.numGlyphs(), face.unitsPerEm())));
        }
        face.checkOutlines();
        return face;
    }

    private Font cff2Font(int index, int numGlyphs, int unitsPerEm) throws FontFormatException {
        if (awtFonts == null) {
            try {
                awtFonts = Font.createFonts(new ByteArrayInputStream(bytes));
            } catch (java.awt.FontFormatException | IOException e) {
                throw new FontFormatException("AWT could not load CFF2 outlines: " + e.getMessage());
            }
        }
        if (awtFonts.length != file.faceCount()) {
            throw new FontFormatException("AWT face count differs from the font directory");
        }
        Font font = awtFonts[index];
        if (font == null || isReplaced(font)) {
            awtFonts[index] = null; // A second attempt would already start with the replacement.
            throw new FontFormatException("AWT replaced this font because it could not read its character mapping");
        }
        if (font.getNumGlyphs() != numGlyphs) {
            throw new FontFormatException("AWT glyph count differs from the font directory");
        }
        return font.deriveFont((float) unitsPerEm);
    }

    /** Initializing the character mapping can silently replace a face with a system font of the same glyph count. */
    private static boolean isReplaced(Font font) {
        String name = font.getPSName();
        font.getMissingGlyphCode(); // Forces AWT to read the mapping.
        return !name.equals(font.getPSName());
    }
}
