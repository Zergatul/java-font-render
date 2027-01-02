# java-font-render

A standalone Java 25 library for parsing and rendering TrueType and OpenType fonts. The internal parsers read the table directory, basic `head` and `maxp` properties, horizontal metrics (`hhea`, `hmtx`), `OS/2` line metrics and style classes, localized font names (`name`), Unicode character mapping (`cmap` formats 4 and 12) with variation sequences (format 14), simple and composite glyph outlines (`loca`, `glyf`), legacy pair kerning (`kern`), kerning, other single and pair adjustments and the attachment of marks to base glyphs, to components of ligatures and to other marks from the glyph positioning table (`GPOS`), single, multiple, alternate, ligature and contextual substitutions from the glyph substitution table (`GSUB`), the glyph classes that both rely on (`GDEF`), color layers with their palettes (`COLR` version 0, `CPAL`), and the axes, named instances and normalized coordinates of variable fonts (`fvar`, `avar` version 1), and the variations of horizontal metrics (`HVAR`) and of the supported values in `GPOS`. The variations of TrueType outlines (`gvar`) are [decoded](#variations-of-truetype-outlines) and can be applied to [simple](#outlines-of-simple-glyphs) and [composite](#outlines-of-composite-glyphs) glyphs and their [horizontal metrics](#metrics-of-truetype-glyphs), including in [variable font instances](#other-instances). Outlines can also come from `CFF` version 1 and `CFF2`, whose charstrings are interpreted and rendered with their original cubic curves. Variable fonts are shown at their default settings unless you select [others](#other-instances). For `CFF2` fonts, these apply to single glyphs and to [lines of text](#variable-fonts-in-lines).

Outlines can be rendered into antialiased coverage masks by an internal reference rasterizer, one glyph at a time or as a single line of text. Color glyphs such as emoji are rendered as several masks with one color each. TrueType glyphs in lines can optionally be [hinted](#hinted-lines).

## Rendering text

This draws a line of text into an image in memory. Everything that applications need is in the package `com.zergatul.font.ttf`.

```java
FontFace face = FontFile.open(Path.of("font.ttf")).face(0);
ScaledFont font = new ScaledFont(face, 32); // pixels per em
ColorImage image = font.layout("jumping fjord").toImage(0xFF202020); // opaque, as 0xAARRGGBB
```

`image.pixels()` has the layout of `BufferedImage.TYPE_INT_ARGB`. To place the image, draw it at `(x + image.left(), baselineY + image.top())`. `top()` is usually negative, because it is relative to the baseline. So is `left()` if a glyph reaches beyond the start of the text, since the image never cuts anything off.

`TextOptions` select fallback fonts, kerning, ligatures, letter spacing, quality, [hinting, digits, small capitals, script and palettes](docs/public-api.md#hinting-features-and-colors). To give parts of a line their own colors, lay out a `SegmentedText`, `place` the line and draw it into a `ColorImage` that covers its `bounds()`.

```java
TextOptions options = TextOptions.DEFAULT.withFallback(List.of(symbols, emoji)).withLetterSpacing(0.5);
TextLine line = font.layout(new SegmentedText(List.of("Status: ", "ready")), options);
PlacedTextLine placed = line.place(0, 0);
ColorImage image = ColorImage.covering(placed.bounds());
placed.drawTo(image, segment -> segment == 0 ? 0xFF202020 : 0xFF008000);
```

For a [variable font](docs/public-api.md#variable-fonts), create the `ScaledFont` from an instance with the weight or other settings that you want. To load fallback fonts only when a text needs them, pass a [`FallbackProvider`](docs/public-api.md#fallback-fonts-on-demand) instead of a list.

```java
FontInstance semiBold = face.instance(VariationSettings.DEFAULT.with("wght", 600));
ScaledFont font = new ScaledFont(semiBold, 32);
```

To list fonts without loading them, use `FontFile.inspect`. It returns the names of every face and whether it is monospaced, usually with two short reads per file. See [Finding fonts](docs/public-api.md#finding-fonts).

```java
for (FontInfo info : FontFile.inspect(path)) {
    System.out.println(info.faceIndex() + ": " + info.fullName().orElse("?"));
}
```

### Rasterizing on worker threads

`drawDeferred` visits the glyphs on the calling thread. Create a request for each missing mask inside the callback. Send only the request to your worker pool. Glyph positions are known immediately, so pending glyphs can leave gaps without moving the rest of the text.

This example keeps masks in RAM. Keep the map on the render thread across frames. The application supplies a background executor (`workers`) and a function to draw a mask (`draw`).

```java
// Once per renderer
Map<GlyphKey, CompletableFuture<CoverageMask>> masks = new HashMap<>();

// Each frame
line.drawDeferred(x, baselineY, glyph -> {
    boolean ready = true;
    for (DeferredLayer layer : glyph.layers()) {
        var future = masks.computeIfAbsent(layer.key(), _ -> {
            GlyphRequest request = layer.request();
            return CompletableFuture.supplyAsync(request::rasterize, workers);
        });
        ready &= future.state() == Future.State.SUCCESS;
    }
    if (!ready) return; // skip this glyph for this frame, including any layers already available

    for (DeferredLayer layer : glyph.layers()) {
        CoverageMask mask = masks.get(layer.key()).resultNow();
        if (!mask.isEmpty()) {
            draw(mask, layer.x() + mask.left(), layer.y() + mask.top(), layer.color(0xFF202020));
        }
    }
});
```

This short example assumes the pool accepts submissions and leaves failed glyphs hidden. Limit the cache and queue in a long-running application. The [texture atlas example](docs/public-api.md#styled-text-with-a-glyph-atlas) handles rejected tasks, upload limits and cleanup.

If the text changes often, pass a `LayoutCache` to `layout`. Threads can share fonts, options, lines, keys and requests, but a `FallbackProvider` has to support this if options with it are shared. Use each `LayoutCache` and `ColorImage` on one thread at a time.

[Public API](docs/public-api.md) has complete examples, also for several lines and for an atlas with worker threads. `.\gradlew.bat javadoc` creates the reference in `build/docs/javadoc`.

The rest of this README describes the internals. Its examples also use package-private types and methods, which applications cannot access.

## Internal parsers

The `name` parser accepts up to 16 MiB of combined string and language-tag data per table. Each reference counts toward the limit, even when records share storage, because the parser decodes them separately.

`FontInspector` is behind `FontFile.inspect`, and reads parts of a file instead of all of it. It uses the same parsers for the collection header, the table directory and `name`, and takes only `isFixedPitch` from `post`.

- The first read is 4 KiB from the start of the file, which usually has all table directories. Longer headers and directories, or those elsewhere, need further reads.
- Nearby names and pitch values are read together, even across faces in a collection. Each read spans at most 256 KiB with gaps of up to 4 KiB. Faces with the same `name` or `post` table share the result.
- At most 196,605 bytes of a `name` table are read, because its 16-bit offsets cannot refer to anything beyond.
- A file can have up to 4,096 faces, and 64 MiB of directories, name tables and strings. Every use of shared data counts, except for tables that several faces have in common. Files beyond these limits are rejected, although `FontFile.open` may accept them.

The `cmap` parser selects one Unicode subtable. It prefers format 12 over format 4. Within a format it favors records whose encoding ID matches the format’s Unicode range, then Windows over the Unicode platform. Fonts with only a Windows Symbol mapping are unsupported. Unmapped code points, invalid Unicode scalar values and out-of-range glyph IDs yield glyph 0 (`.notdef`).

A second, optional subtable in format 14 lists variation sequences, which consist of a character and a variation selector. It is only read from the record with platform 0 and encoding 5, and only together with one of the subtables above. `FontFace.variation(codePoint, selector)` distinguishes three cases.

| Support | Glyph |
| --- | --- |
| `DEFAULT` | The font lists the sequence with the usual glyph of the character |
| `ALTERNATE` | The font lists the sequence with a glyph of its own |
| `UNSUPPORTED` | The font does not list the sequence, or has no usable glyph for it. The result is the glyph of the character alone. |

- The order, ranges and offsets are checked when a face is opened. If anything is wrong, the font counts as having no variation sequences, while its characters stay available.
- Ranges stay compressed. Several selectors can share a list of the same type at the same offset. Other overlaps invalidate the variation subtable.
- A sequence with a glyph that does not exist, or with glyph 0, is not supported. If a font lists a sequence in both ways, the usual glyph is used.

The `kern` parser reads version 0 of the table as defined by OpenType and uses its horizontal pair lists (format 0). Subtables add up in file order, and one with the override flag replaces the sum so far for the pairs it lists. Vertical, cross-stream and minimum values, format 2 and unknown subtable versions are skipped, so minimum values do not limit the adjustments. Apple's version 1 is not supported. If a used pair list is truncated, a subtable length does not match, or a pair is repeated in one list, the whole table is ignored. The exception is a list too long for the 16-bit length, as in Calibri, Cambria and Corbel Bold. There the length may be wrapped or saturated, and the number of pairs is used instead.

The OpenType Layout parser reads the scripts, language systems, features and lookups shared by `GPOS` and `GSUB`. Lookup subtables are available as bounded readers, and only those for single and pair adjustments, for the attachment of marks to base glyphs, to components of ligatures and to other marks and for single, multiple, alternate, ligature and contextual substitutions are interpreted. The parser supports both formats of `Coverage` and `ClassDef` and checks their ordering and indexes.

- A script that the font does not list uses the features of `DFLT`. A language that the script does not list uses the default language system of this script. If the script has none, it has no features for this language, and there is no further fallback.
- `gpos.lookupIndexes("latn", "dflt", "kern")` selects the Latin script’s default kerning lookups. The result is a `BitSet` whose ascending indexes give the order of application, with duplicates removed. The required feature of a language system is available separately.
- Opening a face checks the header and top-level lists. A null list offset is treated as an empty list. Nested tables are checked on demand. To bound work on overlapping data, a request reads each shared feature table once and accepts up to 262,144 lookup references.
- Feature variations of variable fonts are ignored, and the default features apply.

`GposPositioning` interprets lookups in `GPOS` for one script and language. They come from the `kern` feature, which depends on the selected [kerning](#kerning), from the `mark` feature if [marks are attached](#combining-marks), also from `mkmk` if they are [stacked](#stacked-marks), and from the features selected with [`Substitutions`](#substitutions). The selected features have the same tags as in `GSUB`, including `rlig` and the feature that the language system marks as required. They apply even if `GSUB` has nothing usable for them.

- Single adjustments (lookup type 1) and pair adjustments (type 2) are supported in both formats, directly or in extension subtables (type 9). Contextual lookups and other unsupported lookup types are skipped, while the remaining ones still apply.
- Attachments of marks to base glyphs (type 4) are supported in the `mark` feature, also in extension subtables. Every mark has an anchor and a class, and every base glyph has up to one anchor per class. The mark is moved so that its anchor meets that of its class. If the base glyph has no anchor for this class, the next subtable is tried. All three anchor formats are read, but only their coordinates are used. Contour points (format 2) only matter for hinted outlines, and the device tables and variations of format 3 are treated as described below.
- Attachments of marks to ligatures (type 5) are supported in the same places. Every ligature has a table with a row for each component, which has up to one anchor per class. A mark uses the row of the character that it follows, and one after the whole ligature uses the last row. If the mark belongs to a component beyond the table, the last row counts too. If this row has no anchor for the class, no other row is tried, but the next subtable is. The lookup decides which glyphs are ligatures. Their class in `GDEF` does not matter, and neither does whether a substitution made them.
- Attachments of marks to other marks (type 6) work the same way, with an earlier mark instead of the base glyph. They are supported in `mark` and `mkmk` if marks are stacked.
- Lookups apply to the glyphs after substitutions, in the order of their indexes across all features, and add up. A lookup that several features share applies once. If `kern` is one of them and `GPOS` kerning is in use, its values count as kerning, and otherwise as positioning by the other features.
- Within a lookup, the first subtable that has the glyph or pair counts, even if its values are zero. For pairs in format 2, that is every pair with a covered left glyph and classes inside the matrix, including class 0.
- If the required feature is `kern`, it still applies only when `GPOS` kerning is requested. Other required features apply only together with selected substitutions.
- If a subtable for pairs has a value format for the right glyph, the next pair starts after this glyph. Otherwise the right glyph also starts the next pair.
- Horizontal and vertical placement and horizontal advances are used. Vertical advances have no effect on horizontal text. Device tables are ignored. Variations have no effect on the face, which uses the default values, but they apply to [other instances](#kerning-and-marks) of a variable font.
- Lookup flags can skip base glyphs, ligatures or marks, including filters by mark attachment class and mark filtering set. The classes come from `GDEF`. Without glyph classes, `GPOS` can still skip marks identified by their anchors when mark positioning is enabled. The library does not infer classes from Unicode.
- All data is checked when it is read, except for skipped lookups. If any used part is malformed, none of them apply, because a missing subtable could expose values that it should hide. The same happens with more than 4,096 subtables, or more than 16 MiB of data including repeated use of shared parts. The kerning, `mark`, `mkmk` and the selected features are read separately, each with its own limits, so a problem with one of them does not affect the others. The same applies to attachments to ligatures, which are read apart from the rest of `mark` and `mkmk`. If they are malformed, marks are still attached to base glyphs.

`GsubSubstitution` interprets the selected substitutions for one script and language. Selecting any feature also enables `rlig` (required ligatures) and the feature that the language system marks as required. The optional features are `liga` (standard ligatures), `dlig` (discretionary ligatures), `tnum` and `pnum` (tabular and proportional figures), `lnum` and `onum` (lining and old-style figures), and `smcp` and `c2sc` (small capitals for lowercase and for capital letters).

- Single substitutions (lookup type 1, formats 1 and 2), multiple ones (type 2), alternates (type 3) and ligatures (type 4) are supported, directly or in extension subtables (type 7).
- Multiple substitutions replace one glyph by a sequence of one or more. The lookup continues after all of them, and later lookups treat them like any other glyphs. OpenType does not allow an empty sequence, so a font that uses one counts as malformed. HarfBuzz deletes the glyph instead.
- Alternates offer several glyphs for one, and the first of them is always used, as in HarfBuzz for a feature that is simply turned on. Palatino Linotype has its proportional digits like this. A glyph with an empty list of alternates does not match, so the next subtable is tried. The glyphs after the first one are not checked.
- Contextual (type 5) and chained contextual substitutions (type 6) are supported in format 3, where every glyph of the sequence has its own coverage table.
- Lookups of other types are skipped, while the remaining ones still apply. A contextual lookup with any subtable in format 1 or 2 is skipped as a whole, because the other subtables could replace glyphs that this one protects. A font that uses such lookups to prevent a ligature in some places can therefore show it there.
- All other features, such as `ccmp`, `locl`, `calt` and `clig`, are ignored.
- A selected feature that the font does not have, or only with unsupported lookups, has no effect on the others. `features()` lists those with at least one supported lookup.
- Lookups apply in the order of their indexes, and each of them once, even if several features share it. Every lookup goes over the result of the previous ones from left to right. It does not look at its own output again, except as the context before a glyph.
- A context applies its nested lookups in the order the font specifies, each at one position in the input. A lookup referenced only by a context runs only at the positions that context selects. Matching resumes after the input, so the next match can start in the lookahead.
- A context with no actions still matches and protects its input from later subtables of the lookup. If any action refers to an unsupported lookup, the context skips all its actions because they can depend on one another.
- If a nested ligature shortens the input, later actions count only the input glyphs that remain. For example, a context can match A and B across a skipped mark. If a nested lookup combines A with the mark, the second input is still B. This can differ from HarfBuzz 15.2.0 when a ligature consumes a glyph the context skipped or reaches beyond the matched input.
- If a nested lookup expands a glyph of the input, all new glyphs belong to the input in its place, even those that the context would skip. Later actions count them, so they can also use indexes beyond the original input. Such an index is only accepted after an action that refers to a multiple or contextual lookup. Glyphs that come from skipped ones, or from those after the input, do not belong to it. Matching resumes after the last glyph of the changed input.
- This differs from HarfBuzz 15.2.0 in two cases. If a nested context skips glyphs and expands one after its first, HarfBuzz counts the wrong glyphs from then on. If it expands a glyph after the input of the outer context, HarfBuzz resumes in the middle of the new glyphs instead of at the first one.
- The first matching subtable counts. Within a subtable, the first matching ligature in the order of the font counts, even if a longer one follows.
- Lookup flags skip glyphs as described above for `GPOS`. A skipped mark stays behind the ligature. It remembers its component, so marks from different components of a ligature are not combined with each other later, and are not the input of the same context. A nested lookup skips glyphs by its own flags, but always applies to the glyph that the context selected.
- The glyphs of a sequence keep the relation to ligatures of the one that they replace. An expanded mark still belongs to the same component. HarfBuzz can assign the new marks to different ones after a further ligature, and then does not combine them with each other. The parts of an expanded ligature all count as this ligature. If a ligature is made from the parts of an expanded character, these count as a single component, as in HarfBuzz.
- All used data is checked when it is read, including nested lookups. If any used part is malformed or refers to a glyph or lookup that does not exist, the font counts as having no substitutions for this script and language. The same happens with more than 4,096 subtables, or more than 4 MiB of data including repeated use of shared parts.
- Matching is limited to an average of 4,096 steps for each glyph of a run, where trying a subtable, a ligature or a glyph of a sequence is a step, as well as skipping a glyph, applying a nested lookup or creating a glyph of a sequence. Contexts can refer to each other, even in a cycle, with up to 64 levels below the lookup of a feature.
- Each run allows 8 added glyphs and 16 source character references per original glyph. All runs in a line share an extra allowance of 4,096 added glyphs and 65,536 references. This keeps alternating fallback fonts from multiplying the limits. Additions count even when a later ligature removes the glyphs. The source limit includes the work of collecting references. A run that exceeds either limit keeps its original glyphs and leaves the shared allowance intact.
- Beyond any of these limits, the whole run stays as it was.

The `COLR` parser reads the layers of version 0, which are outlines of other glyphs filled with one color. Many fonts with version 1, such as Segoe UI Emoji, have them as well for compatibility. The paint graphs of version 1 with gradients and transforms are not read, so glyphs that have nothing else stay monochrome. The `CPAL` parser reads the palettes of versions 0 and 1, but ignores their types and labels.

- All records are checked when a face is opened: the ascending order of base glyphs, the ranges of layers and palettes, and that all glyphs and palette entries exist. If anything is wrong, the font counts as having no color layers. The same applies without a usable `CPAL` table, as the specification requires, even if all layers use the foreground color.
- Layers and palettes that overlap in the file are stored only once.
- A base glyph with zero layers is an ordinary glyph.

The `glyf` parser reads one glyph at a time and returns its original numbered points in font units, without adding implied points. Empty, simple and composite glyphs have distinct types. Flag bit 7, which marks cubic curves in newer `glyf` proposals, is reserved in the supported table format, so glyphs that use it are rejected.

A glyph can also be resolved into a flat, unhinted outline that combines all nested components, with fractional coordinates where components are transformed. The outline names the glyph that provides its metrics. Component offsets are unscaled unless the font requests otherwise, and are never rounded to pixels at this stage. A scaled offset is multiplied by the full component matrix. Components can be attached to each other by contour points, but not by phantom points. Cycles are rejected, as are outlines with more than 64 nested composite glyphs, 65,535 components in total or 65,536 points.

A `GlyphOutline` can be traced as closed paths of straight lines and quadratic curves, one per contour, still in unhinted font units. This is where implied points are added. Closing a path draws the last straight edge, while a last curve is always explicit. Contours keep their order and direction, and degenerate ones are not filtered out.

`GlyphOutline.bounds()` computes the smallest axis-aligned box around the paths in fractional font units, independently of the integer bounds stored in the glyph header. See [Outlines and paths](#outlines-and-paths).

The `CFF` parser reads the parts of a version 1 table that describe outlines. [`FontFace`](#faces-and-sizes) uses it, but the raw data and charstrings are also available on their own.

```java
CffTable cff = CffTable.read(file.directory(0));
FontReader charString = cff.charString(glyphId);           // raw Type 2 charstring
CffFontDict dict = cff.fontDict(glyphId);                  // FontMatrix, defaultWidthX, nominalWidthX
FontReader local = dict.localSubrs().get(operand);         // adds the bias
FontReader global = cff.globalSubrs().get(operand);
CharStringOutline outline = cff.outline(glyphId);          // interprets the charstring
```

- Charstrings and subroutines are returned as independent readers, each bounded to its own data. `outline` interprets them, as described below.
- CID-keyed fonts have up to 256 font dictionaries with their own matrix, widths and local subroutines, which `FDSelect` assigns to glyphs in format 0 or 3. If both the font and such a dictionary have a `FontMatrix`, the one of the dictionary applies first. If only one of them has it, that one is used, and otherwise the default of 1/1000. The matrix is not compared with `unitsPerEm`. If the numbers of combined matrices are too large, the whole table is rejected.
- The header and each nonempty INDEX specify an offset size of 1 to 4 bytes independently. The number of charstrings has to match `maxp`. The structures referenced by the dictionaries must follow the global subroutines. Each Private DICT is required but can be empty. Its local subroutine INDEX must follow it.
- The parser checks the first and last offsets of an INDEX up front. It checks the remaining charstring and subroutine offsets on demand, so a damaged offset only affects entries that use it.
- Dictionaries of more than 65,535 bytes are rejected, which bounds the work when all of them share the same data. The syntax of a dictionary is checked completely, while unknown operators are ignored. If an operator is repeated, the last one counts.
- Names, strings, charsets and encodings are not available, and hints are not used. Sets of several fonts, synthetic and multiple master fonts, Type 1 charstrings and standalone `.cff` files are not supported. [CFF2](#cff2) has its own parser.

`CffTable.outline(glyphId)` runs the Type 2 charstring of a glyph and returns its width and contours. Every request starts from scratch, so glyphs do not affect each other, and a malformed one throws a `FontFormatException` only for itself.

- `CharStringOutline.traceTo` passes closed paths of straight lines and cubic curves to a `CubicPathSink`. Neither this nor the [rasterizer](#reference-rasterizer) flattens curves or converts them to quadratic ones. See also [Outlines and paths](#outlines-and-paths).
- Coordinates are in the units of the charstring, with y pointing up. The `fontMatrix()` of `cff.fontDict(glyphId)` is not applied. `CffGlyphOutline`, which a face returns, [does this](#outlines-and-paths).
- A contour starts with a moveto operator and ends with the next one or the glyph, so it is always closed. As for `GlyphOutline`, the closing line is not reported unless the charstring draws it. The next contour is relative to the last point that was drawn, not to the start of the closed contour. Contours without segments and segments without length are kept.
- `width()` is `nominalWidthX` plus the number at the start of the charstring, or `defaultWidthX` if there is none. It is available for comparisons. The advance width of an OpenType font comes from `hmtx`.
- All operators for lines, curves and flexes are supported. Flexes are always drawn as two curves. Stem hints and hint masks are only read to find where the masks end, and the deprecated `dotsection` is ignored.
- Local subroutines come from the font dictionary of the glyph. Subroutines share operands, hints and the current point with their callers, and can end the glyph.
- Operators for arithmetic, conditions, the stack and the transient array are supported. Numbers are calculated with double precision. Results outside the 16.16 range, division by zero and square roots of negative numbers are rejected. Each glyph starts its own repeatable sequence of `random` values in (0, 1] using `initialRandomSeed` from its Private DICT. Unset elements of the transient array are 0.
- Every operator needs a valid number of operands, a path has to begin with a moveto operator, and charstrings and subroutines have to end with `endchar` or `return`. Other libraries tolerate some of these errors, which the specification does not allow. Data after the end is ignored.
- The limits are those of the specification, 48 operands, 10 nested subroutines and 96 stem hints, as well as 65,536 points and 1,048,576 operands and operators per glyph. Those of a subroutine count for every call.
- Accented characters that `endchar` assembles from two other glyphs (also known as `seac`) are rejected, because this deprecated form needs the charset of the font. So are the operators for multiple master fonts, CFF2 and Type 1, and all reserved ones.

### CFF2

`Cff2Table` reads static and variable CFF2 fonts. It starts at the default instance, where every axis has a normalized coordinate of zero, and `instance(coordinates)` returns the same table at another position. [`FontFace`](#faces-and-sizes) uses it and returns outlines in font units. The raw data and charstrings are also available on their own, in the units of the charstrings.

```java
Cff2Table cff2 = Cff2Table.read(file.directory(0));
CharStringOutline outline = cff2.outline(glyphId);         // default instance, without a width
Cff2Table other = cff2.instance(coordinates);              // NormalizedCoordinates of the font
FontReader charString = cff2.charString(glyphId);          // raw bytes
Cff2FontDict dict = cff2.fontDict(glyphId);                // Private DICT, vsindex and local subroutines
Optional<ItemVariationStore> store = cff2.variationStore();
```

- The number of charstrings has to match `maxp`. This excludes fonts that rely on `VARC` to supply additional glyphs.
- There are up to 65,536 font dictionaries. `FDSelect` assigns them to glyphs in format 0, 3 or 4. It is required if there are several of them. Fonts that have it for a single one are accepted.
- The header, the Top DICT, `FDSelect` and the variation regions are checked up front. Font dictionaries are read on demand and cached with soft references, so the JVM can reclaim them under memory pressure. Charstrings, subroutines and lists of variation regions are read on each request. Malformed data only affects the glyphs that use it.
- `fontMatrix()` gives the scale from charstring units to ems. CFF2 allows only a positive uniform scale. The parser reads this value from the Top DICT, ignores matrices in individual font dictionaries and does not check the scale against `unitsPerEm`. Faces multiply both, as for version 1.
- `dict.privateDict().values(operator)` returns the values for hints of the instance after blending them, but the library does not use hints. As in the font, all but the first value of a list are relative to the previous one.
- The variation store groups regions of the design space into numbered lists. The Private DICT can select a list with `vsindex`, and each charstring can override that choice. The first list is the default.
- For each value, `blend` adds one delta per region in the selected list, multiplied by the scalar of the region. This follows the [OpenType interpolation rules](https://learn.microsoft.com/en-us/typography/opentype/spec/otvaroverview#algorithm-for-interpolation-of-instance-values). Each axis has a factor that rises from 0 at the start of the region to 1 at its peak and falls to 0 at its end. Axes with a peak of zero or invalid coordinates are ignored, and the scalar is the product of all others. At the default position, it is therefore 1 if all axes are ignored, and 0 otherwise.
- Scalars and blended values are calculated with double precision and not rounded, so points of an instance can have fractional coordinates.
- Instances are immutable, share the parsed table and do not affect each other. The scalars of all regions are calculated once for each instance, which also has its own cache of blended Private DICTs. The selected position is always relative to the font and not to the table on which `instance` is called.
- Offsets and `vsindex` never vary. If a font blends the offset of its local subroutines in spite of this, all instances use the default one.
- If the store has another number of axes than the coordinates, `instance` fails. The default instance does not depend on this number and stays available. Without a store, nothing varies, and all positions are the same. The length of the store has 16 bits. Its maximum value means that the store can extend to the end of the table, as in fonts by fontTools.

Charstrings are interpreted by the same code as those of version 1, with these differences:

- They have no width, so `width()` is NaN and an additional operand is an error. They and their subroutines end with their data. Operands without an operator at the end of the glyph are an error.
- As the specification requires, unknown operators are ignored together with all operands. This includes `endchar`, `return` and the operators for calculations.
- `vsindex` can occur once, before the first `blend`. The selected list has to exist. The one from the Private DICT only has to exist if something is blended.
- Each charstring can occupy up to 65,535 bytes. The stack holds up to 513 operands and subroutines can nest 10 levels deep. There is no separate limit for stem hints. The limits on total points and execution steps are the same as in version 1.

## Outlines and paths

`Outline` is what all outlines have in common. It counts contours and points, traces the contours as closed paths and computes their bounds.

| Outline | Units | Own data |
| --- | --- | --- |
| `GlyphOutline` | font units | Numbered TrueType points and the number of components |
| `CffGlyphOutline` | font units | The `CharStringOutline` of a CFF or CFF2 glyph and the matrix that is applied to it |
| `CharStringOutline` | units of the charstring | Original lines, cubic curves and, except in CFF2, the width |

`FontFace.outline(glyphId)` returns one of the first two as a `FaceOutline`, which also names the glyph that provides its metrics. For CFF and CFF2, this is always the glyph itself.

```java
FaceOutline outline = face.outline(glyphId);
Optional<OutlineBounds> bounds = outline.bounds();         // in the units of the outline
outline.traceTo(sink);                                     // PathSink with lineTo, quadTo and cubicTo
```

A sink declares the curves that it can handle, and the compiler rejects outlines with any others. No type of curve is ignored or converted.

| Sink | Curves | Accepted by |
| --- | --- | --- |
| `QuadraticPathSink` | `quadTo` | `GlyphOutline` |
| `CubicPathSink` | `cubicTo` | `CharStringOutline` and `CffGlyphOutline` |
| `PathSink` | both | every `Outline` |

- `bounds()` includes curves as far as they reach and not their control points. Single points and other contours without area count too. An outline without contours returns `Optional.empty()`. The bounds are computed on every call. Pixel rounding, hinting and antialiasing are outside their scope.
- `CurveExtrema.cubic` finds up to two points per axis at which a cubic curve turns back, with their positions on the curve. Between them, the coordinate only increases or only decreases, up to rounding. It measures from the ends of the curve without subtracting numbers of similar size, so curves that barely pass an end, those of a lower degree and those with repeated points need no tolerance. The opposite direction yields exactly the same bounds.
- `CffGlyphOutline` is the same for both versions of CFF. It multiplies the matrix that applies to the glyph, including its translation, by `unitsPerEm` from `head` and transforms the points of every line and curve. Curves stay cubic, and nothing is rounded. In version 1, font dictionaries can have their own matrices, which can also skew, rotate or mirror. Advance widths and side bearings from `hmtx` are already in font units, so it does not affect them.
- A glyph is rejected if its matrix is not invertible, because it would have no area, or if its coordinates are not finite after the transformation. Glyphs with other font dictionaries are not affected.
- `Rasterizer` accepts every `Outline`. `ScaledFont.scale()` is the right scale for font units. For a `CharStringOutline`, the caller has to choose one for the units of the charstring.

## Reference rasterizer

`ReferenceSupersamplingRasterizer` renders an unhinted outline into an 8-bit coverage mask. It is a correctness baseline for later renderers, so it favors simplicity over speed.

```java
CoverageMask mask = new ReferenceSupersamplingRasterizer(8).rasterize(outline, scale, fractionX, fractionY);
```

- It accepts every [`Outline`](#outlines-and-paths), including those that combine lines, quadratic and cubic curves.
- The scale is in pixels per unit of the outline, which is a font unit for the outlines of a face. In masks and on the canvas, y points down.
- It is given only the position of the glyph origin within a pixel, as fractions from 0 up to but not including 1.
- The mask covers the outline bounds extended to whole pixels, including overhangs. It is not trimmed, so it can have rows or columns without coverage. Its integer offsets are relative to the pixel that contains the glyph origin. Outlines without contours or with zero-area bounds yield an empty mask.
- Every pixel has N×N evenly spaced, centered samples, with N from 1 to 64. Coverage is the share of samples inside the shape, rounded to the nearest of 255 steps, with halves rounded up. There is no gamma correction.
- The non-zero winding rule applies to all contours together, regardless of the overlap flag. Overlapping contours merge, while opposite directions cancel out.
- A sample exactly on an edge belongs to the area to the right of it, or below a horizontal one. Coordinates are `double`, so rounding can decide which side of a slanted or curved edge such a sample is on. The result does not depend on the direction in which the edge is drawn.
- Curves are intersected with each row of samples directly. They are not flattened, and cubic curves are not converted to quadratic ones.

Cubic curves are divided where they turn back vertically, so every part crosses a row at most once. The crossing is found with Newton's method, limited to the interval that contains it. If a step would leave the interval, or after 32 steps, the interval is halved instead, so the search always ends after at most 86 steps.

- Vertices and turning points on a row of samples are exact. A row through a vertex counts once if the path continues in the same vertical direction. If the path turns back there, the crossings cancel out.
- Curves are calculated in a fixed direction, even if they end where they start. The same curve in the opposite direction therefore cancels out completely.
- Cubic curves whose four points are on one line are treated as the line between their ends. This is the only case in which a curve is replaced, and does not change the shape. It is decided with the original coordinates, before scaling can round them off the line.
- If the crossing is at a simple fraction such as the midpoint, the solver prefers that fraction when it evaluates to the sample row. At an exact horizontal inflection on the row, the rasterizer can calculate the crossing directly from the control points. Rounding can still affect the result, especially where a curve is almost horizontal.
- Two different curves with the same shape, such as a curve and its two halves, can have slightly different crossings. They only cancel out up to rounding.

Masks larger than 8192 pixels on either side are rejected before allocation, as are glyphs that extend more than 2^30 pixels from their origin. Shapes thinner than the sample spacing can disappear or break apart. The separate [monochrome rasterizer](#monochrome-rasterizer) supports drop-out control for hinted glyphs. Large masks with many samples are slow, and total work is not limited.

## Faces and sizes

`FontFace` is a single face of a standalone font or a collection, independent of size. It combines the parsers above and provides character mapping, outlines, horizontal metrics and line metrics in font units. `ScaledFont` is a face at a positive, finite size in pixels per em, which does not have to be whole.

```java
FontFile file = new FontFile(FontReader.open(path));
FontFace face = file.face(0);
ScaledFont font = new ScaledFont(face, 16);

FaceOutline outline = face.outline(face.glyphId('g'));
var metrics = font.metrics(outline);             // Optional, in pixels
double lineHeight = font.lineMetrics().lineHeight();
```

- A face requires `head`, `maxp` and its outline tables. Other tables that are missing or malformed only make their own data unavailable. Without a supported `cmap`, all characters map to glyph 0. Without usable `hhea` and `hmtx` tables, there are no glyph metrics. Without a usable `kern` table, all adjustments are 0.
- Glyph metrics come from the component that a composite glyph selects with USE_MY_METRICS, if there is one.
- `hasLegacyKerning()` tells whether the `kern` table has usable pairs, and `legacyKerning(left, right)` returns an adjustment in font units. Pairs refer to the glyphs themselves, even if a component provides the metrics.
- `gposKerning(script, language)` reads the supported kerning in `GPOS`, or returns empty if there is none. `gposPositioning(script, language, substitutions)` does the same for the features selected with `Substitutions`, without the kerning. `gpos()` returns the directory of all glyph positioning features.
- `gsubSubstitution(script, language, substitutions)` reads the selected substitutions in `GSUB`, or returns empty if none of them are supported. Without the last argument, it reads the standard ones.
- `hasColorGlyphs()` tells whether the font has color layers that can be drawn, `colorGlyph(id)` returns those of one glyph, and `palettes()` the colors. See [Color glyphs](#color-glyphs).
- TrueType, CFF and CFF2 faces provide outlines by themselves, and they work in the same way for metrics, text lines and fallback, also within one collection. `glyph(id)` returns the numbered points or components of a TrueType glyph, so it is not available for CFF and CFF2. Advance widths always come from `hmtx`.
- Variable fonts are used at their default instance, for both TrueType and CFF2 outlines. `variations()` describes their [axes and named instances](#variable-fonts) and calculates coordinates. `instance(settings)` returns the outlines, horizontal metrics and `GPOS` positioning of [other instances](#other-instances), also for [lines of text](#variable-fonts-in-lines). `defaultInstance()` is what the face itself uses. It exists for every face, even if its outlines are not usable.
- A malformed `CFF` or `CFF2` table does not prevent a face from being opened. Its characters, metrics and layout tables stay available, while every outline fails with the reason and the face cannot be used for lines. `checkOutlines()` throws this reason right away. It does not read any glyphs, whose problems only show when their outlines are requested. Outlines never come from anywhere else in either case. If a font has both tables, only `CFF2` is used, even if it is malformed.
- Color layers and legacy kerning are only used with TrueType outlines.
- Applications can supply the outlines of CFF and CFF2 faces with `face.withOutlines(provider)`. They replace all outlines of the face, even if it has usable ones, and do not fall back to these for single glyphs. TrueType faces do not accept a provider. The method returns a separate face that shares the parsed tables and can be used for lines and as a fallback. The `OutlineProvider` receives a glyph ID and returns a `GlyphOutline` in font units with that ID as its `metricsGlyphId()`, or throws a `FontFormatException`. The face asks the provider on every request, except that the [layout of a line](#text-lines) asks once for each different glyph, and that an [`OutlineCache`](#caching-outlines-and-metrics) keeps the results. The provider must therefore return an equivalent outline every time, not depend on the number or order of requests, and not change the arrays of an outline later. This is only meant for fonts that the library cannot read or whose outlines should be replaced. The [viewer](#cff-fonts-in-lines) does not use it.
- Scaled measurements are fractional pixels and are never rounded. Outlines stay in font units, and `ScaledFont.scale()` is the scale that the rasterizer expects. Sizes that underflow the scale to zero or overflow the range needed for line height or 16-bit advances are rejected.

Line metrics are always available. The first usable entry in the following list supplies all three values. `LineMetrics.source()` reports which one was chosen.

1. `OS/2` typographic metrics, if the font sets USE_TYPO_METRICS in table version 4 or later
2. `hhea`
3. `OS/2` typographic metrics without the flag
4. `OS/2` Windows metrics, with no line gap
5. One em, with a fifth of it below the baseline

A source is usable if its table can be read, its ascender is at or above the baseline, its descender is at or below it, and they are not both zero. Windows ascent and descent are unsigned distances, so the descent is negated.

In font coordinates y points up. The ascender is positive or zero, and the descender is negative or zero. A negative line gap counts as zero. The line height is `ascender - descender + lineGap`. On a canvas, where y points down, add it to a baseline to get the next one.

## Variable fonts

`FontFace.variations()` describes the design space of a variable font. It is empty if the font has no usable `fvar` table. The face itself always uses the default instance.

```java
FontVariations variations = face.variations().orElseThrow();
List<VariationAxis> axes = variations.axes();              // tag, range, default, name and hidden flag
List<NamedInstance> instances = variations.instances();    // names and values for all axes

VariationSettings settings = VariationSettings.DEFAULT.with("wght", 650).with("wdth", 80);
NormalizedCoordinates selected = variations.normalize(settings);
double firstAxis = selected.value(0);                     // -1 to 1, in the order of the axes
if (!instances.isEmpty()) {
    NormalizedCoordinates named = variations.normalizeInstance(0);
}
```

- `VariationSettings` are immutable values on the user scale, such as 400 for a regular weight. They do not belong to a font, so the same settings can be used for several fonts. Axes without a value use their default, and tags that a font does not have are ignored. Values that are not finite are rejected.
- `NormalizedCoordinates` are the immutable position that all tables with variations share. They belong to one font.
- If several axes have the same tag, a value applies to all of them. The values of a named instance are separate for each axis, and `normalize(List<Double>)` accepts such a list with one value for every axis.
- Applications normally hide axes marked `hidden()` from their controls. Font inspection tools may still show them.
- Names come from the `name` table, with a preference for US English. Their IDs are always available. The name itself is empty if the font does not have it, or if the specification does not allow the ID for this purpose. PostScript names of instances are optional.
- Named instances are listed as in the font, including duplicates and values out of range. The font does not have to list its default instance, and the library does not add it. `VariationSettings.DEFAULT` always selects it.

### Other instances

`FontFace.instance` returns the outlines, horizontal metrics and glyph positioning of a TrueType or CFF2 face for other settings. Everything that does not depend on the glyph is calculated once, so keep the `FontInstance` to draw several glyphs or lines.

```java
FontInstance bold = face.instance(VariationSettings.DEFAULT.with("wght", 700));
FaceOutline outline = bold.outline(glyphId);               // in font units
Optional<InstanceMetrics> metrics = bold.metrics(outline); // in font units, or metrics(glyphId) without the outline
CoverageMask mask = rasterizer.rasterize(outline, font.scale(), 0, 0);

if (!variations.instances().isEmpty()) {
    FontInstance named = face.instance(variations.normalizeInstance(0));
}
```

- A `FontInstance` is immutable. The face and its other instances stay as they are. `coordinates()` returns the selected position.
- Outlines, [horizontal metrics](#horizontal-metrics), and [kerning and marks](#kerning-and-marks) vary. Line metrics are still those of the default instance (`MVAR` is not read), and so are substitutions and the choice of lookups (variations of features are ignored). To use an instance for lines of text, pass it to a [`ScaledFont`](#variable-fonts-in-lines). The viewer has [controls](#variations-in-the-viewer) for both.
- Color layers are the same in every instance, but the outline of each layer varies. `instance.colorGlyph(id)` returns them, while `face.colorGlyph(id)` is for the default instance.
- `FontFace.hasVaryingOutlines()` includes malformed outline variations, for which `instance` fails. `FontFace.hasVaryingMetrics()` checks separately for horizontal metric variations, in a readable `HVAR` table or together with TrueType outlines.
- A malformed glyph or font dictionary only affects its own glyphs, as in the face. A glyph can also be valid at some positions only, for example if a blended value is too large at others.

The default position works for every face with outlines. At other positions the outlines depend on the outline format and the available variation data.

| Font | Result at other positions |
| --- | --- |
| `CFF2`, `glyf` with `gvar` | Interpolated outlines |
| `CFF2` without a variation store, `CFF`, `glyf` without `gvar` | The same outlines, because they do not vary |
| `gvar` with a malformed header, or for another number of axes than in `fvar` | Error |
| Outlines of an `OutlineProvider` | Error, because the application only supplies the default instance |
| Regions in `CFF2` for another number of axes than in `fvar` | Error |
| Unusable `avar`, including version 2 | Error, except for coordinates that were calculated in another way |
| No `fvar`, or one without axes | Settings are ignored, because the specification does not treat the font as variable |
| Malformed `fvar` | Error if any value is selected, even for an unknown axis |

An error is a `FontFormatException` with the reason, thrown by `instance` and not only for single glyphs. Coordinates with another number of axes than the font are an `IllegalArgumentException`.

#### Horizontal metrics

`FontInstance.metrics` adds the variations in the `HVAR` table to the advance width and left side bearing of the default instance. For TrueType outlines, it [derives](#metrics-of-truetype-glyphs) those that this table does not have from `gvar`. The result is empty if the font has no usable `hmtx` table.

- The library computes each adjustment in double precision, rounds it once to whole units and adds it to the default metric. Ties round toward positive infinity. The result is limited to the range of the corresponding `hmtx` field, 0 to 65,535 for advances and −32,768 to 32,767 for left side bearings.
- If the library cannot adjust a metric, it keeps the default value. `advanceProblem()` and `leftSideBearingProblem()` explain the fallback. `FontFace.advanceVariationProblem()` reports problems that prevent adjustments to advance widths across the entire face.
- A missing or unreadable `HVAR` table leaves the outlines usable. A broken map affects only its own metric. A broken delta set affects only the glyphs that reference it.
- Many fonts have no data for side bearings, such as Source Serif 4, so `leftSideBearingProblem()` is often present. For CFF2, the bearing is not derived from the outline, whose bounds are available with `outline.bounds()`.
- With a usable `gvar` table, `advanceVariationProblem()` is empty because the library can derive advances even when `HVAR` is missing or unreadable. A usable `HVAR` advance still takes precedence.
- If you already have the outline, use `metrics(outline)`. Metrics that follow from a TrueType outline are then not calculated again. Lines do the same.
- Fonts do not store the right side bearing. If `HVAR` has data for it, `rightSideBearingDelta()` is the difference to the default instance. It is not rounded.
- At the default position, the metrics are always those of the face, even if the table has regions that apply everywhere.
- As for the face, a component of a composite glyph can provide its metrics. The variations are those of this component, too.

The table is read as follows.

- Without a map for advance widths, the glyph ID selects a delta set in the first list. Side bearings only vary if they have a map. If a map is shorter than the number of glyphs, its last entry applies to all others. Both formats of the map are supported, although the specification only uses format 0 in this table. A map without any entries is malformed.
- Maps and delta sets stay compressed. Only the entry and the deltas of the requested glyph are read, with 8, 16 or 32 bits each.
- A glyph whose delta set does not exist has no variation, which includes the index that the specification reserves for this purpose.
- The regions have to be for as many axes as `fvar` has, unless there are none.

#### Kerning and marks

Use `gposKerning`, `gposPositioning`, `gposMarks` and `gposStackedMarks` on a `FontInstance` to position a run of glyphs. They select the same lookups as the face and adjust the values for the selected axes. [`TextLine`](#variable-fonts-in-lines) does this for you.

```java
FontInstance bold = face.instance(VariationSettings.DEFAULT.with("wght", 700));
Optional<GposPositioning> positioning = GposPositioning.combine(
        bold.gposKerning("latn", "dflt"), bold.gposMarks("latn", "dflt"));
if (positioning.isPresent()) {
    var adjustments = positioning.get().adjustments(glyphIds); // in font units
}
```

- Placements and advances of single and pair adjustments vary, and so do the anchors of base glyphs, ligatures, marks and stacked marks. This includes both formats of pairs and lookups in extensions. The vertical advance is ignored, as in the face.
- The data comes from the variation store in `GDEF` version 1.3. Its scalars are calculated once for each instance.
- The library computes adjustments in double precision. For single and pair positioning, it rounds each adjustment to whole units and adds it to the default value. Ties round toward positive infinity. Each adjusted value is limited to the signed 16-bit range of the field in the font.
- Mark anchors retain fractional coordinates. `anchors.xOffset()` and `anchors.yOffset()` subtract the mark anchor from the base anchor before rounding. Rounding the two coordinates separately can move a mark by a whole font unit, and that error can accumulate when stacking marks.
- Conventional device tables, which correct values at certain sizes, are still ignored.
- If the reference of a value or its delta set is malformed, only this value stays that of the default instance. The same applies to a list with more than 1,024 regions, which limits the work for each value. A delta set that does not exist means that the value does not vary.
- If the variation store as a whole is malformed or for other axes, all values are those of the default instance. `FontFace.gposVariationProblem()` then has the reason. Glyph classes, outlines and metrics stay usable. A font without a store has no problem, because nothing is supposed to vary.
- At the default position, the values are always those of the face, even if the store has regions that apply everywhere.
- Combine lookups from the same instance. `combine` rejects lookups that use different variation data. A default instance can share lookups with its face.
- `gposVariations(coordinates)` of a face and `GposPositioning.at` provide the same values if `instance` fails because the outlines cannot vary, for example because `gvar` is malformed.

#### Variations of TrueType outlines

[`FontFace.instance`](#other-instances) applies the `gvar` table on its own. For other purposes, `GvarTable` decodes it as it is stored in the font. You can inspect the stored deltas, [infer missing ones](#inferred-deltas) for each tuple, and apply them to [simple](#outlines-of-simple-glyphs) and [composite](#outlines-of-composite-glyphs) glyphs and to their [metrics](#metrics-of-truetype-glyphs). The default instance of a face never uses the table, so malformed variation data does not affect it. The outlines of `GvarTable` keep the coordinates of the font, while those of an instance are relative to [their origin](#moved-origins).

```java
TableDirectory tables = file.directory(0);
GvarTable gvar = GvarTable.read(
        tables.open(GvarTable.TAG), face.variations().orElseThrow().axes().size(), face.numGlyphs());
GlyphVariations glyph = gvar.glyph(glyphId, face.glyph(glyphId));
for (TupleVariation tuple : glyph.tuples()) {
    int peak = tuple.region().peak(0);     // 2.14 number for the first axis, also start(0) and end(0)
    PointDeltas deltas = tuple.deltas();   // unpacked on every call
    for (int i = 0; i < deltas.size(); i++) {
        System.out.println(deltas.point(i) + ": " + deltas.x(i) + ", " + deltas.y(i));
    }
}
```

- Peaks can be shared by several glyphs or belong to a single variation. If a region has no start and end of its own, they are the peak and 0 in ascending order. All coordinates are those of the font and not checked for their range or order.
- The points are those of the contours for simple glyphs, and the components for composite ones, which are not resolved. Empty glyphs have none. Four phantom points for the metrics follow in every case, so `pointCount()` is at least 4.
- `PointDeltas` only lists points with explicit deltas, even if these are 0. For others, `indexOf(point)` is -1. In simple glyphs, their deltas have to be [inferred from the contour](#inferred-deltas), so they are not the same as 0.
- If a point number occurs several times, its deltas are added up, as the specification requires.
- The [OpenType specification](https://learn.microsoft.com/en-us/typography/opentype/spec/gvar) requires the glyph count to match the font. For compatibility with fontTools, the reader also accepts a shorter table and treats the remaining glyphs as unchanged.

Opening the table checks the header, the length of the offset array and the shared peaks. The axis count must be positive and match `fvar`. The glyph count cannot exceed the number of glyphs in the font. Each glyph checks its own pair of offsets and its headers when requested. Malformed private point numbers or deltas only affect their own variation. The decoder checks the minimum size of the packed data before allocating space for the explicit deltas.

The decoder rejects the following ambiguous or invalid encodings.

- Point numbers that do not exist, because the variations probably belong to another outline.
- Variations that use shared point numbers in a glyph without any. Some programs use all points then, and others none.
- Delta runs with both the zero and word flags set. Some programs interpret this combination as 32-bit deltas and others as a run of zeros.

#### Inferred deltas

Fonts leave out deltas that follow from those of other points. `GlyphDeltas.infer` adds them for a single variation, and `PointDeltas` stays as it is.

```java
Glyph outline = face.glyph(glyphId);
for (TupleVariation tuple : gvar.glyph(glyphId, outline).tuples()) {
    GlyphDeltas deltas = GlyphDeltas.infer(outline, tuple.deltas());
    double dx = deltas.x(0); // horizontal adjustment for the first point, before scaling by the region
}
```

The [specification](https://learn.microsoft.com/en-us/typography/opentype/spec/gvar#inferred-deltas-for-un-referenced-point-numbers) defines the rules, which are also known as IUP (interpolate untouched points). The closest points with explicit deltas before and after a point are its references. The search wraps around at the ends of the contour and never leaves it. The horizontal and vertical deltas are then inferred separately.

| Coordinate of the point in the default outline | Delta |
| --- | --- |
| Between those of the references | Linear interpolation |
| Outside, or the same as one of them | That of the closer reference |
| Any, if both references have the same coordinate | That of the references if they agree, otherwise 0 |

- If a contour has a single point with explicit deltas, all of its points move by them. Without any, it stays in place.
- Only the points in the font count, on and off the curve. Implied points between two off-curve ones have no deltas.
- Components of composite glyphs and phantom points keep their explicit deltas. Omitted ones are 0 and never inferred.
- Deltas retain fractional font units. The calculation is exact until the final division for numerators up to 2<sup>53</sup> in magnitude. Larger numerators can lose precision when converted to `double`. Even the largest encoded coordinates and deltas fit in the intermediate integer arithmetic.
- Time and memory are proportional to the number of points of the glyph, even if only a few have explicit deltas. Nothing is cached, so avoid keeping the results for all variations of a large glyph.
- Malformed data already fails in `tuple.deltas()`. `infer` throws an `IllegalArgumentException` if the glyph has another number of points than the one for which the variations were read. It cannot recognize a different outline with the same number.

#### Outlines of simple glyphs

`GvarTable.outline` returns the outline of a glyph at any position in the design space. The result is a normal `GlyphOutline`, which can be measured and rendered like any other. The method takes the `GlyfTable` of the font, which it needs for [components](#outlines-of-composite-glyphs). For simple and empty glyphs, there is also a variant with a description that has already been read.

```java
NormalizedCoordinates position = face.variations().orElseThrow().normalize(settings);
GlyphOutline varied = gvar.outline(glyf, glyphId, position);
GlyphOutline same = gvar.outline(glyphId, face.glyph(glyphId), position); // without components
Optional<OutlineBounds> bounds = varied.bounds();
CoverageMask mask = rasterizer.rasterize(varied, font.scale(), 0, 0);
```

1. Each variation gets the scalar of its region, which is the product of the factors for all axes. The factor rises from 0 at the start to 1 at the peak and falls to 0 at the end. The algorithm is the same as for `CFF2`, `HVAR` and `GPOS`.
2. If the scalar is not 0, the missing deltas are inferred for this variation alone, always from the default outline.
3. All deltas are multiplied by the scalar and added up. The sums are added to the default coordinates.

- Nothing is rounded, so coordinates are usually fractional. Contours, on-curve flags, the overlap flag and the glyph ID stay the same. Bounds are calculated from the resulting curves and not from the box declared by the font.
- As the [specification](https://learn.microsoft.com/en-us/typography/opentype/spec/otvaroverview) requires, an axis has no influence on a region if its peak is 0, if its start, peak and end are out of order, or if it starts below 0 and ends above 0 with another peak. Values beyond -1 and 1 are used as they are. At a peak that is also the start or the end, the factor is 1.
- At the default position, the outline is always the one in `glyf`, and the variations are not read. This also applies to a region without any peak, which has a scalar of 1 everywhere else. The metrics of an [instance](#horizontal-metrics) work in the same way.
- Glyphs without variations keep their outline. Glyphs without contours stay empty, even if their variations are malformed.
- A variation that does not apply stays packed. If it is malformed, the glyph is only unavailable at the positions where it applies. Malformed headers or shared point numbers affect all positions other than the default one.
- A glyph can have up to 4,095 variations and 65,536 contour points. The library keeps the tuple headers and a running sum for each point, unpacking just one active variation at a time.
- Coordinates for another number of axes are an `IllegalArgumentException`. The same applies to a `GlyfTable` with another number of glyphs, and to the description of a composite glyph without the table.

`GvarTable.deltas` returns the sums themselves as `GlyphDeltas`. It accepts every type of glyph and includes the components of composite glyphs and the phantom points. Phantom points do not move the outline.

#### Outlines of composite glyphs

The same method resolves composite glyphs. It uses the resolver of the default instance, so the order of points, nested glyphs, overlaps and the glyph that provides the metrics work in the same way. The [specification](https://learn.microsoft.com/en-us/typography/opentype/spec/gvar#point-numbers-and-processing-for-composite-glyphs) determines where the variations apply.

1. Every component varies on its own, starting with the innermost ones. This does not depend on whether the composite glyph has any variations.
2. The component's matrix transforms the resulting points. The matrix itself stays fixed.
3. For a component placed by offset, the composite glyph supplies an X and Y adjustment to that offset. If the font requests a scaled offset, the matrix applies to the sum.
4. For a component attached by point number, the resolver ignores those offset adjustments. It moves the component until its transformed anchor coincides with the selected point on a preceding component.

- Offsets are fractional like all other coordinates, even if the font asks for rounding, which only matters for hinted glyphs. Omitted deltas of components are 0 and never inferred.
- `metricsGlyphId()` is the same at every position. The variations of the metrics themselves are not a part of the outline.
- If an active variation is malformed, the whole outline is unavailable. This includes malformed component deltas even when point attachment would override them. Empty glyphs and simple glyphs without contours skip their own variations. Composite glyphs still read theirs even if all their children are empty.
- The limits of 64 nested composite glyphs, 65,535 components and 65,536 points are checked before the variations of a glyph are read. Attaching components to phantom points is not supported either.
- Glyphs are read again for every reference, so a small font could refer to one with thousands of variations thousands of times. All variations of a composite glyph and its components may therefore take 2<sup>28</sup> steps in total, which includes headers, axes, points and every single delta. This is about as much as the heaviest simple glyph, and thousands of times more than real fonts need. Exceeding it is a `FontFormatException`. Glyphs without components have no such limit, because the format already limits them. The layers of a color glyph share the same amount, including those without components, because up to 1,024 of them can refer to such glyphs.
- At the default position, the outline is the one from `GlyfTable.outline`, without reading any variations.

`cvar` is not implemented, because it only affects hints.

#### Metrics of TrueType glyphs

`FontInstance.metrics` provides the advance width and left side bearing of any glyph at a position in the design space. What the [`HVAR`](#horizontal-metrics) table does not have is derived from the outlines.

```java
FontInstance bold = face.instance(VariationSettings.DEFAULT.with("wght", 700));
FaceOutline varied = bold.outline(glyphId);
int source = varied.metricsGlyphId(); // another glyph if a component provides the metrics
InstanceMetrics metrics = bold.metrics(varied).orElseThrow(); // does not read the glyph again
```

Every metric has exactly one source, so nothing is adjusted twice.

| Data in `HVAR` | Advance width | Left side bearing |
| --- | --- | --- |
| No table, or an unusable one | `gvar` | `gvar` |
| No map for this metric | `HVAR`, in the order of the glyphs | `gvar` |
| Malformed map, or malformed delta set of this glyph | `gvar` | `gvar` |
| Anything else, including a glyph without a delta set, which does not vary | `HVAR` | `HVAR` |

Both tables are supposed to describe the same metrics, so `gvar` is a full replacement. If they contradict each other, `HVAR` counts. If neither is usable, the default value stays, and `advanceProblem()` or `leftSideBearingProblem()` has both reasons.

The [specification](https://learn.microsoft.com/en-us/typography/opentype/spec/hmtx) defines how metrics follow from an outline.

1. The first phantom point is the origin of the glyph, by default at `xMin - leftSideBearing` with the declared minimum. The second one follows after the advance width. Their deltas in `gvar` move both.
2. The advance width is the distance between them. It only needs the variations of the glyph itself and not those of its components.
3. The left side bearing is the distance from the origin to the smallest x coordinate of the varied outline with all of its components.

- All points count for the smallest coordinate, including control points off the curve, because this is how [`glyf`](https://learn.microsoft.com/en-us/typography/opentype/spec/glyf) defines bounds. The bearing can therefore be less than the distance to the ink. `outline.bounds()` has the bounds of the curves.
- Only the final difference to the default value is rounded, with the same rules and limits as for [`HVAR`](#horizontal-metrics).
- A glyph without any points has no smallest coordinate. Its advance width can vary, and its bearing only changes with the origin.
- If a component has the flag `USE_MY_METRICS`, the library takes both metrics from that component, including its `HVAR` adjustments. `metricsGlyphId()` tells which one it is. It follows the last flagged component at each level of nesting. The component's placement and the parent glyph's phantom points have no effect on the inherited values.
- The choice can affect spacing. In the tested version of Segoe UI Variable at weight 300 and default optical size, `ᶃ` (U+1D83) inherits an advance of 1,147 font units from `g`. Its own advance with `HVAR` is 1,400. HarfBuzz uses 1,400 with that table and 1,147 when deriving the advance from `gvar`. The library uses 1,147 in both cases. Use the whole outline's ink bounds for overhangs.
- If the declared bounds are wrong, the bearing in `hmtx` does not fit the outline. It stays as it is at the default position, but fits the outline at all others.
- If the variations of a component are malformed or exceed the [limits](#outlines-of-composite-glyphs), only the bearing is affected. Data in `HVAR` makes reading the glyph unnecessary.
- At the default position, the metrics are always those in `hmtx`, and no variations are read.
- `rightSideBearingDelta()` still only comes from `HVAR`. Vertical metrics are not supported.

#### Moved origins

Advances, bearings and positions on a line count from the origin of a glyph, which is the first phantom point. If variations move it by some distance, `FontInstance.outline` moves the whole outline by the same distance in the opposite direction, so the origin is at 0 again. None of the real fonts tested so far moves an origin, but the format allows it.

- The deltas in `gvar` always determine the distance, even if `HVAR` provides the metrics. It is not rounded.
- With `USE_MY_METRICS`, the origin is that of the component that provides the metrics, without its placement. The origins of all other components, and that of the composite glyph itself, have no effect.
- Advances, bearings, kerning and mark anchors already refer to the moved origin, so they are not corrected again.
- The specification requires origins of variable fonts to be at 0 by default. If the left side bearing in `hmtx` does not fit the outline, only the change counts, so the outline does not jump next to the default instance. HarfBuzz moves such an outline by the whole distance.
- If the origin belongs to a component without contours whose variations are malformed, the outline of the other components stays available. The origin and the metrics are then those of the default instance, and the metrics report the problem.

### Normalization

The [specification](https://learn.microsoft.com/en-us/typography/opentype/spec/otvaroverview#coordinate-scales-and-normalization) prescribes these steps and their precision, so that every implementation gets the same coordinates.

1. Values are rounded to 16.16 fixed-point numbers. Ties go to the greater number. `VariationSettings` do this when they are created.
2. Values are limited to the range of the axis.
3. The minimum, default and maximum become -1, 0 and 1. Both sides of the default are linear with their own scale. If the default is also the minimum or maximum, there is nothing on this side, and the result is 0.
4. If the font has an `avar` table, the segments of its map are applied. They keep -1, 0 and 1.
5. The result is rounded to a 2.14 number by adding 2 to the 16.16 number and dropping the last two bits. `fixedValue(axis)` returns it as an integer, and `value(axis)` as an exact `double`.

Steps 3 and 4 calculate in 16.16. The specification does not say how to round there. The library rounds each step once to the nearest number, and ties away from 0 in step 3 and up in step 4. In particular, the position within a segment is not rounded separately. Programs that only round at the end can differ in the last bit of the 2.14 number, or by more where a map is very steep.

### Unusual and malformed tables

- `variations()` is empty if `fvar` has no axes, an axis tag contains bytes outside printable ASCII, or an axis has an unordered range. Other tables refer to axes by index, so dropping a single axis could change the meaning of later coordinates. An `avar` table alone has no effect.
- Records can be larger than in the current version, and unknown minor versions, reserved fields and flags are ignored.
- As the specification suggests, points of a map that are out of order are ignored. If one of the required points at -1, 0 and 1 is missing or has another value, the axis has no map.
- Version 2 of `avar` is not supported. It has the same maps, but also makes axes depend on each other, so using only the maps would yield wrong coordinates. A malformed table, or one with a different number of axes than `fvar`, is not usable either.
- In these cases, axes and instances stay available, while `normalize` and `normalizeInstance` fail with the reason. `checkMapping()` throws it right away. The only exception is the default instance, whose coordinates are always 0.
- None of this prevents a face from being opened or drawn at its default settings. If the axes or their mapping are not usable, only the selection of [other instances](#other-instances) fails.

## Glyph positioning

Sampling quality and positioning precision are independent. This example uses 8×8 samples per pixel and allows quarter-pixel horizontal positions on whole-pixel baselines.

```java
Rasterizer rasterizer = new ReferenceSupersamplingRasterizer(8);
SubpixelPositioning positioning = new SubpixelPositioning(4, 1);
var position = positioning.resolve(x, baselineY);
PlacedMask placed = rasterizer.rasterizeAt(outline, font.scale(), position);
```

Resolve each glyph from the original pen position. Adding advances to rounded positions accumulates spacing errors.

- `SubpixelPositioning(stepsX, stepsY)` selects the nearest grid position, with 1 to 64 steps per pixel on each axis. Exact ties go right or down, including at negative coordinates. A 1×1 grid gives whole-pixel positioning.
- `GlyphPosition.unrestricted(x, baselineY)` allows arbitrary fractions. A fraction that rounds to 1 in double precision carries into the next pixel.
- Each coordinate must be within 2^30 pixels of zero.

Code that places several glyphs takes a `GlyphPositioning`, which is either a `SubpixelPositioning` or `GlyphPositioning.UNRESTRICTED`.

Only the fractions affect rasterization. For the same outline, scale, rasterizer and positioning grid, `indexX()` and `indexY()` identify the mask. Call `otherPosition.place(placed.mask())` to reuse it at another whole-pixel location with the same fractions. Placement shares the coverage array, so treat it as read-only. A [`GlyphCache`](#caching-rendered-glyphs) does all of this for you.

## Text lines

`TextLine` lays out a single line from left to right. Measuring and placing a line leave rasterization until the call to `draw`. To center a line, use its advance width. To cover overhangs with a background, take the union of the logical and ink bounds.

```java
TextLine line = TextLine.layOut(font, "Hello");
double x = (canvasWidth - line.advanceWidth()) / 2;
PlacedTextLine placed = line.place(x, baselineY, new SubpixelPositioning(4, 1));

PixelBounds logical = placed.logicalBounds();
PixelBounds background = placed.inkBounds().map(logical::union).orElse(logical);
placed.draw(rasterizer, (glyph, mask) -> blend(mask)); // your own compositing
```

For a whole-pixel background, round the left and top edges down and the right and bottom edges up. All three measurements below use fractional pixels.

| Measurement | Meaning |
| --- | --- |
| `advanceWidth()` | Sum of the advance widths, any kerning, other adjustments and [letter spacing](#letter-spacing), without [marks that have no width](#combining-marks). Rounding of glyph positions does not affect it. |
| `logicalBounds()` | Area for layout, from the requested start of the line to the end of its advance width, and from the ascender to the descender. If extreme adjustments make the width negative, the area lies to the left of the start. It does not include the line gap. To place the next line, add `font.lineMetrics().lineHeight()` to the baseline, which does include it. |
| `inkBounds()` | Union of the outline bounds at the positions where the glyphs are drawn. It can extend beyond the logical bounds on any side. Antialiased pixels can extend up to the next whole pixel, while thin shapes can miss all samples. Glyphs whose bounds have zero width or height do not count. |

- Every character becomes one glyph, including supplementary ones, unless you turn on [substitutions](#substitutions). These can combine glyphs, and also make several of one. Only a [variation selector](#variation-selectors) has no glyph of its own. Characters missing from the font show glyph 0 (`.notdef`), unless a [fallback font](#fallback-fonts) has them. Unpaired surrogates always show it.
- `line.glyphs()` lists the font, characters with their variation selectors and UTF-16 indices, glyph ID, outline, pen position, advance width, kerning, positioning by other features, attachment to a base glyph and total placement of every glyph in units of its font. The pen position is relative to the start of its run, which is the whole line if there is only one font. `placed.glyphs()` adds its pen position, advance width and both adjustments of it in pixels and its ideal and resolved origins on the canvas.
- Within a run, advance widths and their adjustments are summed up in whole font units and scaled once for each glyph, so rounding errors do not accumulate. Outlines are drawn relative to the glyph origin and already include the left side bearing, which is not added again. A line can therefore start with ink to the left of its position.
- `draw` renders one glyph at a time in text order and skips masks with zero pixels. A nonempty mask can still contain all zeros. Masks can overlap, for example those of combining marks, so the callback has to combine them with what is already on the canvas. If the rasterizer rejects a glyph, the ones before it have already been drawn.
- Empty text has zero advance width, logical bounds with zero width and the usual height, and no ink bounds. Spaces with empty outlines still contribute their advance widths.
- The text must be a single line. Line breaks, tabs and other control characters, as well as U+2028 and U+2029, cause an `IllegalArgumentException`, so split the text and expand tabs first.
- Each glyph in the line needs usable horizontal metrics and an outline, either from the TrueType, `CFF` or `CFF2` tables or from an `OutlineProvider`. Missing metrics, missing outlines and malformed glyphs cause a `FontFormatException`. Advance widths are never guessed.
- During layout, the library reads each glyph's outline and unadjusted advance width once per font instance, using the glyph ID after substitutions. These values are shared across runs of the same line. Each occurrence keeps its own characters, position, kerning and mark attachments. The next layout reads them again, unless you pass an [`OutlineCache`](#caching-outlines-and-metrics). Direct calls to `FontInstance.outline` still read the glyph every time. Color layers are read on demand and each occurrence is rasterized separately, unless you draw with a [`GlyphCache`](#caching-rendered-glyphs).

### Variable fonts in lines

A `ScaledFont` is an instance of a face at a certain size. `new ScaledFont(face, size)` uses the default instance. Pass another [instance](#other-instances) to draw the line with it.

```java
FontInstance bold = face.instance(VariationSettings.DEFAULT.with("wght", 700));
ScaledFont font = new ScaledFont(bold, 32);
TextLine line = TextLine.layOut(font, "AVATAR", Kerning.AUTO);
double width = line.advanceWidth();        // of the bold design

// Every fallback font has its own instance.
FontFallback fallback = FontFallback.ofInstances(
        symbols.instance(VariationSettings.DEFAULT.with("wght", 600)), emoji.defaultInstance());
TextLine mixed = TextLine.layOut(font, fallback, "AVATAR →", Kerning.AUTO);
FontInstance used = mixed.runs().getLast().font().instance();
```

- The selected instance supplies outlines, advances, kerning, other positioning adjustments and mark anchors. The line uses these values for glyph positions, run widths, logical and ink bounds, and the `PairAdjustment` trace.
- The line metrics are those of the default instance, so lines of a font have the same height for all settings.
- Font selection, character mapping, substitutions and lookup selection stay the same at all axis values.
- Within a line, a face has only one instance. If the fallback also offers the face of the primary font, its glyphs use the instance of the primary font. For another weight of the same font in one text, lay out separate lines.
- Lines do not store anything in the face or its instances, so you can lay out lines with several instances of the same face in any order.
- If the font cannot adjust [an advance width](#horizontal-metrics) or [a position](#kerning-and-marks), the line uses the default value. The outlines still follow the axes. If variations [move the origin](#moved-origins) of a TrueType glyph, its outline is placed accordingly. A glyph that is malformed at the selected settings causes a `FontFormatException`, although it can be fine at others.
- Faces with a malformed `gvar` header and those with an `OutlineProvider` only have the default instance. [`instance`](#other-instances) rejects other settings before layout begins.
- Color layers of TrueType glyphs follow the instance as well, each with its own outline.

### Kerning

Kerning is off by default. `layOut(font, text)` is the same as passing `Kerning.NONE`, which places glyphs by their advance widths, and by the positions of any selected [substitutions](#substitutions). The other modes select where it comes from.

| Mode | Source |
| --- | --- |
| `NONE` | No kerning |
| `AUTO` | `GPOS` if the font has any supported kerning there for the script and language, or else the `kern` table |
| `GPOS` | Pair and single adjustments of the `kern` feature in `GPOS` |
| `LEGACY` | Pairs of the `kern` table |

```java
TextLine plain = TextLine.layOut(font, "AVATAR");
TextLine kerned = TextLine.layOut(font, "AVATAR", Kerning.AUTO);
TextLine german = TextLine.layOut(font, "AVATAR", Kerning.AUTO, "latn", "DEU ");

Kerning source = kerned.kerning();       // GPOS, LEGACY or NONE
for (var glyph : kerned.glyphs()) {
    int fromFont = glyph.advanceWidth(); // never changed by kerning
    int adjustment = glyph.kerning();
    long toNext = glyph.advance();       // sum of both and any glyph.positioning().xAdvance()
}
```

- Each font of a line uses a single source. The values of both tables are never added up, and a pair missing from `GPOS` is not looked up in the `kern` table. For example, Gadugi has `GPOS` kerning for Canadian syllabics and legacy kerning for Latin letters. `AUTO` uses the former, so Latin letters are only kerned with `LEGACY`.
- Only the `kern` feature counts for `AUTO`. A font whose other features use `GPOS` can still be kerned by its `kern` table. These features do not depend on the mode, and also apply with `NONE` and `LEGACY`.
- The script and language only affect `GPOS` and `GSUB`. They apply to the whole line and are not derived from the text. The default is Latin (`latn`) with its default language, and a font without this script can still provide kerning for `DFLT`.
- A font without a usable source is not an error, and the line is laid out as with `NONE`.
- An adjustment of the advance moves everything after the glyph. It usually belongs to the left glyph of a pair. In `GPOS` the right one can have its own, so the last glyph of a line can be adjusted too.
- `GPOS` can also move the ink of a single glyph without affecting the others. `xPlacement()` and `yPlacement()` are the distance from the pen position to the origin, with y pointing up. They include the placement by other features, and change the ink bounds and masks, but not the advance width or logical bounds.
- To keep digits unkerned, use the public `TextOptions.withKerning(KerningMode.EXCEPT_DIGITS)`, or `settings.with(KerningMode.EXCEPT_DIGITS)` for `LayoutSettings`. It selects the source like `AUTO`, but leaves out pairs where a glyph stands for a decimal digit of any script, also after substitutions. No pair crosses a digit, even if the lookup skips its glyph. Single adjustments of the `kern` feature still apply, and so do lookups that it shares with other selected features or the marks. Pairs that are left out are not traced.
- All adjustments are applied before scaling and positioning on the pixel grid.
- With `LEGACY`, only glyphs next to each other form a pair. `GPOS` lookups can skip marks, so that letters around a combining mark are kerned. The mark then moves together with the glyphs after it. To keep it on its letter, and to let `LEGACY` skip marks too, turn on the attachment of [combining marks](#combining-marks).
- The distance to the next glyph can become zero or negative, so glyphs can overlap or go backwards.
- Each layout reads the kerning lookups again, unless you pass a [`LayoutPlanCache`](#caching-lookups). Cached outlines and masks do not change this.
- To find out where an adjustment comes from, pass a `Consumer<PairAdjustment>` to `layOut` after the language tag or the `LayoutSettings` argument. It receives every pair that a subtable of the kerning matches, with the values for both glyphs and the lookup, subtable and classes, or the subtable of the `kern` table. Pairs with zero values are included, because they hide later subtables. Single adjustments and other features are not reported. If a method needs this argument but you do not, pass `PairAdjustment.NO_TRACE`, which avoids creating the explanations.

### Substitutions

Substitutions are off by default, so every character keeps its own glyph. `Substitutions.STANDARD` applies the standard ligatures and other required substitutions in `GSUB`, such as a single glyph for "ffi". Features that also have positions in `GPOS` apply them to the result.

```java
TextLine line = TextLine.layOut(font, "office", Kerning.AUTO, Substitutions.STANDARD);

for (var glyph : line.glyphs()) {
    boolean isLigature = glyph.isLigature();   // several characters
    int start = glyph.textIndex();             // UTF-16 index of the first one
    for (var character : glyph.characters()) { // in the order of the text
        int index = character.textIndex();
        int end = character.textEnd();         // after a surrogate pair and any variation selector
        int original = character.glyphId();    // before the substitution
    }
}
```

With Calibri, this line has four glyphs. The second glyph represents the three characters at indices 1 to 3. Other fonts can choose a shorter ligature first, even when they have a glyph for "ffi".

Try the same line in Cambria. Both "f" characters start with the same glyph. The "i" triggers a different shape for the second "f" and stays unchanged itself. The line keeps all six glyphs. For the third glyph, `isSubstituted()` is true and `isLigature()` is false.

`Substitutions` is immutable and has six independent choices. Each method returns a copy with one of them changed.

| Choice | Values and features |
| --- | --- |
| `withStandardLigatures` | On (`liga`) or off |
| `withDiscretionaryLigatures` | On (`dlig`) or off, for decorative ligatures such as "st" in Calibri |
| `with(FigureSpacing)` | `TABULAR` (`tnum`), `PROPORTIONAL` (`pnum`) or `DEFAULT` for the digits that the font has by default |
| `with(FigureStyle)` | `LINING` (`lnum`), `OLD_STYLE` (`onum`) or `DEFAULT` |
| `withLowercaseSmallCaps` | On (`smcp`) or off, for small capitals in place of lowercase letters |
| `withUppercaseSmallCaps` | On (`c2sc`) or off, for small capitals in place of capital letters |

```java
// Request equal advances and capital-height digits for a changing number.
Substitutions digits = Substitutions.NONE.with(FigureSpacing.TABULAR).with(FigureStyle.LINING);
TextLine health = TextLine.layOut(font, "HP 1,234", Kerning.NONE, digits);

Substitutions everything = Substitutions.STANDARD.withDiscretionaryLigatures(true)
        .with(FigureSpacing.PROPORTIONAL).with(FigureStyle.OLD_STYLE);

// Whether the font supports a feature. This does not depend on the text.
boolean hasTabular = font.face().gsubSubstitution("latn", "dflt", digits)
        .filter(rules -> rules.features().contains("tnum")).isPresent();
```

- `NONE` skips `GSUB` entirely, and everything except kerning in `GPOS`. `STANDARD` enables standard ligatures and required substitutions.
- A feature that the font does not have changes nothing, and the others still apply. Its digits can already have the requested design. For example, those of Consolas always have the same width, although it has no `tnum`. The digits of Palatino Linotype have the same width by default, and only `pnum` changes that.
- `TABULAR` selects the digits that the font provides for this purpose. The library neither checks nor changes their widths. Select it together with a style, because this can have its own widths. For example, the old-style digits of Arial are proportional without `tnum`. A number can still change its width with the number of digits, with punctuation, with kerning, or if some of its characters come from a fallback font. Use `Kerning.NONE` or `KerningMode.EXCEPT_DIGITS` for a stable width, and compare the advance widths of the ten digits if you depend on it.

#### Small capitals

Small capitals resemble capital letters at roughly the height of a lowercase "x". Enable either feature independently or both to request small capitals for all letters the font supports.

```java
Substitutions smallCaps = Substitutions.STANDARD.withLowercaseSmallCaps(true); // "S" stays as it is
Substitutions allSmall = smallCaps.withUppercaseSmallCaps(true);

TextLine line = TextLine.layOut(font, "Straße", Kerning.AUTO, smallCaps);
for (var glyph : line.glyphs()) {
    int start = glyph.textIndex();
    boolean isPart = glyph.isExpanded(); // other glyphs stand for the same character
}
```

With Calibri, this line has seven glyphs for six characters, because "ß" becomes two small capitals. Their text indices are 0, 1, 2, 3, 4, 4 and 5.

- Only glyphs that the font provides are used. The library neither scales capital letters nor converts the text to another case. A font without `smcp` or `c2sc` keeps its letters.
- The font decides which characters change. Some fonts also provide digits or punctuation for small capitals. In Palatino Linotype, `smcp` substitutes subscript digits and then raises them with a separate `GPOS` lookup. The library applies both, with and without kerning.
- With standard ligatures, the order of the font determines whether "fi" is combined before or after the letters change.

#### Characters and glyphs

The following applies to all substitutions.

- Every character belongs to at least one glyph, and to several if one of its glyphs was expanded. `isExpanded()` tells whether other glyphs of the line stand for any of the same characters. `isSubstituted()` is then true as well, even if the first part is the original glyph.
- Each part of an expanded glyph lists all of its characters. A part can become a ligature with another character afterwards. Within a glyph, every character occurs once, in the order of the text. To map a character to its glyphs, look for all glyphs that list it, and do not assume that their characters are disjoint.
- The selected features in `GPOS` move the resulting glyphs, whether they were substituted or not. `glyph.positioning()` has the values of these features alone. Its advance is separate from `kerning()`, while its placement is already part of `xPlacement()` and `yPlacement()`.
- A lookup can skip a mark between characters of a ligature. The mark keeps its own glyph and index after the ligature.
- Fonts and variation sequences are resolved first, for each character on its own unless [marks are kept with their base characters](#marks-and-fallback-fonts). Substitutions then apply within each run, so glyphs of different fonts never form a ligature, are never the context of each other and are not attached to each other. A fallback font uses its own substitutions. Each run reports the substitutions applied and whether it exceeded any of the limits described for `GsubSubstitution` (`substitutionLimitReached()`). For `GPOS`, `positioningFeatures()` lists the selected features that the font supports there, and `effectivePositioning()` those that adjusted any glyph of the run.
- Kerning applies to the result, also between the parts of an expanded glyph. Neither it nor the advance width treats a ligature differently from other glyphs, and the indices of a `PairAdjustment` refer to the glyphs after substitutions.
- Outlines, metrics and color layers are those of the result. The original glyphs are not even read, so a malformed one does not matter if it is replaced.
- U+FE0E after any character of a ligature turns off the color layers of the whole ligature. After an expansion, this applies to all parts.
- A result can be glyph 0, and `.notdef` can be replaced. To find missing characters, check `character.glyphId() == 0` for each character instead of the glyph ID of the result.
- The script and language are the same as for `GPOS`, with Latin as the default. The longest `layOut` accepts others.
- Each layout reads the substitution and positioning lookups again, unless you pass a [`LayoutPlanCache`](#caching-lookups). If the font supports only one of these operations, the library still applies it. Layout also works when the font supports neither.
- To prevent a single ligature, put its parts into different [segments](#text-segments). A zero-width non-joiner (U+200C) also separates them, but it is looked up like any other character and can appear as `.notdef`.

### Text segments

A line can have parts that you want to tell apart, for example to color the words of a chat message or of source code. Pass them as a `SegmentedText`, an immutable list of strings that are joined without anything between them. They are laid out together as one line, and every glyph belongs to exactly one segment.

```java
SegmentedText text = new SegmentedText(List.of("of", "fice ", "A", "V"));
int[] segmentColors = { 0xFFC62828, 0xFF1D66D6, 0xFF1E7E34, 0xFF7A3FD1 }; // yours, unknown to the library

TextLine line = TextLine.layOut(font, text,
        new LayoutSettings(Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.GPOS));
line.place(x, baselineY, positioning).draw(rasterizer, new GlyphColors(0xFF000000), cache, (glyph, layer) -> {
    int segment = glyph.glyph().segmentIndex();
    // Letters and some layers of color glyphs take your color. Other layers have one from the palette.
    int color = layer.layer().usesForeground() ? segmentColors[segment] : layer.color();
    blend(layer.mask(), color);
    int indexInSegment = glyph.glyph().textIndex() - text.start(segment); // in UTF-16 code units
});
```

- The library knows only where the boundaries are. Colors and other styles stay in your application. To change a color, draw the same line again. Segments are not a part of any key of a cache, so lines with different segments share their masks, outlines and lookups.
- [Substitutions](#substitutions) are applied to each segment as if it was alone. No ligature crosses a boundary, whether it is nested in a context or skips marks. Glyphs of other segments are not the context of a lookup either, because fonts also build ligatures by replacing each glyph depending on its neighbors. The effect is the same if both segments look alike, so leave out boundaries that you do not need.
- Everything else sees the whole line. Kerning and other positions apply between segments, and boundaries affect neither the choice of [fallback fonts](#fallback-fonts) nor the runs. Limits for substitutions apply to the whole run.
- Text indices refer to the joined `text()`. `start` and `end` return the range of a segment, and `segmentAt` finds the segment of an index. Segments can be empty. They have an index, but no glyphs.
- A boundary must not divide characters that belong together. This includes surrogate pairs, a letter and its combining marks, a character and its variation selector, and all other extended grapheme clusters of Unicode as defined by the Java version, such as flags, emoji with skin tones or joiners, and syllables in Hangul. Otherwise, the constructor throws an `IllegalArgumentException` with the index in the joined text. A segment can only start with a mark or a variation selector if there is no text before it.
- All segments have the same font and size. A text with a single segment, such as `SegmentedText.of(string)`, is laid out exactly like the string.

### Letter spacing

Letter spacing adds the same distance in pixels between all characters of a line, or moves them closer together if it is negative. Fractions are fine. It is 0 by default, which changes nothing.

```java
LayoutSettings settings = new LayoutSettings(Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.GPOS);
TextLine line = TextLine.layOut(font, SegmentedText.of("Wide title"), settings.withLetterSpacing(1.5));

double width = line.advanceWidth(); // with 9 gaps of 1.5 pixels, and none before "W" or after the last "e"
for (var glyph : line.place(x, baselineY, positioning).glyphs()) {
    double gap = glyph.letterSpacing(); // after this glyph, already a part of glyph.advance()
}
```

- There is one gap between each two characters as a reader sees them, including ordinary spaces. These are the extended grapheme clusters of Unicode as defined by the Java version, so a letter stays with its combining marks, and an emoji sequence or a flag stays together. Variation selectors do not count.
- Invisible format characters, such as the zero-width space (U+200B) and the word joiner (U+2060), do not add a gap. The text has the same gaps as without them. A soft hyphen (U+00AD) counts, because fonts show it.
- There is never a gap within a glyph, nor between the glyphs that a character was expanded into. A glyph that the font [attaches](#combining-marks) to another one keeps its exact distance.
- Any spacing except 0 turns off standard (`liga`) and discretionary (`dlig`) ligatures, including other substitutions and positions of these features. The letters could not be spaced otherwise. `settings.substitutions()` still has your choice, and `appliedSubstitutions()` what is used. Required ligatures (`rlig`), the feature required by the script, digits, small capitals and kerning stay. A required ligature counts as one character. With `Substitutions.NONE`, there are still no substitutions at all.
- Gaps continue between [segments](#text-segments) and [fonts](#fallback-fonts). The distance is the same for all of them.
- Gaps are added to the ideal positions, and only their sum is rounded together with the glyph. With whole pixels and a spacing of 0.3, most gaps are therefore 0 and some are 1 pixel wider. This also applies to [hinted lines](#hinted-lines), whose width can then have a fraction.
- The advance width, logical bounds, ink bounds and drawn glyphs all include the spacing. A large negative one can make the width negative, as with kerning. Values in font units, such as `line.glyphs().get(i).x()` and `advance()`, do not include it, and neither does the start of a run. Use the pixel values of `placed.glyphs()`, or `glyph.spacing()` for the sum before a glyph.
- The distance is not a part of any key of a cache. All distances except 0 share their lookups in a [`LayoutPlanCache`](#caching-lookups), and all of them share outlines and masks.
- Infinite distances and NaN cause an `IllegalArgumentException`.

### Combining marks

An accent can be a character of its own after its letter, such as "e" and U+0301. By default, its glyph is placed like any other, so it depends on the font whether it ends up near the letter. `MarkPositioning.GPOS` attaches it to the letter, or to its place in a ligature, by the anchors of the `mark` feature in `GPOS`. `MarkPositioning.GPOS_STACKED` can also attach it to another accent before it, by the anchors of the `mkmk` feature.

| Mode | Attachments |
| --- | --- |
| `NONE` | None |
| `GPOS` | Marks to base glyphs and to components of ligatures |
| `GPOS_STACKED` | The same, and marks to other marks |

```java
TextLine line = TextLine.layOut(font, "Cafe\u0301", Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.GPOS);

for (var glyph : line.glyphs()) {
    boolean hasNoWidth = glyph.isZeroWidthMark();         // then glyph.advance() is 0
    glyph.attachment().ifPresent(attachment -> {
        var base = line.glyphs().get(attachment.base());  // the "e", or another mark if they are stacked
        var anchors = attachment.anchors();               // where they meet, relative to the origin of each glyph
    });
}
```

The choice is independent of kerning and substitutions, and `NONE` is the default. To combine it with a fallback font or another script, use the longest `layOut`. `line.runs()` tells for each font whether it was used (`marks()`). A font without usable anchors for the script and language is laid out as with `NONE`, even if its `GDEF` lists marks.

- The base glyph is the closest one before the mark in the same run that is not a mark. If the font has no anchors for both, the mark is not attached to an earlier glyph either. It stays at the pen position behind the base glyph.
- With `GPOS`, several marks after a letter are attached to it independently. Fonts use different classes for marks above and below a letter. Two marks in the same place overlap, unless they are [stacked](#stacked-marks).
- In a font with usable anchors, no mark has a width, whether it is attached or not. Its advance is not adjusted either. Marks are the glyphs that `GDEF` classifies as such. If it has no glyph classes, they are those with an anchor for marks. The library does not look at the Unicode category. `advanceWidth()` of a glyph still returns the original value from the font.
- An attached mark follows its letter horizontally, no matter how that is moved. It follows it vertically only if the lookup that moves the letter comes before the attachment. HarfBuzz does the same. Later adjustments of the mark itself are added.
- `LEGACY` kerning skips marks without a width, so the letters around them are kerned. In `GPOS`, the lookup flags decide this.
- Substitutions come first, so the mark is attached to the resulting glyph, such as a small capital. If a character was expanded, the mark belongs to its first part, or to a later one if the lookup lists that part itself. For ligatures, see [below](#marks-in-ligatures).
- Marks are never attached to a glyph of another font. If the fallback font has the accent but not the letter, or the other way round, the accent is not attached. If one font has both, the fallback can [use it for both](#marks-and-fallback-fonts).
- The text is not normalized. "e" and U+0301 stay two glyphs, even if the font has "é". For the best result, compose the text first with `java.text.Normalizer`, and use the attachment for the marks that remain. The order of the marks does not change either.
- `xPlacement()` and `yPlacement()` include the attachment, and so do ink bounds and masks. A mark can extend beyond the logical bounds.

#### Marks in ligatures

A mark can follow any character of a ligature. In Sans Serif Collection, "f" + U+0327 + "i" and "f" + "i" + U+0327 both have the same glyph for "fi" if standard ligatures are on. The cedilla belongs below the "f" in the first text and below the "i" in the second one. Its `xPlacement()` is −452 and −130 units.

```java
TextLine line = TextLine.layOut(
        font, "f\u0327i", Kerning.NONE, Substitutions.STANDARD, MarkPositioning.GPOS);
var attachment = line.glyphs().get(1).attachment().orElseThrow();
var component = attachment.anchors().component().orElseThrow();
component.number();     // 1, the "f"
component.count();      // 2, as many as the font has anchors for
component.markNumber(); // 1, or 0 if the mark follows the whole ligature
```

- No other option is needed, since this is a part of the `mark` feature. `component()` is empty for marks on base glyphs and other marks.
- Only ligatures that skip marks can have one inside. If the lookup in `GSUB` does not skip it, the letters stay separate, and each has its own marks. Cambria has anchors for the parts of the character U+FB01, but no standard ligature for "f" and "i", so their marks are attached to the letters.
- A mark after the ligature belongs to its last component. This includes ligatures that are a single character, such as U+FB01, because the text does not tell which part is meant.
- The components are counted in the original characters. This also works if a ligature is a part of another one, or if marks are replaced or expanded later.
- If the ligature has more components than the font has anchors for, the last one is used, and `markNumber()` is larger than `count()`.
- If the font treats a glyph both as a ligature and as a base glyph, the last lookup with matching anchors counts. If it has no anchor for the component, the mark stays at the pen position or at its earlier attachment.
- With `GPOS_STACKED`, the first mark of each component is attached to the ligature, and the others can be attached to it. The `mkmk` feature can also have anchors for ligatures. They are only used if marks are stacked.
- The search for ligatures takes linear time for each subtable, no matter how many marks a line has.

#### Stacked marks

In "x" followed by U+0302 and U+0301, both accents belong above the letter. With `GPOS`, they are in the same place. With `GPOS_STACKED`, the acute accent is attached to the circumflex. In Segoe UI, this moves it from 100 to 530 units above its usual position. Arial, Calibri, Consolas and Times New Roman have such anchors too.

```java
TextLine line = TextLine.layOut(
        font, "x\u0302\u0301", Kerning.NONE, Substitutions.NONE, MarkPositioning.GPOS_STACKED);
int first = line.glyphs().get(1).attachment().orElseThrow().base();  // 0, the "x"
int second = line.glyphs().get(2).attachment().orElseThrow().base(); // 1, the circumflex
```

- The feature `mkmk` is read separately. If it is missing or malformed, the marks are still attached to their base glyphs, and `marks()` of the run returns `GPOS`. The other way round, marks can be stacked even without usable anchors of base glyphs. The first one then stays at the pen position.
- A mark is attached to the closest one before it. The lookup can skip marks that are not in its attachment class or filtering set, but never a base glyph or ligature. Marks of different letters are therefore never attached to each other, and neither are those of different fonts.
- If the font has no anchors for both marks, the later one stays where the `mark` feature puts it.
- All lookups of the kerning, the other features and both kinds of attachments apply in the order of the font. A later attachment replaces an earlier one, including the placement so far. Fonts usually have the lookups for `mkmk` last. If they come first, the attachment to the base glyph wins.
- A mark follows the one below it in the same way as a base glyph: always horizontally, but vertically only if the lookup that moves the other one comes first.
- Marks between the characters of a ligature are only attached to others of the same character. This needs the relation from the [substitutions](#substitutions), which also stays the same if a mark is replaced or expanded.
- Lookups for other marks (type 6, also in extensions) count in both features, but those in `mark` only with `GPOS_STACKED`. The `mkmk` feature can have single and pair adjustments and attachments to base glyphs and ligatures as well. They are not used unless one of both features stacks marks.
- Without glyph classes in `GDEF`, glyphs with an anchor on either side of such an attachment are marks too.
- The limits for the number of subtables and the amount of data apply to `mark` and `mkmk` separately. The time to position a run grows linearly with its length, no matter how long a chain is. If extreme anchors in a very long chain exceed the range of an `int`, `layOut` throws an `IllegalArgumentException`.
- The order of the marks in the text decides how they are stacked. The library neither sorts nor composes them.

### Fallback fonts

Fallback is off unless you pass a `FontFallback`. It supplies other faces for characters that the primary font does not have. The application chooses where to look for fonts, when to load them and how long to cache them. A laid-out line holds references to its primary face and the faces used by its runs. The library keeps no separate font registry, and nothing between layouts except in a cache that you pass.

```java
FontFallback fallback = FontFallback.of(symbols, emoji);  // loaded faces, in the order of preference
TextLine line = TextLine.layOut(font, fallback, "I ♥ or ♡", Kerning.AUTO);

for (var glyph : line.glyphs()) {
    boolean isMissing = glyph.glyphId() == 0;             // in none of the fonts, without substitutions
    boolean isFallback = glyph.font().face() != font.face();
}
```

If the primary font has ♥ but not ♡, only ♡ comes from the first fallback font that has it. To load fonts on demand, for example from a directory of the application, implement the interface. Applications outside of this package use the public `FallbackProvider` in the same way, which `TextOptions` turn into a `FontFallback`. Unlike below, the public default is `FallbackStrategy.COMBINING_SEQUENCE`. The iteration stops at the first match, so later fonts are not even opened.

```java
/** Keeps every font that it has loaded. Not safe for use by several threads. */
final class DirectoryFallback implements FontFallback {
    private final List<Path> files; // in the order of preference
    private final Map<Path, Optional<FontFace>> loaded = new HashMap<>();

    DirectoryFallback(List<Path> files) {
        this.files = files;
    }

    @Override
    public Iterable<FontFace> candidates(int codePoint) {
        return () -> files.stream().map(file -> loaded.computeIfAbsent(file, this::load))
                .flatMap(Optional::stream).iterator();
    }

    private Optional<FontFace> load(Path file) {
        try {
            return Optional.of(new FontFile(FontReader.open(file)).face(0));
        } catch (IOException e) {
            return Optional.empty(); // or throw an unchecked exception to stop the layout
        }
    }
}
```

- The primary font always comes first. By default, each different missing code point is resolved once for each layout, without regard to its neighbors. The first candidate with a glyph other than 0 wins. If there is none, `.notdef` of the primary font appears.
- Candidates need usable horizontal metrics, a supported Unicode mapping and either TrueType outlines, a valid `CFF` or `CFF2` table or an `OutlineProvider`. Candidates missing any of these are skipped. If the glyph that was found is malformed, the layout fails with a `FontFormatException` instead of trying the next font. This also applies to the primary font.
- Return the same `FontFace` object for the same font. Consecutive glyphs of one face form a run, and `line.runs()` lists the font, kerning source, glyph range and start in pixels of each.
- All fonts have the same size in pixels per em and share the baseline. Each glyph is scaled by the units per em of its own font. Its apparent size can still differ, because x-heights and symbol sizes are not matched.
- `Kerning` applies to each run on its own, so `AUTO` can use `GPOS` for one font and the `kern` table for another. Glyphs of different fonts are never kerned with each other, not even across a single glyph of another font. `line.kerning()` is the source for the primary font. The indices of a `PairAdjustment` always refer to the whole line.
- Line metrics and logical bounds come only from the primary font, so lines keep their height. Taller fallback glyphs extend `inkBounds()`, which covers the ink of all fonts.
- By default, every character is resolved separately. A combining mark or part of an emoji sequence can therefore come from another font than its base character. Such a mark is not [attached](#combining-marks). Only a variation selector is always resolved together with its character, as described [below](#variation-selectors).

Fallback fonts use their default settings independently of the primary font. Use `FontFallback.ofInstances` to [select an instance](#variable-fonts-in-lines) for each fallback. The first instance of each face wins. Fallbacks that load fonts on demand can override `instance(face)`. The library calls it once per line for each fallback face used. Returning an instance of another face causes an `IllegalStateException`.

#### Marks and fallback fonts

Segoe Print Bold has "x", but no combining accents. With Segoe UI as the fallback, only the accent of "x" + U+0301 comes from there, so it is not attached. `FallbackStrategy.COMBINING_SEQUENCE` takes both from Segoe UI instead, because it is the first font with all characters of the sequence.

```java
FontFallback fallback = FontFallback.of(segoeUi).with(FallbackStrategy.COMBINING_SEQUENCE);
TextLine line = TextLine.layOut(segoePrint, fallback, "ax\u0302\u0301b", Kerning.NONE, Substitutions.NONE,
        MarkPositioning.GPOS_STACKED, "latn", "dflt", PairAdjustment.NO_TRACE);
line.runs(); // "a" in Segoe Print, "x" with both accents in Segoe UI, and "b" in Segoe Print
```

| Strategy | Font |
| --- | --- |
| `CHARACTER` | The first one with the character. This is the default. |
| `COMBINING_SEQUENCE` | The first one with the base character and all marks after it. Without such a font, the same as `CHARACTER` for each of them. |

`with` works for every `FontFallback`, including those that load fonts on demand, and returns a new one. It keeps their instances.

- A sequence is a base character followed by at least one mark. Marks are the characters of the Unicode categories Mn, Mc and Me, according to the Java runtime. Variation selectors do not count as marks, although they have the category Mn. Every other character can be a base, except for format characters (Cf) and unpaired surrogates. These end a sequence, so a mark after a zero-width joiner is resolved separately, like one at the start of the text.
- The primary font is used if it has everything, and the fallback is not asked then. This includes any variations with a selector.
- Otherwise, the candidates for the base character are tried first, followed by those for each mark in the order of the text. They are therefore also requested for characters that the primary font has. If no font covers the sequence, all of these candidates are loaded.
- Each different code point is requested once for each layout, and its candidates are iterated once and only as far as needed. Each different sequence is searched only once, where repeated marks do not matter. Nothing is kept between layouts.
- A supported [variation](#variation-selectors) has priority. If the primary font or any candidate for that character supports its variation, a font for the whole sequence has to support it too. Otherwise, either the ordinary glyph or a supported variation is enough.
- Only the character mapping matters, not whether the font has anchors for the marks. As for single characters, candidates that cannot be used are skipped, and a malformed glyph causes an exception.
- Moving a base character to a fallback font can make it look different from its neighbors. It can only form ligatures or kern with neighbors in the same font.
- These are not complete grapheme clusters. Emoji with joiners or skin tones, flags, Hangul syllables and the like are not kept together. The text is not normalized either, so a font that only has "é" does not cover "e" + U+0301. U+034F counts as a mark, although it is invisible.

### Variation selectors

A variation selector after a character requests a certain appearance. For example, ❤ can be followed by U+FE0E for text presentation or by U+FE0F for emoji presentation. This example uses Segoe Print Bold as the primary font, followed by Segoe UI Symbol and Segoe UI Emoji. Only the emoji font lists U+2764 U+FE0F.

```java
FontFallback fallback = FontFallback.of(symbols, emoji);
TextLine line = TextLine.layOut(font, fallback, "\u2764 \u2764\uFE0E \u2764\uFE0F", Kerning.NONE);
// ❤  from the first font that has it, such as Segoe UI Symbol
// ❤︎  from the same font, and never in color
// ❤️  from the emoji font, because it supports this sequence

for (var glyph : line.glyphs()) {
    int index = glyph.textIndex();                         // of the character, not the selector
    Optional<Variation> variation = glyph.variation();     // selector and support by the font
}
```

- The generic selectors U+FE00 to U+FE0F and U+E0100 to U+E01EF are recognized. A character and its selector are a single glyph, whose ID, advance width, kerning, outline and bounds are those of the glyph that the font lists.
- The first font that explicitly supports the sequence is used, starting with the primary one. This applies even if the primary font has the character without the selector. If no font supports the sequence, the first font with the character wins. If none has it, the primary font supplies `.notdef`.
- The fallback is therefore also asked about characters that the primary font has, if they are followed by a selector that it does not support. This happens once for each different sequence. If no font supports it, fonts that are loaded on demand are all loaded.
- U+FE0E also turns off the color layers of the glyph, whether or not the font supports the sequence. The glyph is drawn from its own outline in the foreground color. A glyph without such an outline draws nothing. The selector does not make the search prefer fonts without color, so put a text font before the emoji font.
- U+FE0F has no effect other than selecting a supported sequence. Without a font that lists it, the character looks as it does without a selector. Characters without a selector are not affected by any of this.
- Selectors that do not directly follow a character are ignored and take up no space. This includes those at the start of the text, after an unpaired surrogate, and any after the first one. The next character still has the right index.

### Color glyphs

`PlacedTextLine` can be drawn in two ways. `draw(rasterizer, target)` ignores color layers and passes one mask for each glyph. With `GlyphColors`, it passes each layer with its color instead. The layout, including advances, kerning, origins and logical bounds, is the same for both.

```java
GlyphColors colors = new GlyphColors(0xFF202020); // opaque, as 0xAARRGGBB

Optional<PixelBounds> ink = placed.colorInkBounds();
if (ink.isPresent()) {
    ColorImage image = ColorImage.covering(ink.get()); // transparent
    placed.draw(rasterizer, colors, (glyph, layer) -> image.draw(layer));
    // image.pixels() has the layout of BufferedImage.TYPE_INT_ARGB, starting at image.left(), image.top()
}

// A single glyph
face.colorGlyph(glyphId).draw(rasterizer, font.scale(), position, colors, layer -> blend(layer));
```

Some glyphs have the color of the text and others their own, even within the same emoji font:

| Glyph or layer | Color |
| --- | --- |
| Glyph without color layers, such as a letter | Foreground of `GlyphColors` |
| Glyph with the selector U+FE0E for text presentation | Foreground of `GlyphColors` |
| Layer with palette entry `0xFFFF` (`ColorLayer.FOREGROUND`) | Foreground of `GlyphColors` |
| Any other layer | Entry of the selected palette, regardless of the foreground |

- Layers replace the outline of the glyph, which can have an unrelated shape or none at all. They share its origin and scale. In an instance of a variable font, each layer varies like any other glyph. Their own advance widths are ignored, and so are any color layers that the glyph of a layer has itself.
- Glyphs come in the order of the text, and the layers of each one from bottom to top. A `LayerMask` contains the layer, its placed mask and the resolved color. The coverage does not include the alpha of the color.
- To composite on your own, multiply the alpha of the color by the coverage and put the result over the pixels so far. All colors, including those in `ColorImage`, are sRGB with straight alpha, which means that red, green and blue are not multiplied by it. `ColorImage` blends sRGB values directly, without gamma correction. `fill` sets a background first, and anything outside of the image is clipped.
- `colorInkBounds()` covers all layers, while `inkBounds()` covers the outlines of the glyphs themselves. Transparent layers count too, so the bounds do not depend on the colors.
- Palettes have different meanings in each font, so they are selected by face: `new GlyphColors(foreground, face -> face == emoji ? 1 : 0)`. Every font uses its default palette 0 otherwise. A palette that does not exist causes an `IllegalArgumentException`.
- Outlines of layers are only read when they are measured or drawn. A malformed one causes a `FontFormatException`, but does not affect the layout or drawing without colors. If `colorInkBounds()` succeeds, all layers of the line can be read. Otherwise, everything below the malformed layer has already been drawn when `draw` fails.
- The same exception limits a glyph to 1,024 layers, and to 1,048,576 points, components and layers in total. Only one layer is kept in memory at a time.

### Hinted lines

`line.hinted(hints)` returns the same line with TrueType instructions applied, for sharp text at small sizes. Lines are not hinted unless you ask for it. The public `TextOptions.withHinting` does the same with the `HintCache` of a `LayoutCache`.

```java
HintCache hints = new HintCache(16, 16L << 20); // sizes, and bytes for glyphs
TextLine hinted = TextLine.layOut(font, "Hello").hinted(hints);

Rasterizer samples = new ReferenceSupersamplingRasterizer(8);
Rasterizer oneBit = new HintedMonochromeRasterizer(samples); // samples are only for glyphs that are not hinted
hinted.place(x, baselineY, positioning).draw(oneBit, (glyph, mask) -> blend(mask));
```

Hinting reuses the original line's characters, fallback fonts, substitutions, kerning pairs and attachments. It changes the outlines and their placement in pixels.

- Each glyph has the outline and the advance width after its instructions. See [Hinting glyphs](#hinting-glyphs) for what is supported.
- The pen moves by whole pixels, apart from any [letter spacing](#letter-spacing). This is added up with its fraction before each glyph moves to a whole pixel. Kerning, the advance and the placement of other features are each rounded on their own, so small adjustments can disappear. A mark keeps the rounded distance to the glyph that it is attached to, and marks without a width still have none.
- Hinted glyphs are always drawn at whole pixels, and the `GlyphPositioning` does not apply to them. The start of a run is rounded only once, so the distances between its glyphs do not depend on where the line is.
- `advanceWidth()`, `logicalBounds()`, `inkBounds()` and all ways to draw the line use the hinted glyphs. `glyph.fit()` has the values in pixels, while the other values of a `LineGlyph` are still those of the font in font units.
- `ReferenceSupersamplingRasterizer` draws hinted outlines with antialiasing. `HintedMonochromeRasterizer` draws them with one bit per pixel and the [drop-out control](#drop-out-control) of the font. This can fill pixels up to one pixel outside of `inkBounds()`, even for an outline without any area. `colorInkBounds()` and `bounds()` include them if the line itself has this rasterizer, as with the public `Hinting.MONOCHROME`.

Whatever cannot be hinted is drawn as usual, so the line stays readable.

| Problem | Result |
| --- | --- |
| CFF or CFF2 outlines, a variable font at other than its default coordinates, a size that is not a whole number of pixels per em up to 8,191, or a failure in `fpgm`, `prep` or a table that they need | All runs with this font keep their exact advance widths, the selected `GlyphPositioning` and antialiasing. `run.hinting()` has the reason. |
| Failure in the instructions of a glyph, or a result that is implausible | Only this glyph has the outline of the font, with antialiasing, at a whole pixel and with a rounded advance width. `glyph.fit()` has the reason. |
| Color layers | The layers are drawn unhinted. The glyph has the same place and advance width as without colors. |

- If any run is hinted, the baseline of all runs is rounded to a whole pixel, so they stay aligned. Runs that are not hinted keep their fractional widths. If no run is hinted, the line looks exactly like the original one.
- A glyph falls back to its original outline if hinting changes its advance width or extends its bounds by more than the larger of 2 em and 64 pixels. Extremely long outlines also trigger this fallback.
- All different glyphs of a line share a limit of 2<sup>25</sup> steps, which is 8 times that for a [single glyph](#hinting-glyphs). Those that come after it are not hinted. Fonts normally need a few thousand steps per glyph.
- If the font turns off the instructions of glyphs at a size, `run.hinting()` tells this with `skipsGlyphs()`. Such glyphs keep their shape and get whole advance widths.

`HintCache` keeps the results of `fpgm` for each face, those of `prep` for each size and the hinted outlines, up to the given limits. Failures are kept as well. Without it, each program would run again for every line. Within a line, each of them only runs once in any case, even with `new HintCache(0, 0)`. What is in the cache never changes the result, because the work for cached glyphs counts towards the limit too. **The cache keeps the data of its fonts in memory.** Call `removeIf(key -> key == face.key())` when you close a font. It must not be used by several threads at once. The hinted line itself does not refer to it.

### Caching outlines and metrics

By default, every layout reads the outlines and advance widths of its glyphs again. Keep an `OutlineCache` to share them between lines, for example if the text changes often.

```java
OutlineCache outlines = new OutlineCache(8 << 20); // bytes, keep it between layouts

TextLine line = TextLine.layOut(font, "AVATAR", Kerning.AUTO, Substitutions.STANDARD,
        MarkPositioning.GPOS, outlines);

// The same with fallback fonts, script, language and trace
TextLine mixed = TextLine.layOut(font, fallback, "AVATAR →", Kerning.AUTO, Substitutions.STANDARD,
        MarkPositioning.GPOS, "latn", LayoutTable.DEFAULT_LANGUAGE, PairAdjustment.NO_TRACE, outlines);

// A single glyph
OutlineCache.CachedGlyph glyph = outlines.glyph(font.instance(), glyphId);
FaceOutline outline = glyph.outline();
Optional<InstanceMetrics> metrics = glyph.metrics();
```

The key combines the face, normalized variation coordinates and glyph ID after substitutions. Outlines and metrics use font units, so the same entry works at any size, color or position. It also works when the face serves as a fallback or you recreate an instance at the same coordinates. Reopening the file creates a new face with its own entries.

Each layout still selects glyphs, applies substitutions and positions pairs and marks. A [`LayoutPlanCache`](#caching-lookups) avoids reading the rules for this again. For unchanged text, keep the `TextLine` to reuse all of the work. Drawing [color layers](#color-glyphs) reads their outlines separately. You can use the [mask cache](#caching-rendered-glyphs) independently of the outline cache.

- The byte limit covers outline arrays, variation coordinates, metric diagnostics and an estimated 512 bytes per entry. The cache evicts the least recently used glyphs first and skips oversized entries. Even with a zero limit, each line reads each distinct glyph only once.
- Lines keep sharing their outlines after eviction, so total memory use can exceed the cache limit. Treat the shared arrays as read-only.
- The cache retries failed outline reads. Missing metrics still cause layout to fail even if the outline is cached.
- The cache itself keeps no font references. A `CachedGlyph` holds its instance and cache, so keep just the outline or metrics for longer use. Call `outlines.removeIf(key -> key == face.key())` to drop one face or `outlines.clear()` to drop all entries.
- Use one cache per thread or synchronize all access, including the entire layout and calls to `glyph()` and `metrics()`.

### Caching lookups

By default, every layout selects, reads and checks the `GSUB` and `GPOS` lookups of its fonts again. For changing labels, keep a `LayoutPlanCache` between calls. It saves the rules for substituting and positioning glyphs. Each layout applies those rules to the new text.

```java
LayoutPlanCache plans = new LayoutPlanCache(8); // number of plans, keep it between layouts
LayoutSettings settings = new LayoutSettings(Kerning.AUTO, Substitutions.STANDARD, MarkPositioning.GPOS);

TextLine first = TextLine.layOut(font, "HP 87", settings, plans, Optional.empty());
TextLine next = TextLine.layOut(font, "HP 86", settings, plans, Optional.empty());

// The same with fallback fonts, trace and an outline cache
TextLine mixed = TextLine.layOut(
        font, fallback, "HP 86 ♥", settings, PairAdjustment.NO_TRACE, plans, Optional.of(outlines));

plans.removeIf(key -> key == font.face().key()); // when you close the font
```

`LayoutSettings` selects kerning, substitutions, mark positioning, script, language and [letter spacing](#letter-spacing). The three-argument constructor defaults to Latin, its default language and no spacing. Changing any setting selects a separate plan, except that all letter spacings other than 0 share one, and that leaving out digits from the [kerning](#kerning) uses the plan of `AUTO`. The cache stores no input text, fallback decisions, kerning traces or glyph positions.

- The key combines the face with all of the settings that affect lookups. The renderer currently selects lookups at the default coordinates, so all sizes and instances of a variable font share a plan. Each run uses the requested instance's values for positioning, including kerning and mark anchors.
- A fallback face gets a plan only when a run uses it. Allow space for all the faces and settings in regular use. The cache evicts the least recently used plan first. Even with a limit of zero, each layout reads each face's lookups only once.
- The limit counts plans. Memory use depends on the size of the selected lookups and the fonts they reference.
- **A plan keeps its entire font in memory.** Call `removeIf` or `clear()` when you close a font, or discard the cache with its fonts. A `TextLine` keeps its fonts independently of the cache.
- Malformed features count as missing, as in every layout, and are not read again. Failures of a line, such as those caused by a malformed glyph, are not remembered.
- Use one cache per thread or synchronize the entire layout.
- `plans.plan(face, settings)` returns the plan itself, for example to read the lookups in advance with `substitution()` and `positioning()`.

The caches for lookups, [outlines](#caching-outlines-and-metrics) and [masks](#caching-rendered-glyphs) are independent, and you can use any combination of them.

For labels that change frequently, keep the same font instance, settings and caches between layouts. In a local JDK 25 benchmark, cycling from `HP 0/20` through `HP 20/20` in Bahnschrift at 32 ppem allocated about 3 KiB per layout with warm lookups and outlines. This includes the returned `TextLine` and excludes placement and drawing. If only the position changes, reuse the line and [draw it directly](#moving-text).

### Caching rendered glyphs

By default, every draw rasterizes every glyph again. Pass a `GlyphCache<T>` to do this only once for each different mask. `T` is whatever you keep for a glyph, such as the mask itself or a region of a texture.

```java
interface GlyphCache<T> {
    T getOrCreate(GlyphKey key, Supplier<CoverageMask> rasterize);
}
```

The library calculates the key and asks for one glyph or color layer after another, in the drawing order. Your cache returns its entry, or calls `rasterize` once and creates one. The library then passes the entry on together with its place and, for color layers, its color. It neither needs the mask nor asks for its pixels if there is an entry.

| Call | Target receives |
| --- | --- |
| `placed.draw(rasterizer, cache, target)` | `PlacedGlyph` and `CachedMask<T>`, for text in one color |
| `placed.draw(rasterizer, colors, cache, target)` | `PlacedGlyph` and `CachedLayer<T>`, for text with color layers |
| `line.draw(x, baselineY, positioning, rasterizer, cache, target)` | `LineGlyph` and `CachedMask<T>`, for [moving text](#moving-text) in one color |
| `line.draw(x, baselineY, positioning, rasterizer, colors, cache, target)` | `LineGlyph` and `CachedLayer<T>`, for [moving text](#moving-text) with color layers |
| `colorGlyph.draw(rasterizer, scale, position, colors, cache, target)` | `CachedLayer<T>`, for a single glyph |

To rasterize on other threads instead of during the draw, see [below](#on-other-threads).

Store the original mask's `left()` and `top()` offsets in the entry. At draw time, add them to the `x()` and `y()` of `CachedMask`. Both offsets are whole pixels. The fractional position is already part of the mask, so do not add it again.

#### In memory

`CoverageMaskCache` keeps masks up to a number of bytes and drops the least recently used ones first.

```java
CoverageMaskCache cache = new CoverageMaskCache(16 << 20); // keep it between draws

placed.draw(rasterizer, cache, (glyph, cached) -> blend(glyph.position().place(cached.entry())));

placed.draw(rasterizer, colors, cache, (glyph, layer) ->
        image.draw(glyph.position().place(layer.mask().entry()), layer.color()));
```

The limit includes an estimate of 256 bytes for each entry, so the number of empty and tiny masks is bounded too. Masks larger than the whole cache are returned without keeping them. `removeIf(key -> key.face() == face.key())` drops the masks of one font, and `clear()` all of them. All users share the arrays, so treat them as read-only.

#### In a texture atlas

An entry does not have to contain any pixels. This one only remembers where the glyph is in a texture. `Texture`, `Packer` and `batch` stand for your own rendering code.

```java
record Region(int u, int v, int width, int height, int left, int top) {}

final class GlyphAtlas implements GlyphCache<Region> {

    private final Map<GlyphKey, Optional<Region>> regions = new HashMap<>(); // empty for spaces

    @Override
    public Region getOrCreate(GlyphKey key, Supplier<CoverageMask> rasterize) {
        Optional<Region> region = regions.get(key);
        if (region == null) {
            CoverageMask mask = rasterize.get();
            region = mask.isEmpty() ? Optional.empty() : Optional.of(upload(mask));
            regions.put(key, region);
        }
        return region.orElse(null); // null skips the glyph
    }

    private Region upload(CoverageMask mask) {
        Point corner = packer.allocate(mask.width(), mask.height());
        texture.upload(corner.x, corner.y, mask.width(), mask.height(), mask.coverage()); // 8 bits per pixel
        return new Region(corner.x, corner.y, mask.width(), mask.height(), mask.left(), mask.top());
    }
}
```

```java
// Text in one color
placed.draw(rasterizer, atlas, (glyph, cached) -> drawRegion(cached, 0xFF202020));

// Text with color layers, from bottom to top
placed.draw(rasterizer, colors, atlas, (glyph, layer) -> drawRegion(layer.mask(), layer.color()));

void drawRegion(CachedMask<Region> cached, int color) {
    Region region = cached.entry();
    batch.quad(cached.x() + region.left(), cached.y() + region.top(), region.width(), region.height(),
            region.u(), region.v(), color); // the shader multiplies the alpha of the color by the texture
}
```

Draw the regions with one texel per pixel and without scaling. For a size that follows the zoom of the screen, lay out the text at the final size in pixels instead. Limit the number of different masks with `SubpixelPositioning`, for example `new SubpixelPositioning(4, 1)`. With `GlyphPositioning.UNRESTRICTED`, nearly every glyph has a fraction of its own, so there are few hits. The same applies to sizes and axis values that change continuously.

#### Moving text

For a title that moves with a character in a game, keep the `TextLine` and draw it at the new coordinates each frame. Lay it out again when the text, font, size or layout settings change. Direct drawing skips the intermediate `PlacedTextLine` and its list of positioned glyphs.

```java
SubpixelPositioning positioning = new SubpixelPositioning(4, 1);
TextLine title = TextLine.layOut(font, "Skeleton");

// In every frame
double x = screenX - title.advanceWidth() / 2;
title.draw(x, screenY, positioning, rasterizer, atlas, (glyph, cached) -> drawRegion(cached, 0xFFFFFFFF));

// Alternatively, use the font's color layers
title.draw(x, screenY, positioning, rasterizer, colors, atlas,
        (glyph, layer) -> drawRegion(layer.mask(), layer.color()));
```

With a `CoverageMaskCache` and a `ColorImage`, add each mask's offsets to its cached origin to find the top left pixel.

```java
title.draw(x, screenY, positioning, rasterizer, colors, cache, (glyph, layer) -> {
    CachedMask<CoverageMask> cached = layer.mask();
    CoverageMask mask = cached.entry();
    image.draw(new PlacedMask(cached.x() + mask.left(), cached.y() + mask.top(), mask), layer.color());
});
```

- Call `place` instead if you need `logicalBounds()`, `inkBounds()` or the position of each glyph, for example for a background, or if you draw the line several times at the same place. Drawing without a cache also needs it.
- Each glyph is positioned, taken from the cache and passed on before the next one. If one of them is out of range or cannot be rendered, the ones before it have already been drawn. `place` checks all positions before you draw anything. Both check the start of the line first, even if there are no glyphs.
- Direct drawing can still create a few small objects for each glyph, such as its position and key.

#### On other threads

A `GlyphCache` rasterizes missing masks during the draw, so the first frame with new text can take long. `drawDeferred` does not rasterize anything. It passes on the key and the place of every mask, and you decide when and on which thread to create the missing ones. Until then, skip these glyphs. The others are already at their final places, because the layout does not depend on masks.

| Call | Target receives |
| --- | --- |
| `line.drawDeferred(x, baselineY, positioning, rasterizer, target)` | `LineGlyph` and `DeferredMask`, for text in one color |
| `line.drawDeferred(x, baselineY, positioning, rasterizer, colors, target)` | `LineGlyph` and all of its layers as a `List<DeferredLayer>` |
| `placed.drawDeferred(rasterizer, target)` | `PlacedGlyph` and `DeferredMask` |
| `placed.drawDeferred(rasterizer, colors, target)` | `PlacedGlyph` and `List<DeferredLayer>` |

`DeferredMask` has the same `key()`, `x()` and `y()` as a cached draw. If you do not have the mask, call `request()` on the drawing thread. The resulting `GlyphRequest` can run on any worker. Your application owns the executor, pending work and storage.

For a RAM cache, use `CoverageMaskCache.lookup(key)` on the render thread. An empty optional means a miss. A present mask with `isEmpty()` is a finished result, such as a space. Call `cache.store(key, mask)` on that same thread when a worker finishes. If it returns false the entry exceeds the cache budget, so use it directly or handle it separately to avoid repeatedly requesting it.

For a GPU atlas, implement `upload` and `drawRegion` as [above](#in-a-texture-atlas). This example uses a worker pool that throws `RejectedExecutionException` when full. An executor that silently discards tasks would leave them pending forever. Only the render thread touches the maps and the GPU.

```java
abstract class DeferredAtlas {

    private final Executor executor; // yours
    private final Map<GlyphKey, Optional<Region>> regions = new HashMap<>(); // empty if there is nothing to draw
    private final Map<GlyphKey, CompletableFuture<CoverageMask>> pending = new LinkedHashMap<>();
    private final Set<GlyphKey> failed = new HashSet<>();

    DeferredAtlas(Executor executor) {
        this.executor = executor;
    }

    abstract Region upload(CoverageMask mask);
    abstract void drawRegion(CachedMask<Region> mask, int color);

    /** Tells whether the mask is ready, and requests it once if it is not. */
    boolean isReady(DeferredMask mask) {
        GlyphKey key = mask.key();
        if (regions.containsKey(key)) {
            return true;
        }
        if (!failed.contains(key) && !pending.containsKey(key)) {
            GlyphRequest request = mask.request();
            try {
                pending.put(key, CompletableFuture.supplyAsync(request::rasterize, executor));
            } catch (RejectedExecutionException full) {
                // No entry was added. Try again if the glyph is still needed next frame.
            }
        }
        return false;
    }

    /** Collect up to limit results before drawing. Never wait for unfinished work. */
    void uploadFinished(int limit) {
        var iterator = pending.entrySet().iterator();
        while (limit > 0 && iterator.hasNext()) {
            var entry = iterator.next();
            var future = entry.getValue();
            if (!future.isDone()) {
                continue;
            }
            GlyphKey key = entry.getKey();
            iterator.remove();
            limit--;
            CoverageMask mask;
            try {
                mask = future.join();
            } catch (CompletionException error) {
                failed.add(key); // report error.getCause() and withhold the entire glyph
                continue;
            }
            regions.put(key, mask.isEmpty() ? Optional.empty() : Optional.of(upload(mask)));
        }
    }

    void draw(DeferredMask mask, int color) {
        regions.get(mask.key()).ifPresent(region -> drawRegion(new CachedMask<>(mask.x(), mask.y(), region), color));
    }

    /** Call this when you close a font. */
    void remove(FontFace face) {
        regions.keySet().removeIf(key -> key.face() == face.key()); // also release the space in the texture
        pending.keySet().removeIf(key -> key.face() == face.key()); // late completions are ignored
        failed.removeIf(key -> key.face() == face.key());
    }
}
```

```java
// In every frame
atlas.uploadFinished(64);

// Text in one color
title.drawDeferred(x, y, positioning, rasterizer, (glyph, mask) -> {
    if (atlas.isReady(mask)) {
        atlas.draw(mask, 0xFFFFFFFF);
    }
});

// Text with color layers. A glyph only appears when it is complete.
title.drawDeferred(x, y, positioning, rasterizer, colors, (glyph, layers) -> {
    boolean isReady = true;
    for (DeferredLayer layer : layers) {
        isReady &= atlas.isReady(layer.mask()); // requests all of them, not only the first one that is missing
    }
    if (isReady) {
        layers.forEach(layer -> atlas.draw(layer.mask(), layer.color())); // from bottom to top
    }
});
```

- Pass only the `GlyphRequest` to other threads. It is immutable and has the key, the outline and the rasterizer, but no reference to the font, the line or any cache. It therefore stays valid after you have closed the font or dropped the line. A `DeferredMask` belongs to the thread that draws and refers to the font.
- Several threads can use the same rasterizer at once. Those of the library are immutable. One of your own must support this too, and must not change its settings while requests are pending.
- The target also receives spaces and empty layers. Remember an empty mask as ready. If rasterization fails, the example skips the glyph and remembers the failure separately so a multi-layer glyph never appears incomplete.
- The keys are those of a cached draw, also for hinted glyphs, variable fonts and fallback fonts. You can mix both kinds of draws with the same entries.
- `request()` reads the outline of a color layer from the font, and takes that of any other glyph from the line. Call it only for missing masks. As in a cached draw, the first draw of a `TextLine` in color reads all layers to check them, see [below](#responsibilities-of-the-cache). If one is malformed, the target receives nothing of this glyph, not even the layers below.
- Only rasterizing can move to other threads. Layout, [hinting](#hinted-lines) and reading outlines still happen on the thread that draws. Pending requests keep their outlines in memory, so limit how many you submit if the text can have very many different glyphs.
- Text appears at least one frame late, and glyph by glyph. If you prefer to show a line only when it is complete, check all of its glyphs first. To avoid the delay, request the masks in advance by calling `drawDeferred` with a target that only calls `isReady`. You can also rasterize a few right away with `mask.request().rasterize()`.
- **Moving text can flicker.** Every fraction of a pixel needs its own mask, so a glyph disappears when it reaches a new one. With `SubpixelPositioning(4, 1)`, request all four in advance, for example at `x`, `x + 0.25`, `x + 0.5` and `x + 0.75`, or use whole pixels with `SubpixelPositioning(1, 1)`. Do not use `GlyphPositioning.UNRESTRICTED` for this.

#### Keys

A `GlyphKey` has everything that affects the pixels of a mask, and compares by value.

| Part | Meaning |
| --- | --- |
| `face()` | Object that stands for the `FontFace`, see `FontFace.key()`. A face that is read again, or that has [outlines from an application](#faces-and-sizes), has another one. |
| `coordinates()` | Position in the design space, equal for all instances with the same settings, even if you create them again |
| `glyphId()` | Glyph after variation selectors and substitutions, or the glyph of a color layer |
| `scale()` | Pixels per font unit, which follows from the size |
| `fractionX()`, `fractionY()` | Exact resolved position of the origin within its pixel, no matter which `GlyphPositioning` it comes from |
| `rasterizer()` | Configuration of the rasterizer, see `Rasterizer.cacheKey()`. For `ReferenceSupersamplingRasterizer`, this is the number of samples. For [hinted glyphs](#hinted-lines), it is `Rasterizer.hintedCacheKey()`, which is never equal to the other one. |

- Whole pixels, characters, [segments](#text-segments), colors and palettes are not in the key. Lines, single glyphs and layers share a mask if the rest is equal.
- The face token and coordinates do not keep the font in memory. If you supply a custom rasterizer key or cache entry, avoid putting a reference to the font in it.
- A rasterizer of your own is its own key by default. Without `equals`, no other instance shares its masks. Override `cacheKey()` if it holds large resources. Rasterizers with equal keys have to render the same masks.
- `GlyphKey.of(instance, glyphId, scale, position, rasterizer)` returns the key for a glyph that you render on your own, for example to fill a cache in advance. `GlyphKey.ofHinted` does the same for a hinted one, whose fractions are always 0.

#### Responsibilities of the cache

- You decide how long entries live, when they are evicted and which thread can use them. The library does not synchronize anything and calls the cache and `rasterize` on the thread that draws. To leave this thread, use [`drawDeferred`](#on-other-threads). `CoverageMaskCache` must not be used by several threads at once.
- Return null for masks without pixels, and remember this as well. Otherwise spaces are rasterized for every draw.
- Do not keep `rasterize` or call it on another thread, because it refers to the font. Copy or upload the coverage before you return if you do not want to keep the mask.
- If `rasterize` throws an exception, let it pass and do not store anything. A glyph that the rasterizer rejects then fails in every draw, as it does without a cache.
- An entry can be passed to the target long before the graphics card uses it. When an atlas is full, submit the pending batch before you overwrite any of its regions.
- Malformed layers and the limits on [color glyphs](#color-glyphs) do not depend on the cache either. To check them, the first draw of a `TextLine` in color, or its `colorInkBounds()`, reads the layers of every different glyph once, even if all masks are cached. After that, the line only reads layers that are missing. Keep the `TextLine` if you draw the same text repeatedly, which also saves the layout.

### Limitations

Color is limited to solid layers of TrueType glyphs. Gradients (`COLR` version 1), bitmaps (`CBDT`, `sbix`), `SVG` and layers with CFF or CFF2 outlines are not supported. Such glyphs appear in the foreground color if they have an outline. Apart from variation selectors, sequences of several code points, such as flags, keycaps, skin tones and families, are not combined into one emoji. The library does not know which characters are emoji, so it only follows what the fonts list. It does not search for installed fonts either.

For [variable fonts](#variable-fonts-in-lines), line metrics (`MVAR`) and the choice of glyphs and lookups (variations of features) stay those of the default instance. Fonts with version 2 of `avar` are only available at their default settings.

[Hinted lines](#hinted-lines) are limited to TrueType outlines at the default coordinates of the font, and to whole numbers of pixels per em. They follow interpreter version 35 with a monochrome target, also with antialiasing. Advance widths in `hdmx`, control value variations in `cvar` and device tables in `GPOS` are not used. Lines are never spread or compressed to match the width without hinting.

There is no general shaping, bidirectional reordering or line wrapping. Reverse chained substitutions and the formats 1 and 2 of contextual ones are not supported, nor are contextual positions and cursive attachment in `GPOS`. The only optional features are those for [ligatures, digits and small capitals](#substitutions) and for [combining marks](#combining-marks). They and the [letter spacing](#letter-spacing) apply to the whole line, also if it has several [segments](#text-segments), and there is no choice between several alternates. Scripts that need them, such as Arabic, are not displayed properly. Combining marks are placed only by their own metrics unless you turn on their attachment and the font has anchors for them. They are never combined with their letter into one character. Invisible format characters, such as the zero-width joiner and the Mongolian variation selectors, are looked up like any others, so they can appear as `.notdef`. They also separate a mark from its letter unless the font classifies them as marks. Without an [`OutlineCache`](#caching-outlines-and-metrics), outlines are only shared within a line and read again for the next one, even if a [`GlyphCache`](#caching-rendered-glyphs) has the masks. The same applies to lookups without a [`LayoutPlanCache`](#caching-lookups). The length of the text is not limited.

## Glyph viewer

The viewer is a desktop tool for inspecting how a single glyph or a line of text is rasterized. Every glyph's pixels come from `ReferenceSupersamplingRasterizer`. It uses AWT and Swing for its window and for painting, but never to read the opened fonts. The viewer is separate from the library artifact.

```powershell
.\gradlew.bat viewer
.\gradlew.bat viewer --args="'C:\My Fonts\Example.ttf'"
```

Without an argument it opens a common Windows font, such as Segoe UI. Both `Installed fonts…` and `Open file…` offer `.ttf`, `.otf`, `.ttc` and `.otc` files. For collections the viewer opens the first readable face. The drop-down in the header switches faces while keeping the selected character when possible. The viewer accepts up to 4,096 faces per file.

The viewer checks the format of each face inside the file. The library reads TrueType, CFF and CFF2 outlines. If it cannot, the viewer reports the reason. [Lines](#cff-fonts-in-lines) use the same outlines.

- Glyphs with CFF and CFF2 outlines show their original cubic curves in font units, after applying the matrix of the font. `Points` marks both control points of each curve and connects each of them to its end of the curve. The points are numbered in the order in which the charstring draws them. There are no implied points and no glyph header box.
- Variable fonts start at their default settings. The side panel can [change them](#variations-in-the-viewer), both for a single glyph and for a line.

| Action | Input |
| --- | --- |
| Switch between a single glyph and a line of text | `Single glyph` and `Text line` at the top right, or Ctrl+G and Ctrl+T |
| Select a glyph | Type a character, a code point such as `U+1F600`, a sequence such as `U+2764 U+FE0F` or a glyph ID, then press Enter |
| Previous or next glyph ID | Alt+Left, Alt+Right |
| Previous or next character in the font | Alt+Shift+Left, Alt+Shift+Right |
| Zoom around the pointer | Mouse wheel |
| Zoom around the center | Ctrl+Plus, Ctrl+Minus |
| Pan | Drag with the left or middle button |
| Select a glyph in a line | Click it, or press Alt+Left or Alt+Right |
| Previous or next kerning pair in a line | Alt+Shift+Left, Alt+Shift+Right |
| Fit the glyph or line | Ctrl+0 or double-click |
| Show at 100% | Ctrl+1 |
| Open a file or an installed font | Ctrl+O, Ctrl+I |
| Show the [hinting](#hinting-in-the-viewer) of the single glyph | `Hinting…` in the side panel, or Ctrl+H |
| Switch the [hinting of a line](#hinting-lines-in-the-viewer) between off, antialiased and 1-bit | `Hinting` in the side panel, or Ctrl+H |

- The size in pixels per em changes the rendering, while the zoom only magnifies its pixels. After zooming or panning, the view stays in place until it is fitted again.
- The steps for each axis are those of `SubpixelPositioning`, and `Any` leaves the axis unrestricted. The offsets are the requested glyph origin. The panel shows it together with the resolved origin.
- The overlays use the resolved origin and font units, or pixels for hinted lines, so they line up with the mask at any fraction and zoom. The pixel grid, sample locations and crowded point indices need a sufficient zoom, which the canvas mentions when they are hidden.
- The status line above the canvas tells when a character is missing and `.notdef` is shown instead, or when a glyph or font cannot be read. Fonts without a supported Unicode mapping, such as Wingdings, can be browsed by glyph ID.
- A character can be followed by one [variation selector](#variation-selectors). The side panel tells whether the font lists the sequence. The selector is kept when you open another font or face, and dropped when you step to another glyph or character.
- Sizes go up to 1024 pixels per em. Combinations of size and samples that would take too long are not rendered, but their overlays remain visible.

### Colors in the viewer

`Color` draws glyphs from their color layers if the font has any, and `Monochrome` draws all of them from their own outlines. Both use `Foreground` for everything without a color of its own, so other glyphs look the same. This applies to single glyphs and lines, including glyphs from the fallback font.

- The side panel lists the first 12 layers from bottom to top. Each swatch shows the resolved color, with a checkerboard behind translucent colors. The label identifies the palette entry or the foreground color. For a line, the panel counts glyphs with layers and lists the layers of the selected glyph.
- `Palette` and `Fallback` appear if a font with color layers has several palettes. They start with 0, the default. Opening another font resets them.
- For a glyph in color, the outline, computed bounds and ink bounds are those of its layers. The points, point indices and declared bounds describe the outline of the glyph itself, so they are only shown in monochrome.
- The line below the canvas shows the color of a pixel, with its alpha before it is painted on the paper.
- In a line that is [split into segments](#segments-in-the-viewer), the colors of the segments replace the foreground.
- The limits on size and work include every layer. If a layer is malformed, the status line suggests to use `Monochrome`. If the layers are very complex, their outlines are not drawn on top.

### Variations in the viewer

Open a variable font with TrueType (`gvar`) or CFF2 outlines. In both modes, each axis has a slider and a number field under `Variations`, with its name, tag and range. As you drag, the viewer updates the pixels, outlines, bounds, advances and labels using [`FontFace.instance`](#other-instances). This includes the points of a single glyph, the [color layers](#colors-in-the-viewer) of TrueType glyphs, and the kerning and marks of a [line](#lines-in-the-viewer).

- If the font has named instances, the drop-down lists them and adds `Default` if none of them has the default values. It shows `Custom` for values without a name. The viewer limits each value to the range of its axis.
- `Reset` next to an axis restores its default, and `Reset` next to `Variations` does the same for all axes. The one next to `Rendering` includes the axes of all fonts, too.
- The advance and the left side bearing follow the axes if the font has [variations](#horizontal-metrics) for them. The canvas marks the advance, and the status line shows both. A value that the font cannot adjust is called `default advance` or `default left side bearing`. If this applies to the advance, the status line gives the reason. In a line, the side panel shows `default` next to the advance of the selected glyph, and its tooltip has the reason. The note below the axes tells whether advances change, and whether kerning and marks cannot.
- For TrueType outlines, the advance and the left side bearing can also come from [`gvar`](#metrics-of-truetype-glyphs). If variations [move the origin](#moved-origins) of a glyph, the canvas shows its outline, points and bounds relative to the new one. The font only stores declared bounds for the default outline. If the outlines vary, `Declared bounds` are therefore hidden at all other settings.
- The zoom and position stay fixed while the axes change so you can see how much the glyph grows or shrinks. If it grows beyond the canvas, press Ctrl+0 to fit it again. Changing the glyph or size still updates the view in Fit mode. A line is fitted again as soon as it no longer fits, unless you have zoomed or moved it.
- Every open font has one set of values, which single glyphs and lines share. They stay the same when you select other glyphs or switch the mode, and `Open in single glyph view` shows the same design as the line. Opening a font or another face starts with its default values.
- If the [fallback font](#lines-in-the-viewer) is variable, `Fallback variations` below its buttons has separate controls for lines. After opening one of its glyphs on its own, `Variations` shows its axes, and changes also apply to the line.
- Hidden axes are included and marked as such. An axis whose range is a single value cannot be moved. Axes with the same tag have separate controls. For fonts with more than 16 axes, use the drop-down to switch groups. Named instances and the section reset apply to all groups.
- If a glyph is malformed at a particular position, the status line reports the error, and a line with it is not shown. Moving the axes to a valid position restores both.

The controls also work when only horizontal metrics or positions vary. If a font has axes that cannot be used, the panel explains why. This applies to a malformed `gvar` header, version 2 of `avar`, malformed axis tables and fonts where neither outlines nor horizontal metrics nor positions vary. Static fonts have no such section.

### Lines in the viewer

`Text line` shows an editable line that `TextLine` lays out and `PlacedTextLine` measures and draws. It starts with a sample that has overhangs, an accent and descenders. The text stays the same when you change the font or face or switch modes. Size, samples, steps and offsets are shared with the single glyph, while each mode has its own zoom and position.

- The offsets are the requested start of the line and its baseline. The steps apply to every glyph separately, always from its ideal position. They do not apply to [hinted](#hinting-lines-in-the-viewer) glyphs.
- The panel below the canvas lists the advance width, line height, ascender and descender, logical and ink bounds, and how far ink extends beyond the logical bounds. Tooltips add the exact corners and the source of the line metrics.
- `Background` fills the logical bounds, or their union with the ink bounds, extended to whole pixels. With only the logical bounds, overhanging ink sticks out.
- `Attach to base glyphs` next to `Marks` in the side panel places [combining marks](#combining-marks) by the anchors for Latin text. It is off at first and after `Reset`. The note below it tells how many marks are attached, or that the font has no usable anchors. This needs text with separate marks, such as "e" followed by U+0301. Most keyboards type "é" as a single character, which stays as it is.
- `Stack on other marks` below it also attaches marks to [each other](#stacked-marks). It is only available while marks are attached, so you can switch between both ways with one click. Paste `x̂́` (x followed by U+0302 and U+0301) in Segoe UI to see the difference. The note tells how many marks are attached to another one, or that the font has no usable anchors between marks.
- `Mark attachments` under `Overlays` shows where marks and base glyphs meet. Hollow diamonds are the anchors of base glyphs, and filled ones those of their marks, both at the snapped positions where the glyphs are drawn. For the selected glyph, dashed lines connect them to the origins. If the diamonds are too crowded, only those of the selected glyph are shown. The side panel lists the base glyph of a selected mark, both anchors in font units, the mark class, the lookup and the subtable.
- For a mark in a [ligature](#marks-in-ligatures), triangles stand for the anchors instead, with the number of the component next to them, such as "1/2" for the first of two. Marks on the same anchor share this number. In a long line, the numbers disappear before the anchors do, except for those of the selected glyph. The side panel explains which component a mark belongs to and why. For a selected ligature, it lists the marks of up to six components. Paste `f̧i fi̧` in Sans Serif Collection and turn on `Standard` ligatures to compare both cases.
- If marks are stacked, squares stand for the anchors between two marks instead of diamonds. Solid lines connect the anchors of each mark, so you can follow the chain from the base glyph to the last mark. Selecting any glyph emphasizes all attachments between it and its base glyph, and all marks that depend on it. The side panel lists the chain, such as "x → U+0302 → U+0301", with up to six marks at its end.
- Click the ink of an attached mark to inspect it, even where it crosses the letter. Try `x̶` (x followed by U+0336) in Cambria. You can also use Alt+Left and Alt+Right to select overlapping glyphs.
- `Kerning` in the side panel switches between `Off`, `Auto`, `GPOS` and `Legacy`, so that you can compare the results. The `GPOS` kerning is the one for Latin text. Kerning is off at first and after `Reset`, and keeps its state when you change the text, font or mode. The note below it tells which table was used, how many glyphs were adjusted and by how much in total, or why nothing changed. Positions of other features are not included. Single glyphs are not affected.
- `Ligatures` in the side panel turns on the `Standard` (`liga`) and `Discretionary` (`dlig`) ones for Latin text, independently of each other. `Digit width` offers `Tabular (tnum)` and `Proportional (pnum)`, and `Digit style` offers `Lining (lnum)` and `Old-style (onum)`. `Small caps` has separate choices for `Lowercase` (`smcp`) and `Uppercase` (`c2sc`) letters. These are the choices of [`Substitutions`](#substitutions). Everything is off or `Font default` at first and after `Reset`, and keeps its state when you change the text, font or mode.
- The note below them tells how many ligatures and single glyphs were substituted, how many characters were expanded into how many glyphs, and how many glyphs the features positioned with `GPOS`, even if nothing was substituted. It lists selected features that the font does not have or that are not supported as not usable, and those that it has but that change nothing in this text as having no effect. If the line uses the fallback font, both fonts are described separately. To see whether digits really have the same width, turn on `Glyph advances`. For example, Calibri has `tnum`, but its digits are tabular by default, so it has no effect. The single glyphs include digits, and those that depend on their neighbors, such as the "f" before "i" in Cambria. For a ligature, the side panel lists its characters with their original glyphs, and `Glyph` shows the resulting one. The same character stays selected when you switch them on or off.
- If a character has several glyphs, such as "ß" with small capitals, each of them can be selected. The side panel shows its number, such as "Glyph 2 of 2", and kerning pairs do the same. The same part is selected again when you change the size or another setting, and also when you switch the substitutions off and on. `Open in single glyph view` opens exactly this part.
- `Spacing` in the side panel sets the [distance added between characters](#letter-spacing) in pixels. The slider covers −5 to 5. The spinner steps by 0.05 and accepts typed values from −100 to 100. The `0` button next to it removes the spacing, and so does `Reset`. With nonzero spacing, the viewer dims the ligature check boxes. You can still change your choices, and they apply again at zero. The measurements include the total spacing in the advance width. The side panel shows the gap after the selected glyph.
- `Glyph advances` marks the pen positions and shows the distances between them in pixels below the line. These include the letter spacing, which violet bars show. Orange numbers include kerning, and orange bars show how much it is. Blue bars show the same for the other features, and blue numbers include only those. `Ideal and snapped origins` compares the ideal origins (rings), which include any placement from `GPOS`, with the resolved ones (dots). The difference is less than a pixel, so zoom in to see it.
- The side panel shows the character, its variation selector and whether the font lists this sequence, the glyph ID, original advance width, kerning towards the next glyph, and the ideal and snapped origins of the selected glyph. `Positioned by features` shows the values of the other features in font units, such as "y +200" for a digit of Palatino Linotype with small capitals. `Open in single glyph view` shows the points and bounds of exactly this glyph. It keeps the selector, so a glyph in text presentation stays without color. For a substituted glyph, it opens the result by its ID.
- `Fallback font` in the side panel selects one additional font for characters and variation sequences that the opened one does not have. It is only used for text lines, loaded in the background and kept until you choose `Clear` or another one, also when you open another primary font. For a collection, the viewer takes the first face that is suitable. While a line uses it, `Font` tells where the selected glyph comes from, and the notes on kerning describe each font separately.
- `Per character` and `Keep marks` below it switch between both [strategies](#marks-and-fallback-fonts). To compare them, open Segoe Print Bold with Segoe UI as the fallback, turn on both options next to `Marks`, and paste `x́ x̂́` (x followed by U+0301, and x followed by U+0302 and U+0301). With `Per character`, the accents are not attached to the letters. With `Keep marks`, the letters come from Segoe UI too, and the accents are above them. The note tells how many base characters are in the same font as their marks, how many are split, and how many are incomplete because a character is in neither font. It also explains why a selected letter comes from the fallback although the primary font has it, or why a mark cannot be attached. `Reset` goes back to `Per character`, but keeps the fallback font.
- `Open in single glyph view` opens a fallback glyph in its own font, and the header then shows that font. Going back to `Text line` returns to the primary one.
- Missing characters and glyphs from the fallback font are highlighted on the canvas in different colors. The status line lists up to six distinct characters that are in neither font and reports how many more there are.
- Overlapping masks are combined as if the glyphs were painted one after another, either in the same color or in [their own](#colors-in-the-viewer).
- The viewer keeps up to 64 MiB of masks in a [`CoverageMaskCache`](#caching-rendered-glyphs), which single glyphs and lines share. Typing or changing colors therefore only rasterizes glyphs that are new at this size, position within a pixel, number of samples and axis values. An [`OutlineCache`](#caching-outlines-and-metrics) of up to 16 MiB keeps outlines and metrics in the same way, also for other sizes. Color layers are still read for every render. A [`LayoutPlanCache`](#caching-lookups) keeps the lookups for up to four combinations of a font and its features, so typing, resizing and moving an axis do not read them again. A [`HintCache`](#hinted-lines) keeps up to 16 sizes and 16 MiB of hinted glyphs. Closing a font drops all of this with the next render. The limits on size and work count every glyph, whether it is cached or not, so they do not depend on what you looked at before.

#### Segments in the viewer

Turn on `Split at |` next to the text to divide the line into [segments](#text-segments) at each vertical bar. The bars are not a part of the text then. The initial text changes to a sample that has the same words with and without boundaries. Turn on `Standard` ligatures and `Auto` kerning, for example with Calibri: "f|i" has no ligature, while "A|V" keeps its kerning.

- `Segments` in the side panel has six colors, which apply to the segments in turn. Click one to change it, or `Shift colors` to give every segment the color of the next one. `Reset` restores them.
- The colors replace `Foreground` for letters, and also for layers of [color glyphs](#colors-in-the-viewer) that ask for it. Other layers keep the colors of their palette. With `Monochrome`, every glyph takes the color of its segment.
- If only colors or palettes change, the viewer keeps the layout and only draws the line again. The advances and all other measurements therefore stay the same.
- The side panel shows the segment of the selected glyph, such as "Segment 2 of 4". Empty segments count as well.
- If a bar is within characters that belong together, such as between "e" and U+0301, the status line tells where. The index does not count the bars.
- Turn off `Split at |` to show bars as characters.

#### Hinting lines in the viewer

In **Text line** mode, use **Hinting** in the side panel or press Ctrl+H to cycle through the three settings. Try Verdana at 10 pixels per em with `Hello, world! HP 16/20`. Look at the vertical strokes and the total advance width.

| Choice | Glyphs |
| --- | --- |
| `Off` | Outlines of the font at the selected steps, with the selected samples. This is the initial state, also after `Reset`. |
| `Antialiased` | [Hinted](#hinted-lines) outlines at whole pixels, with the selected samples |
| `1-bit` | The same outlines with one bit per pixel and the drop-out control of the font |

- Advance widths, kerning, bounds, overlays, `Resolved` origins and selection follow the rendered line. For 1-bit glyphs, ink bounds enclose the filled pixels, including those added by drop-out control. The viewer uses the mask when checking whether a click landed on an attached mark. `Glyph outlines` shows the hinted contours.
- The note below the buttons counts hinted glyphs. If hinting fails, the note and the status line explain why. A font that cannot be hinted keeps its original advances. A single failed glyph uses its unhinted, antialiased outline with a rounded advance, even in `1-bit` mode. Select the glyph to inspect the reason.
- Fonts with CFF outlines and variable fonts at other than their default values are never hinted, and neither are color layers.
- `Open in single glyph view` shows the unhinted glyph. Its `Hinting…` window compares the same instructions with FreeType.

#### Kerning pairs

When kerning is on and lists any pair of the line, `Kerning pair` appears below the kerning buttons. Click a glyph to see the pair that it belongs to, or use the arrows to step through all pairs that change the line. The same pair stays selected when you switch between `GPOS` and `Legacy`, so that you can compare them.

- Dashed outlines show where the glyphs would land on the selected pixel grid without this pair, keeping all other adjustments. If a glyph snaps to the same position, its dashed outline is hidden. Arrows show the adjustments before snapping, with advance changes above the line and placement changes at the glyphs. `Zoom to pair` enlarges both glyphs.
- The panel lists every subtable that applies, in order: its lookup and index as stored in the font, whether it lists the pair itself or a pair of classes, and the values for each glyph. `No values` means that the subtable has none for the right glyph, which can then start the next pair. If several lookups apply, their sum is shown after each step.
- `All kerning before` a glyph is how far the pen has moved up to there because of all pairs in the line.
- A glyph in a pair with zero values can be selected too, which explains why it is not kerned. If a glyph belongs to two pairs, clicking it prefers one that is adjusted, and then the one on its right.
- The panel explains the first 12 steps of a pair. If a line has more than 65,536 steps in total, no pairs are listed.
- `Selected kerning pair` under `Overlays` hides the marks on the canvas.

#### CFF fonts in lines

Fonts with CFF and CFF2 outlines work like any others, both as the opened font and as the fallback, and can be mixed with TrueType fonts. Everything comes from the library, so the JDK does not have to support the font.

- A malformed glyph is reported as for TrueType, and does not affect lines without it. A font whose `CFF` or `CFF2` table is malformed cannot be opened. In a collection, the other faces still can.
- Variable CFF2 fonts follow [their axes](#variations-in-the-viewer) like TrueType ones, separately for the opened font and the fallback. [Hinting](#hinting-lines-in-the-viewer), color layers and legacy `kern` tables are not used with either CFF or CFF2 outlines.

Text lines need horizontal metrics, whatever the outlines are. Without them, the viewer explains this instead, and the font cannot be a fallback. Shaping is missing, as described in [Limitations](#limitations).

The field accepts up to 2,000 UTF-16 code units and truncates longer input without splitting a surrogate pair. Pasted line breaks become spaces. The viewer reports tabs and other control characters. It rejects lines with more than 1,048,576 outline points before layout, counting every occurrence of a glyph after substitutions, and lines whose different color glyphs have more than that many points, components and layers. If the combined mask would exceed about 16 million pixels or rendering would take too long, the measurements and overlays remain available.

### Hinting in the viewer

In Single glyph mode, click `Hinting…` to inspect the font's TrueType instructions. The window follows the selected glyph and size. It compares four renderings at the same zoom.

| Image | Outline | Pixels |
| --- | --- | --- |
| Java unhinted | Original font outline | `ReferenceSupersamplingRasterizer` |
| Java hinted | [`HintedFace`](#hinting-glyphs) with interpreter 35 | `ReferenceSupersamplingRasterizer` with the same samples, or [`MonochromeRasterizer`](#monochrome-rasterizer) with `Java monochrome`, with or without [drop-out control](#drop-out-control) |
| FreeType monochrome | hinted by [FreeType](https://freetype.org) | one bit per pixel |
| FreeType grayscale | hinted by FreeType | 256 levels, from the covered area instead of samples |

The main window always draws a single glyph unhinted. Lines can use the same Java hinting engine, see [Hinting lines in the viewer](#hinting-lines-in-the-viewer).

Try Verdana's `M` at 13 pixels per em. Set `Java samples` to 1 and hide both outlines to compare the stems. Then show the outlines to see which edges moved.

- Compare the **two Java images** to isolate hinting. Both use the same sampling grid unless `Java monochrome` is selected.
- Compare **Java hinted and FreeType monochrome** with interpreter 35 and `Java monochrome` to investigate rasterization. With `Drop-out control`, both should be the same for almost all glyphs below 24 pixels per em. For larger sizes, there are [rounding differences](#monochrome-rasterizer) next to the outline.
- Switch `Drop-out control` off and on to see **which pixels it adds**. Try Verdana's `M` at 6 pixels per em, whose sides and middle have gaps without it.
- Set `Java samples` to 1 and switch `Java monochrome` on and off to compare the **two rasterizers**. They differ where the center of a pixel is exactly on the outline.
- Compare **Java hinted and FreeType grayscale** with more samples to see how supersampling approximates area coverage. Curves and overlapping contours can still differ. Some fonts, including Segoe UI, also run different instructions for grayscale. Java always reports a monochrome target.

The instructions and both Java images work without native dependencies. Add `-PfreeType` to enable the FreeType images.

```powershell
.\gradlew.bat viewer -PfreeType
.\gradlew.bat viewer -PfreeType --args="'C:\My Fonts\Example.ttf'"
```

- Gradle loads [LWJGL](https://www.lwjgl.org) 3.4.3 from Maven Central or its cache. The Windows x64 binding includes FreeType 2.14.3. Gradle selects the native library for Windows, Linux or macOS on x64 or ARM64. Use `-PlwjglNatives=natives-windows-x86` to select another platform or `-PlwjglVersion=3.4.1` to select another version. The library artifact and the default build have no native dependency.
- All images have the same face, glyph ID, size, scale and position, and the origin of each one is at the corner between four pixels. They always show the default instance of a variable font, without the selected offset and without color layers. The window says when this differs from the main one.
- `Java samples` sets the rows and columns of samples per pixel for both Java images. It starts with the number in the main window, and neither affects the other afterwards.
- `Java monochrome` draws the hinted image with one bit per pixel and adds `monochrome` to its title. It is off at first. The number of samples is kept, and still applies to the unhinted image.
- `Drop-out control` starts checked and only affects `Java monochrome`. Below the image you can see the rule and the number of added pixels, such as `Drop-out control: smart, excluding stubs, +6 px`. The viewer also reports when the font disables it or when components use different rules. FreeType uses its own settings regardless of this checkbox.
- Dashed lines belong to the unhinted glyph and solid ones to the hinted glyph. `Unhinted outline` (blue) and `Hinted outline` (orange) can be shown over all images independently. The hinted one always comes from this library, also over the images of FreeType. The red lines are the origin and baseline.
- The dashed green line marks the unhinted advance. Each hinted image also has a solid green line for its own advance. The number in parentheses gives the change in pixels. FreeType can take advance widths from `hdmx`, which the Java hinting [does not use](#hinting-glyphs).
- The images are in one row, or in two if that makes them larger. Drag the divider to change the space for the instructions.
- If one image fails, the panel explains why and the other images remain available. `Java hinted` requires TrueType outlines and stops if an instruction fails. If a render exceeds the viewer's workload limit, you can still see the advance width. Outlines with more than 25,000 points are omitted from the overlays.
- The prepared font and size are kept until another one is selected. Changing the samples only renders the Java images again, and changing the interpreter only those of FreeType. All of this runs in the background.
- `FreeType interpreter` selects how FreeType executes TrueType instructions. Version 40 suppresses most horizontal movements in grayscale. Version 35 uses traditional grid fitting, as the Java hinting always does. Both modes disable automatic hinting and embedded bitmaps.
- FreeType can continue after an instruction error. The viewer also loads the glyph in strict mode on a fresh face and reports any error below the image.
- FreeType moves a glyph whose left side bearing does not match its outline, also without hinting, and so does the Java hinting. A note tells by how much. Hinting usually rounds this to whole pixels. For fonts with CFF outlines, FreeType uses their own kind of hints, and there are no instructions to show.
- `Overview` lists the limits in `maxp`, the tables and the glyph. `Glyph`, `prep` and `fpgm` list the instructions with their byte offset, opcode and pushed values, as described [below](#truetype-instructions), and `cvt` the control values. For a composite glyph, these are only its own instructions and not those of its components. Each list ends after about 5,000 lines and says so.

## TrueType instructions

`TrueTypeHints` reads the data for hinting for diagnostics: the limits in `maxp`, the control values in `cvt`, the programs `fpgm` and `prep`, and the instructions of each glyph. `FontFace` does not use it to open fonts, so this data is neither read nor validated unless a [line is hinted](#hinted-lines). Each part is read separately. Optional tables that are missing are empty, malformed ones are an error, and fonts with CFF outlines are rejected with an explanation.

- The instructions of a glyph are only its own. Glyphs without contours can have some too. A composite glyph can have no place for instructions, which is different from an empty program.
- The rest of a glyph is only read up to its instructions, so they can be available even if the outline is malformed.
- `InstructionReader` steps through a program in the order in which it is stored, and `Disassembler` lists it as text. Bits that select a variant follow the name, such as `MIRP[01101]`. The data of a push belongs to its instruction, with unsigned bytes and signed words.
- Opcodes that the specification does not define are listed as `undefined_7B` and take one byte, because a font can define them with `IDEF`. If a program ends within the data of a push, this is the last instruction, and it is marked as truncated.

### Executing instructions

`HintInterpreter` can run `fpgm`, `prep` and glyph programs independently of rendering. Only [hinted lines](#hinted-lines) use the results for drawing. The interpreter supports the following operations.

- all pushes, and the instructions that manipulate the stack
- comparisons, logic and signed 26.6 arithmetic
- reading and writing the storage area and control values, in pixels (`WCVTP`) or font units (`WCVTF`), and exceptions for certain sizes (`DELTAC1` to `DELTAC3`)
- `IF`, relative jumps, functions, and instructions that the font defines (`IDEF`)
- the graphics state, including vectors that depend on points
- all round states, `ROUND`, `NROUND`, `ODD` and `EVEN`
- `MPPEM`, `MPS`, `GETINFO`, `SCANCTRL`, `SCANTYPE` and `INSTCTRL`
- measuring points of the glyph and the twilight zone (`GC`, `MD`)
- moving them to absolute positions (`MDAP`, `MIAP`, `SCFS`), relative to other points (`MDRP`, `MIRP`, `MSIRP`, `ALIGNRP`, `IP`) or by a distance (`SHPIX`, `DELTAP1` to `DELTAP3`), and `UTP`
- moving points, contours or zones as far as a reference point has moved (`SHP`, `SHC`, `SHZ`), and interpolating all untouched points of the outline (`IUP`)
- moving a point to the intersection of two lines (`ISECT`) and aligning two points along the projection vector (`ALIGNPTS`)
- turning points on the curve into control points and vice versa (`FLIPPT`, `FLIPRGON`, `FLIPRGOFF`)

Executing `DEBUG` is an error, as in FreeType. Skipping it is allowed. A font that uses `GETVARIATION` must supply its own definition through `IDEF` for this interpreter version.

`HintFont` runs the font program once and the control value program for each requested size.

```java
HintFont font = HintFont.prepare(TrueTypeHints.open(directory)); // runs fpgm
HintState size = font.atSize(16);                                // scales cvt and runs prep
if (!size.skipsGlyphs()) {
    HintInterpreter.Result glyph = HintInterpreter.run(HintInterpreter.Kind.GLYPH, program, size);
}
```

- Keep both objects. A `HintFont` can prepare any size from 1 to 8,191 pixels per em, and a `HintState` can run any number of glyphs. Neither changes, so sizes and glyphs do not affect each other.
- `fpgm`, `prep` and `cvt` are optional. If `fpgm` fails, so does `prepare`. If `prep` fails, this only affects its size.
- `prep` can disable the programs of all glyphs with `INSTCTRL`. The caller has to check `skipsGlyphs()`. This flag applies to every glyph even when the font also requests default graphics settings. Within glyph programs the strict interpreter accepts only selector 3, which has no effect in monochrome mode.
- All arrays are only copied before the first change. The storage area is 0 before `prep`, and the stack is always empty at the start.
- `fpgm` belongs to no size. Using the size or control values there is an error.
- As in FreeType, glyphs start with the minimum distance, cut-ins, single width, delta base and shift, auto flip and scan conversion settings of `prep`, or with the defaults if it requests this with `INSTCTRL`. Vectors, reference points, zones, the loop and the round state always start with their defaults.
- `prep` can use the twilight zone, but there is no glyph yet. `fpgm` cannot access any points.
- Values have 32 bits, are signed in comparisons, and wrap on overflow. `DIV` truncates. `MUL` and the scale round to the nearest number, with ties away from zero as in FreeType. Negative distances are rounded like positive ones, so rounding down is towards zero.
- Errors include the program, byte offset and instruction. They cover stack underflow, invalid indices, zones and arguments, and running out of code while looking for a matching `ELSE` or `EIF`. There is no separate check for balanced branches. Jumps must stay within the current program or function, but can land inside the data of a push.
- Some fonts exceed their declared limits. The interpreter allows at least 64 functions and adds 50% or 128 elements to the declared stack size, whichever adds more. The storage area and the number of defined instructions have exactly the declared limits.
- A program can have up to 32 nested calls and 4,194,304 steps. Each instruction is a step, whether executed or skipped, and so are pushed values, the elements that `MINDEX` moves, the points of instructions that use `SLOOP`, and all points of the contours, zones or ranges that `IUP`, `SHC`, `SHZ`, `FLIPRGON` and `FLIPRGOFF` go through. This also stops endless loops and huge counts of `LOOPCALL`. `cvt` can have up to 65,536 values.

`HintZone` stores point coordinates as 26.6 numbers. This example starts with the points (0, 0) and (100, 40) and rounds the second point's x coordinate to the nearest pixel. `HintAssembler` is one of the test fixtures.

```java
HintProgram program = HintAssembler.program("SVTCA[1] PUSHB 1 MDAP[1]");
HintInterpreter.Result result = HintInterpreter.runGlyph(program, size, HintZone.of(0, 0, 100, 40));
result.points().current();          // 0, 0, 128, 40
result.points().original();         // 0, 0, 100, 40
byte touch = result.points().touched[1];    // HintZone.TOUCHED_X
boolean onCurve = result.points().onCurve[1]; // true
result.state().twilight.current();  // temporary points
```

- The interpreter copies the input points so callers can reuse them. A zone can have up to 65,535 points. `HintZone.of` and `HintZone.scaled` create points without contours, for which `IUP` does nothing. All of them are on the curve.
- `HintZone.scaled` accepts font units and a scale. For glyph points, `MD`, `IP` and `MDRP` measure original distances before scaling. `MIRP` and measurements involving the twilight zone use scaled positions. With `HintZone.of`, the unscaled and scaled positions are identical, as for composite glyph instructions.
- `SHP`, `SHC` and `SHZ` shift points in the zone selected by `zp2`. Variant 0 uses reference point `rp2` in the zone selected by `zp1`. Variant 1 uses `rp1` in the zone selected by `zp0`. Each instruction measures the reference point's displacement along the projection vector and shifts the target points along the freedom vector. `SHC` and `SHZ` skip the reference point itself. `SHP` can shift it again.
- `SHZ` does not touch points and never moves phantom points of the glyph. As in FreeType, its operand has to be 0 or 1, but does not select the zone. The twilight zone has a single contour with the number 0 for `SHC`, which contains all of its points.
- `IUP` works on each glyph contour independently, regardless of the zone pointers. It interpolates untouched points between the original positions of two touched points along the selected axis. Points outside that interval follow the nearer endpoint. One touched point shifts the rest of its contour by the same amount. A contour with no touched points stays in place. Phantom points do not belong to any contour.
- `ISECT` uses the current positions of the lines, the first one in the zone selected by `zp1` and the second one in that of `zp0`. The moved point is in the zone of `zp2` and can be one of the four others. Both vectors are ignored, and the point is always touched in both directions.
- `ISECT` treats nearly parallel lines as parallel when the absolute tangent of the angle is at most 1/19 (about 3 degrees). It then uses the average of the four endpoints. The same fallback applies when a line has zero length or rounding reduces both the cross product and the dot product to zero.
- `ALIGNPTS` halves the projected distance, rounding towards zero, and moves the points in opposite directions along the freedom vector. For an axis-aligned move, an odd distance leaves a gap of 1/64 of a pixel. The first point is in the zone of `zp1` and the second one in that of `zp0`.
- `FLIPPT`, `FLIPRGON` and `FLIPRGOFF` always change the glyph, regardless of the zone pointers, and neither move nor touch points. `FLIPPT` changes a point once for each time it is listed. The ranges include both ends, and are empty if the first point is after the last one.
- Points move along the freedom vector to reach the requested distance along the projection vector. If the absolute value of the cosine of the angle between these vectors is below 1/16, the displacement is zero. `SHP` and `SHC` still set touch flags for each nonzero component of the freedom vector. `SHPIX` ignores the projection vector.
- `prep` starts with all points of the twilight zone at the origin. Every glyph starts with the zone after `prep`, and its changes are only visible in its result. In FreeType, they remain for the next glyph.
- `MDRP` moves a point relative to the reference point `rp0` using their original distance along the dual projection vector. `MIRP` takes the distance from the control value table. With auto flip enabled, the interpreter gives it the sign of the original distance.
- Both instructions support all 32 variants. They can substitute the font's preferred stem width for nearby distances, round the distance, enforce a minimum distance and make the moved point the next reference.
- As in FreeType, `MIRP` treats control value index -1 as zero. It applies the control value cut-in only when rounding is enabled and both points are in the same zone. If the control value differs from the original distance by more than the cut-in, the interpreter rounds the original distance instead.
- `MIAP`, `MSIRP` and `MIRP` create points in the twilight zone, whose original positions are not rounded. `SCFS` also changes the original position there.
- The interpreter adds four points to the declared twilight zone size. As in FreeType, it caps the result at the larger of 30 and twice the sum of the glyph point count and the control value count.
- A point that does not exist is an error, as in the strict mode of FreeType. The only exception is `rp2` in `IP`, because some fonts depend on it.

[`HintedFace`](#hinting-glyphs) reads the points of a glyph and its components from the font. Other callers supply the contour ends, the types of the points and four phantom points to `HintZone.glyph`. This example defines a curved shape at the origin with an advance width of 600 font units.

```java
int[] contourEnds = { 2 };                  // last point of each contour
boolean[] onCurve = { true, true, false };  // The last one is a control point.
HintZone points = HintZone.glyph(size.scale, contourEnds, onCurve,
        0, 0, 500, 0, 250, 700,     // outline in font units
        0, 0, 600, 0,               // phantom points for the origin and the advance width
        0, 800, 0, -200);           // and for the top and bottom
HintInterpreter.Result result = HintInterpreter.runGlyph(program, size, points);
int advance = result.points().currentX[4] - result.points().currentX[3];
```

- The four phantom points are always the last ones and do not belong to any contour. Without a contour, they are the only points. The first one has the x coordinate `xMin - leftSideBearing`, and the second one adds the advance width.
- As in FreeType, the current positions of the phantom points are rounded to whole pixels before the program, horizontally for the first two and vertically for the others. The original ones are not. So callers pass unrounded coordinates.
- `onCurve` has one flag for each point of the outline, without the phantom points. Without this argument, all points are on the curve. The flags after the program are in `result.points().onCurve`. An outline has to be drawn with these, because the program can change them. Those of phantom points have no meaning.
- The program of a composite glyph starts after its components are scaled, hinted and placed. Pass `Fixed.ONE` as the scale, 26.6 coordinates, and the contours of all components with consecutive point numbers. The flags are those after the programs of the components. No point is touched at the start.
- `HintZone.glyph` throws `IllegalArgumentException` for empty or unordered contours, a mismatch between contour ends, flags and outline points, or more than 65,531 outline points.
- For a composite glyph that is a component of another one and does not come first, `SHZ` in FreeType 2.14.3 moves too many points, because it does not subtract the number of the first point. This library stops at the last contour.

The interpreter targets FreeType version 35 behavior for monochrome glyphs with square pixels, no transformation and default variation coordinates.

- `GETINFO` returns version 35 if asked for it. All other bits are 0, including the one for variable fonts.
- `MPS` returns the pixels per em like `MPPEM`, not the size in points that the specification describes.
- `GETVARIATION` does what the font defines with `IDEF`, which the specification requires for this case. Otherwise, it is an error. An `IDEF` for any other opcode of the specification has no effect.
- Without `fpgm` and `prep`, FreeType 2.14.3 runs glyphs with 0 for the cut-in, minimum distance and similar values. This library uses the defaults of the specification.
- Distance types (the two lowest bits of `ROUND`, `NROUND`, `MDRP` and `MIRP`) have no compensation. `SCANCTRL` ignores all conditions about rotated or stretched glyphs. The obsolete `SANGW` and `AA` only remove their operand.

The optional `freeTypeTest` suite compares calculations, the graphics state and its transition from `prep` to glyphs with FreeType at several sizes. A generated font uses the result as the height of a rectangle, so the test can recover it from the rendered pixels.

For geometry instructions, the suite compares coordinates, touch flags and on-curve flags directly. It runs selected and randomized programs on simple and composite glyphs with multiple contours and quadratic curves. Extra programs copy phantom and twilight point coordinates into the outline so the tests can read them through FreeType. The overflow comparison is skipped on platforms with 64-bit C `long`, where FreeType can retain values that wrap at 32 bits in Java.

This software is based in part on the work of the [FreeType Team](https://freetype.org/). `HintVector.normalize` adapts the normalization part of FreeType 2.14.3's `FT_Vector_NormLen` to Java, returning 2.14 coordinates and omitting the length calculation. `HintVector.length` adapts `FT_Vector_Length` without the calculation of the angle. The [FreeType Project License](src/main/resources/META-INF/freetype/FTL.TXT) is included in the JAR.

### Hinting glyphs

`HintedFace` connects the parser with the interpreter. It reads the points and instructions of a glyph and its components, adds the phantom points, runs the programs and returns an outline in pixels. Like all other classes for hinting, it is internal. `FontFace` and single glyphs still use the original outlines. [Hinted lines](#hinted-lines) and the [hinting window](#hinting-in-the-viewer) of the viewer draw the result, with samples or with the [monochrome rasterizer](#monochrome-rasterizer).

```java
HintedFace face = HintedFace.read(new FontFile(reader).directory(0)); // runs fpgm
HintedSize size = face.atSize(16);                                    // runs prep
HintedGlyph glyph = size.glyph(glyphId);                              // runs the program of the glyph
int advance = glyph.advanceWidth();                                   // in units of 1/64 of a pixel
glyph.traceTo(sink);                                                  // in pixels
```

- Keep the face and the size to hint more glyphs. Neither changes, so the order of sizes and glyphs does not matter, and several threads can use both. Nothing is cached, except by the `HintCache` for [lines](#hinted-lines).
- `dropOutControl(contour)` is what the font has selected with `SCANCTRL` and `SCANTYPE`, see [Drop-out control](#drop-out-control).
- `x(point)`, `y(point)` and `advanceWidth()` are 26.6 numbers of pixels as integers. `traceTo` and `bounds()` use pixels as `double`. Both are relative to the hinted origin, with y pointing up.
- `onCurve(point)` and the paths use the flags after the program. Points implied between two control points are only added to the paths, without rounding them to 1/64 of a pixel.
- The outline is moved horizontally so that the first phantom point is the origin. The advance width is the distance to the second one, rounded to whole pixels as in FreeType, and can be negative.
- The phantom points use the declared bounds of the glyph and its metrics in `hmtx`. For the vertical ones, the metrics come from `vhea` and `vmtx`. If either table is missing or empty, the typographic ascender and descender in `OS/2` are used instead, or those in `hhea` if `OS/2` has none.
- A simple glyph without instructions is only scaled, but its phantom points are still rounded. This can move the outline by less than a pixel.
- If `prep` disables the programs of glyphs with `INSTCTRL`, no point is rounded, and only the advance width is a whole number of pixels.
- A glyph without contours, such as a space, has an empty outline and an advance width. As in FreeType, its instructions are not run and its declared bounds do not count.

A composite glyph is assembled in the same order as in FreeType. Every step rounds its result, so another order would give other coordinates.

1. Each component is scaled and runs its own program, starting with the innermost ones.
2. The matrix of the component applies to its hinted points.
3. The component is moved by its offset, which is scaled and then rounded to whole pixels if the font sets ROUND_XY_TO_GRID. Or it is attached by the hinted positions of two points.
4. The program of the composite glyph runs. The hinted components are its original outline, all points are untouched again, and the phantom points follow the last one.

- The phantom points are those of the composite glyph itself, or those of the last component with USE_MY_METRICS after its program. The matrix and offset of this component do not apply to them.
- If a composite glyph has no instructions or an empty program, its own phantom points are not rounded. The outline can then be moved by a fraction of a pixel.
- The programs of a composite glyph and its components see each other's changes to the storage area, the control values and the twilight zone, in the order in which they run. The graphics state always starts as `prep` has left it. The next glyph sees none of this.
- Only the flag of the last component enables the instructions of a composite glyph. If only another one declares them, they are not run.
- For SCALED_COMPONENT_OFFSET, each coordinate of the offset is multiplied by the length of a row of the matrix, so it is neither mirrored nor rotated. This also applies if the font sets UNSCALED_COMPONENT_OFFSET as well. Unhinted outlines multiply it by the matrix, and do not scale it if both flags are set.
- If `prep` disables the programs of glyphs, offsets are not rounded either.

Some fonts and glyphs cannot be hinted. `HintedFace` has no fallback to unhinted outlines, so that the caller notices. [Hinted lines](#hinted-lines) have one, and report the reason.

- `HintedFace.read` throws `FontFormatException` for CFF outlines, missing or malformed required tables, malformed vertical metrics, and if `fpgm` fails. FreeType accepts metrics tables that are too short. `FontFace` can still open many of these fonts.
- `atSize` throws the same exception if `prep` fails at this size.
- `glyph` throws it with the ID of the glyph or component that is malformed or whose program fails. This does not affect glyphs that do not use it.
- A glyph can have at most 65,531 points, 65,535 components in total and 64 levels of nesting. Cycles are errors. All programs of a composite glyph and its components share a limit of 2<sup>22</sup> steps, including the bytes of the programs and the number of elements copied for changes to storage, control values and the twilight zone.
- `SHZ` stops at the last contour point of the current glyph. In a nested composite following another component, FreeType can include phantom points in this shift.
- Components can only be attached by points of contours, not by phantom points. A component without points is not attached at all, so its point numbers do not matter, unless it is the first one.
- Conflicting scale flags of a component and instructions that go beyond the end of the glyph are always errors. FreeType tolerates some of these.
- Variable fonts always have their default coordinates. `cvar` and other variations are not used.
- Advance widths in `hdmx` are not used. FreeType prefers them for proportional fonts unless `FT_LOAD_COMPUTE_METRICS` is set, so its advance width can differ without this flag.

The optional `freeTypeTest` suite compares all points, flags, contours and advance widths with FreeType, without any tolerance. It uses generated fonts with each source of vertical metrics, whose programs also move phantom points, change flags or copy phantom points into the outline. Other generated fonts have nested composite glyphs with all kinds of matrices, offsets, attachments and metrics, whose programs pass numbers on to each other. Fonts in a directory are compared as well if it is set.

```powershell
.\gradlew.bat freeTypeTest --tests "*HintedFace*" "-PcomparisonFonts=C:/Windows/Fonts"
```

This samples up to 300 glyphs per face at six sizes from 9 to 50 pixels per em. This includes composite glyphs. The test reports how many cases it compared, why it skipped any faces and the first error for each face where both implementations rejected a glyph.

### Monochrome rasterizer

`MonochromeRasterizer` renders a [hinted glyph](#hinting-glyphs) with one bit per pixel. It is internal. The [hinting window](#hinting-in-the-viewer) uses it, and so do [hinted lines](#hinted-lines) with a `HintedMonochromeRasterizer`.

```java
CoverageMask plain = MonochromeRasterizer.rasterize(glyph); // only 0 and 255
CoverageMask mask = MonochromeRasterizer.rasterizeWithDropOutControl(glyph); // also keeps thin strokes
```

The following applies to both. The [next section](#drop-out-control) describes what the second one adds.

- A pixel is filled if its center is inside the shape or exactly on the outline. The non-zero winding rule applies to all contours together, whatever their direction.
- The outline counts everywhere: on all sides of a shape, at the borders of holes, between overlapping contours, and for contours without area. Contours of a single point draw nothing. In contrast, one sample per pixel of the [reference rasterizer](#reference-rasterizer) leaves out centers on the right and bottom.
- Lines use integer arithmetic. For quadratic curves, a floating-point estimate locates the crossing. If it falls within a millionth of a pixel of a center, an exact integer comparison decides which side the center is on. Reversing a contour or changing its first point leaves the pixels unchanged.
- The origin is always at the corner between four pixels. Without drop-out control, the mask has the same size and offsets as that of the reference rasterizer.
- Cubic curves are not supported, because TrueType instructions only exist for quadratic ones.
- Masks larger than 8192 pixels on either side are rejected before allocation. While tracing the outline, the rasterizer also limits non-horizontal edges to 2<sup>24</sup> row crossings in total. With drop-out control, the same limit applies to crossings of columns.

To see the difference in the hinting window, try Verdana’s `M` at 13 pixels per em with one sample per pixel and FreeType interpreter 35. Turn on **Java monochrome**. The flat tip in the middle of the letter now covers the pixel centered at (5.5, 1.5) relative to the baseline origin.

FreeType can still fill other pixels next to the outline, even without drop-out control.

- It rounds intersections to 1/64 of a pixel, or to 1/4096 below 24 pixels per em, and replaces curves by short lines. Centers that are only close to the outline can then count as being on it, or change sides. This library does not imitate the rounding.
- If a contour starts at a step that goes through the center of a row or column, FreeType drops one of the two intersections there. The corner is missing if it is at the center of a pixel. The result depends on the starting point.

The rule was derived from `ftraster.c` of FreeType 2.14.3, but the implementation is independent and contains none of its code. The optional `freeTypeTest` suite gives the same outlines to both and compares every pixel relative to the origin. Glyphs with only horizontal and vertical edges have to be identical, except for the corners described above. For any others, the distance from each different pixel to the outline is checked. The limit is 0.02 pixels with the high precision and 0.25 with the low one.

```powershell
.\gradlew.bat freeTypeTest --tests "*MonochromeComparison*" "-PcomparisonFonts=C:/Windows/Fonts"
```

This samples up to 300 glyphs per face at 9, 12, 13, 16, 27 and 50 pixels per em. The output in the test report has separate numbers for both precisions, one sample per pixel, and the pixels that drop-out control of FreeType adds with the settings of the font. For sizes from 24 pixels per em, it repeats the comparison with FreeType set to the high precision. On one Windows 11 installation with 169 faces, the results without drop-out control were:

| FreeType | Glyphs | Different glyphs | Different pixels | Greatest distance | Different with one sample per pixel |
| --- | --- | --- | --- | --- | --- |
| Below 24 pixels per em | 184,640 | 1,112 | 1,125 of 5.5 million | 0.013 pixels | 34,000 pixels |
| From 24 pixels per em | 92,320 | 56,829 | 144,469 of 26.0 million | 0.133 pixels | 188,790 pixels |
| The same with high precision | 92,320 | 2,053 | 2,119 of 25.9 million | 0.004 pixels | 46,436 pixels |

### Drop-out control

A thin stroke can pass between adjacent pixel centers and leave gaps in the bitmap. `rasterizeWithDropOutControl` checks every row and column for these gaps. When both pixels are empty, the font's `SCANTYPE` rule determines whether to fill one and which one to choose. This step never removes a pixel.

| `SCANTYPE` | Pixel | Stubs |
| --- | --- | --- |
| 0 | Simple (on the left or below) | included |
| 1 | Simple | excluded |
| 4 | Smart (closer to the middle of the stroke) | included |
| 5 | Smart | excluded |
| any other | none, drop-out control is off | |

- If the pixel next to the chosen one is already filled, nothing is added. All rows come before the columns, so a pixel for a row can also be enough for a column.
- With smart rules, the midpoint of the stroke must be at least 1/128 of a pixel past the boundary for the right or upper pixel to win.
- No pixel is added outside of the outermost points, including control points. The other one of the two is used instead. A glyph that is so thin that there is no center between these points gets the pixels at its middle, even if it is only a line. So the mask can extend by one pixel on each side compared to the one without drop-out control.
- A stub is the last row or column at the end of a stroke, where both of its sides meet. If stubs are excluded, it is still filled if the stroke extends half a pixel beyond the centers and is at least half a pixel wide there.
- Whether a stroke misses all centers is decided without rounding, as described above. Only the choice between the two pixels and the width of a stub use floating-point numbers.

The settings come from the programs of the font, for each size and glyph.

- `SCANCTRL` turns drop-out control on or off, often only up to a certain size. `SCANTYPE` alone does not turn it on, and it is off unless the font asks for it.
- Each glyph starts with the settings of `prep`, and its program can change them. If `prep` reverts to the default settings with `INSTCTRL`, drop-out control is off for glyphs that do not turn it on. If it disables the programs of glyphs, which many fonts do at small sizes, its settings still apply.
- Components keep their own settings unless the composite program explicitly sets a scan mode. That mode applies to all components, even if it matches `prep`. A conditional `SCANCTRL` whose condition is false leaves the components alone.

The [OpenType scan conversion rules](https://learn.microsoft.com/en-us/typography/opentype/spec/tt_instructions#scantype) describe the four modes. This implementation follows FreeType 2.14.3 for details such as the width test for stubs. There are some deliberate differences.

- FreeType can apply `SCANTYPE` to glyphs with instructions even when `SCANCTRL` turns drop-out control off. This library honors the disable instruction. In the sample below, the two renderers chose different modes for fewer than 300 of 46,160 glyphs at each size up to 16 pixels per em, and for 3,319 at 50. Many of those glyphs produced identical bitmaps.
- FreeType has not drawn horizontal edges through the centers of a row yet when it looks for drop-outs in this row. It can then add a pixel next to a stroke that already covers the place. This library does not.
- FreeType can classify a stroke end differently if the contour starts there. This implementation joins both parts of a stroke across the starting point. Ambiguous intersections can still affect how edges pair up, and reversing the contour can change which edge determines the length of a stub.
- The first component of a composite glyph gets a combination of its own type and that of the composite glyph in FreeType, while contours without a program can inherit the settings of others.

The optional `freeTypeTest` suite compares generated outlines and installed fonts with FreeType's monochrome renderer using interpreter 35. It renders each installed glyph in Java three times, first without drop-out control, then with the font's settings, and finally with the settings FreeType actually used. The last comparison isolates rasterization differences from differences in mode selection.

```powershell
.\gradlew.bat freeTypeTest --tests "*DropOutComparison*" "-PcomparisonFonts=C:/Windows/Fonts"
```

This samples the same glyphs as above, also at 6 and 8 pixels per em. The first three columns after the size count pixels that differ from FreeType across 46,160 glyphs from 169 faces at each size. The last two compare only the pixels added by drop-out control when both renderers use FreeType's settings. A difference can be an extra pixel in either image.

| Pixels per em | Drop-out off | Font settings | FreeType settings | Added by FreeType | Differences in added pixels |
| --- | --- | --- | --- | --- | --- |
| 6 | 132,616 | 843 | 840 | 132,464 | 852 |
| 8 | 157,310 | 794 | 779 | 157,131 | 754 |
| 9 | 122,215 | 696 | 686 | 122,052 | 633 |
| 12 | 125,031 | 594 | 579 | 124,808 | 492 |
| 13 | 124,474 | 612 | 584 | 124,239 | 507 |
| 16 | 121,835 | 805 | 780 | 121,411 | 498 |
| 27 | 91,519 | 45,934 | 45,897 | 45,846 | 5,302 |
| 50 | 109,220 | 97,413 | 97,350 | 12,002 | 1,782 |

From 24 pixels per em, most differences come from the coarse rounding of FreeType, which also decides whether a stroke meets a center. If FreeType is set to its high precision, only 155 of 48,247 added pixels are different at 27 pixels per em, and 35 of 12,753 at 50. The test requires at most 1% with high precision and below 24 pixels per em, and 20% with the low one.

### Counting instructions

`hintCensus` counts the instructions in font files. It needs neither the viewer window nor FreeType.

```powershell
.\gradlew.bat hintCensus --args="--installed"
.\gradlew.bat hintCensus --args="'C:\My Fonts' 'C:\Other\Example.ttc'"
```

- Directories are searched for `.ttf`, `.ttc`, `.otf` and `.otc` files, including subdirectories. `--installed` adds the Windows font directories. Files given directly can have any extension. A file counts once, even if it is given twice.
- The table has a row for each opcode with separate counts for `fpgm`, `prep` and glyphs, and the number of faces that use it. The totals above it only include programs with at least one byte. Pushed values are counted, but never as opcodes.
- The count is static. It does not tell how often an instruction runs, or whether it can be reached. Glyphs whose instructions precede a malformed part of their outline are included.
- Every face of a collection counts, also if it shares its tables with another one. `shared in collections` is the number of programs whose bytes had already been counted for an earlier face.
- Malformed glyphs and tables, and unreadable faces and files are listed at the end, up to 200 of them, and do not stop the count. The command only fails if no face can be read at all.

## Running tests

Use the Gradle wrapper with JDK 25. On Windows, run the following commands from the project root.

```powershell
.\gradlew.bat test
.\gradlew.bat viewerTest
.\gradlew.bat comparisonTest
```

The default `check` and `build` tasks run the regular and viewer tests. `.\gradlew.bat freeTypeTest` checks the optional FreeType renderer of the [viewer](#hinting-in-the-viewer) and compares [hinted glyphs](#hinting-glyphs), [monochrome images](#monochrome-rasterizer) and the images of the hinting window with FreeType. It uses generated fonts and needs the native library. To run all suites in one invocation, use `.\gradlew.bat check comparisonTest freeTypeTest`. Each suite writes its own report under `build/reports/tests/<task>/index.html`.

### Comparison with HarfBuzz

`comparisonTest` compares glyph IDs, text positions, advances, placement, kerning, attached marks and the supported substitutions with the `hb-shape` tool of [HarfBuzz](https://github.com/harfbuzz/harfbuzz), without any tolerance. Nothing else uses or downloads it.

- On 64-bit Windows, Gradle downloads the official build of version 15.2.0 (about 15 MB unpacked) into its cache, and checks its SHA-256 before extracting `hb-shape.exe` and its libraries to `build/harfbuzz`. To update it, change the version and checksum together in `build.gradle.kts`.
- With `--offline`, only a cached archive is used. Without one, and on platforms that have no pinned build, Gradle prints a warning and skips these tests, while the rest of the suite still runs. A failed download or a wrong checksum is an error.
- To use another `hb-shape`, for example on Linux, add `-PhbShape=/usr/bin/hb-shape`. Nothing is downloaded then. Other versions can behave differently.
- The tests use generated fonts with random but reproducible `GPOS` and `GSUB` lookups, glyph classes and `kern` tables, and some common Windows fonts if they are installed. The features have substitutions, positions or both, next to kerning from either table. All 144 combinations of [`Substitutions`](#substitutions) are used for the generated fonts, and 14 of them for installed fonts such as Candara, Calibri and Palatino Linotype. To compare all `.ttf` and `.ttc` files of a directory instead, add `"-PcomparisonFonts=C:/Windows/Fonts"`.
- A failure lists the differing glyphs with the subtables that adjusted them, and the command to repeat it. Generated fonts are kept in the temporary directory that is part of the command.

HarfBuzz is a complete shaper, so all of its default features except for `kern`, and `rlig` and the selected features for lines with substitutions, are turned off. The features `mark` and `mkmk` only stay on in the tests of [combining marks](#combining-marks), the latter only for stacked ones. The other texts have no combining characters, and none have characters that need shaping. Substitutions of installed fonts are not compared if these features use unsupported lookups, directly or in a context. In generated fonts, nested ligatures stay within the input of their context, and contexts that skip glyphs contain no other contexts that expand any, because HarfBuzz handles these cases differently, as described for `GsubSubstitution`. In the same way, lines of installed fonts are left out if a selected feature uses unsupported lookups in `GPOS`. The digits of Palatino Linotype with small capitals have a test of their own, with and without kerning.

HarfBuzz can only turn kerning on or off, which corresponds to `AUTO` and `NONE`. The other modes are compared where they have the same result. It also applies required features without any selected ones, and a required `kern` feature with kerning turned off, unlike the library. The tests leave out these cases. The remaining known differences are not ignored, but calculated from the font:

- The library takes the metrics of a composite glyph from the component marked with USE_MY_METRICS, while HarfBuzz uses the entry in `hmtx`.
- HarfBuzz sets the advance of glyphs that `GDEF` classifies as marks to zero. The library only does this if marks are attached.
- HarfBuzz splits legacy kerning between both glyphs of a pair and shifts the right one to make up for it. For these lines, the origins of the glyphs and the end of the line are compared instead of the single values. Legacy subtables with the override flag are not compared.
- With legacy kerning, a mark between two kerned glyphs that is not attached gets a different position, because HarfBuzz moves the right glyph instead of the pen.

Attached marks have tests of their own, with generated fonts and with installed ones.

- HarfBuzz composes characters if the font has the result, and sorts marks. The library does neither. The texts for installed fonts therefore only have letters and marks that Unicode cannot compose or sort differently, such as "x" with an acute accent.
- To also compare the anchors of common letters such as "e", the tests use temporary copies of the installed fonts. In these, private-use characters stand for the glyphs of the letters and marks, so HarfBuzz does not compose them.
- [Stacked marks](#stacked-marks) are compared with chains of up to five marks in installed fonts, and with longer ones in generated fonts. The same fonts are also compared with attachments to base glyphs only. HarfBuzz uses all lookups in `mark` for this, so fonts that have attachments between marks there are left out.
- [Marks in ligatures](#marks-in-ligatures) are compared in 400 generated fonts, together with nested and expanded ligatures, stacked marks and both kinds of kerning, and in Sans Serif Collection and Cambria. Another test makes sure that each of these cases occurs in at least 20 fonts.
- One test compares accents with their letters in Segoe UI as the [fallback](#marks-and-fallback-fonts) of Segoe Print Bold.
- Other tests ensure that the comparison detects wrong marks, for every pair of modes, and marks on a wrong component.

The tests leave out the following cases, where HarfBuzz is known to behave differently.

- HarfBuzz looks for the base glyph once per mark and lookup, and the library for each subtable. This only matters if a character was expanded and different subtables list different parts of it as base glyphs or ligatures.
- If a ligature is a part of another one, HarfBuzz only counts its components if `GDEF` classifies its glyph as a ligature. Otherwise, it counts as one, so marks after it belong to an earlier component than in the library.
- HarfBuzz has 3 bits for the number of a ligature and 4 bits for that of a component. With more than seven ligatures in a line, it can take a mark for one of a different ligature, and with more than 15 components, for one of a different component. The library has no such limits.
- HarfBuzz numbers the parts of an expanded character from the start again if one of them is expanded further. It does not number glyphs that a ligature skipped before they were expanded, and no longer sees the parts as one character after a ligature combined only some of them. It also does not treat the result as a ligature if a letter was only combined with marks. The choice of the part that a mark belongs to can therefore differ.
- HarfBuzz ignores invisible format characters, such as the zero-width joiner and U+034F, when it looks for the base glyph or an earlier mark.
- Without glyph classes in `GDEF`, HarfBuzz derives marks from their Unicode category.
- HarfBuzz uses single and pair adjustments in `mark` and `mkmk` even if these features do not attach any marks.
- For fonts without a `mark` feature, HarfBuzz can place marks by their bounds. The library leaves them as they are.
- With legacy kerning, HarfBuzz also looks up pairs of a mark and the next letter. The library skips all marks.

### Comparison with fontTools

The parsers of `CFF` and `CFF2` tables and the interpreters of their charstrings are compared with [fontTools](https://github.com/fonttools/fonttools) if you have a checkout of it and `python` is on the path. Nothing is downloaded or installed, and without the property these tests are skipped.

```powershell
.\gradlew.bat comparisonTest --tests "*Cff*" "-PfontTools=../fontTools"
```

`CffComparisonTest` compares every charstring and subroutine, the assignment of font dictionaries, widths and matrices, without any tolerance except for rounding in combined matrices. `CffOutlineComparisonTest` compares the width and all lines, curves and coordinates of every glyph, and the bounds of its cubic outline with those of `BoundsPen`. It does so twice, in the units of the charstring and in font units, for which fontTools applies the matrices with its `TransformPen`.

- Both use generated tables, including CID-keyed ones, the installed fonts with a `CFF` table, or those in the directory of `comparisonFonts`, and the test fonts in the checkout.
- The outlines of real fonts have to be identical. A tolerance of 10<sup>-9</sup> units applies to generated ones, which contain rounded quotients. The same tolerance applies to all bounds, since both sides round the turning points of curves differently. In font units, it is 10<sup>-6</sup>, because the matrices are multiplied in another order.
- The generated charstrings use all operators for paths, hints and subroutines and all encodings of numbers. Random parts of them are moved to up to 10 levels of nested local and global subroutines, with every possible bias. Most tables have random matrices that scale, skew, rotate, mirror or move the glyphs. Of the operators for calculations, fontTools only supports `div`, so only the regular tests cover the others.
- Accented characters made of two other glyphs have to be rejected. The number of these is part of the output.

`Cff2ComparisonTest` does the same for `CFF2`. It compares charstrings, subroutines, the assignment of font dictionaries, all of their values for hints after blending, the lists of variation regions and their effect on the default instance, and finally the outlines, whose coordinates have to be identical. For complete fonts, it also compares the outlines of the face in font units, with a tolerance of 10<sup>-6</sup>.

- The generated tables are variable, with up to three axes. Some regions apply to the default instance. Values in charstrings and dictionaries are blended in groups of random size, and glyphs select lists of regions by themselves or through their font dictionary. All formats of `FDSelect` occur.
- fontTools leaves out all deltas unless it gets a position, so the script always passes the default one.
- The tests use fonts from the fontTools checkout and either installed fonts or those in `comparisonFonts`. The script also compiles CFF2 tables from XML fixtures in the fontTools test suite.
- The width that some of these dumps contain by mistake has to be rejected, and so do fonts with fewer charstrings than glyphs.

`Cff2InstanceComparisonTest` compares the scalars of all regions, the values for hints and the outlines at other positions of the design space.

- It uses the same sources. Generated tables and dumps get random coordinates, half of them where a region has a partial effect if possible. Fonts with axes get the ends of each axis, all named instances and random settings, and go through `FontFace.instance`, so their outlines are compared in font units as well.
- At each position, up to 1,000 glyphs are compared, which are selected at random in larger fonts. The output has the number of outlines that differ from the default instance.
- fontTools receives the normalized coordinates from the library, because `VariationComparisonTest` compares the normalization itself. The scalars have to be identical. A tolerance of 10<sup>-9</sup> units applies to outlines and values, since both sides add up fractional numbers in a different order, and 10<sup>-6</sup> in font units.

`HvarComparisonTest` compares the [variations of horizontal metrics](#horizontal-metrics) for advance widths and both side bearings, and the resulting metrics of the instances. All values have to be identical, even before rounding.

```powershell
.\gradlew.bat comparisonTest --tests "*Hvar*" "-PfontTools=../fontTools" "-PcomparisonFonts=C:/My Fonts"
```

- Generated fonts have up to three axes, all sizes of deltas and map entries, both formats of maps, maps that are too short, missing maps, and glyphs without a delta set. Installed fonts, or those in `comparisonFonts`, are compared at the ends of each axis, at all named instances and at random settings. The script also compiles the tables from XML dumps in the fontTools test suite, some of which have data for side bearings.
- For TrueType fonts, only the table is compared, because their instances also derive metrics from `gvar`. `GvarMetricsComparisonTest` compares the resulting metrics.
- fontTools receives the normalized coordinates from the library and does not round metrics. The script rounds them with exact fractions, as described above.

`GvarComparisonTest` compares the decoded [variations of TrueType outlines](#variations-of-truetype-outlines) with fontTools. It checks the header counts and offset format, the start, peak and end of every region, the number of points including phantom points, the point numbers and values of all explicit deltas, and the [inferred deltas](#inferred-deltas) of all other points. Everything has to be identical.

```powershell
.\gradlew.bat comparisonTest --tests "*Gvar*" "-PfontTools=../fontTools" "-PcomparisonFonts=C:/My Fonts"
```

- The script loads the Python source of `iup_delta` directly from the fontTools checkout, even if a compiled extension is present. Passing exact fractions keeps the reference calculation exact until conversion to `double`.
- Generated fonts have simple, composite and empty glyphs. Simple glyphs have one or more contours, many equal coordinates and off-curve points. Composite glyphs can be nested, with all kinds of matrices and offsets, and with components that are attached to points. The tests cover up to three axes, both sizes of offsets, shared and embedded peaks, and shared, private and complete lists of points. Point numbers and deltas are packed in random runs of all types. Some tables have fewer glyphs than the font.
- The real ones are the installed fonts or those in `comparisonFonts`, and the fonts in the fontTools checkout. Up to 5,000 glyphs of each face are compared, which are selected at regular intervals in larger fonts. The script also compiles the tables from XML dumps in the fontTools test suite.
- The output has the number of inferred deltas that are not 0 or have a fraction, and the number of glyphs that were skipped because their outline is not supported, such as experimental cubic curves in `glyf`.
- If a point number occurs several times, fontTools only keeps the last deltas. It also ignores points that do not exist and reads 32-bit deltas. Generated fonts contain none of this, and only the regular tests cover it.

`GvarInstanceComparisonTest` compares the outlines of [simple](#outlines-of-simple-glyphs) and [composite](#outlines-of-composite-glyphs) glyphs at thousands of positions. The command above includes it. It checks the scalar of every variation, contours, on-curve and overlap flags, the glyph that provides the metrics, and all coordinates in font units.

- The reference is the glyph that the glyph set of fontTools calculates for drawing. The script takes it before fontTools moves it to its left side bearing, and neither side rounds. It also replaces all metrics with 0, so phantom points and side bearings cannot hide or cause a difference.
- The glyph set cannot draw components that are attached to points, and it never scales offsets. The script therefore passes the varied glyphs to `Glyph.getCoordinates`, which fontTools normally uses for the default instance and which supports both.
- fontTools has no function for the overlap flag of a whole outline or for the glyph that provides the metrics. The script derives both from the flags that fontTools reads, so this is not an independent check of the rules.
- Neither side supports components that are attached to phantom points, and fontTools does not accept those that request scaled and unscaled offsets at the same time. Generated fonts contain none of this.
- Coordinates may differ by up to 10<sup>-9</sup> units, because fontTools infers deltas with a rounded slope, adds them up in another order, and moves components before it scales their offsets. The output has the largest difference. Everything else has to be identical, and so do all coordinates of simple glyphs at the default position. For composite glyphs, those have to be identical to the outline of the face.
- The output has the number of nested glyphs, varied and scaled offsets, attached components and ignored deltas. The real fonts tested so far have none of the last three, so these depend on the generated ones.
- The positions of each face are the default one, both ends of each axis, the combinations of all ends (64 random ones for more than six axes), all named instances, and random normalized coordinates with a fixed seed. There are 10 random positions for each generated font, 40 for each XML dump and 150 for each real face, with up to 5, 20 and 25 random glyphs at each position.
- The fonts are the same as for `GvarComparisonTest`. The generated regions include values that are out of order or on both sides of 0. Outlines that are not supported are left out.
- fontTools receives normalized coordinates from the library. It gets no position at all for the default one, because it would apply regions without any peak otherwise.
- Bounds, rendering, peaks beyond -1 and 1, repeated point numbers, malformed data, cycles and limits are only covered by the regular tests.

`GvarMetricsComparisonTest` compares the [metrics of TrueType glyphs](#metrics-of-truetype-glyphs) with fontTools and HarfBuzz. The tests with HarfBuzz do not need fontTools, and the other way round.

```powershell
.\gradlew.bat comparisonTest --tests "*GvarMetrics*" "-PfontTools=../fontTools" "-PcomparisonFonts=C:/My Fonts"
```

- Every font is compared with its `HVAR` table and without it. The generated fonts are those of `GvarComparisonTest` with random metrics, declared bounds, and `HVAR` tables that contradict the outlines. The real ones are the variable TrueType fonts among the usual sources. None of those tested so far has data for left side bearings in `HVAR` or moves an origin, so these cases depend on the generated ones.
- Both references read copies with nothing but outlines and metrics, a character for each glyph, and axes from -1 to 1.
- For fontTools, both metrics may differ by 10<sup>-9</sup> units before rounding, and have to be identical afterward. The output has the largest difference.
- The glyph set of fontTools calculates the phantom points. It rounds the smallest coordinate before it subtracts the origin, so its bearing can differ by a unit, and it measures composite glyphs with the components of the default instance. The script therefore measures the varied outline itself. For simple glyphs, the test makes sure that rounding twice explains the bearing of the glyph set. The glyph set also ignores USE_MY_METRICS, so the script selects the component.
- `FontFace.instance` has to provide the same metrics, and outlines that only differ by the [moved origin](#moved-origins).
- HarfBuzz follows USE_MY_METRICS on its own if it derives the advance width from `gvar`, which makes this an independent check. It uses the entries of the composite glyph itself in `hmtx` and `HVAR`, so the test uses the same ones for comparison. The library uses those of the component, as [above](#comparison-with-harfbuzz).
- HarfBuzz does not output left side bearings. The test compares the distance from the origin to the left edge of the whole outline instead, which HarfBuzz rounds down. This also checks that the outlines of an instance follow moved origins. This is the bearing, unless the origin belongs to a component. Outlines without an area have no bounds in HarfBuzz and are left out.
- HarfBuzz calculates in single precision. It may only differ where this decides a tie, and the output has the number of these cases.
- If the start, peak and end of an axis are out of order, the specification ignores this axis. HarfBuzz ignores the whole region instead if the coordinate of the axis is 0. Generated fonts, which have such regions, are therefore compared with HarfBuzz only at the default position and where no coordinate is 0. fontTools covers the others.
- If `gvar` has fewer glyphs than the font, which the specification does not allow, HarfBuzz reads unrelated data for the others. The copies have a complete table, while the library reads the original one.
- Malformed data, limits, and glyphs with a header but without contours are only covered by the regular tests.

`GposVariationComparisonTest` compares the [variations of kerning and marks](#kerning-and-marks) with fontTools and HarfBuzz. The tests with HarfBuzz do not need fontTools, and the other way round.

```powershell
.\gradlew.bat comparisonTest --tests "*GposVariation*" "-PfontTools=../fontTools" "-PcomparisonFonts=C:/My Fonts"
```

- Generated fonts have all supported lookups with random references to delta sets, conventional device tables and missing delta sets in between, and ligatures with marks on their components. The real ones are the variable fonts among those that are installed or in `comparisonFonts`, including TrueType fonts, whose outlines do not matter here. The output has the number of values that differ from the default instance. For generated fonts, each kind has to occur at least 500 times.
- fontTools writes static tables for each position. The tests compare all single and pair adjustments and the individual anchor coordinates rounded to whole font units. For real fonts, fontTools merges the variation data into static instances. For generated fonts, the script visits each value because the merger cannot handle all the generated subtables.
- HarfBuzz shapes lines at the same positions. The tests compare advances and final offsets, including those of stacked marks. If an offset differs, the entire line must match after repeating anchor subtraction in HarfBuzz’s single precision. The tests report how many lines require this check. Generated fonts use exactly representable scalars and must match on the first pass. The same texts are laid out as `TextLine`, which has to agree with the positions that were compared.
- For real fonts, HarfBuzz reads copies with a character for each glyph and with axes from -1 to 1, so that both sides use the same coordinates. Lookups with unsupported types and variations of features are removed from these copies, because the library ignores them.

`VariableLineComparisonTest` compares complete [lines of variable fonts](#variable-fonts-in-lines) with HarfBuzz. It does not need fontTools.

```powershell
.\gradlew.bat comparisonTest --tests "*VariableLine*" "-PcomparisonFonts=C:/My Fonts"
```

- It uses the variable fonts with TrueType or CFF2 outlines among those that are installed or in `comparisonFonts`. Those with TrueType outlines and `HVAR` are also compared without this table, so that the advances follow from `gvar`. HarfBuzz reads the original files and gets the values of the axes, so this also covers the coordinates. All glyphs, advances and offsets have to be identical, with kerning, standard ligatures and stacked marks. The only exceptions are advances that a component provides, which HarfBuzz does not use together with `HVAR`. The test calculates this difference from the font.
- For TrueType outlines, the bounds of every glyph around its origin have to match the extents from HarfBuzz, which rounds them outwards. The tolerance is 1/64 of a font unit, because HarfBuzz can round the position on an axis to a neighboring 2.14 number.
- The positions are the ends of each axis, named instances and random settings. The output has the number of glyphs that differ from the default instance.
- Fonts with Latin letters but no Chinese characters also form lines with a fallback that has them, each at its own settings, in which the runs of both alternate. Without such a pair of fonts, this test is skipped. HarfBuzz shapes each run on its own. The test adds up their widths and compares the origins, the advance width and the ink bounds of the whole line. Another test does the same with one TrueType and one CFF2 font in a line, in either order. It is skipped without fonts of both formats.

`GvarLineComparisonTest` does the same with generated TrueType fonts. Most of their glyphs move their origins, many are composite with metrics of a component, and advances, kerning, ligatures and marks vary at the same time. Half of the fonts have an `HVAR` table that contradicts the outlines. Other lines alternate between two such fonts, each at its own position. Glyphs, advances, offsets and bounds are compared with HarfBuzz. The test needs neither fonts nor fontTools, and `--tests "*GvarLine*"` runs it on its own.

`CffRasterizerComparisonTest` renders the glyphs of the CFF and CFF2 fonts among them twice with this library, once with the original cubic curves and once with quadratic ones. `QuadraticApproximation` creates these with an error of at most 1/65536 em, and is not used for anything else. The test uses up to 2,000 glyphs of each face, the same settings for both, and no other renderer. Coverage may differ by up to one row or column of the 8×8 samples in a pixel, in less than 1% of all pixels. `CubicApproximationTest` does the same with generated curves and needs neither fonts nor fontTools.

`VariationComparisonTest` compares the axes, named instances, names and normalized coordinates of [variable fonts](#variable-fonts), without any tolerance.

```powershell
.\gradlew.bat comparisonTest --tests "*VariationComparison*" "-PfontTools=../fontTools"
```

- It uses generated `fvar` and `avar` tables, the installed fonts or those in `comparisonFonts`, and the fonts and XML dumps in the fontTools test suite. The positions are the named instances and random values, many of which are at the ends of an axis, at its default or slightly beyond.
- fontTools calculates with floating-point numbers and only rounds the result. The script uses its functions for each step, but rounds in between as described [above](#normalization). The output has the number of coordinates that would differ otherwise.
- fontTools supports version 2 of `avar`. For these fonts, the test makes sure that the library reports the version and only provides the coordinates of the default instance.
- fontTools identifies axes by their tag and does not check maps, so only the regular tests cover repeated tags and points that are out of order.

### Comparison with AWT

`Cff2AwtComparisonTest` compares the outlines of CFF2 faces with the glyph paths that AWT reads from the same file, without fontTools. The number of contours, the type of every segment and all points and control points have to match.

```powershell
.\gradlew.bat comparisonTest --tests "*Awt*" "-PcomparisonFonts=C:/My Fonts"
```

- It uses generated variable fonts, the installed fonts or those in `comparisonFonts`, and the test fonts in the fontTools checkout if the property `fontTools` is set. The output has the number of compared glyphs and lists the real faces that were skipped with the reason. Without any suitable font, or if the JDK does not support CFF2, the tests are skipped.
- The test rounds coordinates down to whole font units to match AWT. If a fraction is within 0.0005 units of a whole number, both neighbors are accepted, because AWT rounds the matrix. Segments without a length after this are ignored.
- Generated variable fonts include an `fvar` table. Without it AWT can ignore even the deltas that apply at the default position.
- AWT cannot load some fonts without a name and returns empty outlines for some others. It can ignore a mismatch between the font matrix and `unitsPerEm` and does not report malformed glyphs. The comparison skips these cases. The fontTools comparison and regular tests cover them separately.

## Source layout

All Java sources use `com.zergatul.font.ttf`, except for tests of the public API in `com.zergatul.font.api`.

| Directory | Purpose |
| --- | --- |
| `src/main/java` | Library code |
| `src/test/java` | Deterministic unit tests and permanent regressions independent of other renderers and installed fonts |
| `src/testFixtures/java` | Test helpers shared by all suites |
| `src/viewer/java` | Glyph and text viewer, the only non-test code that uses Swing and Java2D, though never to read fonts, and the instruction census |
| `src/freeType/java` | Optional FreeType renderer of the viewer, only compiled with `-PfreeType` or for its tests |
| `src/viewerTest/java` | Headless tests of the viewer, independent of installed fonts |
| `src/freeTypeTest/java` | Tests of the FreeType renderer and comparisons of hinted points, monochrome images and drop-out control with its native library, not a part of `build` |
| `src/comparisonTest/java` | Reference renderer, font and shaper adapters, and differential tests |

Keep any reference library dependencies in the `comparisonTest` suite in `build.gradle.kts`, except for the optional FreeType renderer, which has its own source set. The rasterizer comparison uses AWT's `Path2D.contains` at each sample center to check coverage for generated outlines with quadratic and cubic curves. A separate smoke test renders the same AWT glyph twice, shifting its baseline by one pixel to verify that the comparison detects the error.

## Investigating a mismatch

1. Use the same font bytes, face index, glyph ID, pixels per em and baseline origin in both renderers. Record these inputs, the font file hash, renderer versions and any hinting or antialiasing settings. For randomized cases, save the seed.
2. Compare the advance and ink bounds separately. Render onto the same canvas with room for overhangs and descenders. Cropping each image to its ink bounds can hide a positioning bug.
3. Use `CoverageDiff` on the aligned 8-bit masks. Different antialiasing algorithms can produce valid differences. Inspect the largest discrepancies before deciding what to assert.
4. Reduce a confirmed bug to a small input and a specific expectation. For example, two identical consecutive offsets in a TrueType `loca` table should yield an empty glyph. Put that case in `src/test` and verify it fails before the fix and passes afterward.

Keep local fonts and generated comparison images out of Git. Only commit font fixtures with appropriate redistribution rights.
