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
    private Font[] awtFonts;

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
                FontFace face = file.face(i);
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
                "a fallback font needs TrueType outlines, horizontal metrics and a Unicode mapping");
    }

    ViewerFont openFace(int index) throws FontFormatException {
        return new ViewerFont(this, index, file.face(index));
    }

    Font cffFont(int index, int numGlyphs, int unitsPerEm) throws FontFormatException {
        if (awtFonts == null) {
            try {
                awtFonts = Font.createFonts(new ByteArrayInputStream(bytes));
            } catch (java.awt.FontFormatException | IOException e) {
                throw new FontFormatException("AWT could not load CFF outlines: " + e.getMessage());
            }
        }
        if (awtFonts.length != file.faceCount() || awtFonts[index].getNumGlyphs() != numGlyphs) {
            throw new FontFormatException("AWT face or glyph count differs from the font directory");
        }
        return awtFonts[index].deriveFont((float) unitsPerEm);
    }
}
