package com.zergatul.font.ttf;

import com.zergatul.font.ttf.HintedRasterizer.Request;
import com.zergatul.font.ttf.HintedRasterizer.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** Tests the content of the hinting window without a screen. Tasks only run when a test says so. */
class HintPanelTest {

    private static final int[] ROUND_HEIGHT = { 0x00, 0xB1, 0, 2, 0x2F, 0x2F, 0x30 };
    private static final RenderSettings SETTINGS = new RenderSettings(10, 4, 4, 1, 0.5, 0.25);

    private final Queue<Runnable> worker = new ArrayDeque<>();
    private final List<Request> requests = new ArrayList<>();
    private final HintPanel panel = new HintPanel(new LatestTask(worker::add, Runnable::run),
            () -> Optional.of((request, _) -> {
                requests.add(request);
                byte[] coverage = new byte[18];
                Arrays.fill(coverage, (byte) 255);
                return new Result(new CoverageMask(1, -6, 3, 6, coverage), 6, "test", Optional.empty());
            }));

    @Test
    void followsGlyphAndSizeButKeepsItsSamples() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ViewerFont font = font();
            panel.show(font, 1, SETTINGS, false);
            assertTrue(requests.isEmpty()); // Nothing happens on the event thread.
            runTasks();
            assertTrue(text().contains("Glyph 1 of test.ttf at 10 pixels per em"), text());
            assertTrue(text().contains("4 × 4 samples, interpreter 35"), text());
            assertTrue(text().contains("axes selected in the main window are not used"), text());
            assertTrue(text().contains("offset selected in the main window is not used"), text());
            assertEquals(List.of("Overview", "Glyph", "prep", "fpgm", "cvt"), tabs());

            panel.show(font, 0, new RenderSettings(20, 9, 1, 1, 0, 0), true);
            runTasks();
            assertTrue(text().contains("Glyph 0 of test.ttf at 20 pixels per em"), text());
            assertTrue(text().contains("4 × 4 samples"), text());
            assertFalse(text().contains("not used"), text());
            assertEquals(4, requests.size());

            // The offset and the samples of the main window do not matter anymore.
            panel.show(font, 0, new RenderSettings(20, 3, 1, 1, 0.5, 0), true);
            assertTrue(worker.isEmpty());

            find(SliderSpinner.class).setValue(16);
            runTasks();
            assertEquals(2, Stream.of(text().split("\n")).filter(line -> line.startsWith("16 × 16 samples")).count());
            assertEquals(4, requests.size()); // The other renderer does not use samples.

            find(JComboBox.class).setSelectedItem(35);
            runTasks();
            assertEquals(6, requests.size());
            assertEquals(35, requests.getLast().interpreterVersion());
        });
    }

    @Test
    void monochromeKeepsTheSamples() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JCheckBox monochrome = checkBox("Java monochrome");
            JCheckBox dropOutControl = checkBox("Drop-out control");
            assertFalse(monochrome.isSelected());
            assertTrue(dropOutControl.isSelected());
            assertFalse(dropOutControl.isEnabled()); // It has no effect on samples.
            panel.show(font(), 1, SETTINGS, true);
            runTasks();
            assertEquals(2, countLines("4 × 4 samples"));
            assertFalse(text().contains("Java hinted, monochrome"), text());

            monochrome.doClick(0);
            runTasks();
            assertTrue(text().contains("Java hinted, monochrome"), text());
            assertEquals(1, countLines("Drop-out control: off in the font"));
            assertTrue(dropOutControl.isEnabled());
            dropOutControl.doClick(0);
            runTasks();
            assertEquals(1, countLines("One bit per pixel, no drop-out control, interpreter 35"));
            assertEquals(1, countLines("4 × 4 samples"));
            panel.show(font(), 0, SETTINGS, true); // It stays selected for other glyphs.
            runTasks();
            assertTrue(text().contains("Java hinted, monochrome"), text());

            monochrome.doClick(0);
            runTasks();
            assertFalse(dropOutControl.isEnabled());
            assertEquals(2, countLines("4 × 4 samples"));
            assertEquals(4, requests.size()); // Only another glyph matters for the other renderer.
        });
    }

    private long countLines(String start) {
        return text().lines().filter(line -> line.startsWith(start)).count();
    }

    @Test
    void onlyInspectsTheLatestGlyph() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ViewerFont font = font();
            for (int size = 10; size < 50; size++) {
                panel.show(font, 1, new RenderSettings(size, 4, 1, 1, 0, 0), true);
            }
            assertEquals(1, worker.size());
            runTasks();
            assertEquals(2, requests.size());
            assertEquals(49, requests.getLast().pixelsPerEm());
        });
    }

    @Test
    void ignoresResultsAfterClosing() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.show(font(), 1, SETTINGS, true);
            panel.close();
            runTasks();
            assertFalse(text().contains("Advance"), text());
            panel.show(font(), 0, SETTINGS, true);
            assertTrue(worker.isEmpty());
        });
    }

    @Test
    void comparesAdvanceWidths() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ViewerFont font = open(new HintFontBuilder().table("hmtx", 2, 0x3A, 0, 100).box(100, 300, 560));
            panel.show(font, 0, SETTINGS, true);
            runTasks();
            List<String> advances = all(panel, JLabel.class).stream().map(JLabel::getText)
                    .filter(text -> text != null && text.startsWith("Advance")).toList();
            assertEquals(List.of("Advance 5.70 px", "Advance 6.00 px (+0.30)", "Advance 6.00 px (+0.30)",
                    "Advance 6.00 px (+0.30)"), advances);
        });
    }

    @Test
    void togglesEachOutline() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.show(font(), 1, SETTINGS, true);
            runTasks();
            panel.setSize(1100, 800);
            layOut(panel);
            JCheckBox unhinted = checkBox("Unhinted outline");
            JCheckBox hinted = checkBox("Hinted outline");
            for (boolean showsUnhinted : new boolean[] { true, false }) {
                for (boolean showsHinted : new boolean[] { true, false }) {
                    if (unhinted.isSelected() != showsUnhinted) {
                        unhinted.doClick(0);
                    }
                    if (hinted.isSelected() != showsHinted) {
                        hinted.doClick(0);
                    }
                    BufferedImage image = paint(find(ComparisonView.class));
                    assertEquals(showsUnhinted, contains(image, ComparisonView.UNHINTED));
                    assertEquals(showsHinted, contains(image, ComparisonView.HINTED));
                }
            }
        });
    }

    @ParameterizedTest
    @CsvSource({ "1500, 900, 4", "1100, 800, 4", "660, 480, 4", "740, 1200, 2" })
    void fitsDifferentSizes(int width, int height, int columns) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            panel.show(font(), 1, SETTINGS, true);
            runTasks();
            panel.setSize(width, height);
            layOut(panel);
            ComparisonView view = find(ComparisonView.class);
            Component[] images = view.getComponents();
            assertEquals(4, images.length);
            assertEquals(columns, Stream.of(images).map(Component::getX).distinct().count());
            assertEquals(1, Stream.of(images).map(Component::getSize).distinct().count());

            Rectangle all = new Rectangle(width, height);
            for (JCheckBox option : all(panel, JCheckBox.class)) {
                assertTrue(all.contains(bounds(option)), option.getText());
            }
            assertTrue(all.contains(bounds(find(JComboBox.class))));
            // All images are drawn at the same position. The hinted ones have the same pixels here.
            JCheckBox outline = checkBox("Unhinted outline");
            outline.doClick(0);
            BufferedImage image = paint(view);
            assertTrue(contains(image, Theme.INK));
            Rectangle hinted = canvas(images[1]);
            Rectangle monochrome = canvas(images[2]);
            assertEquals(hinted.getSize(), monochrome.getSize());
            assertTrue(hinted.height >= 60, "height: " + hinted.height);
            for (int y = 0; y < hinted.height; y++) {
                for (int x = 0; x < hinted.width; x++) {
                    assertEquals(image.getRGB(hinted.x + x, hinted.y + y),
                            image.getRGB(monochrome.x + x, monochrome.y + y), "at " + x + ", " + y);
                }
            }
        });
    }

    @Test
    void showsMissingImages() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            HintPanel panel = new HintPanel(new LatestTask(Runnable::run, Runnable::run), Optional::empty);
            ViewerFont font;
            try {
                font = new TestFont().cff("CFF ").open();
            } catch (FontFormatException e) {
                throw new AssertionError(e);
            }
            panel.show(font, 0, SETTINGS, true);
            panel.setSize(1100, 800);
            layOut(panel);
            paint(panel);
            String text = text(panel);
            assertTrue(text.contains("Cannot hint this font: The font has CFF outlines"), text);
            assertEquals(3, text.split(HintInspector.UNAVAILABLE, -1).length);
            assertEquals(3, text.split("Advance unknown", -1).length - 1);
        });
    }

    private void runTasks() {
        while (!worker.isEmpty()) {
            worker.remove().run();
        }
    }

    private static ViewerFont font() {
        return open(new HintFontBuilder().box(0, 500, 500).box(100, 300, 560, ROUND_HEIGHT));
    }

    private static ViewerFont open(HintFontBuilder font) {
        try {
            return new ViewerFile(Path.of("test.ttf"), font.build()).openFace(0);
        } catch (FontFormatException e) {
            throw new AssertionError(e);
        }
    }

    private String text() {
        return text(panel);
    }

    private static String text(Container panel) {
        List<String> texts = new ArrayList<>();
        all(panel, JLabel.class).forEach(label -> texts.add(label.getText()));
        all(panel, JTextArea.class).forEach(area -> texts.add(area.getText()));
        return String.join("\n", texts);
    }

    private List<String> tabs() {
        JTabbedPane tabs = find(JTabbedPane.class);
        return Stream.iterate(0, i -> i < tabs.getTabCount(), i -> i + 1).map(tabs::getTitleAt).toList();
    }

    private JCheckBox checkBox(String text) {
        return all(panel, JCheckBox.class).stream().filter(box -> box.getText().equals(text)).findFirst().orElseThrow();
    }

    private <T extends Component> T find(Class<T> type) {
        return all(panel, type).getFirst();
    }

    private static <T extends Component> List<T> all(Container container, Class<T> type) {
        List<T> result = new ArrayList<>();
        for (Component component : container.getComponents()) {
            if (type.isInstance(component)) {
                result.add(type.cast(component));
            }
            if (component instanceof Container child) {
                result.addAll(all(child, type));
            }
        }
        return result;
    }

    private Rectangle bounds(Component component) {
        return SwingUtilities.convertRectangle(component.getParent(), component.getBounds(), panel);
    }

    /** Returns the area of the image within the whole view. */
    private static Rectangle canvas(Component image) {
        Component canvas = ((BorderLayout) ((Container) image).getLayout())
                .getLayoutComponent(BorderLayout.CENTER);
        Point position = SwingUtilities.convertPoint(image, canvas.getLocation(), image.getParent());
        return new Rectangle(position, canvas.getSize());
    }

    private static void layOut(Container container) {
        layOutOnce(container);
        layOutOnce(container); // The divider only moves after the first time.
    }

    private static void layOutOnce(Container container) {
        container.doLayout();
        for (Component component : container.getComponents()) {
            if (component instanceof Container child) {
                layOutOnce(child);
            }
        }
    }

    private static BufferedImage paint(Component component) {
        BufferedImage image = new BufferedImage(
                component.getWidth(), component.getHeight(), BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        component.paint(graphics);
        graphics.dispose();
        return image;
    }

    /** Lines between two pixels are blended with their surroundings, so this accepts similar colors. */
    private static boolean contains(BufferedImage image, Color color) {
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                Color actual = new Color(image.getRGB(x, y));
                if (Math.abs(actual.getRed() - color.getRed()) < 64
                        && Math.abs(actual.getGreen() - color.getGreen()) < 64
                        && Math.abs(actual.getBlue() - color.getBlue()) < 64) {
                    return true;
                }
            }
        }
        return false;
    }
}
