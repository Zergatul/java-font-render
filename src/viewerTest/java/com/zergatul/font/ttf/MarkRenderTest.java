package com.zergatul.font.ttf;

import org.junit.jupiter.api.Test;

import javax.swing.AbstractButton;
import javax.swing.JLabel;
import javax.swing.JTextArea;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Lines with attached marks, their descriptions and overlays. */
class MarkRenderTest {

    private static final int EMPTY = 1;
    private static final int SQUARE = 2; // 100,-200 to 600,300. It is the mark here.

    private static final String MARKED = "s\u0301";
    private static final String STACKED = MARKED + "\u0301\u0301";

    // Rendering

    @Test
    void marksAreDrawnAtTheirAnchors() throws FontFormatException {
        TextRender off = font(marks()).renderText(MARKED + "s", settings(Kerning.NONE, MarkPositioning.NONE));
        assertEquals(18, off.logical().right());
        assertEquals(Optional.of(new PixelBounds(7, -3, 12, 2)), off.ink());

        TextRender render = font(marks()).renderText(MARKED + "s", settings(Kerning.NONE, MarkPositioning.GPOS));
        assertEquals(12, render.logical().right());
        // The mark moves by half a pixel to the left of its base glyph and five up.
        assertEquals(Optional.of(new PixelBounds(0.5, -8, 5.5, -3)), render.ink());
        assertEquals(255, TextRenderTest.coverageAt(render, 2, -5).orElseThrow());
        assertEquals(OptionalInt.of(1), render.glyphAt(1.5, -4));
        // An attachment is neither kerning nor an adjustment of another feature.
        assertEquals(0, render.adjustedGlyphs());
        assertTrue(render.glyphs().stream().noneMatch(TextRender::isPositioned));
        assertEquals(MarkPositioning.GPOS,
                render.settings().withColoring(new Coloring(false, 0, 0, 0)).marks());
    }

    @Test
    void attachedInkCanBeSelectedOverItsBase() throws FontFormatException {
        // The missing glyph is a square from (0, 0) to (5, -5). The mark overlaps its right half.
        ViewerFont font = font(new TestFont().mark(SQUARE, 0, 0, 0, 150, 200));
        TextRender render = font.renderText("x\u0301", settings(Kerning.NONE, MarkPositioning.GPOS));
        assertEquals(OptionalInt.of(1), render.glyphAt(3, -2));
        assertEquals(OptionalInt.of(0), render.glyphAt(1, -2));
    }

    @Test
    void adjustmentsAreToldApartFromAttachments() throws FontFormatException {
        TextRender render = font(marks().positionPair("kern", SQUARE, EMPTY, 30, 0, 0))
                .renderText(MARKED + "s", settings(Kerning.GPOS, MarkPositioning.GPOS));
        assertEquals(List.of(false, true, false), render.glyphs().stream().map(TextRender::isAdjusted).toList());
        TextRender moved = font(marks().position("mark", SQUARE, 0, 40, 0))
                .renderText(MARKED, settings(Kerning.NONE, MarkPositioning.GPOS));
        assertEquals(List.of(false, true), moved.glyphs().stream().map(TextRender::isPositioned).toList());
        assertEquals(0, moved.adjustedGlyphs());
    }

    // Descriptions

    @Test
    void explainsTheMarksOfALine() throws FontFormatException {
        ViewerFont font = font(marks());
        assertEquals("Off. Marks follow the glyph before them.",
                MarkText.summary(font.renderText(MARKED, settings(Kerning.NONE, MarkPositioning.NONE))));
        RenderSettings settings = settings(Kerning.NONE, MarkPositioning.GPOS);
        assertEquals("1 of 1 mark attached (GPOS).", MarkText.summary(font.renderText(MARKED, settings)));
        assertEquals("2 of 3 marks attached (GPOS).",
                MarkText.summary(font.renderText("\u0301s\u0301\u0301", settings)));
        assertEquals("No marks among the glyphs.", MarkText.summary(font.renderText("ss", settings)));
        assertEquals("There are no glyphs.", MarkText.summary(font.renderText("", settings)));
        assertEquals("This font has no usable GPOS anchors of marks for Latin.",
                MarkText.summary(font(new TestFont()).renderText(MARKED, settings)));

        TestFont onlyBase = new TestFont().map('s', 's', EMPTY);
        onlyBase.tables.put("hmtx", hmtx());
        TextRender mixed = TextRender.create(onlyBase.open().face(), Optional.of(font), "ss\u0301", settings);
        assertEquals("Primary  ·  This font has no usable GPOS anchors of marks for Latin.\n"
                + "Fallback  ·  0 of 1 mark attached (GPOS).", MarkText.summary(mixed));
    }

    @Test
    void countsAttachmentsEvenWhenTheFontKeepsTheAdvance() throws FontFormatException {
        TestFont data = marks();
        data.tables.get("GDEF").putShort(18, (short) 1); // classified as a base despite its mark anchor
        TextRender render = font(data).renderText(MARKED, settings(Kerning.NONE, MarkPositioning.GPOS));
        assertFalse(render.glyphs().getLast().glyph().isZeroWidthMark());
        assertEquals("1 of 1 mark attached (GPOS).", MarkText.summary(render));
    }

    @Test
    void describesBothGlyphsOfAnAttachment() throws FontFormatException {
        TextRender render = font(marks()).renderText(
                "\u0301" + MARKED + "\u0301s", settings(Kerning.NONE, MarkPositioning.GPOS));
        assertEquals(Optional.of("Mark without anchors for a base glyph before it."), MarkText.details(render, 0));
        assertEquals(Optional.of("2 marks attached."), MarkText.details(render, 1));
        assertEquals(Optional.of("""
                Attached to s, glyph 2 of 5.
                Anchors:  base (300, 500), mark (350, −10)
                Mark class 0, GPOS lookup 0, subtable 0"""), MarkText.details(render, 2));
        assertEquals(Optional.empty(), MarkText.details(render, 4));
        TextRender off = font(marks()).renderText(MARKED, settings(Kerning.NONE, MarkPositioning.NONE));
        assertEquals(Optional.empty(), MarkText.details(off, 1));
    }

    @Test
    void kerningTellsWhatIsBetweenBothGlyphs() throws FontFormatException {
        TextRender render = font(marks().kern(EMPTY, EMPTY, -100)).renderText(
                MARKED + "s", settings(Kerning.LEGACY, MarkPositioning.GPOS));
        assertEquals(11, render.logical().right());
        KerningPair pair = render.pair(0, 2).orElseThrow();
        String details = KerningText.details(render, pair);
        assertTrue(details.contains("\n1 mark in between skipped.\n"), details);
        assertEquals("Off. Mark positioning remains active.", ControlPanel.describeKerning(
                font(marks()).renderText(MARKED, settings(Kerning.NONE, MarkPositioning.GPOS))));
    }

    // Marks on other marks

    @Test
    void stackedMarksAreDrawnAboveEachOther() throws FontFormatException {
        ViewerFont font = font(stackedMarks());
        TextRender overlapping = font.renderText(STACKED, settings(Kerning.NONE, MarkPositioning.GPOS));
        TextRender render = font.renderText(STACKED, settings(Kerning.NONE, MarkPositioning.GPOS_STACKED));
        // Every further mark is 6 pixels higher and 1 to the right.
        assertEquals(Optional.of(new PixelBounds(0.5, -8, 5.5, -3)), overlapping.ink());
        assertEquals(Optional.of(new PixelBounds(0.5, -20, 7.5, -3)), render.ink());
        assertEquals(6, render.logical().right());
        assertEquals(OptionalInt.of(3), overlapping.glyphAt(3, -5)); // hides the other ones
        for (int i = 1; i <= 3; i++) {
            assertEquals(OptionalInt.of(i), render.glyphAt(2 + i, 0.5 - 6 * i));
        }
        assertArrayEquals(new int[] { 0, 0, 0, 0 }, render.attachmentRoots());
        assertEquals(List.of(false, false, true, true),
                List.of(render.isStacked(0), render.isStacked(1), render.isStacked(2), render.isStacked(3)));
    }

    @Test
    void explainsStackedMarks() throws FontFormatException {
        RenderSettings settings = settings(Kerning.NONE, MarkPositioning.GPOS_STACKED);
        ViewerFont font = font(stackedMarks());
        TextRender render = font.renderText(STACKED, settings);
        assertEquals("3 of 3 marks attached (GPOS), 2 of them to other marks.", MarkText.summary(render));
        assertEquals("2 of 2 marks attached (GPOS), 1 of them to another mark.",
                MarkText.summary(font.renderText(MARKED + "\u0301", settings)));
        assertEquals("1 of 1 mark attached (GPOS), none of them to another mark.",
                MarkText.summary(font.renderText(MARKED, settings)));
        assertEquals("2 of 2 marks attached (GPOS). This font has no usable anchors between marks for Latin.",
                MarkText.summary(font(marks()).renderText(MARKED + "\u0301", settings)));
        assertEquals("3 of 3 marks attached (GPOS).",
                MarkText.summary(font.renderText(STACKED, settings(Kerning.NONE, MarkPositioning.GPOS))));

        assertEquals(Optional.of("3 marks attached, 2 of them to other marks."), MarkText.details(render, 0));
        assertEquals(Optional.of("""
                Attached to s, glyph 1 of 4.
                Anchors:  base (300, 500), mark (350, −10)
                Mark class 0, GPOS lookup 0, subtable 0
                1 mark attached to this one."""), MarkText.details(render, 1));
        assertEquals(Optional.of("""
                Attached to mark U+0301, glyph 3 of 4.
                Chain:  s → U+0301 → U+0301 → U+0301
                Anchors:  earlier mark (400, 310), mark (300, −290)
                Mark class 0, GPOS lookup 1, subtable 0"""), MarkText.details(render, 3));

        // Without a base glyph, the first mark is the start.
        TextRender alone = font.renderText("\u0301\u0301", settings);
        assertEquals(Optional.of("Mark without anchors for the base glyph or mark before it.\n"
                + "1 mark attached, 1 of them to another mark."), MarkText.details(alone, 0));
    }

    @Test
    void longChainsAreShortened() throws FontFormatException {
        TextRender render = font(stackedMarks()).renderText(
                "s" + "\u0301".repeat(TextRender.MAX_LENGTH - 1), settings(Kerning.NONE, MarkPositioning.GPOS_STACKED));
        String details = MarkText.details(render, TextRender.MAX_LENGTH - 1).orElseThrow();
        assertTrue(details.contains("\nChain:  s → …" + " → U+0301".repeat(MarkText.MAX_CHAIN) + "\n"), details);
        details = MarkText.details(render, MarkText.MAX_CHAIN).orElseThrow();
        assertTrue(details.contains("\nChain:  s" + " → U+0301".repeat(MarkText.MAX_CHAIN) + "\n"), details);
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> paint(
                render, OptionalInt.of(1000), new Viewport(1, 0, 120)));
    }

    // Side panel

    @Test
    void marksAreAnOptionOfTextLines() throws FontFormatException {
        List<String> events = new ArrayList<>();
        ControlPanel panel = panel(events);
        AbstractButton marks = components(panel, AbstractButton.class).stream()
                .filter(button -> button.getText().equals("Attach to base glyphs")).findFirst().orElseThrow();
        assertFalse(marks.getParent().isVisible());
        panel.setMode(ViewMode.TEXT);
        assertTrue(marks.getParent().isVisible());
        assertEquals(MarkPositioning.NONE, panel.settings().marks());
        events.clear();
        marks.doClick();
        assertEquals(List.of("settingsChanged"), events);
        assertEquals(MarkPositioning.GPOS, panel.settings().marks());
        assertEquals(Kerning.NONE, panel.settings().kerning()); // independent of it

        TextRender render = font(marks()).renderText(MARKED, settings(Kerning.NONE, MarkPositioning.GPOS));
        panel.showLineGlyph(render, OptionalInt.of(1));
        List<String> texts = components(panel, JTextArea.class).stream().map(JTextArea::getText).toList();
        assertTrue(texts.contains("1 of 1 mark attached (GPOS)."), texts.toString());
        assertTrue(texts.stream().anyMatch(text -> text.contains("\nAttached to s, glyph 1 of 2.")), texts.toString());
        List<String> labels = components(panel, JLabel.class).stream().map(JLabel::getText).toList();
        assertTrue(labels.contains("0 px  (originally 600 units)"), labels.toString());

        panel.reset();
        assertEquals(MarkPositioning.NONE, panel.settings().marks());
    }

    /** Both ways can be compared with a single click. */
    @Test
    void stackingIsAnOptionOfAttachedMarks() throws FontFormatException {
        List<String> events = new ArrayList<>();
        ControlPanel panel = panel(events);
        panel.setMode(ViewMode.TEXT);
        AbstractButton marks = button(panel, "Attach to base glyphs");
        AbstractButton stacked = button(panel, "Stack on other marks");
        assertFalse(stacked.isEnabled());
        marks.doClick();
        assertTrue(stacked.isEnabled());
        assertEquals(MarkPositioning.GPOS, panel.settings().marks());
        events.clear();
        stacked.doClick();
        assertEquals(List.of("settingsChanged"), events);
        assertEquals(MarkPositioning.GPOS_STACKED, panel.settings().marks());
        assertEquals(Kerning.NONE, panel.settings().kerning());
        assertEquals(Substitutions.NONE, panel.settings().substitutions());
        stacked.doClick();
        assertEquals(MarkPositioning.GPOS, panel.settings().marks());

        // The choice stays the same while no marks are attached at all.
        stacked.doClick();
        marks.doClick();
        assertFalse(stacked.isEnabled());
        assertEquals(MarkPositioning.NONE, panel.settings().marks());
        marks.doClick();
        assertEquals(MarkPositioning.GPOS_STACKED, panel.settings().marks());

        TextRender render = font(stackedMarks()).renderText(STACKED, panel.settings());
        panel.showLineGlyph(render, OptionalInt.of(2));
        List<String> texts = components(panel, JTextArea.class).stream().map(JTextArea::getText).toList();
        assertTrue(texts.contains("3 of 3 marks attached (GPOS), 2 of them to other marks."), texts.toString());
        assertTrue(texts.stream().anyMatch(text -> text.contains("\nChain:  s → U+0301 → U+0301\n")),
                texts.toString());

        panel.reset();
        assertFalse(stacked.isEnabled());
        assertFalse(stacked.isSelected());
        assertEquals(MarkPositioning.NONE, panel.settings().marks());
    }

    // Overlay

    @Test
    void anchorsAreShownWhereTheGlyphsAre() throws FontFormatException {
        TextRender render = font(marks()).renderText(MARKED + "s", settings(Kerning.NONE, MarkPositioning.GPOS));
        TextRender off = font(marks()).renderText(MARKED + "s", settings(Kerning.NONE, MarkPositioning.NONE));
        Viewport viewport = new Viewport(16, 20, 160);
        int color = Overlay.MARK_ATTACHMENTS.color.getRGB();
        int x = (int) viewport.toScreenX(3);
        int y = (int) viewport.toScreenY(-5);
        BufferedImage shown = paint(render, OptionalInt.empty(), viewport);
        assertEquals(color, shown.getRGB(x, y));
        // Halfway between the origin and the anchor of the base glyph, only its selection shows a line.
        int middleX = (int) viewport.toScreenX(1.5);
        int middleY = (int) viewport.toScreenY(-2.5);
        assertEquals(0, count(shown, color, middleX, middleY));
        for (int selected : new int[] { 0, 1 }) {
            assertTrue(count(paint(render, OptionalInt.of(selected), viewport), color, middleX, middleY) > 0);
        }
        assertEquals(0, count(paint(render, OptionalInt.of(2), viewport), color, middleX, middleY));
        assertEquals(0, count(paint(off, OptionalInt.of(1), viewport), color));
    }

    @Test
    void chainsAreShownThroughAllMarks() throws FontFormatException {
        TextRender render = font(stackedMarks()).renderText(
                STACKED, settings(Kerning.NONE, MarkPositioning.GPOS_STACKED));
        TextRender off = font(stackedMarks()).renderText(STACKED, settings(Kerning.NONE, MarkPositioning.GPOS));
        Viewport viewport = new Viewport(10, 20, 220);
        int color = Overlay.MARK_ATTACHMENTS.color.getRGB();
        BufferedImage shown = paint(render, OptionalInt.empty(), viewport);
        for (int i = 0; i < 3; i++) { // anchors of the base glyph at 3, -5, and of the marks at 3.5 + i, -8 - 6 * i
            int x = (int) viewport.toScreenX(i == 0 ? 3 : 2.5 + i);
            int y = (int) viewport.toScreenY(i == 0 ? -5 : -2 - 6 * i);
            assertEquals(color, shown.getRGB(x, y), "anchor " + i);
        }
        // Halfway between both anchors of the first mark
        int middleX = (int) viewport.toScreenX(3.25);
        int middleY = (int) viewport.toScreenY(-6.5);
        assertTrue(count(shown, color, middleX, middleY) > 0);
        assertEquals(0, count(paint(off, OptionalInt.empty(), viewport), color, middleX, middleY));

        // The chain leads from any selected mark to the base glyph. Lines to the origins show which part it is.
        int originX = (int) viewport.toScreenX(1.5);
        int originY = (int) viewport.toScreenY(-2.5);
        assertEquals(0, count(shown, color, originX, originY));
        for (int selected = 0; selected <= 3; selected++) {
            assertTrue(count(paint(render, OptionalInt.of(selected), viewport), color, originX, originY) > 0);
        }
        assertEquals(0, count(paint(off, OptionalInt.empty(), viewport), color, originX, originY));
    }

    /** Marks above each other need no more room than a single one, so a long chain does not hide the anchors. */
    @Test
    void chainsAreNotCrowded() throws FontFormatException {
        TextRender render = font(stackedMarks()).renderText(
                "s" + "\u0301".repeat(100) + "s", settings(Kerning.NONE, MarkPositioning.GPOS_STACKED));
        Viewport viewport = new Viewport(2, 20, 120);
        assertTrue(count(paint(render, OptionalInt.empty(), viewport), Overlay.MARK_ATTACHMENTS.color.getRGB()) > 0);
    }

    /** If there is no room for all of them, those of the selected glyph are still shown. */
    @Test
    void crowdedAnchorsAreHidden() throws FontFormatException {
        TextRender render = font(marks()).renderText(
                MARKED.repeat(TextRender.MAX_LENGTH / 2), settings(Kerning.NONE, MarkPositioning.GPOS));
        Viewport viewport = new Viewport(1, 0, 120);
        int color = Overlay.MARK_ATTACHMENTS.color.getRGB();
        assertEquals(0, count(paint(render, OptionalInt.empty(), viewport), color));
        assertTrue(count(paint(render, OptionalInt.of(20), viewport), color) > 0);
    }

    // Helpers

    /** Attaches the square to the empty glyph. */
    private static TestFont marks() {
        return new TestFont().mark(SQUARE, 350, -10, EMPTY, 300, 500);
    }

    /** Also attaches the square to itself. */
    private static TestFont stackedMarks() {
        return marks().stackedMark(SQUARE, 300, -290, SQUARE, 400, 310);
    }

    /** Opens a font where every glyph has an advance of 600, even the mark. */
    private static ViewerFont font(TestFont font) throws FontFormatException {
        font.map('s', 's', EMPTY, 0x301, 0x301, SQUARE);
        font.tables.put("hmtx", hmtx());
        return font.open();
    }

    private static ByteBuffer hmtx() {
        return ByteBuffer.allocate(10).putShort(0, (short) 600);
    }

    private static RenderSettings settings(Kerning kerning, MarkPositioning marks) {
        return new RenderSettings(
                10, 4, 4, 1, 0, 0, kerning, Substitutions.NONE, marks, new Coloring(false, 0xFF102030, 0, 0));
    }

    private static ControlPanel panel(List<String> events) {
        return new ControlPanel((ControlPanel.Listener) Proxy.newProxyInstance(
                MarkRenderTest.class.getClassLoader(), new Class<?>[] { ControlPanel.Listener.class },
                (_, method, _) -> {
                    events.add(method.getName());
                    return null;
                }));
    }

    private static AbstractButton button(ControlPanel panel, String text) {
        return components(panel, AbstractButton.class).stream()
                .filter(button -> button.getText().equals(text)).findFirst().orElseThrow();
    }

    private static <T extends Component> List<T> components(Container container, Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Component component : container.getComponents()) {
            if (type.isInstance(component)) {
                result.add(type.cast(component));
            }
            if (component instanceof Container nested) {
                result.addAll(components(nested, type));
            }
        }
        return result;
    }

    private static BufferedImage paint(TextRender render, OptionalInt selected, Viewport viewport) {
        BufferedImage image = new BufferedImage(240, 240, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        Set<Overlay> overlays = EnumSet.of(Overlay.MARK_ATTACHMENTS);
        TextPainter.paint(graphics, 240, 240, viewport,
                new TextScene(render, LineBackground.OFF, selected), overlays, null);
        graphics.dispose();
        return image;
    }

    private static long count(BufferedImage image, int color) {
        return count(image, color, 0, 0, image.getWidth(), image.getHeight());
    }

    /** Counts the pixels of about the same color close to a position. */
    private static long count(BufferedImage image, int color, int x, int y) {
        return count(image, color, x - 6, y - 6, 13, 13);
    }

    private static long count(BufferedImage image, int color, int x, int y, int width, int height) {
        int count = 0;
        for (int pixel : image.getRGB(x, y, width, height, null, 0, width)) {
            int distance = 0; // of a line that is smoothed
            for (int shift = 0; shift < 24; shift += 8) {
                distance += Math.abs((pixel >> shift & 0xFF) - (color >> shift & 0xFF));
            }
            count += distance < 100 ? 1 : 0;
        }
        return count;
    }
}
