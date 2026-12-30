package com.zergatul.font.ttf;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Holds the file across face changes. Opening faces and decoding names run on the font loader thread. */
final class ViewerFile {

    private static final int MAX_FACES = 4096;

    private final Path path;
    private final byte[] bytes;
    private final FontFile file;
    private final List<String> faces;

    ViewerFile(Path path, byte[] bytes) throws FontFormatException {
        this.path = path;
        this.bytes = bytes;
        file = new FontFile(new FontReader(bytes));
        checkFaceCount(file);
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

    /** Rejects collections with so many faces that reading all of them would take too long. */
    static void checkFaceCount(FontFile file) throws FontFormatException {
        if (file.faceCount() > MAX_FACES) {
            throw new FontFormatException("Too many faces for the viewer (" + file.faceCount() + ")");
        }
    }

    Path path() {
        return path;
    }

    /** Returns the whole file as it was opened, which must not be modified. */
    byte[] bytes() {
        return bytes;
    }

    /**
     * Prepares reading the instructions of a face.
     *
     * @throws FontFormatException if it does not have TrueType outlines
     */
    TrueTypeHints hints(int index) throws FontFormatException {
        return TrueTypeHints.open(file.directory(index));
    }

    /**
     * Prepares executing the instructions of a face.
     *
     * @throws FontFormatException if it does not have TrueType outlines, or cannot be hinted at all
     */
    HintedFace hintedFace(int index) throws FontFormatException {
        return HintedFace.read(file.directory(index));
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
