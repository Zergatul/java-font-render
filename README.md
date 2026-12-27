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

- The scale is in pixels per font unit. The glyph origin can be at a fractional pixel position. On the canvas, y points down.
- The mask covers the outline bounds extended to whole pixels, including overhangs. It is not trimmed, so it can have rows or columns without coverage. Its integer offsets place it on the canvas. Outlines without contours or with zero-area bounds yield an empty mask.
- Every pixel has N×N evenly spaced, centered samples, with N from 1 to 64. Coverage is the share of samples inside the shape, rounded to the nearest of 255 steps, with halves rounded up. There is no gamma correction.
- The non-zero winding rule applies to all contours together, regardless of the overlap flag. Overlapping contours merge, while opposite directions cancel out.
- A sample exactly on an edge belongs to the area to the right of it, or below a horizontal one. Coordinates are `double`, so rounding can decide which side of a slanted or curved edge such a sample is on. The result does not depend on the direction in which the edge is drawn.
- Curves are intersected with each row of samples directly and are not flattened.

Masks larger than 8192 pixels on either side are rejected before allocation, as are positions more than 2^30 pixels away. Shapes thinner than the sample spacing can be missed or broken up, since there is no dropout control. Large masks with many samples are slow, and total work is not limited.

## Running tests

Use the Gradle wrapper with JDK 25. On Windows, run the following commands from the project root.

```powershell
.\gradlew.bat test
.\gradlew.bat comparisonTest
```

The default `check` and `build` tasks run only the regular tests. To run both suites in one invocation, use `.\gradlew.bat test comparisonTest`. Each suite writes its own report under `build/reports/tests/<task>/index.html`.

## Source layout

All Java sources currently use `com.zergatul.font.ttf`.

| Directory | Purpose |
| --- | --- |
| `src/main/java` | Library code |
| `src/test/java` | Deterministic unit tests and permanent regressions independent of other renderers and installed fonts |
| `src/testFixtures/java` | Test helpers shared by both suites |
| `src/comparisonTest/java` | Reference renderer adapters and differential tests |

Keep any reference library dependencies in the `comparisonTest` suite in `build.gradle.kts`. The rasterizer comparison uses AWT's `Path2D.contains` at each sample center to check coverage for generated outlines. A separate smoke test renders the same AWT glyph twice, shifting its baseline by one pixel to verify that the comparison detects the error.

## Investigating a mismatch

1. Use the same font bytes, face index, glyph ID, pixels per em and baseline origin in both renderers. Record these inputs, the font file hash, renderer versions and any hinting or antialiasing settings. For randomized cases, save the seed.
2. Compare the advance and ink bounds separately. Render onto the same canvas with room for overhangs and descenders. Cropping each image to its ink bounds can hide a positioning bug.
3. Use `CoverageDiff` on the aligned 8-bit masks. Different antialiasing algorithms can produce valid differences. Inspect the largest discrepancies before deciding what to assert.
4. Reduce a confirmed bug to a small input and a specific expectation. For example, two identical consecutive offsets in a TrueType `loca` table should yield an empty glyph. Put that case in `src/test` and verify it fails before the fix and passes afterward.

Keep local fonts and generated comparison images out of Git. Only commit font fixtures with appropriate redistribution rights.
