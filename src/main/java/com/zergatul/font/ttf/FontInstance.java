package com.zergatul.font.ttf;

import java.util.Optional;

/**
 * Outlines of a face at one position in its design space, see {@link FontFace#instance(VariationSettings)}. It is
 * immutable and does not affect the face or its other instances. Everything that does not depend on the glyph is
 * calculated once, so keep the instance for drawing several of them.
 *
 * <p>Only outlines vary so far. Metrics, kerning and lines of text come from the face and are those of the default
 * instance, so advance widths do not have to fit these outlines.
 */
final class FontInstance {

    private final FontFace face;
    private final NormalizedCoordinates coordinates;
    private final Optional<CharStringTable> charStrings; // unless the outlines are those of the face itself

    FontInstance(FontFace face, NormalizedCoordinates coordinates, Optional<CharStringTable> charStrings) {
        this.face = face;
        this.coordinates = coordinates;
        this.charStrings = charStrings;
    }

    FontFace face() {
        return face;
    }

    /** Returns the position in the design space, which has no axes if the font is not variable. */
    NormalizedCoordinates coordinates() {
        return coordinates;
    }

    /**
     * Returns the outline of a glyph in font units. It is of the same kind as that of {@link FontFace#outline}, and is
     * created on every request.
     *
     * @throws FontFormatException       if the glyph is malformed, which can depend on the position
     * @throws IndexOutOfBoundsException if the font has no such glyph
     */
    FaceOutline outline(int glyphId) throws FontFormatException {
        return charStrings.isPresent()
                ? CffGlyphOutline.read(charStrings.get(), glyphId, face.unitsPerEm()) : face.outline(glyphId);
    }
}
