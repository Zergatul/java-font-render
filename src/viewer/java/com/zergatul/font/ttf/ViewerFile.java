package com.zergatul.font.ttf;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Holds the file across face changes. Opening faces and decoding names run on the font loader thread. */
final class ViewerFile {

    private final Path path;
    private final FontFile file;
    private final List<String> faces;

    ViewerFile(Path path, byte[] bytes) throws FontFormatException {
        this.path = path;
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

    /** Reads a face, which always has outlines. If the library cannot read them, this is an error. */
    private FontFace face(int index) throws FontFormatException {
        FontFace face = file.face(index);
        face.checkOutlines();
        return face;
    }
}
