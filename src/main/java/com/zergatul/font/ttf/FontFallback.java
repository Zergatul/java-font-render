package com.zergatul.font.ttf;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Supplies faces for characters that the primary face of a line does not have. The application decides which fonts
 * there are, when they are loaded and how long they are cached. The line retains the faces it uses, and the
 * library keeps no separate cache between layouts. The public form of this is a {@link FallbackProvider}.
 *
 * <p>Characters are assigned to faces, since the axes of a variable font do not affect which ones it has.
 * {@link #instance} then selects the design of each face, independent of the primary font and of other candidates. This
 * is the default one unless the fallback selects another, for example with {@link #ofInstances}.
 *
 * <p>By default, every character is resolved on its own, without regard to its neighbors. The first candidate that is
 * usable and maps the code point to a glyph other than 0 wins. To keep combining marks in the same font as their base
 * character, use {@link #with} and {@link FallbackStrategy#COMBINING_SEQUENCE}.
 *
 * <p>The only exception to the default is a variation selector after the character. The first font that explicitly
 * supports the sequence wins then, starting with the primary one. Candidates are therefore also tried if the primary
 * face has the character, but does not support the sequence. If no font supports it, the font is the same as without
 * the selector.
 * <ul>
 * <li>A candidate that cannot be used for lines at all, see {@link FontFace#supportsTextLines}, is skipped as if it did
 *     not have the character. So is one without a supported Unicode mapping.
 * <li>A candidate that has the character is final. If the glyph turns out to be malformed, the layout fails instead of
 *     hiding this behind another font.
 * </ul>
 */
@FunctionalInterface
interface FontFallback {

    /** Has no candidates, so missing characters appear as glyph 0 (.notdef) of the primary face. */
    FontFallback NONE = _ -> List.of();

    /** Creates a fallback from faces that are already loaded, in the order of preference. */
    static FontFallback of(FontFace... faces) {
        return of(List.of(faces));
    }

    /** Creates a fallback from faces that are already loaded, in the order of preference. The list is copied. */
    static FontFallback of(List<FontFace> faces) {
        List<FontFace> candidates = List.copyOf(faces);
        return _ -> candidates;
    }

    /**
     * Creates a fallback from instances of faces that are already loaded, in the order of preference. If a face occurs
     * more than once, the first instance applies, because the others have the same characters.
     */
    static FontFallback ofInstances(FontInstance... instances) {
        Map<FontFace, FontInstance> byFace = new LinkedHashMap<>();
        for (FontInstance instance : instances) {
            byFace.putIfAbsent(instance.face(), instance);
        }
        List<FontFace> candidates = List.copyOf(byFace.keySet());
        return new FontFallback() {
            @Override
            public Iterable<FontFace> candidates(int codePoint) {
                return candidates;
            }

            @Override
            public FontInstance instance(FontFace face) {
                return byFace.get(face);
            }
        };
    }

    /**
     * Creates a fallback that passes every request on to an application, with {@link FallbackStrategy#CHARACTER} until
     * another one is selected. Nothing is remembered here.
     */
    static FontFallback of(FallbackProvider provider) {
        Objects.requireNonNull(provider, "provider");
        return new FontFallback() {
            @Override
            public Iterable<FontFace> candidates(int codePoint) {
                return Objects.requireNonNull(
                        provider.candidates(codePoint), "The fallback provider returned no candidates");
            }

            @Override
            public FontInstance instance(FontFace face) throws FontFormatException {
                return Objects.requireNonNull(
                        provider.instance(face), "The fallback provider returned no instance");
            }
        };
    }

    /**
     * Returns the faces to try for a character, in the order of preference. The iteration stops at the first match, so
     * an iterator can load each font only when it is reached.
     *
     * <p>During a layout, this is called at most once for each different code point that the primary face does not
     * have, and at most once for each different variation sequence that it does not support. The selector is not passed
     * on. If no font supports a sequence, all candidates are tried. It is not called for unpaired surrogates.
     *
     * <p>To avoid loading the same font repeatedly, and to keep neighboring characters from the same font in one run,
     * return the same {@link FontFace} instance every time.
     *
     * <p>With {@link FallbackStrategy#COMBINING_SEQUENCE}, this is called at most once for each different code point in
     * total, and its candidates are iterated at most once. It is then also called for characters that the primary face
     * has, if they are in a sequence with combining marks that this face does not cover. If no font covers it, all
     * candidates for its characters are tried.
     *
     * <p>If a font cannot be loaded, leave it out to try the next one, or throw an unchecked exception to stop the
     * layout. Exceptions are passed on to the caller of the layout.
     */
    Iterable<FontFace> candidates(int codePoint);

    /**
     * Returns the instance of a candidate to use, which is the default one unless this is overridden. The primary font
     * of a line has its own instance, even if it is a candidate as well.
     *
     * <p>During a layout, this is called once for each face that a character of the line comes from, and applies to all
     * of its runs. Reuse the instance for the same settings, because creating one takes some effort.
     *
     * @param face one of the {@link #candidates}
     * @return an instance of exactly this face
     * @throws FontFormatException to stop the layout if the face cannot be used at the settings
     */
    default FontInstance instance(FontFace face) throws FontFormatException {
        return face.defaultInstance();
    }

    /** Returns how the candidates are used, which is {@link FallbackStrategy#CHARACTER} by default. */
    default FallbackStrategy strategy() {
        return FallbackStrategy.CHARACTER;
    }

    /** Returns a fallback with the same candidates and instances, but another strategy. This one stays as it is. */
    default FontFallback with(FallbackStrategy strategy) {
        Objects.requireNonNull(strategy, "strategy");
        if (this == NONE && strategy == FallbackStrategy.CHARACTER) {
            return NONE;
        }
        FontFallback source = this;
        return new FontFallback() {
            @Override
            public Iterable<FontFace> candidates(int codePoint) {
                return source.candidates(codePoint);
            }

            @Override
            public FontInstance instance(FontFace face) throws FontFormatException {
                return source.instance(face);
            }

            @Override
            public FallbackStrategy strategy() {
                return strategy;
            }
        };
    }

    /**
     * Returns the face that shows a character on its own, regardless of the {@link #strategy}. This is the primary one
     * if it has the character, or if no candidate has it either, so that the primary .notdef appears.
     */
    default FontFace select(FontFace primary, int codePoint) {
        if (primary.glyphId(codePoint) != 0 || Character.getType(codePoint) == Character.SURROGATE) {
            return primary;
        }
        for (FontFace candidate : candidates(codePoint)) {
            if (candidate.supportsTextLines() && candidate.glyphId(codePoint) != 0) {
                return candidate;
            }
        }
        return primary;
    }

    /**
     * Returns the face that shows a character followed by a variation selector, also regardless of the
     * {@link #strategy}. If no face supports the sequence, this is the same as {@link #select(FontFace, int)}.
     *
     * @param codePoint not a surrogate
     */
    default FontFace select(FontFace primary, int codePoint, int selector) {
        VariationGlyph own = primary.variation(codePoint, selector);
        if (own.isSupported()) {
            return primary;
        }
        FontFace first = own.glyphId() != 0 ? primary : null; // that has the character
        for (FontFace candidate : candidates(codePoint)) {
            if (!candidate.supportsTextLines()) {
                continue;
            }
            VariationGlyph glyph = candidate.variation(codePoint, selector);
            if (glyph.isSupported()) {
                return candidate;
            }
            if (first == null && glyph.glyphId() != 0) {
                first = candidate;
            }
        }
        return first == null ? primary : first;
    }
}
