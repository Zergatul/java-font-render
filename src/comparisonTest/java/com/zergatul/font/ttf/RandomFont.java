package com.zergatul.font.ttf;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Generates valid TrueType fonts with random kerning and substitutions. The glyphs are empty, since only
 * their IDs and positions matter. The same seed always gives the same font.
 *
 * <p>The tables are built independently of the helpers for the regular tests, so that a misunderstanding of the format
 * is less likely to be in both.
 */
final class RandomFont {

    /** The characters that have a glyph. No other glyphs exist, except for .notdef. */
    static final String CHARACTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmn";

    /** Optional features of {@link #featureFont}. */
    static final List<String> FEATURES = List.of("dlig", "liga", "lnum", "onum", "pnum", "tnum");

    /** Features of {@link #expansionFont} in addition to the {@link #FEATURES}. */
    static final List<String> SMALL_CAPS = List.of("c2sc", "smcp");

    /** Accents above a letter, for {@link #unclassifiedMarkFont}. */
    static final String UNICODE_MARKS = "\u0300\u0301\u0302\u0303\u0304\u0305\u0306\u0307\u0308\u030A";

    private static final int NUM_GLYPHS = CHARACTERS.length() + 1;

    private static final int BASE = 1;
    private static final int LIGATURE = 2;
    private static final int MARK = 3;

    // Placement on both axes, both advances, and the offset of a device table, which is always null
    private static final int[] LEFT_FORMATS = { 4, 4, 4, 4, 5, 7, 0xF, 1, 2, 8, 0, 0x44 };
    private static final int[] RIGHT_FORMATS = { 0, 0, 0, 0, 4, 1, 7, 0xF, 8, 0x44 };

    // The same for variable fonts, where most values have an offset, and some offsets have no value
    private static final int[] VARYING_LEFT_FORMATS = { 0x44, 0x44, 0x44, 0x55, 0x77, 0xFF, 0x40, 0x33, 0x22, 0x88, 4 };
    private static final int[] VARYING_RIGHT_FORMATS = { 0, 0, 0, 0x44, 0x77, 0xFF, 0x11, 0x88, 4 };

    /** Parts of contextual lookups that can be left out to see whether they matter. */
    enum ContextPart {
        /** All contextual lookups of features. */
        LOOKUP,
        BEFORE, AFTER, NESTED_SINGLE, NESTED_LIGATURE, NESTED_CONTEXT,
        /** Contexts without actions, which protect their input from other subtables. */
        PROTECTION
    }

    /** Flags of a lookup and the index of its mark filtering set, which counts only with the flag for it. */
    private record Filter(int flags, int markSet) {}

    private static final int[] FILTER_FLAGS = { 0, 0, 2, 4, 8, 8, 8, 0x100, 0x200, 0x10 };

    private final Random random;
    private String characters = CHARACTERS; // in ascending order, and as many as there are glyphs
    private final List<Integer> glyphIds = new ArrayList<>(); // of the characters in the last font

    /** Classes of all glyphs in the last {@code GDEF} table. */
    private int[] glyphClasses = new int[NUM_GLYPHS];

    /** Lookups that attach marks. Only the features for marks can use them. */
    private final BitSet attachments = new BitSet();

    /** Those that attach marks to other marks. */
    private final BitSet stacks = new BitSet();

    /** Whether the feature for base glyphs can use them as well. */
    private boolean sharesStacks;

    /** Whether marks are also attached to the components of ligatures. */
    private boolean hasLigatureAnchors;

    /** Whether ligatures are combined with others, so that no substitution can result in a mark. */
    private boolean isNested;

    /** Whether lookups never skip any glyphs. */
    private boolean isUnfiltered;

    /** Whether the second component of a ligature is never a mark, and no glyphs are skipped in between. */
    private boolean joinsLetters;

    /** Few glyphs that substitutions prefer, so that they often match and often use the result of each other. */
    private List<Integer> common = List.of();

    private Set<ContextPart> omitted = Set.of();

    /** Whether contexts use lookups that replace a glyph by several ones, and whether these have any effect. */
    private boolean usesSequences;
    private boolean hasNestedSequences;

    /** Regions of a variable font, or null if it is static. */
    private double[][] regions;

    /** Number of delta sets in each list of the variation store. */
    private int[] deltaSetCounts;

    RandomFont(long seed) {
        random = new Random(seed);
    }

    /**
     * Makes the values in {@code GPOS} vary. The font also gets axes from -1 to 1, see {@link #axisTag}. Its advance
     * widths and outlines stay the same everywhere.
     *
     * @param regions start, peak and end for each axis, for every region
     */
    RandomFont withVariations(double[][] regions) {
        this.regions = regions;
        deltaSetCounts = random.ints(1 + random.nextInt(4), 1, 60).toArray();
        return this;
    }

    static String axisTag(int index) {
        return "A" + (100 + index);
    }

    /** Creates an {@code fvar} table for which all coordinates are already normalized. */
    static byte[] axes(int count) {
        ByteBuffer table = ByteBuffer.allocate(16 + 20 * count).putInt(0x00010000)
                .put(words(16, 2, count, 20, 0, 4 + 4 * count));
        for (int i = 0; i < count; i++) {
            table.put(axisTag(i).getBytes(StandardCharsets.US_ASCII))
                    .putInt(-1 << 16).putInt(0).putInt(1 << 16).put(words(0, 256));
        }
        return table.array();
    }

    /** Creates a collection where all faces have different {@code GPOS} kerning. */
    byte[] gposCollection(int faces) {
        List<Map<String, byte[]>> tables = new ArrayList<>();
        for (int i = 0; i < faces; i++) {
            Map<String, byte[]> face = commonTables();
            face.put("GDEF", gdef());
            face.put("GPOS", gpos());
            tables.add(face);
        }
        int header = 12 + 4 * faces;
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        file.writeBytes(ByteBuffer.allocate(12).put("ttcf".getBytes(StandardCharsets.US_ASCII))
                .putInt(0x00010000).putInt(faces).array());
        List<byte[]> contents = new ArrayList<>();
        int offset = header;
        for (Map<String, byte[]> face : tables) {
            file.writeBytes(ByteBuffer.allocate(4).putInt(offset).array());
            byte[] content = sfnt(face, offset);
            contents.add(content);
            offset += content.length;
        }
        contents.forEach(file::writeBytes);
        return file.toByteArray();
    }

    /** Creates a font with {@code GSUB} substitutions, and {@code GPOS} kerning for the result. */
    byte[] gsubFont() {
        Map<String, byte[]> tables = commonTables();
        common = List.copyOf(glyphIds.subList(0, 8));
        tables.put("GDEF", gdef());
        tables.put("GPOS", gpos());
        tables.put("GSUB", gsub());
        return sfnt(tables, 0);
    }

    /**
     * Creates a font like {@link #gsubFont}, where most lookups are contextual.
     *
     * @param omitted parts that are left out. Everything else is the same as with other parts for the same seed.
     */
    byte[] contextualFont(Set<ContextPart> omitted) {
        this.omitted = omitted;
        Map<String, byte[]> tables = commonTables();
        common = List.copyOf(glyphIds.subList(0, 6));
        tables.put("GDEF", gdef());
        tables.put("GPOS", gpos());
        int count = 2 + random.nextInt(4);
        List<Object> lookups = new ArrayList<>(Collections.nCopies(count, 0)); // nested ones follow
        for (int i = 0; i < count; i++) {
            lookups.set(i, random.nextInt(4) == 0 ? substitutionLookup() : contextualLookup(lookups, filter(), 4, 0));
        }
        tables.put("GSUB", gsub(lookups, count));
        return sfnt(tables, 0);
    }

    /**
     * Creates a font where each of the {@link #FEATURES} and {@code rlig} uses some of the lookups, which have
     * alternates as well, on their own and in contexts. Otherwise it is like {@link #gsubFont}.
     *
     * @param hasAlternates whether there are any. Everything else is the same without them for the same seed.
     */
    byte[] featureFont(boolean hasAlternates) {
        Map<String, byte[]> tables = commonTables();
        common = List.copyOf(glyphIds.subList(0, 8));
        tables.put("GDEF", gdef());
        tables.put("GPOS", gpos());
        int count = 5 + random.nextInt(4);
        List<Object> lookups = new ArrayList<>(Collections.nCopies(count, 0)); // nested ones follow
        for (int i = 0; i < count; i++) {
            switch (random.nextInt(4)) {
                case 0 -> lookups.set(i, alternateLookup(hasAlternates));
                case 1 -> {
                    // The context has a single input glyph, so there is nothing that a nested lookup could combine.
                    Filter filter = filter();
                    List<Object> fields = new ArrayList<>(List.of(3));
                    addCoverages(fields, false, random.nextInt(2));
                    addCoverages(fields, false, 1);
                    addCoverages(fields, false, random.nextInt(2));
                    fields.addAll(List.of(1, 0, lookups.size()));
                    lookups.set(i, lookup(6, filter, List.of(struct(fields.toArray()))));
                    lookups.add(alternateLookup(hasAlternates));
                }
                default -> lookups.set(i, substitutionLookup());
            }
        }

        tables.put("GSUB", gsub(lookups, count, FEATURES));
        return sfnt(tables, 0);
    }

    /**
     * Creates a font where many lookups replace a glyph by several ones, on their own and in contexts, while others
     * combine glyphs. Each of the {@link #FEATURES}, the {@link #SMALL_CAPS} and {@code rlig} uses some of them.
     *
     * @param hasSequences       whether lookups of features expand glyphs. Everything else is the same without them for
     *                           the same seed.
     * @param hasNestedSequences the same for lookups in contexts
     */
    byte[] expansionFont(boolean hasSequences, boolean hasNestedSequences) {
        usesSequences = true;
        this.hasNestedSequences = hasNestedSequences;
        Map<String, byte[]> tables = commonTables();
        common = List.copyOf(glyphIds.subList(0, 7));
        tables.put("GDEF", gdef());
        tables.put("GPOS", gpos());
        int count = 6 + random.nextInt(4);
        List<Object> lookups = new ArrayList<>(Collections.nCopies(count, 0)); // nested ones follow
        for (int i = 0; i < count; i++) {
            lookups.set(i, switch (random.nextInt(5)) {
                case 0, 1 -> sequenceLookup(hasSequences);
                case 2, 3 -> contextualLookup(lookups, filter(), 4, 0);
                default -> substitutionLookup();
            });
        }
        List<String> tags = new ArrayList<>(FEATURES);
        tags.addAll(SMALL_CAPS);
        tables.put("GSUB", gsub(lookups, count, tags));
        return sfnt(tables, 0);
    }

    /** Creates a lookup that replaces glyphs by one or more, or one of the same type that never matches. */
    private byte[] sequenceLookup(boolean hasSequences) {
        List<byte[]> subtables = new ArrayList<>();
        for (int i = 1 + random.nextInt(2); i > 0; i--) {
            TreeSet<Integer> covered = commonGlyphs(3);
            List<Object> fields = new ArrayList<>(List.of(1, coverage(covered), covered.size()));
            for (int j = 0; j < covered.size(); j++) {
                int length = pick(new int[] { 1, 2, 2, 2, 3, 3, 4 });
                List<Object> sequence = new ArrayList<>(List.of(length));
                for (int k = 0; k < length; k++) {
                    sequence.add(result());
                }
                fields.add(struct(sequence.toArray()));
            }
            subtables.add(struct(fields.toArray()));
        }
        byte[] lookup = lookup(2, filter(), subtables);
        return hasSequences ? lookup : struct(2, 0, 0);
    }

    /**
     * Creates a font where the {@link #FEATURES}, the {@link #SMALL_CAPS} and {@code rlig} use lookups in both layout
     * tables. Those in {@code GPOS} adjust single glyphs and pairs, and can share lookups with each other and with
     * the kerning. The default language also requires a feature there, which has another tag than all of them.
     *
     * @param hasSingles whether there are adjustments of single glyphs. Everything else is the same without them for
     *                   the same seed.
     * @param isLegacy   whether the kerning is in a {@code kern} table instead. The font has no marks then, because
     *                   HarfBuzz does not kern them with this table.
     */
    byte[] positioningFont(boolean hasSingles, boolean isLegacy) {
        Map<String, byte[]> tables = commonTables();
        common = List.copyOf(glyphIds.subList(0, 8));
        tables.put("GDEF", isLegacy ? gdef(0, BASE, BASE, LIGATURE) : gdef());
        List<String> tags = new ArrayList<>(FEATURES);
        tags.addAll(SMALL_CAPS);
        List<Object> substitutions = new ArrayList<>();
        for (int i = 3 + random.nextInt(4); i > 0; i--) {
            substitutions.add(random.nextInt(4) == 0 ? sequenceLookup(true) : substitutionLookup());
        }
        tables.put("GSUB", gsub(substitutions, substitutions.size(), tags));

        if (isLegacy) {
            tables.put("kern", kern());
        } else {
            tags.add("kern");
        }
        List<Object> positions = new ArrayList<>();
        for (int i = 6 + random.nextInt(4); i > 0; i--) {
            positions.add(random.nextInt(3) == 0 ? lookup() : singlePositions(hasSingles));
        }
        tables.put("GPOS", layout(positions, positions.size(), tags, true));
        return sfnt(tables, 0);
    }

    /**
     * Creates a font like {@link #positioningFont}, which also attaches marks to base glyphs.
     *
     * <p>HarfBuzz finds the base glyph once for each mark and lookup, even if another subtable has anchors for other
     * parts of an expanded glyph. After repeated expansions, it also cannot tell all parts apart. Fonts with expansions
     * therefore have a single lookup for them, which comes last, and attach marks in single subtables. Their ligatures
     * have two glyphs that are not marks, since HarfBuzz does not count others as ligatures when they are expanded, and
     * do not skip any glyphs, since it does not number the parts of a skipped one.
     *
     * @param isLegacy whether the kerning is in a {@code kern} table. In this case, there are no pairs that start with
     *                 a mark, because HarfBuzz adjusts the next glyph for them, and only marks are attached.
     */
    byte[] markFont(boolean isLegacy) {
        return markFont(isLegacy, false);
    }

    /**
     * Creates a font like {@link #markFont(boolean)}, which also attaches marks to each other. Those lookups are at any
     * place among the others. The feature for them can also have lookups for base glyphs.
     *
     * @param isShared whether the feature for base glyphs can have lookups for other marks too. HarfBuzz then uses them
     *                 even without the other feature.
     */
    byte[] stackedMarkFont(boolean isLegacy, boolean isShared) {
        sharesStacks = isShared;
        return markFont(isLegacy, true);
    }

    /**
     * Creates a font like {@link #markFont(boolean)} or {@link #stackedMarkFont}, where many of the lookups for base
     * glyphs attach marks to the components of ligatures instead. The first substitutions combine letters around marks.
     *
     * <p>In half of the fonts, later ones can use the results of others. HarfBuzz only knows the number of components
     * in a part if its glyph is classified as a ligature, so these fonts classify all glyphs as such or as marks, and
     * no substitution results in a mark. The other ones have any classes, but no ligatures of ligatures.
     *
     * <p>If the font has expansions, these come before or after the ligatures. Only letters are expanded, since
     * HarfBuzz does not number the parts of a skipped mark.
     */
    byte[] ligatureMarkFont(boolean isLegacy, boolean hasStacks) {
        hasLigatureAnchors = true;
        return markFont(isLegacy, hasStacks);
    }

    private byte[] markFont(boolean isLegacy, boolean hasStacks) {
        Map<String, byte[]> tables = commonTables();
        common = List.copyOf(glyphIds.subList(0, 8));
        isNested = hasLigatureAnchors && random.nextBoolean();
        tables.put("GDEF", isNested ? gdef(LIGATURE, LIGATURE, MARK, MARK)
                : gdef(0, BASE, BASE, LIGATURE, MARK, MARK, MARK));
        List<String> tags = new ArrayList<>(FEATURES);
        tags.addAll(SMALL_CAPS);
        boolean hasSequences = hasLigatureAnchors ? random.nextInt(3) == 0 : random.nextBoolean();
        joinsLetters = hasSequences;
        if (hasLigatureAnchors) {
            common = commonGlyphsWithMarks();
        }
        List<Object> substitutions = new ArrayList<>();
        if (hasLigatureAnchors) {
            substitutions.add(letterLigatures());
            if (isNested) {
                substitutions.add(letterLigatures());
            }
        }
        for (int i = 2 + random.nextInt(2); i > 0; i--) {
            substitutions.add(!hasLigatureAnchors || isNested ? substitutionLookup()
                    : lookup(1, filter(), List.of(singleSubstitutions())));
        }
        if (hasSequences) {
            List<Integer> all = common;
            if (hasLigatureAnchors) {
                common = commonLetters();
            }
            boolean isFirst = hasLigatureAnchors && random.nextBoolean();
            substitutions.add(isFirst ? 0 : substitutions.size(), sequenceLookup(true));
            common = all;
        }
        tables.put("GSUB", gsub(substitutions, substitutions.size(), tags));

        if (isLegacy) {
            tables.put("kern", kern());
        } else {
            tags.add("kern");
        }
        tags.add("mark");
        if (hasStacks) {
            tags.add("mkmk");
            common = commonGlyphsWithMarks();
        }
        TreeSet<Integer> marks = new TreeSet<>();
        for (int glyph = 1; glyph < NUM_GLYPHS; glyph++) {
            if (glyphClasses[glyph] == MARK || !isLegacy && random.nextInt(10) == 0) {
                marks.add(glyph);
            }
        }
        int count = 7 + random.nextInt(4);
        attachments.set(random.nextInt(count));
        if (hasStacks) {
            // Without any for base glyphs, the library would not use the other adjustments of their feature either.
            stacks.set((attachments.nextSetBit(0) + random.nextInt(1, count)) % count);
        }
        List<Object> positions = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            if (stacks.get(i) || hasStacks && !attachments.get(i) && random.nextInt(4) == 0) {
                stacks.set(i);
                attachments.set(i);
                positions.add(markLookup(6, marks, 1 + random.nextInt(3)));
            } else if (attachments.get(i) || random.nextInt(3) == 0) {
                attachments.set(i);
                boolean isLigature = hasLigatureAnchors && random.nextInt(3) != 0;
                positions.add(markLookup(isLigature ? 5 : 4, marks, hasSequences ? 1 : 1 + random.nextInt(3)));
            } else {
                positions.add(random.nextBoolean() ? lookup() : singlePositions(true));
            }
        }
        tables.put("GPOS", layout(positions, positions.size(), tags, true));
        return sfnt(tables, 0);
    }

    /**
     * Creates a font without glyph classes. The last characters are replaced by real combining marks, which all have
     * the same combining class, and do not have any glyph for a letter with an accent.
     */
    byte[] unclassifiedMarkFont() {
        return unclassifiedMarkFont(false);
    }

    /** Creates a font like {@link #unclassifiedMarkFont()}, which also has anchors for components of ligatures. */
    byte[] unclassifiedLigatureMarkFont() {
        hasLigatureAnchors = true;
        return unclassifiedMarkFont(true);
    }

    /** @param hasStacks whether marks are also attached to each other */
    byte[] unclassifiedMarkFont(boolean hasStacks) {
        characters = CHARACTERS.substring(0, CHARACTERS.length() - 10) + UNICODE_MARKS;
        isUnfiltered = true;
        Map<String, byte[]> tables = commonTables();
        List<Integer> marks = glyphIds.subList(CHARACTERS.length() - 10, CHARACTERS.length());
        common = List.copyOf(glyphIds.subList(CHARACTERS.length() - 15, CHARACTERS.length()));
        int count = 4 + random.nextInt(4);
        attachments.set(0, count);
        List<Object> positions = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            boolean isStack = hasStacks && i == 1; // at least one, just like for base glyphs
            boolean isLigature = hasLigatureAnchors && i == 2;
            if (i > 0 && !isStack && !isLigature && random.nextBoolean()) {
                attachments.clear(i);
                positions.add(random.nextBoolean() ? lookup() : singlePositions(true));
            } else if (isStack || hasStacks && i > 0 && !isLigature && random.nextBoolean()) {
                stacks.set(i);
                positions.add(markLookup(6, new TreeSet<>(marks), 1 + random.nextInt(3)));
            } else {
                int type = isLigature || hasLigatureAnchors && random.nextBoolean() ? 5 : 4;
                positions.add(markLookup(type, new TreeSet<>(marks), 1 + random.nextInt(3)));
            }
        }
        // The first lookup has every mark, because the anchors are all that the library knows about them.
        positions.set(0, lookup(4, 9, filter(), List.of(markSubtable(4, new TreeSet<>(marks)))));
        tables.put("GPOS", layout(positions, positions.size(),
                hasStacks ? List.of("kern", "mark", "mkmk") : List.of("kern", "mark"), false));
        return sfnt(tables, 0);
    }

    /** Returns the same number of common glyphs, where some more of them are marks if the font has enough. */
    private List<Integer> commonGlyphsWithMarks() {
        TreeSet<Integer> glyphs = new TreeSet<>(common);
        List<Integer> marks = glyphIds.stream().filter(glyph -> glyphClasses[glyph] == MARK).limit(4).toList();
        glyphs.addAll(marks);
        for (int glyph : common) {
            if (glyphs.size() > common.size() && !marks.contains(glyph)) {
                glyphs.remove(glyph);
            }
        }
        return List.copyOf(glyphs);
    }

    /**
     * @param type  4 to attach them to base glyphs, 5 to components of ligatures, or 6 to other marks
     * @param marks glyphs to choose from, can be empty
     */
    private byte[] markLookup(int type, TreeSet<Integer> marks, int count) {
        List<byte[]> subtables = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            TreeSet<Integer> covered = new TreeSet<>(marks);
            covered.removeIf(_ -> random.nextInt(4) == 0);
            subtables.add(markSubtable(type, covered));
        }
        return lookup(type, 9, filter(), subtables);
    }

    /** Attaches all of the marks to random base glyphs or most of the marks, which lack some of the anchors. */
    private byte[] markSubtable(int type, TreeSet<Integer> marks) {
        int classCount = 1 + random.nextInt(3);
        List<Object> markArray = new ArrayList<>(List.of(marks.size()));
        marks.forEach(_ -> markArray.addAll(List.of(random.nextInt(classCount), anchor())));
        TreeSet<Integer> bases = glyphs(20);
        bases.addAll(commonGlyphs(8));
        if (type == 6) {
            if (isUnfiltered) { // Without classes, the library takes everything here for a mark.
                bases.clear();
            }
            bases.addAll(marks);
        }
        if (type == 5) {
            bases.addAll(commonLetters());
            List<Object> ligatureArray = new ArrayList<>(List.of(bases.size()));
            bases.forEach(_ -> ligatureArray.add(components(classCount)));
            return struct(1, coverage(marks), coverage(bases), classCount,
                    struct(markArray.toArray()), struct(ligatureArray.toArray()));
        }
        List<Object> baseArray = new ArrayList<>(List.of(bases.size()));
        for (int i = bases.size() * classCount; i > 0; i--) {
            baseArray.add(random.nextInt(4) == 0 ? (Object) 0 : anchor());
        }
        return struct(1, coverage(marks), coverage(bases), classCount,
                struct(markArray.toArray()), struct(baseArray.toArray()));
    }

    /**
     * Creates the anchors of a ligature. The number of its components is not related to any substitution, so it can be
     * smaller or larger. In rare cases, there are none, or no table at all.
     */
    private Object components(int classCount) {
        int count = pick(new int[] { 0, 1, 2, 2, 2, 3, 3, 3, 4, 4, 5, 6 });
        if (count == 0 && random.nextBoolean()) {
            return 0;
        }
        List<Object> table = new ArrayList<>(List.of(count));
        for (int i = count * classCount; i > 0; i--) {
            table.add(random.nextInt(4) == 0 ? (Object) 0 : anchor());
        }
        return struct(table.toArray());
    }

    /** Creates an anchor in any format. The contour point only matters for hinted glyphs. */
    private byte[] anchor() {
        int x = random.nextInt(-1000, 1001);
        int y = random.nextInt(-1000, 1001);
        if (regions != null && random.nextInt(4) != 0) {
            return struct(3, x, y, device(), device());
        }
        return switch (random.nextInt(3)) {
            case 0 -> struct(1, x, y);
            case 1 -> struct(2, x, y, random.nextInt(5));
            default -> struct(3, x, y, 0, 0);
        };
    }

    /** Creates a lookup that adjusts single glyphs, or one that never matches. */
    private byte[] singlePositions(boolean hasSingles) {
        List<byte[]> subtables = new ArrayList<>();
        for (int i = 1 + random.nextInt(3); i > 0; i--) {
            TreeSet<Integer> covered = random.nextBoolean() ? commonGlyphs(5) : glyphs(12);
            int format = leftFormat();
            boolean isShared = random.nextBoolean();
            List<Object> fields = new ArrayList<>(List.of(isShared ? 1 : 2, coverage(covered), format));
            if (!isShared) {
                fields.add(covered.size());
            }
            for (int j = isShared ? 1 : covered.size(); j > 0; j--) {
                addValues(fields, format);
            }
            subtables.add(struct(fields.toArray()));
        }
        byte[] lookup = lookup(1, 9, filter(), subtables);
        return hasSingles ? lookup : struct(1, 0, 0);
    }

    private byte[] gsub(List<Object> lookups, int count, List<String> optional) {
        return layout(lookups, count, optional, false);
    }

    /**
     * Assigns some of the lookups at the start to each of the features and to {@code rlig}. The structure is the same
     * for both layout tables.
     *
     * @param hasRequired whether the default language requires a feature that has another tag
     */
    private byte[] layout(List<Object> lookups, int count, List<String> optional, boolean hasRequired) {
        // The language systems have the same features. The one for German has the second half, with other lookups.
        List<String> tags = new ArrayList<>(optional);
        tags.add("rlig");
        Collections.sort(tags);
        List<Object> features = new ArrayList<>(List.of(2 * tags.size()));
        List<Object> standard = new ArrayList<>(List.of(0, 0xFFFF, tags.size()));
        List<Object> german = new ArrayList<>(standard);
        for (int i = 0; i < tags.size(); i++) {
            standard.add(2 * i);
            german.add(2 * i + 1);
            for (int j = 0; j < 2; j++) {
                features.addAll(List.of(tags.get(i), switch (tags.get(i)) {
                    case "mark" -> markFeature(count, false);
                    case "mkmk" -> markFeature(count, true);
                    default -> sparseFeature(count);
                }));
            }
        }
        if (hasRequired) {
            standard.set(1, 2 * tags.size());
            features.set(0, 2 * tags.size() + 1);
            features.addAll(List.of("zero", sparseFeature(count)));
        }
        byte[] script = struct(struct(standard.toArray()), 1, "DEU ", struct(german.toArray()));
        lookups.addFirst(lookups.size());
        return struct(1, 0, struct(1, "latn", script), struct(features.toArray()), struct(lookups.toArray()));
    }

    /** Uses about a third of the lookups, possibly none, so that several features only share some of them. */
    private byte[] sparseFeature(int lookupCount) {
        List<Object> indexes = new ArrayList<>();
        for (int i = 0; i < lookupCount; i++) {
            if (random.nextInt(3) == 0 && !attachments.get(i)) {
                indexes.add(i);
            }
        }
        indexes.addAll(0, List.of(0, indexes.size()));
        return struct(indexes.toArray());
    }

    /**
     * Uses all lookups that attach marks to base glyphs or to each other, and some of the others, which can be shared
     * with other features. These can include attachments of the other kind, but see {@link #sharesStacks}.
     */
    private byte[] markFeature(int lookupCount, boolean isStacked) {
        List<Object> indexes = new ArrayList<>();
        for (int i = 0; i < lookupCount; i++) {
            boolean isOwn = attachments.get(i) && stacks.get(i) == isStacked;
            if (isOwn || random.nextInt(4) == 0 && (!stacks.get(i) || sharesStacks)) {
                indexes.add(i);
            }
        }
        indexes.addAll(0, List.of(0, indexes.size()));
        return struct(indexes.toArray());
    }

    /** Creates a lookup with alternates, or one that never matches. */
    private byte[] alternateLookup(boolean hasAlternates) {
        List<byte[]> subtables = new ArrayList<>();
        for (int i = 1 + random.nextInt(2); i > 0; i--) {
            TreeSet<Integer> covered = commonGlyphs(6);
            List<Object> fields = new ArrayList<>(List.of(1, coverage(covered), covered.size()));
            for (int j = 0; j < covered.size(); j++) {
                int count = random.nextInt(4); // An empty set leaves the glyph to the next subtable.
                List<Object> set = new ArrayList<>(List.of(count));
                for (int k = 0; k < count; k++) {
                    set.add(result());
                }
                fields.add(struct(set.toArray()));
            }
            subtables.add(struct(fields.toArray()));
        }
        byte[] lookup = lookup(3, filter(), subtables);
        return hasAlternates ? lookup : struct(1, 0, 0);
    }

    /** Creates a font with nothing but a {@code kern} table to position the glyphs. */
    byte[] legacyFont() {
        Map<String, byte[]> tables = commonTables();
        tables.put("kern", kern());
        return sfnt(tables, 0);
    }

    private byte[] kern() {
        int count = 1 + random.nextInt(3);
        ByteArrayOutputStream kern = new ByteArrayOutputStream();
        kern.writeBytes(words(0, count));
        for (int i = 0; i < count; i++) {
            TreeSet<Integer> pairs = new TreeSet<>();
            for (int j = 100 + random.nextInt(300); j > 0; j--) {
                pairs.add(random.nextInt(NUM_GLYPHS) << 16 | random.nextInt(NUM_GLYPHS));
            }
            pairs.removeIf(pair -> glyphClasses[pair >> 16] == MARK); // only in fonts that attach marks
            int power = Integer.highestOneBit(pairs.size());
            kern.writeBytes(words(0, 14 + 6 * pairs.size(), 1, pairs.size(),
                    6 * power, Integer.numberOfTrailingZeros(power), 6 * (pairs.size() - power)));
            for (int pair : pairs) {
                kern.writeBytes(words(pair >> 16, pair, value()));
            }
        }
        return kern.toByteArray();
    }

    /** Creates a text that repeats a few characters often enough to have many pairs. Some of them have no glyph. */
    String text(int length) {
        String characters = this.characters + "?";
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < length; i++) {
            text.append(characters.charAt(random.nextInt(characters.length())));
        }
        return text.toString();
    }

    /** Creates a text for any of the fonts with substitutions, where most characters are substituted. */
    String commonText(int length) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < length; i++) {
            text.append(random.nextInt(10) == 0 ? text(1) : characters.charAt(glyphIds.indexOf(commonGlyph())));
        }
        return text.toString();
    }

    // Substitutions

    private byte[] gsub() {
        List<Object> lookups = new ArrayList<>();
        for (int i = 3 + random.nextInt(4); i > 0; i--) {
            lookups.add(substitutionLookup());
        }
        return gsub(lookups, lookups.size());
    }

    /**
     * Selects the required feature, {@code liga} and {@code rlig} for the default language, and a second {@code liga}
     * for German. HarfBuzz applies a required feature with another tag before the lookups of all other features.
     *
     * @param count number of lookups at the start that the features can use
     */
    private byte[] gsub(List<Object> lookups, int count) {
        byte[] features = struct(4, "liga", feature(count), "liga", feature(count), "rlig", feature(count),
                "rlig", feature(count));
        int required = random.nextBoolean() ? 3 : 0xFFFF;
        byte[] script = struct(struct(0, required, 2, 0, 2), 1, "DEU ", struct(0, 0xFFFF, 1, 1));
        lookups.addFirst(lookups.size());
        return struct(1, 0, struct(1, "latn", script), features, struct(lookups.toArray()));
    }

    private byte[] substitutionLookup() {
        int filter = pick(FILTER_FLAGS);
        int flags = joinsLetters ? 0 : filter;
        boolean extension = random.nextInt(3) == 0;
        boolean single = random.nextInt(3) == 0;
        int count = 1 + random.nextInt(2);
        List<Object> fields = new ArrayList<>(List.of(extension ? 7 : single ? 1 : 4, flags, count));
        for (int i = 0; i < count; i++) {
            byte[] subtable = single ? singleSubstitutions() : ligatures();
            fields.add(extension ? concat(words(1, single ? 1 : 4, 0, 8), subtable) : subtable);
        }
        if ((flags & 0x10) != 0) {
            fields.add(random.nextInt(2)); // mark filtering set
        }
        return struct(fields.toArray());
    }

    private byte[] singleSubstitutions() {
        TreeSet<Integer> covered = commonGlyphs(3);
        if (!isNested && random.nextBoolean()) {
            // The delta can be negative, but the results have to exist.
            int delta = random.nextInt(-covered.first(), NUM_GLYPHS - covered.last());
            return struct(1, coverage(covered), delta);
        }
        List<Object> fields = new ArrayList<>(List.of(2, coverage(covered), covered.size()));
        covered.forEach(_ -> fields.add(result()));
        return struct(fields.toArray());
    }

    private byte[] ligatures() {
        return ligatures(4);
    }

    private byte[] ligatures(int maxComponents) {
        TreeSet<Integer> covered = commonGlyphs(5);
        List<Object> fields = new ArrayList<>(List.of(1, coverage(covered), covered.size()));
        for (int i = 0; i < covered.size(); i++) {
            int count = 1 + random.nextInt(4);
            List<Object> set = new ArrayList<>(List.of(count));
            for (int j = 0; j < count; j++) {
                int components = Math.min(maxComponents, pick(new int[] { 1, 2, 2, 2, 2, 3, 3, 4 }));
                List<Object> ligature = new ArrayList<>(List.of(result(), components));
                for (int k = 1; k < components; k++) {
                    int glyph = commonGlyph();
                    ligature.add(k == 1 && joinsLetters && glyphClasses[glyph] == MARK ? commonLetter() : glyph);
                }
                set.add(struct(ligature.toArray()));
            }
            fields.add(struct(set.toArray()));
        }
        return struct(fields.toArray());
    }

    private Filter filter() {
        return new Filter(isUnfiltered ? 0 : pick(FILTER_FLAGS), random.nextInt(2));
    }

    /** Creates a lookup of {@code GSUB}. */
    private byte[] lookup(int type, Filter filter, List<byte[]> subtables) {
        return lookup(type, 7, filter, subtables);
    }

    /** Creates a lookup from subtables of the same type, sometimes with extensions. */
    private byte[] lookup(int type, int extensionType, Filter filter, List<byte[]> subtables) {
        boolean extension = random.nextInt(3) == 0;
        List<Object> fields = new ArrayList<>(List.of(
                extension ? extensionType : type, filter.flags, subtables.size()));
        for (byte[] subtable : subtables) {
            fields.add(extension ? concat(words(1, type, 0, 8), subtable) : subtable);
        }
        if ((filter.flags & 0x10) != 0) {
            fields.add(filter.markSet);
        }
        return struct(fields.toArray());
    }

    /**
     * Creates a contextual lookup, and adds the lookups that it uses to the list.
     *
     * @param maxInput greatest number of input glyphs
     * @param level    number of contextual lookups that this one is nested in
     */
    private byte[] contextualLookup(List<Object> lookups, Filter filter, int maxInput, int level) {
        boolean isChained = random.nextInt(3) != 0;
        List<byte[]> subtables = new ArrayList<>();
        for (int i = 1 + random.nextInt(3); i > 0; i--) {
            byte[] subtable = context(lookups, filter, isChained, maxInput, level);
            if (subtable != null) {
                subtables.add(subtable);
            }
        }
        if (level == 0 && omitted.contains(ContextPart.LOOKUP)) {
            subtables.clear();
        }
        return lookup(isChained ? 6 : 5, filter, subtables);
    }

    /**
     * Creates a context in format 3, or returns null if it is omitted.
     *
     * <p>If a nested ligature removes glyphs that are not a part of the input, HarfBuzz still assumes that they were,
     * so later actions can apply to other glyphs, and the lookup can even match its own result. The library follows the
     * glyphs instead. Nested ligatures and contexts therefore stay within the input here. They skip the same glyphs as
     * the outer lookup, and as long as any are skipped, they do not follow an action that can change their classes.
     *
     * <p>If a nested context expands a glyph, HarfBuzz assumes that this was its first one. This makes no difference
     * unless glyphs are skipped, so there are no such lookups in nested contexts then.
     */
    private byte[] context(List<Object> lookups, Filter filter, boolean isChained, int maxInput, int level) {
        int inputCount = 1 + random.nextInt(maxInput);
        List<Object> actions = new ArrayList<>();
        int minCount = inputCount; // that is left after the actions so far
        boolean isChanged = false;
        int maxCount = inputCount; // that the expansions so far often reach
        for (int i = pick(new int[] { 0, 1, 1, 1, 2, 2, 3 }); i > 0; i--) {
            int index = random.nextInt(maxCount);
            if (usesSequences && (level == 0 || filter.flags == 0) && random.nextInt(3) != 0) {
                actions.addAll(List.of(index, lookups.size()));
                lookups.add(sequenceLookup(hasNestedSequences));
                isChanged = true;
                maxCount++; // Later actions can apply to the new glyphs.
                continue;
            }
            int remaining = filter.flags != 0 && isChanged ? 0 : minCount - index;
            int kind = remaining <= 0 ? 0 : random.nextInt(level < 2 ? 3 : 2);
            ContextPart part = switch (kind) {
                case 0 -> ContextPart.NESTED_SINGLE;
                case 1 -> ContextPart.NESTED_LIGATURE;
                default -> ContextPart.NESTED_CONTEXT;
            };
            byte[] nested = switch (kind) {
                case 0 -> lookup(1, filter(), List.of(singleSubstitutions()));
                case 1 -> lookup(4, filter, List.of(ligatures(remaining), ligatures(remaining)));
                default -> contextualLookup(lookups, filter, remaining, level + 1);
            };
            if (!omitted.contains(part)) {
                actions.addAll(List.of(index, lookups.size()));
            }
            lookups.add(nested);
            minCount = kind == 0 ? minCount : Math.min(minCount, index + 1);
            isChanged = true;
        }
        boolean isProtection = actions.isEmpty();
        List<Object> fields = new ArrayList<>(List.of(3));
        if (isChained) {
            addCoverages(fields, omitted.contains(ContextPart.BEFORE), random.nextInt(3));
            addCoverages(fields, false, inputCount);
            addCoverages(fields, omitted.contains(ContextPart.AFTER), random.nextInt(3));
            fields.add(actions.size() / 2);
        } else {
            addCoverages(fields, false, inputCount);
            fields.add(2, actions.size() / 2); // follows the number of input glyphs
        }
        fields.addAll(actions);
        return isProtection && omitted.contains(ContextPart.PROTECTION) ? null : struct(fields.toArray());
    }

    /** Adds a number and as many coverage tables, or none if they are omitted. */
    private void addCoverages(List<Object> fields, boolean isOmitted, int count) {
        fields.add(isOmitted ? 0 : count);
        for (int i = 0; i < count; i++) {
            byte[] coverage = coverage(commonGlyphs(6));
            if (!isOmitted) {
                fields.add(coverage);
            }
        }
    }

    private int commonGlyph() {
        return common.get(random.nextInt(common.size()));
    }

    private List<Integer> commonLetters() {
        List<Integer> letters = common.stream().filter(glyph -> glyphClasses[glyph] != MARK).toList();
        return letters.isEmpty() ? List.of(0) : letters;
    }

    /** Creates a lookup that combines letters, often to another common one, and skips some or all marks. */
    private byte[] letterLigatures() {
        List<Integer> letters = commonLetters();
        List<Object> fields = new ArrayList<>(List.of(1, coverage(new TreeSet<>(letters)), letters.size()));
        for (int i = 0; i < letters.size(); i++) {
            int count = 1 + random.nextInt(3);
            List<Object> set = new ArrayList<>(List.of(count));
            for (int j = 0; j < count; j++) {
                int components = pick(new int[] { 2, 2, 3, 4 });
                int result = random.nextInt(4) == 0 ? result() : letters.get(random.nextInt(letters.size()));
                List<Object> ligature = new ArrayList<>(List.of(result, components));
                for (int k = 1; k < components; k++) {
                    ligature.add(letters.get(random.nextInt(letters.size())));
                }
                set.add(struct(ligature.toArray()));
            }
            fields.add(struct(set.toArray()));
        }
        return lookup(4, new Filter(pick(new int[] { 8, 8, 8, 0x100, 0x200, 0x10 }), random.nextInt(2)),
                List.of(struct(fields.toArray())));
    }

    /** Returns the first of the common glyphs that is not a mark, or .notdef if all of them are. */
    private int commonLetter() {
        return common.stream().filter(glyph -> glyphClasses[glyph] != MARK).findFirst().orElse(0);
    }

    private TreeSet<Integer> commonGlyphs(int max) {
        TreeSet<Integer> glyphs = new TreeSet<>();
        for (int i = 1 + random.nextInt(max); i > 0; i--) {
            glyphs.add(commonGlyph());
        }
        return glyphs;
    }

    /** Often returns a glyph that later lookups can use again. */
    private int result() {
        int glyph = random.nextBoolean() ? commonGlyph() : random.nextInt(NUM_GLYPHS);
        return isNested && glyphClasses[glyph] == MARK ? commonLetter() : glyph;
    }

    // Positioning

    private byte[] gpos() {
        List<byte[]> lookups = new ArrayList<>();
        for (int i = 3 + random.nextInt(3); i > 0; i--) {
            lookups.add(lookup());
        }
        // The first feature is for the default language, the second one for German.
        byte[] features = struct(2, "kern", feature(lookups.size()), "kern", feature(lookups.size()));
        byte[] script = struct(struct(0, 0xFFFF, 1, 0), 1, "DEU ", struct(0, 0xFFFF, 1, 1));
        byte[] scripts = random.nextInt(4) == 0
                ? struct(1, "DFLT", script)
                : struct(2, "DFLT", struct(struct(0, 0xFFFF, 0), 0), "latn", script);
        List<Object> list = new ArrayList<>(List.of(lookups.size()));
        list.addAll(lookups);
        return struct(1, 0, scripts, features, struct(list.toArray()));
    }

    /** Uses most of the lookups. */
    private byte[] feature(int lookupCount) {
        List<Object> indexes = new ArrayList<>();
        for (int i = 0; i < lookupCount; i++) {
            if (indexes.isEmpty() || random.nextInt(4) != 0) {
                indexes.add(i);
            }
        }
        indexes.addAll(0, List.of(0, indexes.size()));
        return struct(indexes.toArray());
    }

    private byte[] lookup() {
        // Flags that skip bases, ligatures and marks, or marks outside of a class or set
        int flags = isUnfiltered ? 0 : new int[] { 0, 0, 2, 4, 8, 8, 0xC, 0x100, 0x200, 0x10 }[random.nextInt(10)];
        boolean extension = random.nextInt(3) == 0;
        int count = 1 + random.nextInt(3);
        List<Object> fields = new ArrayList<>(List.of(extension ? 9 : 2, flags, count));
        for (int i = 0; i < count; i++) {
            byte[] subtable = random.nextBoolean() ? glyphPairs() : classPairs();
            fields.add(extension ? concat(words(1, 2, 0, 8), subtable) : subtable);
        }
        if ((flags & 0x10) != 0) {
            fields.add(random.nextInt(2)); // mark filtering set
        }
        return struct(fields.toArray());
    }

    private byte[] glyphPairs() {
        int leftFormat = leftFormat();
        int rightFormat = pick(regions == null ? RIGHT_FORMATS : VARYING_RIGHT_FORMATS);
        TreeSet<Integer> left = glyphs(12);
        List<Object> fields = new ArrayList<>(List.of(1, coverage(left), leftFormat, rightFormat, left.size()));
        for (int i = 0; i < left.size(); i++) {
            TreeSet<Integer> right = glyphs(12);
            List<Object> set = new ArrayList<>(List.of(right.size()));
            for (int glyph : right) {
                set.add(glyph);
                addValues(set, leftFormat);
                addValues(set, rightFormat);
            }
            fields.add(struct(set.toArray()));
        }
        return struct(fields.toArray());
    }

    private byte[] classPairs() {
        int leftFormat = leftFormat();
        int rightFormat = pick(regions == null ? RIGHT_FORMATS : VARYING_RIGHT_FORMATS);
        int leftCount = 1 + random.nextInt(4);
        int rightCount = 1 + random.nextInt(4);
        // One class too many, so that some glyphs can be outside of the matrix
        List<Object> fields = new ArrayList<>(List.of(2, coverage(glyphs(20)), leftFormat, rightFormat,
                classes(leftCount + 1), classes(rightCount + 1), leftCount, rightCount));
        for (int i = 0; i < leftCount * rightCount; i++) {
            addValues(fields, leftFormat);
            addValues(fields, rightFormat);
        }
        return struct(fields.toArray());
    }

    private void addValues(List<Object> fields, int format) {
        for (int bit = 0; bit < 16; bit++) {
            if ((format & 1 << bit) != 0) {
                fields.add(bit < 4 ? value() : device());
            }
        }
    }

    private int leftFormat() {
        return pick(regions == null ? LEFT_FORMATS : VARYING_LEFT_FORMATS);
    }

    /**
     * Returns the table that belongs to a value, or 0 if there is none, as always in static fonts. Most of them refer
     * to a delta set, some of which do not exist. The others only apply to certain sizes, so they have no effect.
     */
    private Object device() {
        if (regions == null) {
            return 0;
        }
        int outer = random.nextInt(deltaSetCounts.length);
        return switch (random.nextInt(8)) {
            case 0, 1 -> 0;
            case 2 -> struct(9, 12, 1 + random.nextInt(3), random.nextInt(0x10000), random.nextInt(0x10000));
            case 3 -> random.nextBoolean() ? VariationBuilder.variationIndex(0xFFFF, 0xFFFF)
                    : VariationBuilder.variationIndex(outer, deltaSetCounts[outer]);
            default -> VariationBuilder.variationIndex(outer, random.nextInt(deltaSetCounts[outer]));
        };
    }

    /** Creates a variation store, whose lists have deltas of all sizes. */
    private byte[] variationStore() {
        byte[][] lists = new byte[deltaSetCounts.length][];
        for (int i = 0; i < lists.length; i++) {
            int[] indexes = random.ints(1 + random.nextInt(6), 0, regions.length).toArray();
            int wordCount = random.nextInt(indexes.length + 1);
            boolean isLong = random.nextInt(4) == 0;
            int[][] deltaSets = new int[deltaSetCounts[i]][indexes.length];
            for (int[] deltas : deltaSets) {
                Arrays.setAll(deltas, j -> j < wordCount || isLong
                        ? random.nextInt(-400, 401) : random.nextInt(-128, 128));
            }
            lists[i] = VariationBuilder.list(
                    wordCount | (isLong ? VariationBuilder.LONG_WORDS : 0), indexes, deltaSets);
        }
        return VariationBuilder.store(regions[0].length / 3, regions, lists);
    }

    /** Returns a value that is often zero, because even such a pair hides others. */
    private int value() {
        return random.nextInt(5) == 0 ? 0 : random.nextInt(-300, 301);
    }

    private int pick(int[] values) {
        return values[random.nextInt(values.length)];
    }

    private TreeSet<Integer> glyphs(int max) {
        TreeSet<Integer> glyphs = new TreeSet<>();
        for (int i = 1 + random.nextInt(max); i > 0; i--) {
            glyphs.add(random.nextInt(NUM_GLYPHS));
        }
        return glyphs;
    }

    // Glyph classes

    private byte[] gdef() {
        return gdef(0, BASE, BASE, BASE, BASE, LIGATURE, MARK, MARK);
    }

    /** @param choices classes to choose from */
    private byte[] gdef(int... choices) {
        int[] classes = new int[NUM_GLYPHS];
        for (int i = 1; i < classes.length; i++) {
            classes[i] = pick(choices);
        }
        glyphClasses = classes;
        byte[] first = coverage(glyphs(10));
        byte[] sets = concat(words(1, 2, 0, 12, 0, 12 + first.length), first, coverage(glyphs(10)));
        byte[] table = struct(1, 2, classes(classes), 0, 0, classes(3), sets);
        return regions == null ? table : VariationBuilder.withStore(table, variationStore());
    }

    private byte[] classes(int count) {
        int[] classes = new int[NUM_GLYPHS];
        Arrays.setAll(classes, _ -> random.nextInt(count));
        return classes(classes);
    }

    /** Uses either of the two formats. */
    private byte[] classes(int[] classes) {
        if (random.nextBoolean()) {
            return concat(words(1, 0, classes.length), words(classes));
        }
        List<Object> ranges = new ArrayList<>();
        for (int i = 0; i < classes.length; i++) {
            if (classes[i] != 0) {
                ranges.addAll(List.of(i, i, classes[i]));
            }
        }
        ranges.addAll(0, List.of(2, ranges.size() / 3));
        return struct(ranges.toArray());
    }

    /** Uses either of the two formats. */
    private byte[] coverage(TreeSet<Integer> glyphs) {
        List<Object> fields = new ArrayList<>();
        if (random.nextBoolean()) {
            fields.addAll(List.of(1, glyphs.size()));
            fields.addAll(glyphs);
        } else {
            fields.addAll(List.of(2, glyphs.size()));
            int index = 0;
            for (int glyph : glyphs) {
                fields.addAll(List.of(glyph, glyph, index++));
            }
        }
        return struct(fields.toArray());
    }

    // Other tables

    private Map<String, byte[]> commonTables() {
        glyphIds.clear();
        for (int i = 1; i < NUM_GLYPHS; i++) {
            glyphIds.add(i);
        }
        Collections.shuffle(glyphIds, random);
        ByteBuffer cmap = ByteBuffer.allocate(28 + 12 * CHARACTERS.length());
        cmap.put(words(0, 1, 3, 10, 0, 12, 12, 0)).putInt(cmap.capacity() - 12).putInt(0).putInt(CHARACTERS.length());
        for (int i = 0; i < CHARACTERS.length(); i++) {
            cmap.putInt(characters.charAt(i)).putInt(characters.charAt(i)).putInt(glyphIds.get(i));
        }

        int[] metrics = new int[2 * NUM_GLYPHS];
        Arrays.setAll(metrics, i -> i % 2 == 0 ? random.nextInt(1000) : 0);
        Map<String, byte[]> tables = new TreeMap<>();
        tables.put("cmap", cmap.array());
        if (regions != null) {
            tables.put("fvar", axes(regions[0].length / 3));
        }
        tables.put("glyf", new byte[4]);
        tables.put("head", ByteBuffer.allocate(54)
                .putInt(0, 0x00010000).putInt(12, 0x5F0F3CF5).putShort(18, (short) 1000).array());
        tables.put("hhea", ByteBuffer.allocate(36).putInt(0, 0x00010000)
                .putShort(4, (short) 800).putShort(6, (short) -200).putShort(34, (short) NUM_GLYPHS).array());
        tables.put("hmtx", words(metrics));
        tables.put("loca", new byte[2 * (NUM_GLYPHS + 1)]);
        tables.put("maxp", ByteBuffer.allocate(32).putInt(0, 0x00010000).putShort(4, (short) NUM_GLYPHS).array());
        return tables;
    }

    /** Combines tables, with offsets from the start of a file that has the font at the given position. */
    static byte[] sfnt(Map<String, byte[]> tables, int position) {
        int count = tables.size();
        int power = Integer.highestOneBit(count);
        ByteBuffer header = ByteBuffer.allocate(12 + 16 * count).putInt(0x00010000).put(words(
                count, 16 * power, Integer.numberOfTrailingZeros(power), 16 * (count - power)));
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        tables.forEach((tag, table) -> {
            header.put(tag.getBytes(StandardCharsets.US_ASCII)).putInt(0)
                    .putInt(position + header.capacity() + data.size()).putInt(table.length);
            data.writeBytes(Arrays.copyOf(table, (table.length + 3) / 4 * 4));
        });
        return concat(header.array(), data.toByteArray());
    }

    // Binary data

    /**
     * Creates a table from 16-bit numbers and the nested tables that follow it.
     *
     * @param fields numbers, tags as strings, or nested tables, which are replaced by their offsets
     */
    private static byte[] struct(Object... fields) {
        int size = 0;
        for (Object field : fields) {
            size += field instanceof String ? 4 : 2;
        }
        ByteBuffer header = ByteBuffer.allocate(size);
        ByteArrayOutputStream nested = new ByteArrayOutputStream();
        for (Object field : fields) {
            switch (field) {
                case Integer value -> header.putShort(value.shortValue());
                case String tag -> header.put(tag.getBytes(StandardCharsets.US_ASCII));
                case byte[] table -> {
                    int offset = size + nested.size();
                    if (offset > 0xFFFF) {
                        throw new IllegalStateException("Nested table is too far away");
                    }
                    header.putShort((short) offset);
                    nested.writeBytes(table);
                }
                default -> throw new IllegalArgumentException("Unexpected field " + field);
            }
        }
        return concat(header.array(), nested.toByteArray());
    }

    private static byte[] words(int... values) {
        ByteBuffer buffer = ByteBuffer.allocate(2 * values.length);
        for (int value : values) {
            buffer.putShort((short) value);
        }
        return buffer.array();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            result.writeBytes(part);
        }
        return result.toByteArray();
    }
}
