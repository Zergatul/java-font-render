package com.zergatul.font.ttf;

import com.zergatul.font.ttf.OutlineCache.CachedGlyph;
import com.zergatul.font.ttf.TextLine.LineGlyph;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

import static com.zergatul.font.ttf.GsubSubstitutionTest.gsub;
import static com.zergatul.font.ttf.GsubSubstitutionTest.ligatures;
import static com.zergatul.font.ttf.LayoutTableTest.lookup;
import static com.zergatul.font.ttf.OutlineCache.ENTRY_BYTES;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Lines and single glyphs with outlines and metrics from a cache, compared to those that are read from the font.
 *
 * <p>Unless noted otherwise, the fonts have the characters and metrics of {@link TextLineTest} at one pixel per unit.
 * An {@link OutlineProvider} supplies their outlines and records every request.
 */
class OutlineCacheTest {

    private static final int BOX = 1; // "b", advance 6
    private static final int HOOK = 2; // "j", advance 3
    private static final int SPACE = 3; // " ", advance 4
    private static final int WIDE = 6; // "f", advance 4

    private static final long LARGE = 1 << 20;
    private static final VariationSettings BOLD = VariationSettings.DEFAULT.with("wght", 900);
    private static final VariationSettings MEDIUM = VariationSettings.DEFAULT.with("wght", 650);

    /** Returns triangles, except for the space. More points at the end do not change the shape. */
    private static final class CountingProvider implements OutlineProvider {

        private static final long TRIANGLE_BYTES = 4 + 3 + 6 * 8;

        private final List<Integer> requests = new ArrayList<>();
        private int points = 3;

        @Override
        public GlyphOutline outline(int glyphId) throws FontFormatException {
            requests.add(glyphId);
            if (glyphId == SPACE) {
                return CffFaceTest.empty(glyphId);
            }
            boolean[] onCurve = new boolean[points];
            Arrays.fill(onCurve, true);
            double[] xs = new double[points];
            double[] ys = new double[points];
            xs[1] = glyphId;
            ys[2] = 5;
            return new GlyphOutline(new int[] { points - 1 }, onCurve, xs, ys, false, glyphId);
        }
    }

    private final CountingProvider provider = new CountingProvider();
    private final FontFace face = face(provider);
    private final FontInstance instance = face.defaultInstance();

    // Reuse

    @Test
    void linesAndSingleGlyphsShareTheirOutlines() throws FontFormatException {
        OutlineCache cache = new OutlineCache(LARGE);
        TextLine first = layOut(cache, 16, "bjb j");
        assertEquals(List.of(BOX, HOOK, SPACE), provider.requests);
        TextLine second = layOut(cache, 40.5, "jbf");
        assertEquals(List.of(BOX, HOOK, SPACE, WIDE), provider.requests);
        assertSame(first.glyphs().get(0).outline(), second.glyphs().get(1).outline());
        assertEquals(List.of(0L, 6L, 9L, 15L, 19L), first.glyphs().stream().map(LineGlyph::x).toList());
        assertEquals(List.of(0L, 3L, 9L), second.glyphs().stream().map(LineGlyph::x).toList());

        CachedGlyph glyph = cache.glyph(instance, BOX);
        assertSame(first.glyphs().get(0).outline(), glyph.outline());
        assertEquals(6, glyph.metrics().orElseThrow().advanceWidth());
        cache.glyph(instance, 9);
        assertEquals(1, layOut(cache, 16, "\uD83D\uDE00").glyphs().size()); // requested as a single glyph before
        assertEquals(List.of(BOX, HOOK, SPACE, WIDE, 9), provider.requests);
        assertEquals(5, cache.size());

        // Requests without the cache are not affected.
        instance.outline(BOX);
        TextLine.layOut(new ScaledFont(face, 16), "b");
        assertEquals(List.of(BOX, HOOK, SPACE, WIDE, 9, BOX, BOX), provider.requests);
    }

    @Test
    void ligaturesCountWithTheirFinalGlyph() throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.put("GSUB", gsub(lookup(4, 0, ligatures(new int[] { WIDE, BOX, HOOK }))));
        ScaledFont font = new ScaledFont(face(provider, tables), 16);
        OutlineCache cache = new OutlineCache(LARGE);
        for (Substitutions substitutions : List.of(Substitutions.STANDARD, Substitutions.NONE)) {
            TextLine line = TextLine.layOut(font, "bjf", Kerning.NONE, substitutions, MarkPositioning.NONE, cache);
            assertEquals(substitutions == Substitutions.NONE ? List.of(BOX, HOOK, WIDE) : List.of(WIDE, WIDE),
                    line.glyphs().stream().map(LineGlyph::glyphId).toList());
        }
        assertEquals(List.of(WIDE, BOX, HOOK), provider.requests);
    }

    @Test
    void facesHaveTheirOwnEntries() throws FontFormatException {
        OutlineCache cache = new OutlineCache(LARGE);
        CountingProvider other = new CountingProvider();
        FontFace replaced = face.withOutlines(other); // the same tables
        cache.glyph(instance, BOX);
        cache.glyph(replaced.defaultInstance(), BOX);
        cache.glyph(replaced.instance(VariationSettings.DEFAULT), BOX);
        assertEquals(List.of(BOX), provider.requests);
        assertEquals(List.of(BOX), other.requests);
        assertEquals(2, cache.size());
    }

    /** Even a cache that cannot keep anything does not make a line read a glyph again. */
    @Test
    void linesReadEveryGlyphOnceWithoutSpace() throws FontFormatException {
        for (long maxBytes : new long[] { 0, 1, ENTRY_BYTES, ENTRY_BYTES + CountingProvider.TRIANGLE_BYTES }) {
            OutlineCache cache = new OutlineCache(maxBytes);
            provider.requests.clear();
            TextLine line = layOut(cache, 16, "bjb jb");
            assertEquals(List.of(BOX, HOOK, SPACE), provider.requests);
            assertSame(line.glyphs().get(0).outline(), line.glyphs().get(5).outline());
            assertEquals(28, line.advanceWidth());
            assertTrue(cache.bytes() <= maxBytes);
            assertEquals(maxBytes < ENTRY_BYTES ? 0 : 1, cache.size());
        }
    }

    // Comparison with reading the font

    @Test
    void linesAreTheSame() throws FontFormatException {
        Map<String, byte[]> malformed = GvarFaceTest.tables();
        malformed.put("gvar", GvarFaceTest.gvar(2)); // provides the metrics of glyph 7 as well
        Map<String, byte[]> legacy = TextLineTest.tables();
        // Composite glyphs, moved origins, blended curves, marks, ligatures, kerning, and problems with metrics
        for (List<Map<String, byte[]>> fonts : List.of(
                List.of(GvarFaceTest.tables(), VariableTextTest.tables("xyz")),
                List.of(VariableTextTest.tables("abc"), GvarFaceTest.tables()),
                List.of(malformed, legacy),
                List.of(legacy, CffFaceTest.toCff("CFF ", legacy, 3)),
                List.of(CffFaceTest.toCff("CFF2", legacy, 1), malformed))) {
            FontFace primary = FontFaceTest.face(fonts.getFirst());
            FontFace other = FontFaceTest.face(fonts.getLast());
            for (long maxBytes : new long[] { 0, 3 * ENTRY_BYTES, LARGE }) {
                OutlineCache cache = new OutlineCache(maxBytes);
                for (int pass = 0; pass < 2; pass++) {
                    for (VariationSettings settings : List.of(VariationSettings.DEFAULT, BOLD, MEDIUM)) {
                        for (String text : List.of("", "ab" + "\u0301" + " cd", "xya\u0302\u0301bbjf\u0301. ab")) {
                            String line = describe(primary, other, settings, text, Optional.of(cache));
                            assertEquals(describe(primary, other, settings, text, Optional.empty()), line);
                        }
                        assertTrue(cache.bytes() <= maxBytes);
                    }
                }
                assertEquals(maxBytes == 0, cache.size() == 0);
            }
        }
    }

    /** Lays out a line with new instances, and returns everything about it or the reason why it is not possible. */
    private static String describe(FontFace primary, FontFace other, VariationSettings settings, String text,
            Optional<OutlineCache> cache) throws FontFormatException {
        ScaledFont font = new ScaledFont(primary.instance(settings), 20);
        FontFallback fallback = FontFallback.ofInstances(other.instance(settings));
        StringBuilder result = new StringBuilder();
        List<PairAdjustment> trace = new ArrayList<>();
        TextLine line;
        try {
            line = cache.isPresent()
                    ? TextLine.layOut(font, fallback, text, Kerning.AUTO, Substitutions.STANDARD,
                            MarkPositioning.GPOS_STACKED, "latn", "dflt", trace::add, cache.get())
                    : TextLine.layOut(font, fallback, text, Kerning.AUTO, Substitutions.STANDARD,
                            MarkPositioning.GPOS_STACKED, "latn", "dflt", trace::add);
        } catch (FontFormatException e) {
            return e.getMessage() + trace;
        }
        for (LineGlyph glyph : line.glyphs()) {
            FaceOutline outline = glyph.outline();
            result.append(line.runs().indexOf(glyph.run())).append(' ').append(glyph.run().x()).append(' ')
                    .append(glyph.characters()).append(glyph.isExpanded()).append(glyph.glyphId()).append(' ')
                    .append(CffFaceTest.path(outline)).append(outline.metricsGlyphId()).append(' ').append(glyph.x())
                    .append(' ').append(glyph.advanceWidth()).append(' ').append(glyph.kerning()).append(' ')
                    .append(glyph.xPlacement()).append(' ').append(glyph.yPlacement()).append(glyph.positioning())
                    .append(glyph.isZeroWidthMark()).append(glyph.attachment())
                    .append(glyph.font().instance().metrics(outline)).append('\n');
        }
        return result.append(trace).append(line.advanceWidth()).append(line.place(0.3, 9, GlyphPositioning.UNRESTRICTED)
                .inkBounds()).toString();
    }

    @Test
    void singleGlyphsAreTheSame() throws FontFormatException {
        Map<String, byte[]> malformed = GvarFaceTest.tables();
        malformed.put("gvar", GvarFaceTest.gvar(2));
        for (Map<String, byte[]> tables : List.of(
                GvarFaceTest.tables(), malformed, VariableTextTest.tables("abc"), TextLineTest.tables())) {
            FontFace font = FontFaceTest.face(tables);
            OutlineCache cache = new OutlineCache(LARGE);
            for (int pass = 0; pass < 2; pass++) {
                for (VariationSettings settings : List.of(BOLD, VariationSettings.DEFAULT, MEDIUM)) {
                    FontInstance expected = font.instance(settings);
                    FontInstance actual = font.instance(settings);
                    for (int glyphId = 0; glyphId < font.numGlyphs(); glyphId++) {
                        int id = glyphId;
                        FaceOutline outline;
                        try {
                            outline = expected.outline(id);
                        } catch (FontFormatException e) {
                            assertEquals(e.getMessage(), assertThrows(
                                    FontFormatException.class, () -> cache.glyph(actual, id)).getMessage());
                            continue;
                        }
                        CachedGlyph glyph = cache.glyph(actual, id);
                        assertEquals(CffFaceTest.path(outline), CffFaceTest.path(glyph.outline()));
                        assertEquals(outline.metricsGlyphId(), glyph.outline().metricsGlyphId());
                        assertEquals(expected.metrics(outline), glyph.metrics());
                        assertEquals(expected.metrics(outline), actual.metrics(glyph.outline()));
                    }
                    for (int id : new int[] { -1, font.numGlyphs() }) {
                        assertThrows(IndexOutOfBoundsException.class, () -> cache.glyph(actual, id));
                    }
                }
            }
        }
    }

    // Instances

    /** The variations become unreadable after the first line, so nothing can depend on reading them again. */
    @Test
    void equivalentInstancesDoNotReadAnything() throws FontFormatException {
        Map<String, byte[]> tables = GvarFaceTest.tables();
        byte[] file = FontFaceTest.collection(tables);
        FontFace font = new FontFile(new FontReader(file)).face(0);
        OutlineCache cache = new OutlineCache(LARGE);
        FontInstance first = font.instance(BOLD);
        TextLine expected = layOut(first, "abcd a", cache);
        List<Optional<InstanceMetrics>> metrics = metrics(first, expected);

        int start = 16 + 12 + 16 * tables.size();
        for (Map.Entry<String, byte[]> table : tables.entrySet()) {
            if (table.getKey().equals("gvar")) {
                Arrays.fill(file, start, start + table.getValue().length, (byte) 0xFF);
            }
            start += table.getValue().length;
        }
        FontInstance second = font.instance(BOLD);
        assertNotSame(first, second);
        assertThrows(FontFormatException.class, () -> second.outline(1));
        assertThrows(FontFormatException.class, () -> layOut(second, "abcd a", new OutlineCache(LARGE)));

        TextLine actual = layOut(second, "abcd a", cache);
        assertEquals(expected.advanceWidth(), actual.advanceWidth());
        assertSame(second, actual.runs().getFirst().font().instance());
        List<Integer> visible = List.of(0, 1, 2, 3, 5); // An empty outline does not have the metrics.
        for (int i : visible) {
            FaceOutline outline = actual.glyphs().get(i).outline();
            assertEquals(metrics.get(i), second.metrics(outline));
            assertEquals(CffFaceTest.path(expected.glyphs().get(i).outline()), CffFaceTest.path(outline));
            // Both instances only recognize their own outlines, and so does any other.
            assertEquals(metrics.get(i), first.metrics(expected.glyphs().get(i).outline()));
            assertTrue(first.metrics(outline).orElseThrow().advanceProblem().isPresent());
            assertTrue(font.instance(BOLD).metrics(outline).orElseThrow().advanceProblem().isPresent());
            assertTrue(font.instance(MEDIUM).metrics(outline).orElseThrow().advanceProblem().isPresent());
        }
        assertSame(actual.glyphs().get(0).outline(), actual.glyphs().get(5).outline());
        assertEquals(metrics.get(4), cache.glyph(second, 2).metrics());

        // Another position has nothing in common with it.
        assertThrows(FontFormatException.class, () -> cache.glyph(font.instance(MEDIUM), 1));
        assertEquals(5, cache.size());
    }

    private static List<Optional<InstanceMetrics>> metrics(FontInstance instance, TextLine line) {
        return line.glyphs().stream().map(glyph -> instance.metrics(glyph.outline())).toList();
    }

    // Problems

    @Test
    void failuresAreNotRemembered() throws FontFormatException {
        boolean[] fails = { true };
        FontFace font = face.withOutlines(id -> {
            GlyphOutline outline = provider.outline(id);
            if (id == HOOK && fails[0]) {
                throw new FontFormatException("not available");
            }
            return outline;
        });
        OutlineCache cache = new OutlineCache(LARGE);
        for (int i = 0; i < 2; i++) {
            assertEquals("not available", assertThrows(FontFormatException.class,
                    () -> layOut(font.defaultInstance(), "bjf", cache)).getMessage());
        }
        assertEquals(List.of(BOX, HOOK, HOOK), provider.requests); // stops at the first problem
        assertEquals(1, cache.size());
        fails[0] = false;
        assertEquals(3, layOut(font.defaultInstance(), "bjf", cache).glyphs().size());
        assertEquals(List.of(BOX, HOOK, HOOK, HOOK, WIDE), provider.requests);
    }

    @Test
    void missingMetricsAreReportedForEveryLine() throws FontFormatException {
        Map<String, byte[]> tables = TextLineTest.tables();
        tables.remove("hmtx");
        FontInstance font = face(provider, tables).defaultInstance();
        OutlineCache cache = new OutlineCache(LARGE);
        for (int i = 0; i < 2; i++) {
            assertEquals("Font has no usable horizontal metrics", assertThrows(
                    FontFormatException.class, () -> layOut(font, "bj", cache)).getMessage());
            assertEquals(List.of(BOX), provider.requests); // The metrics of a glyph follow its outline.
            assertEquals(Optional.empty(), cache.glyph(font, BOX).metrics());
        }
    }

    /** A provider can use the same cache while it is asked for a glyph, even for the same one. */
    @Test
    void requestsCanBeNested() throws FontFormatException {
        OutlineCache cache = new OutlineCache(LARGE);
        FontFace[] outer = new FontFace[1];
        int[] depth = { 0 };
        outer[0] = face.withOutlines(id -> {
            if (depth[0]++ == 0) {
                for (int glyphId = 0; glyphId < 8; glyphId++) {
                    cache.glyph(outer[0].defaultInstance(), glyphId).metrics();
                }
            }
            return provider.outline(id);
        });
        CachedGlyph glyph = cache.glyph(outer[0].defaultInstance(), BOX);
        assertSame(glyph.outline(), cache.glyph(outer[0].defaultInstance(), BOX).outline());
        assertEquals(6, glyph.metrics().orElseThrow().advanceWidth());
        assertEquals(8, cache.size());
        assertEquals(8 * ENTRY_BYTES + 7 * CountingProvider.TRIANGLE_BYTES, cache.bytes());
    }

    // Size

    @Test
    void outlinesCountWithTheirArrays() throws FontFormatException {
        OutlineCache cache = new OutlineCache(LARGE);
        cache.glyph(instance, SPACE).metrics();
        assertEquals(ENTRY_BYTES, cache.bytes());
        cache.glyph(instance, BOX).metrics();
        assertEquals(2 * ENTRY_BYTES + CountingProvider.TRIANGLE_BYTES, cache.bytes());
        provider.points = 1000;
        cache.glyph(instance, HOOK);
        assertEquals(3 * ENTRY_BYTES + CountingProvider.TRIANGLE_BYTES + 4 + 17 * 1000, cache.bytes());
        cache.clear();
        assertEquals(0, cache.size());
        assertEquals(0, cache.bytes());

        // One axis, and a box with a moveto, three lines and four points
        FontInstance bold = FontFaceTest.face(VariableTextTest.tables("abc")).instance(BOLD);
        CachedGlyph glyph = cache.glyph(bold, 1);
        assertEquals(ENTRY_BYTES + 2 + 4 + 4 * 16, cache.bytes());
        // The font cannot adjust the bearing, and the explanation counts as well.
        String problem = glyph.metrics().orElseThrow().leftSideBearingProblem().orElseThrow();
        assertEquals(ENTRY_BYTES + 2 + 4 + 4 * 16 + 2 * problem.length(), cache.bytes());
    }

    @Test
    void dropsTheGlyphsThatWereNotUsedForTheLongestTime() throws FontFormatException {
        long size = ENTRY_BYTES + CountingProvider.TRIANGLE_BYTES;
        OutlineCache cache = new OutlineCache(3 * size);
        FaceOutline box = cache.glyph(instance, BOX).outline();
        for (int glyphId : new int[] { HOOK, WIDE, BOX, 9 }) { // replaces HOOK
            cache.glyph(instance, glyphId);
        }
        assertEquals(3, cache.size());
        assertEquals(3 * size, cache.bytes());
        provider.requests.clear();
        for (int glyphId : new int[] { WIDE, BOX, 9, HOOK }) { // replaces WIDE
            cache.glyph(instance, glyphId);
        }
        assertEquals(List.of(HOOK), provider.requests);
        assertSame(box, cache.glyph(instance, BOX).outline());

        // An outline that takes all of the space replaces all others, and a larger one is not kept.
        provider.points = 3 + 1;
        assertEquals(4, cache.glyph(instance, 0).outline().pointCount());
        assertEquals(2, cache.size());
        provider.points = (int) (3 * size / 17);
        assertEquals(provider.points, cache.glyph(instance, 5).outline().pointCount());
        assertEquals(2, cache.size());
        provider.points = (int) ((3 * size - ENTRY_BYTES - 4) / 17);
        cache.glyph(instance, 5);
        assertEquals(1, cache.size());
        assertTrue(cache.bytes() > 2 * size && cache.bytes() <= 3 * size);
        assertThrows(IllegalArgumentException.class, () -> new OutlineCache(-1));
    }

    /** A glyph stays usable, but its metrics must not count for an entry that no longer exists. */
    @Test
    void droppedGlyphsKeepTheirMetrics() throws FontFormatException {
        Map<String, byte[]> tables = VariableTextTest.tables("abc");
        tables.put("HVAR", new byte[3]);
        FontInstance bold = FontFaceTest.face(tables).instance(BOLD);
        InstanceMetrics metrics = bold.metrics(1).orElseThrow();
        long textBytes = 2L * (metrics.advanceProblem().orElseThrow().length()
                + metrics.leftSideBearingProblem().orElseThrow().length());
        long outlineBytes = ENTRY_BYTES + 2 + 4 + 4 * 16;

        OutlineCache cache = new OutlineCache(2 * outlineBytes + textBytes);
        CachedGlyph first = cache.glyph(bold, 1);
        CachedGlyph second = cache.glyph(bold, 2);
        assertEquals(2 * outlineBytes, cache.bytes()); // Both have the same number of points.
        assertEquals(Optional.of(metrics), first.metrics());
        assertEquals(Optional.of(metrics), first.metrics()); // counts once
        assertEquals(2 * outlineBytes + textBytes, cache.bytes());
        assertEquals(Optional.of(metrics), second.metrics()); // replaces the first one
        assertEquals(1, cache.size());
        assertEquals(outlineBytes + textBytes, cache.bytes());
        assertEquals(Optional.of(metrics), first.metrics());

        CachedGlyph dropped = cache.glyph(bold, 5);
        cache.clear();
        assertEquals(Optional.of(metrics), dropped.metrics());
        assertEquals(0, cache.bytes());

        // Without space for the texts, the glyph is no longer kept.
        OutlineCache small = new OutlineCache(outlineBytes + textBytes - 1);
        CachedGlyph glyph = small.glyph(bold, 1);
        assertEquals(1, small.size());
        assertEquals(Optional.of(metrics), glyph.metrics());
        assertEquals(0, small.size());
        assertEquals(0, small.bytes());
    }

    @Test
    void readingDroppedMetricsDoesNotPromoteAReplacement() throws FontFormatException {
        FontInstance bold = FontFaceTest.face(VariableTextTest.tables("abc")).instance(BOLD);
        long outlineBytes = ENTRY_BYTES + 2 + 4 + 4 * 16;
        OutlineCache cache = new OutlineCache(2 * outlineBytes);
        CachedGlyph dropped = cache.glyph(bold, 1);
        cache.clear();
        FaceOutline replacement = cache.glyph(bold, 1).outline();
        FaceOutline second = cache.glyph(bold, 2).outline();
        assertTrue(dropped.metrics().orElseThrow().leftSideBearingProblem().isPresent());
        cache.glyph(bold, 4);
        assertSame(second, cache.glyph(bold, 2).outline());
        assertNotSame(replacement, cache.glyph(bold, 1).outline());
    }

    @Test
    void removesTheGlyphsOfOneFont() throws FontFormatException {
        FontFace variable = FontFaceTest.face(GvarFaceTest.tables());
        OutlineCache cache = new OutlineCache(LARGE);
        layOut(cache, 16, "bj ");
        long bytes = cache.bytes();
        for (VariationSettings settings : List.of(VariationSettings.DEFAULT, BOLD, MEDIUM)) {
            layOut(variable.instance(settings), "ab cd", cache);
        }
        assertEquals(3 + 3 * 5, cache.size());
        cache.removeIf(key -> key == variable.key());
        assertEquals(3, cache.size());
        assertEquals(bytes, cache.bytes());
        provider.requests.clear();
        layOut(cache, 16, "bj ");
        assertEquals(List.of(), provider.requests);
    }

    // References

    /** Otherwise, a cache would keep the data of every font that it has ever seen. */
    @Test
    void entriesDoNotReferToTheFont() throws FontFormatException {
        OutlineCache cache = new OutlineCache(LARGE);
        layOut(cache, 16, "bj ");
        for (Map<String, byte[]> tables : List.of(GvarFaceTest.tables(), VariableTextTest.tables("abc"))) {
            FontFace font = FontFaceTest.face(tables);
            for (VariationSettings settings : List.of(VariationSettings.DEFAULT, BOLD)) {
                layOut(font.instance(settings), "ab", cache);
            }
        }
        Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        visit(cache, visited);
        assertTrue(visited.stream().anyMatch(GvarMetrics.InstanceKey.class::isInstance));
        assertTrue(visited.stream().anyMatch(CffGlyphOutline.class::isInstance));
        assertEquals(Set.of(OutlineCache.class.getName(), OutlineCache.class.getName() + "$Key",
                        OutlineCache.class.getName() + "$Entry", FontFace.Key.class.getName(),
                        NormalizedCoordinates.class.getName(), GlyphOutline.class.getName(),
                        GvarMetrics.InstanceKey.class.getName(), GvarMetrics.Deltas.class.getName(),
                        CffGlyphOutline.class.getName(), CharStringOutline.class.getName(), CffMatrix.class.getName(),
                        InstanceMetrics.class.getName(), GlyphMetrics.class.getName()),
                Set.copyOf(visited.stream().map(object -> object.getClass().getName()).toList()));
    }

    /** Collects all objects of the library that another one refers to. */
    private static void visit(Object object, Set<Object> visited) {
        switch (object) {
            case null -> {}
            case Map<?, ?> map -> map.forEach((key, value) -> {
                visit(key, visited);
                visit(value, visited);
            });
            case Optional<?> optional -> visit(optional.orElse(null), visited);
            case String _, OptionalDouble _ -> {}
            case Object array when array.getClass().isArray() ->
                    assertTrue(array.getClass().getComponentType().isPrimitive());
            default -> {
                assertEquals(OutlineCache.class.getPackage(), object.getClass().getPackage());
                if (!visited.add(object)) {
                    return;
                }
                for (Field field : object.getClass().getDeclaredFields()) {
                    if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()) {
                        field.setAccessible(true);
                        try {
                            visit(field.get(object), visited);
                        } catch (IllegalAccessException e) {
                            throw new AssertionError(e);
                        }
                    }
                }
            }
        }
    }

    // Helpers

    private TextLine layOut(OutlineCache cache, double pixelsPerEm, String text) throws FontFormatException {
        return TextLine.layOut(new ScaledFont(instance, pixelsPerEm), text, Kerning.NONE, Substitutions.NONE,
                MarkPositioning.NONE, cache);
    }

    private static TextLine layOut(FontInstance instance, String text, OutlineCache cache)
            throws FontFormatException {
        return TextLine.layOut(new ScaledFont(instance, 100), text, Kerning.NONE, Substitutions.NONE,
                MarkPositioning.NONE, cache);
    }

    private static FontFace face(OutlineProvider provider) {
        try {
            return face(provider, TextLineTest.tables());
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }

    private static FontFace face(OutlineProvider provider, Map<String, byte[]> tables) throws FontFormatException {
        tables.remove("glyf");
        tables.remove("loca");
        tables.put("maxp", MaxpTableTest.table(0x00005000, 10, 6));
        tables.put("CFF ", new byte[4]); // not readable, so only the provider has outlines
        return FontFaceTest.face(tables).withOutlines(provider);
    }
}
