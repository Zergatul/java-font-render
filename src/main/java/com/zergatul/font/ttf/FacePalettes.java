package com.zergatul.font.ttf;

import java.util.HashMap;
import java.util.Map;

/**
 * Palettes that were selected for single faces. All others use their first one. It does not refer to the faces, so it
 * does not keep them in memory.
 *
 * @param indices palette for each face, without those that use the first one. The map is unmodifiable.
 */
record FacePalettes(Map<FontFace.Key, Integer> indices) implements PaletteSelection {

    /** All faces use their first palette. */
    static final FacePalettes NONE = new FacePalettes(Map.of());

    FacePalettes {
        indices = Map.copyOf(indices);
    }

    /** Returns the same selection with another palette for one face. The caller makes sure that it exists. */
    FacePalettes with(FontFace face, int index) {
        Map<FontFace.Key, Integer> changed = new HashMap<>(indices);
        if (index == 0) {
            changed.remove(face.key());
        } else {
            changed.put(face.key(), index);
        }
        return new FacePalettes(changed);
    }

    @Override
    public int paletteIndex(FontFace face) {
        return indices.getOrDefault(face.key(), 0);
    }
}
