/**
 * Reads TrueType and OpenType fonts and renders lines of text in memory.
 *
 * {@snippet :
 * FontFace face = FontFile.open(path).face(0);
 * ScaledFont font = new ScaledFont(face, 32); // pixels per em
 * ColorImage image = font.layout("Hello").toImage(0xFF202020); // opaque, as 0xAARRGGBB
 * }
 *
 * <p>{@link com.zergatul.font.ttf.FontFile#inspect} lists the faces of a file with their names without loading it.
 *
 * <p>{@link com.zergatul.font.ttf.TextOptions} select fallback fonts, hinting and other settings of the layout, and
 * {@link com.zergatul.font.ttf.SegmentedText} allows several colors in one line. Use
 * {@link com.zergatul.font.ttf.TextLine#place} to measure a line, or to draw several of them into one image.
 *
 * <p>For variable fonts, {@link com.zergatul.font.ttf.FontFace#instance} selects a weight or other settings. A
 * {@link com.zergatul.font.ttf.FallbackProvider} loads fallback fonts on demand.
 *
 * <p>To draw with a GPU, {@link com.zergatul.font.ttf.TextLine#drawDeferred} passes on the place, color and key of every
 * mask instead of any pixels. The application keeps the masks, for example in a texture, and rasterizes the missing
 * ones on its own threads. The library neither has any threads, nor does it know anything about graphics APIs.
 *
 * <p>All measurements are in pixels. On the canvas, y points down.
 *
 * <p>Fonts, options, lines, {@linkplain com.zergatul.font.ttf.GlyphKey keys} and
 * {@linkplain com.zergatul.font.ttf.GlyphRequest requests} are immutable, and several threads can share them. A
 * {@link com.zergatul.font.ttf.LayoutCache} and a {@link com.zergatul.font.ttf.ColorImage} are for one thread at a time.
 * Whether threads can share options with a fallback provider depends on this provider.
 *
 * <p>A {@link com.zergatul.font.ttf.FontFormatException} means that a font is malformed or not supported, and an
 * {@link java.lang.IllegalArgumentException} that a text or a value cannot be used.
 */
package com.zergatul.font.ttf;
