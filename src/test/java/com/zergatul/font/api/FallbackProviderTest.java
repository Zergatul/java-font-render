package com.zergatul.font.api;

import com.zergatul.font.ttf.FallbackProvider;
import com.zergatul.font.ttf.FallbackStrategy;
import com.zergatul.font.ttf.FontData;
import com.zergatul.font.ttf.FontFace;
import com.zergatul.font.ttf.FontFile;
import com.zergatul.font.ttf.FontFormatException;
import com.zergatul.font.ttf.FontInstance;
import com.zergatul.font.ttf.GlyphKey;
import com.zergatul.font.ttf.GlyphRequest;
import com.zergatul.font.ttf.LayoutCache;
import com.zergatul.font.ttf.ObjectGraph;
import com.zergatul.font.ttf.PlacedTextLine;
import com.zergatul.font.ttf.ScaledFont;
import com.zergatul.font.ttf.TextLine;
import com.zergatul.font.ttf.TextOptions;
import com.zergatul.font.ttf.VariationSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Fallback fonts that an application supplies on demand. At 16 pixels per em, letters of {@link FontData#characters}
 * are 6 pixels wide with 16 units per em, 3 with 32 and 1.5 with 64.
 */
class FallbackProviderTest {

    private static final VariationSettings BOLD = VariationSettings.DEFAULT.with("wght", 900);
    private static final String ACCENT = "\u0301";
    private static final String HEART = "\u2764";
    private static final int BLACK = 0xFF000000;

    /** Remembers every call, and which candidates the library has taken. */
    private static class Recorder implements FallbackProvider {

        final List<String> requests = new ArrayList<>();
        final List<FontFace> taken = new ArrayList<>();
        final List<FontFace> instances = new ArrayList<>();
        private final List<FontFace> faces;

        Recorder(FontFace... faces) {
            this.faces = Arrays.asList(faces);
        }

        @Override
        public Iterable<FontFace> candidates(int codePoint) {
            requests.add(Character.toString(codePoint));
            return () -> new Iterator<>() {
                private int next;

                @Override
                public boolean hasNext() {
                    return next < faces.size();
                }

                @Override
                public FontFace next() {
                    if (!hasNext()) {
                        throw new NoSuchElementException();
                    }
                    taken.add(faces.get(next));
                    return faces.get(next++);
                }
            };
        }

        @Override
        public FontInstance instance(FontFace face) throws FontFormatException {
            instances.add(face);
            return FallbackProvider.super.instance(face);
        }

        TextOptions options() {
            return TextOptions.DEFAULT.withFallbackProvider(this);
        }

        void assertUnused() {
            assertEquals(List.of(), requests);
            assertEquals(List.of(), taken);
            assertEquals(List.of(), instances);
        }
    }

    private final FontFace letters = characters("b", 16);
    private final FontFace small = characters("h", 32);
    private final FontFace tiny = characters("hz", 64);
    private final ScaledFont font = new ScaledFont(letters, 16);

    // Example from docs/public-api.md

    /** Loads each font when it is needed for the first time. Several threads can share it. */
    static final class LazyFallback implements FallbackProvider {

        private final List<Path> files; // in the order of preference
        private final VariationSettings settings; // ignored by fonts that are not variable
        private final Map<Path, Optional<FontFace>> faces = new ConcurrentHashMap<>();
        private final Map<FontFace, FontInstance> instances = new ConcurrentHashMap<>();

        LazyFallback(List<Path> files, VariationSettings settings) {
            this.files = List.copyOf(files);
            this.settings = settings;
        }

        @Override
        public Iterable<FontFace> candidates(int codePoint) {
            return () -> files.stream().map(file -> faces.computeIfAbsent(file, LazyFallback::load))
                    .flatMap(Optional::stream).iterator();
        }

        @Override
        public FontInstance instance(FontFace face) throws FontFormatException {
            FontInstance instance = instances.get(face);
            if (instance == null) {
                instances.putIfAbsent(face, face.instance(settings));
                instance = instances.get(face); // the same one for all threads
            }
            return instance;
        }

        private static Optional<FontFace> load(Path file) {
            try {
                return Optional.of(FontFile.open(file).face(0));
            } catch (IOException e) {
                return Optional.empty(); // report it here, the file is not tried again
            }
        }
    }

    @Test
    void loadsFilesOnlyWhenTheyAreNeeded(@TempDir Path directory) throws IOException {
        Path missing = directory.resolve("missing.ttf");
        Path variable = Files.write(directory.resolve("variable.ttf"), FontData.variable("xyz"));
        Path fixed = Files.write(directory.resolve("fixed.ttf"), FontData.characters("h", 32));
        LazyFallback fallback = new LazyFallback(List.of(missing, variable, fixed), BOLD);
        TextOptions options = TextOptions.DEFAULT.withFallbackProvider(fallback);
        ScaledFont font = new ScaledFont(letters, 100);
        assertEquals(37.5, font.layout("b", options).advanceWidth());
        assertEquals(Set.of(), fallback.faces.keySet());
        assertEquals(37.5 + 70, font.layout("bx", options).advanceWidth(), 1e-9);
        assertEquals(Set.of(missing, variable), fallback.faces.keySet());
        assertEquals(70 + 18.75, font.layout("xh", options).advanceWidth(), 1e-9);
        assertEquals(Set.of(missing, variable, fixed), fallback.faces.keySet());
        Files.delete(fixed); // It is already loaded.
        assertEquals(18.75, font.layout("h", options).advanceWidth());
    }

    // Calls

    @ParameterizedTest
    @EnumSource(FallbackStrategy.class)
    void primaryFontsNeedNoProvider(FallbackStrategy strategy) throws FontFormatException {
        Recorder recorder = new Recorder(small);
        TextOptions options = recorder.options().withFallbackStrategy(strategy);
        ScaledFont text = new ScaledFont(face(FontData.text()), 16);
        for (String string : List.of("", "bbfj b", "b" + ACCENT + ACCENT, "\uD83D\uDE00")) {
            assertEquals(text.layout(string).advanceWidth(), text.layout(string, options).advanceWidth());
        }
        assertThrows(IllegalArgumentException.class, () -> text.layout("h\n", options)); // checked first
        text.layout("b\uD83D", options); // unpaired surrogate
        recorder.assertUnused();
    }

    @ParameterizedTest
    @EnumSource(FallbackStrategy.class)
    void stopsAtTheFirstMatch(FallbackStrategy strategy) throws FontFormatException {
        FontFace unusable = face(FontData.withoutMetrics("h"));
        Recorder recorder = new Recorder(unusable, small, tiny);
        TextOptions options = recorder.options().withFallbackStrategy(strategy);
        assertEquals(6 + 3 + 3, font.layout("bhh", options).advanceWidth());
        assertEquals(List.of("h"), recorder.requests); // once for each character
        assertEquals(List.of(unusable, small), recorder.taken);
        assertEquals(List.of(small), recorder.instances);

        recorder.taken.clear();
        assertEquals(3 + 1.5 + 3, font.layout("hzh", options).advanceWidth()); // Nothing is remembered.
        assertEquals(List.of("h", "h", "z"), recorder.requests);
        assertEquals(List.of(unusable, small, unusable, small, tiny), recorder.taken);
        assertEquals(List.of(small, small, tiny), recorder.instances);

        assertEquals(5, font.layout("?", options).advanceWidth()); // glyph for missing characters
        assertEquals(List.of("h", "h", "z", "?"), recorder.requests);
        assertEquals(3, recorder.instances.size());
    }

    /** They can come from different characters, so the provider also sees those that the primary font has. */
    @Test
    void sequencesUseOneFont() throws FontFormatException {
        FontFace marks = characters(ACCENT, 32);
        FontFace both = characters("b" + ACCENT, 64);
        FontFace last = characters("b" + ACCENT, 16);
        String text = "b" + ACCENT + "b" + ACCENT + ACCENT;
        Recorder recorder = new Recorder(marks, both, last);
        assertEquals(1.5 + 1.5, font.layout(text, recorder.options()).advanceWidth()); // the default
        assertEquals(List.of("b"), recorder.requests);
        assertEquals(List.of(marks, both), recorder.taken);
        assertEquals(List.of(both), recorder.instances);

        recorder = new Recorder(marks, both, last);
        assertEquals(6 + 6, font.layout(text, recorder.options().withFallbackStrategy(FallbackStrategy.CHARACTER))
                .advanceWidth());
        assertEquals(List.of(ACCENT), recorder.requests);
        assertEquals(List.of(marks), recorder.taken);

        // Without a font for both, each candidate is still only taken once for a character.
        recorder = new Recorder(marks);
        assertEquals(6 + 6, font.layout(text, recorder.options()).advanceWidth());
        assertEquals(List.of("b", ACCENT), recorder.requests);
        assertEquals(List.of(marks, marks), recorder.taken);
        assertEquals(List.of(marks), recorder.instances);
    }

    @Test
    void strategiesAlsoApplyToLists() throws FontFormatException {
        List<FontFace> faces = List.of(characters(ACCENT, 32), characters("b" + ACCENT, 64));
        FallbackProvider provider = _ -> faces;
        TextOptions options = TextOptions.DEFAULT;
        TextOptions separate = options.withFallbackStrategy(FallbackStrategy.CHARACTER);
        String text = "b" + ACCENT;
        for (TextOptions option : List.of(options.withFallback(faces), options.withFallbackProvider(provider),
                separate.withFallback(faces).withFallbackStrategy(FallbackStrategy.COMBINING_SEQUENCE))) {
            assertEquals(1.5, font.layout(text, option).advanceWidth());
        }
        for (TextOptions option : List.of(separate.withFallback(faces), separate.withFallbackProvider(provider),
                options.withFallback(faces).withFallbackStrategy(FallbackStrategy.CHARACTER),
                separate.withFallback(faces).withKerning(true).withSamples(4).withSubpixelSteps(1))) {
            assertEquals(6, font.layout(text, option).advanceWidth());
        }
        // The last source counts.
        TextOptions both = options.withFallbackProvider(_ -> fail()).withFallback(List.of(small));
        assertEquals(3, font.layout("h", both).advanceWidth());
        assertEquals(1.5, font.layout("h", both.withFallbackProvider(_ -> List.of(tiny))).advanceWidth());
        assertEquals(5, font.layout("h", options.withFallbackProvider(_ -> fail()).withFallback(List.of()))
                .advanceWidth());
    }

    @ParameterizedTest
    @EnumSource(FallbackStrategy.class)
    void prefersFontsWithTheVariation(FallbackStrategy strategy) throws FontFormatException {
        ScaledFont primary = new ScaledFont(characters("b" + HEART, 16), 16);
        FontFace plain = characters(HEART, 32);
        FontFace emoji = face(FontData.withSelector(HEART.codePointAt(0), 0xFE0F, 64));
        Recorder recorder = new Recorder(plain, emoji, small);
        TextOptions options = recorder.options().withFallbackStrategy(strategy);
        assertEquals(6, primary.layout(HEART, options).advanceWidth());
        recorder.assertUnused();

        assertEquals(6 + 1.5 + 1.5, primary.layout(HEART + HEART + "\uFE0F" + HEART + "\uFE0F", options)
                .advanceWidth());
        assertEquals(List.of(HEART), recorder.requests); // without the selector
        assertEquals(List.of(plain, emoji), recorder.taken);

        recorder.taken.clear();
        assertEquals(6, primary.layout(HEART + "\uFE0E", options).advanceWidth()); // No font supports this one.
        assertEquals(List.of(plain, emoji, small), recorder.taken);
        // If the primary font does not have the character, the first one with the variation still wins.
        assertEquals(1.5, font.layout(HEART + "\uFE0F", options).advanceWidth());
        assertEquals(3, font.layout(HEART + "\uFE0E", options).advanceWidth());
    }

    // Variable fonts

    /** The primary font and each fallback font have settings of their own. Not all of them are variable. */
    @Test
    void selectsAnInstanceForEachFont() throws FontFormatException {
        FontFace primary = face(FontData.variable("abc"));
        FontFace other = face(FontData.variable("xyz"));
        FontInstance named = other.namedInstance(0);
        List<FontFace> requests = new ArrayList<>();
        TextOptions options = TextOptions.DEFAULT.withFallbackProvider(new FallbackProvider() {
            @Override
            public Iterable<FontFace> candidates(int codePoint) {
                return List.of(primary, other, small);
            }

            @Override
            public FontInstance instance(FontFace face) throws FontFormatException {
                requests.add(face);
                return face == other ? named : face.instance(BOLD);
            }
        });
        TextLine line = new ScaledFont(primary, 100).layout("axahx" + ACCENT + "?", options);
        assertEquals(List.of(other, small), requests); // once for each, and not for the primary font
        assertEquals(60 + 70 + 60 + 18.75 + 70 + 60, line.advanceWidth(), 1e-9);
        List<GlyphKey> keys = keys(line);
        assertEquals(keys(new ScaledFont(named, 100).layout("x")).getFirst(), keys.get(1));
        assertNotEquals(keys(new ScaledFont(other, 100).layout("x")).getFirst(), keys.get(1));
        assertTrue(keys.get(3).isFrom(small));
        assertTrue(ObjectGraph.reachable(line).contains(named));

        // Both ways to draw show the box at its greater width.
        line = new ScaledFont(primary, 100).layout("x", options);
        assertArrayEquals(new ScaledFont(named, 100).layout("x").toImage(BLACK).pixels(),
                line.toImage(BLACK).pixels());
        GlyphRequest request = requests(line).getFirst();
        assertEquals(20, request.rasterize().width());

        // A list always uses the default settings.
        assertEquals(60, new ScaledFont(primary, 100)
                .layout("x", TextOptions.DEFAULT.withFallback(List.of(other))).advanceWidth(), 1e-9);
    }

    @Test
    void cachesFollowEveryAnswer() throws FontFormatException {
        FontFace other = face(FontData.variable("xyz"));
        VariationSettings[] settings = { VariationSettings.DEFAULT };
        TextOptions options = TextOptions.DEFAULT.withFallbackProvider(new FallbackProvider() {
            @Override
            public Iterable<FontFace> candidates(int codePoint) {
                return settings[0] == null ? List.of() : List.of(other);
            }

            @Override
            public FontInstance instance(FontFace face) throws FontFormatException {
                return face.instance(settings[0]);
            }
        });
        LayoutCache cache = new LayoutCache();
        for (int round = 0; round < 2; round++) {
            for (VariationSettings selected : Arrays.asList(VariationSettings.DEFAULT, BOLD, null, BOLD)) {
                settings[0] = selected;
                TextLine expected = font.layout("bxyx" + ACCENT, options);
                TextLine actual = font.layout("bxyx" + ACCENT, options, cache);
                assertEquals(expected.advanceWidth(), actual.advanceWidth());
                assertEquals(keys(expected), keys(actual));
                assertArrayEquals(expected.toImage(BLACK).pixels(), actual.toImage(BLACK).pixels());
            }
        }
        cache.remove(other);
        assertFalse(ObjectGraph.reachable(cache).contains(other));
    }

    // Lifetime

    @Test
    void nothingUsesTheProviderAfterTheLayout() throws FontFormatException {
        boolean[] isClosed = new boolean[1];
        FontFace unused = characters("q", 16);
        FallbackProvider provider = new FallbackProvider() {
            @Override
            public Iterable<FontFace> candidates(int codePoint) {
                assertFalse(isClosed[0]);
                return () -> {
                    Iterator<FontFace> faces = List.of(unused, small).iterator();
                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            assertFalse(isClosed[0]);
                            return faces.hasNext();
                        }

                        @Override
                        public FontFace next() {
                            assertFalse(isClosed[0]);
                            return faces.next();
                        }
                    };
                };
            }

            @Override
            public FontInstance instance(FontFace face) throws FontFormatException {
                assertFalse(isClosed[0]);
                return face.instance(BOLD);
            }
        };
        TextOptions options = TextOptions.DEFAULT.withFallbackProvider(provider);
        LayoutCache cache = new LayoutCache();
        TextLine line = font.layout("bh" + ACCENT, options, cache);
        isClosed[0] = true;

        PlacedTextLine placed = line.place(0.3, 0);
        assertTrue(placed.colorInkBounds().isPresent());
        assertTrue(line.toImage(BLACK).width() > 0);
        List<GlyphRequest> requests = requests(line);
        List<Object> masks = new ArrayList<>();
        requests.forEach(request -> masks.add(request.rasterize()));
        for (Object kept : List.of(line, placed, cache, requests, keys(line), masks)) {
            Set<Object> reachable = ObjectGraph.reachable(kept);
            assertFalse(reachable.contains(provider));
            assertFalse(reachable.contains(unused));
        }
        assertTrue(ObjectGraph.reachable(line).contains(small));
        assertTrue(ObjectGraph.reachable(options).contains(provider));
        assertFalse(ObjectGraph.reachable(options.withFallback(List.of())).contains(provider));
        assertFalse(ObjectGraph.reachable(TextOptions.DEFAULT).contains(provider));
        assertThrows(AssertionError.class, () -> font.layout("h", options, cache)); // This test would notice a call.
    }

    /** The options only have to be shared safely by the provider. */
    @Test
    void threadsCanShareAProviderThatSupportsIt(@TempDir Path directory) throws Exception {
        List<Path> files = List.of(Files.write(directory.resolve("1.ttf"), FontData.variable("xyz")),
                Files.write(directory.resolve("2.ttf"), FontData.characters("hz", 32)));
        String text = "bxh" + ACCENT + "y?h";
        int[] expected = font.layout(text, TextOptions.DEFAULT.withFallbackProvider(new LazyFallback(files, BOLD)))
                .toImage(BLACK).pixels();
        int threads = 4;
        try (ExecutorService executor = Executors.newFixedThreadPool(threads)) {
            for (int round = 0; round < 20; round++) {
                TextOptions options = TextOptions.DEFAULT.withFallbackProvider(new LazyFallback(files, BOLD));
                CyclicBarrier start = new CyclicBarrier(threads);
                List<Future<List<GlyphKey>>> results = new ArrayList<>();
                for (int i = 0; i < threads; i++) {
                    results.add(executor.submit(() -> {
                        start.await();
                        TextLine line = font.layout(text, options);
                        assertArrayEquals(expected, line.toImage(BLACK).pixels());
                        return keys(line);
                    }));
                }
                for (Future<List<GlyphKey>> result : results) {
                    assertEquals(results.getFirst().get(), result.get()); // Every font was only loaded once.
                }
            }
        }
    }

    // Errors

    @ParameterizedTest
    @EnumSource(FallbackStrategy.class)
    void passesOnProblems(FallbackStrategy strategy) throws FontFormatException {
        LayoutCache cache = new LayoutCache();
        RuntimeException problem = new RuntimeException();
        List<FontFace> supplied = new ArrayList<>(List.of(small));
        boolean[] isBroken = { true };
        TextOptions options = TextOptions.DEFAULT.withFallbackStrategy(strategy).withFallbackProvider(_ -> {
            if (isBroken[0]) {
                throw problem;
            }
            return supplied;
        });
        assertSame(problem, assertThrows(RuntimeException.class, () -> font.layout("bh", options, cache)));
        assertEquals(6, font.layout("b", options, cache).advanceWidth());
        isBroken[0] = false;
        assertEquals(6 + 3, font.layout("bh", options, cache).advanceWidth()); // It is asked again.

        supplied.addFirst(null);
        assertThrows(NullPointerException.class, () -> font.layout("h", options));
        TextOptions nothing = TextOptions.DEFAULT.withFallbackStrategy(strategy).withFallbackProvider(_ -> null);
        assertThrows(NullPointerException.class, () -> font.layout("h", nothing));
    }

    /** A font that has the character is final. Hiding its problem behind another font would be confusing. */
    @Test
    void malformedGlyphsDoNotSelectTheNextFont() {
        TextOptions options = new Recorder(face(FontData.text()), characters("x", 16)).options();
        assertThrows(FontFormatException.class, () -> font.layout("x", options));
    }

    @Test
    void rejectsUnusableInstances() throws FontFormatException {
        FontFace broken = face(FontData.withMalformed("gvar"));
        FontInstance wrong = new ScaledFont(letters, 16).instance();
        assertThrows(FontFormatException.class, () -> font.layout("a", withInstance(broken, broken, BOLD)));
        assertTrue(font.layout("b", withInstance(broken, broken, BOLD)).advanceWidth() > 0); // not needed
        assertTrue(font.layout("a", withInstance(broken, broken, VariationSettings.DEFAULT)).advanceWidth() > 0);
        assertThrows(IllegalStateException.class,
                () -> font.layout("h", withInstance(small, wrong.face(), VariationSettings.DEFAULT)));
        assertThrows(NullPointerException.class, () -> font.layout("h", withInstance(small, null, BOLD)));
    }

    /** @param selected face whose instance is returned for the candidate, or null for no instance */
    private static TextOptions withInstance(FontFace candidate, FontFace selected, VariationSettings settings) {
        return TextOptions.DEFAULT.withFallbackProvider(new FallbackProvider() {
            @Override
            public Iterable<FontFace> candidates(int codePoint) {
                return List.of(candidate);
            }

            @Override
            public FontInstance instance(FontFace face) throws FontFormatException {
                assertSame(candidate, face);
                return selected == null ? null : selected.instance(settings);
            }
        });
    }

    @Test
    void rejectsMissingArguments() {
        assertThrows(NullPointerException.class, () -> TextOptions.DEFAULT.withFallbackProvider(null));
        assertThrows(NullPointerException.class, () -> TextOptions.DEFAULT.withFallbackStrategy(null));
        assertThrows(NullPointerException.class, () -> TextOptions.DEFAULT.withFallback(null)); // not ambiguous
    }

    // Helpers

    private static List<GlyphKey> keys(TextLine line) throws FontFormatException {
        List<GlyphKey> keys = new ArrayList<>();
        line.drawDeferred(0, 0, glyph -> glyph.layers().forEach(layer -> keys.add(layer.key())));
        return keys;
    }

    private static List<GlyphRequest> requests(TextLine line) throws FontFormatException {
        List<GlyphRequest> requests = new ArrayList<>();
        line.drawDeferred(0, 0, glyph -> glyph.layers().forEach(layer -> requests.add(layer.request())));
        return requests;
    }

    private static FontFace characters(String characters, int unitsPerEm) {
        return face(FontData.characters(characters, unitsPerEm));
    }

    private static FontFace face(byte[] data) {
        try {
            return FontFile.parse(data).face(0);
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }
}
