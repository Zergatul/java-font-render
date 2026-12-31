/**
 * Reads TrueType and OpenType fonts and renders lines of text in memory.
 *
 * {@snippet :
 * FontFace face = FontFile.open(path).face(0);
 * ScaledFont font = new ScaledFont(face, 32); // pixels per em
 * ColorImage image = font.layout("Hello").toImage(0xFF202020); // opaque, as 0xAARRGGBB
 * }
 *
 * <p>{@link com.zergatul.font.ttf.TextOptions} select fallback fonts and other settings of the layout, and
 * {@link com.zergatul.font.ttf.SegmentedText} allows several colors in one line. Use
 * {@link com.zergatul.font.ttf.TextLine#place} to measure a line, or to draw several of them into one image.
 *
 * <p>All measurements are in pixels. On the canvas, y points down.
 *
 * <p>A {@link com.zergatul.font.ttf.FontFormatException} means that a font is malformed or not supported, and an
 * {@link java.lang.IllegalArgumentException} that a text or a value cannot be used.
 */
package com.zergatul.font.ttf;
