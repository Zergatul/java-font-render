package com.zergatul.font.ttf;

import java.util.List;

/**
 * One glyph of a line that is about to be drawn, from {@link TextLine#drawDeferred}. It has everything except for the
 * pixels.
 *
 * <p>Use it only within the callback that receives it, because it refers to the font. What you can keep are the
 * {@link DeferredLayer#key() key} and the {@link DeferredLayer#request() request} of a layer.
 */
public final class DeferredGlyph {

    private final int segmentIndex;
    private final int textIndex;
    private final List<DeferredLayer> layers;

    /** @param layers unmodifiable, at least one */
    DeferredGlyph(TextLine.LineGlyph glyph, List<DeferredLayer> layers) {
        segmentIndex = glyph.segmentIndex();
        textIndex = glyph.textIndex();
        this.layers = layers;
    }

    /**
     * {@return the index of the segment in {@link SegmentedText#segments()} that the glyph belongs to} It is always 0
     * if the text is a single string.
     */
    public int segmentIndex() {
        return segmentIndex;
    }

    /**
     * {@return the index in {@link SegmentedText#text()} of the first UTF-16 code unit that the glyph stands for} A
     * ligature stands for several characters. If the font uses several glyphs for a character, they have the same
     * index.
     */
    public int textIndex() {
        return textIndex;
    }

    /**
     * {@return the layers from bottom to top, of which there is at least one} Glyphs without colors of their own have
     * exactly one. The list is unmodifiable and also contains layers without any pixels, such as those of spaces.
     *
     * <p>To avoid showing a part of a glyph, draw nothing until the masks of all layers are there.
     */
    public List<DeferredLayer> layers() {
        return layers;
    }
}
