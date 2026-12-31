package com.zergatul.font.ttf;

/**
 * Supplies fonts on demand for characters that the primary font does not have, see
 * {@link TextOptions#withFallbackProvider}. The application decides which fonts there are, when they are loaded and how
 * long they are kept. For fonts that are already loaded, {@link TextOptions#withFallback} is simpler.
 *
 * {@snippet :
 * Map<Path, Optional<FontFace>> loaded = new ConcurrentHashMap<>(); // belongs to the application
 * FallbackProvider provider = codePoint -> () -> files.stream()
 *         .map(file -> loaded.computeIfAbsent(file, this::load)) // empty if the file is not usable
 *         .flatMap(Optional::stream).iterator();
 * }
 *
 * <p><strong>When it is called.</strong> Only {@link ScaledFont#layout(SegmentedText, TextOptions) layout} uses the
 * provider, on the thread that calls it and before it returns. It is not called if the primary font has everything.
 * Lines, everything that is drawn with them and a {@link LayoutCache} never call it and do not refer to it. They only
 * keep fonts that were chosen. The {@link TextOptions} do refer to the provider.
 *
 * <p><strong>Threads.</strong> The library does not synchronize any calls. If several threads lay out text at the same
 * time with options that have the same provider, it has to support concurrent calls of its methods, and so do the
 * collections it returns. Each iterator is only used by the layout that requested it.
 *
 * <p><strong>Errors.</strong> If a font cannot be loaded, leave it out to try the next one, or throw an unchecked
 * exception to stop the layout. Exceptions are passed on to the caller of the layout, and nothing remembers them. Null
 * is not allowed as a result or candidate.
 */
@FunctionalInterface
public interface FallbackProvider {

    /**
     * Returns the fonts to try for a character, in the order of preference. The iteration stops at the first match, so
     * an iterator can load each font only when it is reached.
     *
     * <p>A candidate matches if it has a glyph for the character, and with
     * {@link FallbackStrategy#COMBINING_SEQUENCE} also for the combining marks that belong to it. If a variation
     * selector follows the character, one that supports this variation is preferred, and all candidates are tried to
     * find it. Candidates without usable outlines, advance widths or characters are skipped. A malformed glyph stops
     * the layout instead of selecting another font.
     *
     * <p>The candidates do not have to depend on the character. Those that do not have it are ignored. This is also
     * called for characters that the primary font has, if it does not support their variation or lacks one of their
     * marks. Nothing is remembered between layouts. Within one, this is called
     * <ul>
     * <li>with {@link FallbackStrategy#COMBINING_SEQUENCE} at most once for each different character, whose candidates
     *     are iterated at most once
     * <li>with {@link FallbackStrategy#CHARACTER} at most once for each different character without a variation
     *     selector, and at most once for each different variation
     * </ul>
     *
     * <p>Always return the same {@link FontFace} object for the same font. Another one counts as another font, so there
     * is neither kerning between their glyphs nor any reuse of masks and caches.
     *
     * @param codePoint Unicode character without its variation selector, never an unpaired surrogate
     * @return the fonts to try, or an empty collection if there are none
     */
    Iterable<FontFace> candidates(int codePoint);

    /**
     * Selects the settings of a variable font. Unless this is overridden, every font has its default ones. For example,
     * this provider uses all fonts at a weight of 600 if they have an axis for it:
     *
     * {@snippet :
     * public FontInstance instance(FontFace face) throws FontFormatException {
     *     FontInstance instance = instances.get(face); // creating one takes some effort
     *     if (instance == null) {
     *         instance = face.instance(VariationSettings.DEFAULT.with("wght", 600));
     *         instances.put(face, instance);
     *     }
     *     return instance;
     * }
     * }
     *
     * <p>During a layout, this is called once for each font that was chosen for any character, and applies to all of
     * its glyphs. It is not called for the primary font, which keeps its own settings even if it is also a candidate.
     *
     * @param face one of the {@link #candidates}
     * @return an instance of exactly this face. For another one, the layout fails with an
     *         {@link IllegalStateException}.
     * @throws FontFormatException to stop the layout if the font cannot be used at the settings
     */
    default FontInstance instance(FontFace face) throws FontFormatException {
        return face.defaultInstance();
    }
}
