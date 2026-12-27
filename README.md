# java-font-render

A standalone Java 25 library for TrueType parsing and rendering. The internal parsers read the table directory, basic `head` and `maxp` properties, horizontal metrics (`hhea`, `hmtx`), `OS/2` line metrics and style classes, localized font names (`name`), Unicode character mapping (`cmap` formats 4 and 12), and simple and composite glyph outlines (`loca`, `glyf`).

Outlines can be rendered into antialiased coverage masks by an internal reference rasterizer. The public API, hinting and layout are still to come.

The `name` parser accepts up to 16 MiB of combined string and language-tag data per table. Each reference counts toward the limit, even when records share storage, because the parser decodes them separately.

The `cmap` parser selects one Unicode subtable. It prefers format 12 over format 4. Within a format it favors records whose encoding ID matches the format’s Unicode range, then Windows over the Unicode platform. Fonts with only a Windows Symbol mapping are unsupported. Unmapped code points, invalid Unicode scalar values and out-of-range glyph IDs yield glyph 0 (`.notdef`). Variation sequences (format 14) are not supported.

The `glyf` parser reads one glyph at a time and returns its original numbered points in font units, without adding implied points. Empty, simple and composite glyphs have distinct types. Flag bit 7, which marks cubic curves in newer `glyf` proposals, is reserved in the supported table format, so glyphs that use it are rejected.

A glyph can also be resolved into a flat, unhinted outline that combines all nested components, with fractional coordinates where components are transformed. The outline names the glyph that provides its metrics. Component offsets are unscaled unless the font requests otherwise, and are never rounded to pixels at this stage. A scaled offset is multiplied by the full component matrix. Components can be attached to each other by contour points, but not by phantom points. Cycles are rejected, as are outlines with more than 64 nested composite glyphs, 65,535 components in total or 65,536 points.

An outline can be traced as closed paths of straight lines and quadratic curves, one per contour, still in unhinted font units. This is where implied points are added. Closing a path draws the last straight edge, while a last curve is always explicit. Contours keep their order and direction, and degenerate ones are not filtered out.

`GlyphOutline.bounds()` computes the smallest axis-aligned box around the paths in fractional font units. It accounts for the extrema of quadratic curves and includes single points and other zero-area contours. An outline without contours returns `Optional.empty()`. The calculation runs on each call, independently of the integer bounds stored in the glyph header. Pixel rounding, hinting and antialiasing are outside its scope.

`SupersamplingRasterizer` renders an unhinted outline into an 8-bit coverage mask. It is a correctness baseline for later renderers, so it favors simplicity over speed.

- The scale is in pixels per font unit. In masks and on the canvas, y points down.
- It is given only the position of the glyph origin within a pixel, as fractions from 0 up to but not including 1.
- The mask covers the outline bounds extended to whole pixels, including overhangs. It is not trimmed, so it can have rows or columns without coverage. Its integer offsets are relative to the pixel that contains the glyph origin. Outlines without contours or with zero-area bounds yield an empty mask.
- Every pixel has N×N evenly spaced, centered samples, with N from 1 to 64. Coverage is the share of samples inside the shape, rounded to the nearest of 255 steps, with halves rounded up. There is no gamma correction.
- The non-zero winding rule applies to all contours together, regardless of the overlap flag. Overlapping contours merge, while opposite directions cancel out.
- A sample exactly on an edge belongs to the area to the right of it, or below a horizontal one. Coordinates are `double`, so rounding can decide which side of a slanted or curved edge such a sample is on. The result does not depend on the direction in which the edge is drawn.
- Curves are intersected with each row of samples directly and are not flattened.

Masks larger than 8192 pixels on either side are rejected before allocation, as are glyphs that extend more than 2^30 pixels from their origin. Shapes thinner than the sample spacing can be missed or broken up, since there is no dropout control. Large masks with many samples are slow, and total work is not limited.

## Faces and sizes

`FontFace` is a single face of a standalone font or a collection, independent of size. It combines the parsers above and provides character mapping, outlines, horizontal metrics and line metrics in font units. `ScaledFont` is a face at a positive, finite size in pixels per em, which does not have to be whole.

```java
FontFile file = new FontFile(FontReader.open(path));
FontFace face = file.face(0);
ScaledFont font = new ScaledFont(face, 16);

GlyphOutline outline = face.outline(face.glyphId('g'));
var metrics = font.metrics(outline);             // Optional, in pixels
double lineHeight = font.lineMetrics().lineHeight();
```

- A face requires `head`, `maxp` and its outline tables. Other tables that are missing or malformed only make their own data unavailable. Without a supported `cmap`, all characters map to glyph 0. Without usable `hhea` and `hmtx` tables, there are no glyph metrics.
- Glyph metrics come from the component that a composite glyph selects with USE_MY_METRICS, if there is one.
- CFF and CFF2 faces provide everything except outlines.
- Scaled measurements are fractional pixels and are never rounded. Outlines stay in font units, and `ScaledFont.scale()` is the scale that the rasterizer expects. Sizes that underflow the scale to zero or overflow the range needed for line height or 16-bit advances are rejected.

Line metrics are always available. The first usable entry in the following list supplies all three values. `LineMetrics.source()` reports which one was chosen.

1. `OS/2` typographic metrics, if the font sets USE_TYPO_METRICS in table version 4 or later
2. `hhea`
3. `OS/2` typographic metrics without the flag
4. `OS/2` Windows metrics, with no line gap
5. One em, with a fifth of it below the baseline

A source is usable if its table can be read, its ascender is at or above the baseline, its descender is at or below it, and they are not both zero. Windows ascent and descent are unsigned distances, so the descent is negated.

In font coordinates y points up. The ascender is positive or zero, and the descender is negative or zero. A negative line gap counts as zero. The line height is `ascender - descender + lineGap`. On a canvas, where y points down, add it to a baseline to get the next one.

## Glyph positioning

Sampling quality and positioning precision are independent. This example uses 8×8 samples per pixel and allows quarter-pixel horizontal positions on whole-pixel baselines.

```java
Rasterizer rasterizer = new SupersamplingRasterizer(8);
SubpixelPositioning positioning = new SubpixelPositioning(4, 1);
var position = positioning.resolve(x, baselineY);
PlacedMask placed = rasterizer.rasterizeAt(outline, font.scale(), position);
```

Resolve each glyph from the original pen position. Adding advances to rounded positions accumulates spacing errors.

- `SubpixelPositioning(stepsX, stepsY)` selects the nearest grid position, with 1 to 64 steps per pixel on each axis. Exact ties go right or down, including at negative coordinates. A 1×1 grid gives whole-pixel positioning.
- `GlyphPosition.unrestricted(x, baselineY)` allows arbitrary fractions. A fraction that rounds to 1 in double precision carries into the next pixel.
- Each coordinate must be within 2^30 pixels of zero.

Only the fractions affect rasterization. For the same outline, scale, rasterizer and positioning grid, `indexX()` and `indexY()` identify the mask. Call `otherPosition.place(placed.mask())` to reuse it at another whole-pixel location with the same fractions. Placement shares the coverage array, so treat it as read-only. There is no cache yet.

## Glyph viewer

The viewer is a desktop tool for inspecting how a single glyph is rasterized. Every glyph's pixels come from `SupersamplingRasterizer`. The viewer and its AWT dependencies are separate from the library artifact.

```powershell
.\gradlew.bat viewer
.\gradlew.bat viewer --args="'C:\My Fonts\Example.ttf'"
```

Without an argument it opens a common Windows font, such as Segoe UI. Both `Installed fonts…` and `Open file…` offer `.ttf`, `.otf`, `.ttc` and `.otc` files. For collections the viewer opens the first readable face. The drop-down in the header switches faces while keeping the selected character when possible. The viewer accepts up to 4,096 faces per file.

The viewer checks the format of each face inside the file. For TrueType outlines it uses the library's own `glyf` parser. For CFF and CFF2 it asks AWT for the glyph path at the default variation settings and approximates cubic curves with quadratics. This requires a font the JDK can load. The status line marks converted glyphs. Their points and bounds describe the converted path, and there is no TrueType glyph header box. The conversion adds at most 1/64 pixel of error relative to the AWT path at 1024 pixels per em.

| Action | Input |
| --- | --- |
| Select a glyph | Type a character, a code point such as `U+1F600` or a glyph ID, then press Enter |
| Previous or next glyph ID | Alt+Left, Alt+Right |
| Previous or next character in the font | Alt+Shift+Left, Alt+Shift+Right |
| Zoom around the pointer | Mouse wheel |
| Zoom around the center | Ctrl+Plus, Ctrl+Minus |
| Pan | Drag with the left or middle button |
| Fit the glyph | Ctrl+0 or double-click |
| Show at 100% | Ctrl+1 |
| Open a file or an installed font | Ctrl+O, Ctrl+I |

- The size in pixels per em changes the rendering, while the zoom only magnifies its pixels. After zooming or panning, the view stays in place until it is fitted again.
- The steps for each axis are those of `SubpixelPositioning`, and `Any` leaves the axis unrestricted. The offsets are the requested glyph origin. The panel shows it together with the resolved origin.
- The overlays use the resolved origin and unhinted font units, so they line up with the mask at any fraction and zoom. The pixel grid, sample locations and crowded point indices need a sufficient zoom, which the canvas mentions when they are hidden.
- The status line above the canvas tells when a character is missing and `.notdef` is shown instead, or when a glyph or font cannot be read. Fonts without a supported Unicode mapping, such as Wingdings, can be browsed by glyph ID.
- Sizes go up to 1024 pixels per em. Combinations of size and samples that would take too long are not rendered, but their overlays remain visible.

## Running tests

Use the Gradle wrapper with JDK 25. On Windows, run the following commands from the project root.

```powershell
.\gradlew.bat test
.\gradlew.bat viewerTest
.\gradlew.bat comparisonTest
```

The default `check` and `build` tasks run the regular and viewer tests. To run all suites in one invocation, use `.\gradlew.bat check comparisonTest`. Each suite writes its own report under `build/reports/tests/<task>/index.html`.

## Source layout

All Java sources currently use `com.zergatul.font.ttf`.

| Directory | Purpose |
| --- | --- |
| `src/main/java` | Library code |
| `src/test/java` | Deterministic unit tests and permanent regressions independent of other renderers and installed fonts |
| `src/testFixtures/java` | Test helpers shared by the regular and comparison suites |
| `src/viewer/java` | Glyph viewer, the only non-test code that uses Swing and Java2D |
| `src/viewerTest/java` | Headless tests of the viewer, independent of installed fonts |
| `src/comparisonTest/java` | Reference renderer adapters and differential tests |

Keep any reference library dependencies in the `comparisonTest` suite in `build.gradle.kts`. The rasterizer comparison uses AWT's `Path2D.contains` at each sample center to check coverage for generated outlines. A separate smoke test renders the same AWT glyph twice, shifting its baseline by one pixel to verify that the comparison detects the error.

## Investigating a mismatch

1. Use the same font bytes, face index, glyph ID, pixels per em and baseline origin in both renderers. Record these inputs, the font file hash, renderer versions and any hinting or antialiasing settings. For randomized cases, save the seed.
2. Compare the advance and ink bounds separately. Render onto the same canvas with room for overhangs and descenders. Cropping each image to its ink bounds can hide a positioning bug.
3. Use `CoverageDiff` on the aligned 8-bit masks. Different antialiasing algorithms can produce valid differences. Inspect the largest discrepancies before deciding what to assert.
4. Reduce a confirmed bug to a small input and a specific expectation. For example, two identical consecutive offsets in a TrueType `loca` table should yield an empty glyph. Put that case in `src/test` and verify it fails before the fix and passes afterward.

Keep local fonts and generated comparison images out of Git. Only commit font fixtures with appropriate redistribution rights.
