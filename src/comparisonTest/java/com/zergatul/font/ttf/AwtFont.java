package com.zergatul.font.ttf;

import java.awt.Font;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.io.ByteArrayInputStream;
import java.io.IOException;

/**
 * Unhinted glyph paths of all faces in a file, as AWT reads them. The library is only involved in finding out whether
 * AWT has the right font, so the paths are an independent reference for its outlines.
 */
final class AwtFont {

    /** The JDK cannot load the font, or it has other faces or glyphs than the font directory. */
    static final class UnsupportedException extends Exception {
        UnsupportedException(String message) {
            super(message);
        }
    }

    private static final FontRenderContext CONTEXT = new FontRenderContext(null, true, true);

    private final Font[] faces;

    private AwtFont(Font[] faces) {
        this.faces = faces;
    }

    static AwtFont load(byte[] file, int faceCount) throws UnsupportedException {
        Font[] faces;
        try {
            faces = Font.createFonts(new ByteArrayInputStream(file));
        } catch (java.awt.FontFormatException | IOException e) {
            throw new UnsupportedException("AWT cannot load it: " + e.getMessage());
        }
        if (faces.length != faceCount) { // AWT leaves out faces without telling which ones.
            throw new UnsupportedException("AWT has " + faces.length + " of " + faceCount + " faces");
        }
        for (int i = 0; i < faces.length; i++) {
            if (isReplaced(faces[i])) {
                faces[i] = null;
            }
        }
        return new AwtFont(faces);
    }

    /** Reading the character mapping can silently replace a face with a system font, even with the same glyph count. */
    private static boolean isReplaced(Font font) {
        String name = font.getPSName();
        font.getMissingGlyphCode(); // Forces AWT to read the mapping.
        return !name.equals(font.getPSName());
    }

    interface Glyphs {
        Shape path(int glyphId);
    }

    /** Returns the paths of a face in font units with y pointing down. */
    Glyphs face(int index, int numGlyphs, int unitsPerEm) throws UnsupportedException {
        Font font = faces[index];
        if (font == null) {
            throw new UnsupportedException("AWT replaced it by a system font");
        }
        if (font.getNumGlyphs() != numGlyphs) {
            throw new UnsupportedException("AWT has " + font.getNumGlyphs() + " of " + numGlyphs + " glyphs");
        }
        Font scaled = font.deriveFont((float) unitsPerEm); // one pixel for each unit
        // Glyphs are selected by ID to avoid shaping or fallback.
        return glyphId -> scaled.createGlyphVector(CONTEXT, new int[] { glyphId }).getGlyphOutline(0);
    }
}
