package com.zergatul.font.ttf;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.geom.Line2D;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Side panel with the glyph selection, the rendering parameters and the overlays.
 */
final class ControlPanel extends JPanel implements Scrollable {

    /** Receives user input. Texts are passed as they were typed. */
    interface Listener {

        void characterEntered(String text);

        void glyphIdEntered(String text);

        void characterStepped(int direction);

        void glyphStepped(int direction);

        void settingsChanged();

        void overlaysChanged();
    }

    private static final int LABEL_WIDTH = 66;
    private static final Integer[] STEPS = {
            RenderSettings.UNRESTRICTED, 1, 2, 3, 4, 5, 6, 8, 10, 12, 16, 20, 24, 32, 48, 64 };

    private static final int DEFAULT_PIXELS_PER_EM = 32;
    private static final int DEFAULT_SAMPLES = 8;
    private static final int DEFAULT_STEPS_X = 4;
    private static final int DEFAULT_STEPS_Y = 1;

    private final Listener listener;
    private boolean resetting;

    private final JTextField character = new JTextField();
    private final JButton previousCharacter = new JButton("‹");
    private final JButton nextCharacter = new JButton("›");
    private final JTextField glyphId = new JTextField();
    private final JButton previousGlyph = new JButton("‹");
    private final JButton nextGlyph = new JButton("›");
    private final JTextArea selectionNote = new JTextArea(2, 1);
    private String shownCharacter = "";
    private String shownGlyphId = "";

    private final SliderSpinner pixelsPerEm;
    private final SliderSpinner samples;
    private final JComboBox<Integer> stepsX = new JComboBox<>(STEPS);
    private final JComboBox<Integer> stepsY = new JComboBox<>(STEPS);
    private final SliderSpinner offsetX;
    private final SliderSpinner offsetY;
    private final JLabel requestedX = value();
    private final JLabel requestedY = value();
    private final JLabel resolvedX = value();
    private final JLabel resolvedY = value();

    private final Map<Overlay, JCheckBox> overlays = new EnumMap<>(Overlay.class);

    ControlPanel(Listener listener) {
        super(new GridBagLayout());
        this.listener = listener;
        setBackground(Theme.PANEL);
        setBorder(BorderFactory.createEmptyBorder(14, 16, 16, 16));

        pixelsPerEm = SliderSpinner.ofIntegers(
                "Size", "Pixels per em. The slider goes up to 256.",
                1, RenderSettings.MAX_PIXELS_PER_EM, 256, this::settingsChanged);
        samples = SliderSpinner.ofIntegers(
                "Samples", "Sample rows and columns in each pixel", 1, SupersamplingRasterizer.MAX_SAMPLES_PER_AXIS,
                SupersamplingRasterizer.MAX_SAMPLES_PER_AXIS, this::settingsChanged);
        offsetX = SliderSpinner.ofFractions(
                "Offset X", "Requested horizontal origin in pixels, positive to the right",
                1, 0.05, this::settingsChanged);
        offsetY = SliderSpinner.ofFractions(
                "Offset Y", "Requested baseline in pixels, positive down", 1, 0.05, this::settingsChanged);

        addSelection();
        addRendering();
        addPositioning();
        addOverlays();
        reset();
    }

    // Values

    RenderSettings settings() {
        return new RenderSettings(
                pixelsPerEm.intValue(), samples.intValue(),
                (Integer) stepsX.getSelectedItem(), (Integer) stepsY.getSelectedItem(),
                offsetX.value(), offsetY.value());
    }

    Set<Overlay> visibleOverlays() {
        Set<Overlay> visible = EnumSet.noneOf(Overlay.class);
        overlays.forEach((overlay, checkBox) -> {
            if (checkBox.isSelected()) {
                visible.add(overlay);
            }
        });
        return visible;
    }

    /** Restores the initial parameters and overlays. The selected glyph stays the same. */
    void reset() {
        resetting = true;
        pixelsPerEm.setValue(DEFAULT_PIXELS_PER_EM);
        samples.setValue(DEFAULT_SAMPLES);
        stepsX.setSelectedItem(DEFAULT_STEPS_X);
        stepsY.setSelectedItem(DEFAULT_STEPS_Y);
        offsetX.setValue(0.0);
        offsetY.setValue(0.0);
        overlays.forEach((overlay, checkBox) -> checkBox.setSelected(overlay.initiallyVisible));
        resetting = false;
        listener.settingsChanged();
        listener.overlaysChanged();
    }

    /** Shows the selected glyph, or disables the selection if there is no font. */
    void showSelection(ViewerFont font, GlyphSelection selection) {
        boolean hasCharacters = font != null && font.hasCharacters();
        for (JComponent component : new JComponent[] { character, previousCharacter, nextCharacter }) {
            component.setEnabled(hasCharacters);
        }
        for (JComponent component : new JComponent[] { glyphId, previousGlyph, nextGlyph }) {
            component.setEnabled(font != null);
        }
        if (font == null) {
            return;
        }
        previousGlyph.setEnabled(selection.glyphId() > 0);
        nextGlyph.setEnabled(selection.glyphId() < font.numGlyphs() - 1);
        shownGlyphId = Integer.toString(selection.glyphId());
        glyphId.setText(shownGlyphId);
        glyphId.setToolTipText("Glyph ID from 0 to " + (font.numGlyphs() - 1) + ", applied by Enter");

        if (selection.codePoint().isEmpty()) {
            shownCharacter = "";
            showNote(hasCharacters ? "No character maps directly to this glyph."
                    : "No supported Unicode mapping. Select glyphs by ID.", Theme.MUTED);
        } else {
            int codePoint = selection.codePoint().getAsInt();
            String code = GlyphInput.format(codePoint);
            shownCharacter = isPrintable(codePoint) ? Character.toString(codePoint) : code;
            if (selection.isMissing()) {
                showNote(code + " is not in this font.", Theme.WARNING);
            } else {
                String name = Character.getName(codePoint);
                showNote(name == null ? code : code + "  " + name, Theme.MUTED);
            }
        }
        character.setText(shownCharacter);
        (character.isFocusOwner() ? character : glyphId).selectAll();
    }

    /** Explains why the typed text was not accepted. The previous glyph stays selected. */
    void showInputError(String message) {
        showNote(message, Theme.ERROR);
    }

    void showOrigins(RenderSettings settings) {
        GlyphPosition resolved = settings.position();
        requestedX.setText(formatPixels(settings.originX()));
        requestedY.setText(formatPixels(settings.originY()));
        resolvedX.setText(formatPixels(resolved.x() + resolved.fractionX()));
        resolvedY.setText(formatPixels(resolved.baselineY() + resolved.fractionY()));
    }

    static String formatPixels(double value) {
        DecimalFormat format = new DecimalFormat("0.######", DecimalFormatSymbols.getInstance(Locale.US));
        String text = format.format(value);
        return text.equals("-0") ? "0" : text;
    }

    private static boolean isPrintable(int codePoint) {
        return switch (Character.getType(codePoint)) {
            case Character.CONTROL, Character.FORMAT, Character.UNASSIGNED, Character.PRIVATE_USE,
                 Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> false;
            default -> true;
        };
    }

    private void showNote(String text, Color color) {
        selectionNote.setText(text);
        selectionNote.setForeground(color);
    }

    private void settingsChanged() {
        if (!resetting) {
            listener.settingsChanged();
        }
    }

    // Sections

    private void addSelection() {
        addHeader("GLYPH", null, 0);
        Theme.describe(character, "Character",
                "One character or a code point such as U+1F600, applied by Enter");
        Theme.describe(previousCharacter, "Previous character", "Previous character in the font (Alt+Shift+Left)");
        Theme.describe(nextCharacter, "Next character", "Next character in the font (Alt+Shift+Right)");
        addRow("Character", withButtons(character, previousCharacter, nextCharacter), 8);
        Theme.describe(glyphId, "Glyph ID", "Glyph ID, applied by Enter");
        Theme.describe(previousGlyph, "Previous glyph", "Previous glyph ID (Alt+Left)");
        Theme.describe(nextGlyph, "Next glyph", "Next glyph ID (Alt+Right)");
        addRow("Glyph ID", withButtons(glyphId, previousGlyph, nextGlyph), 6);

        previousCharacter.addActionListener(_ -> listener.characterStepped(-1));
        nextCharacter.addActionListener(_ -> listener.characterStepped(1));
        previousGlyph.addActionListener(_ -> listener.glyphStepped(-1));
        nextGlyph.addActionListener(_ -> listener.glyphStepped(1));
        // An error always refers to the last input, so the other field goes back to the selected glyph.
        commitOnEnterOrExit(character, () -> shownCharacter, text -> {
            glyphId.setText(shownGlyphId);
            listener.characterEntered(text);
        });
        commitOnEnterOrExit(glyphId, () -> shownGlyphId, text -> {
            character.setText(shownCharacter);
            listener.glyphIdEntered(text);
        });

        selectionNote.setEditable(false);
        selectionNote.setFocusable(false);
        selectionNote.setOpaque(false);
        selectionNote.setLineWrap(true);
        selectionNote.setWrapStyleWord(true);
        selectionNote.setBorder(null);
        selectionNote.setFont(Theme.font(Font.PLAIN, 1));
        addWide(selectionNote, 8);
    }

    private void addRendering() {
        JButton reset = new JButton("Reset");
        Theme.describe(reset, "Reset", "Restore the initial rendering, position and overlays");
        reset.addActionListener(_ -> reset());
        addHeader("RENDERING", reset, 14);
        addRow("Size, ppem", pixelsPerEm, 6);
        addRow("Samples", samples, 6);
    }

    private void addPositioning() {
        addHeader("POSITION", null, 18);
        for (JComboBox<Integer> steps : List.of(stepsX, stepsY)) {
            steps.setRenderer(new StepsRenderer());
            steps.setMaximumRowCount(STEPS.length);
            steps.setPreferredSize(new Dimension(60, steps.getPreferredSize().height));
            steps.addActionListener(_ -> settingsChanged());
        }
        Theme.describe(stepsX, "Horizontal steps", "Allowed horizontal origins within a pixel");
        Theme.describe(stepsY, "Vertical steps", "Allowed baselines within a pixel");
        addRow("", pair(Theme.label("X", Theme.MUTED), Theme.label("Y", Theme.MUTED)), 6);
        addRow("Steps", pair(stepsX, stepsY), 2);
        addRow("Offset X", offsetX, 8);
        addRow("Offset Y", offsetY, 6);
        addRow("Requested", pair(requestedX, requestedY), 10);
        addRow("Resolved", pair(resolvedX, resolvedY), 4);
    }

    private void addOverlays() {
        addHeader("OVERLAYS", null, 18);
        for (Overlay overlay : Overlay.values()) {
            JCheckBox checkBox = new JCheckBox(overlay.label);
            checkBox.setOpaque(false);
            checkBox.setForeground(Theme.TEXT);
            checkBox.setMargin(new Insets(0, 0, 0, 0));
            checkBox.setBorder(BorderFactory.createEmptyBorder(2, 0, 2, 0));
            Theme.describe(checkBox, overlay.label, overlay.description);
            checkBox.addActionListener(_ -> listener.overlaysChanged());
            overlays.put(overlay, checkBox);
            JPanel row = new JPanel(new BorderLayout());
            row.setOpaque(false);
            row.add(checkBox);
            row.add(new Legend(overlay), BorderLayout.LINE_END);
            addWide(row, overlay.ordinal() == 0 ? 6 : 1);
        }
        GridBagConstraints filler = new GridBagConstraints();
        filler.gridx = 0;
        filler.weighty = 1;
        add(Box.createGlue(), filler);
    }

    private static void commitOnEnterOrExit(
            JTextField field, Supplier<String> shown, Consumer<String> commit) {
        field.addActionListener(_ -> commit.accept(field.getText()));
        field.addFocusListener(new FocusAdapter() {
            @Override
            public void focusGained(FocusEvent e) {
                field.selectAll();
            }

            @Override
            public void focusLost(FocusEvent e) {
                if (!e.isTemporary() && !field.getText().equals(shown.get())) {
                    commit.accept(field.getText());
                }
            }
        });
    }

    // Layout

    private void addHeader(String text, JComponent action, int gap) {
        JLabel label = Theme.label(text, Theme.MUTED);
        label.setFont(Theme.font(Font.BOLD, 0.92f));
        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(label);
        if (action != null) {
            header.add(action, BorderLayout.LINE_END);
        }
        addWide(header, gap);
    }

    private void addRow(String text, JComponent component, int gap) {
        JLabel label = Theme.label(text, Theme.TEXT);
        label.setPreferredSize(new Dimension(LABEL_WIDTH, label.getPreferredSize().height));
        JPanel row = new JPanel(new BorderLayout(8, 0));
        row.setOpaque(false);
        row.add(label, BorderLayout.LINE_START);
        row.add(component);
        addWide(row, gap);
    }

    private void addWide(JComponent component, int gap) {
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridx = 0;
        constraints.weightx = 1;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        constraints.insets = new Insets(gap, 0, 0, 0);
        add(component, constraints);
    }

    private static JPanel pair(JComponent first, JComponent second) {
        JPanel pair = new JPanel(new GridLayout(1, 2, 8, 0));
        pair.setOpaque(false);
        pair.add(first);
        pair.add(second);
        return pair;
    }

    private static JPanel withButtons(JTextField field, JButton previous, JButton next) {
        JPanel buttons = new JPanel(new GridLayout(1, 2, 4, 0));
        buttons.setOpaque(false);
        for (JButton button : new JButton[] { previous, next }) {
            button.setMargin(new Insets(0, 0, 0, 0));
            button.setPreferredSize(new Dimension(36, field.getPreferredSize().height + 4));
            buttons.add(button);
        }
        JPanel panel = new JPanel(new BorderLayout(6, 0));
        panel.setOpaque(false);
        panel.add(field);
        panel.add(buttons, BorderLayout.LINE_END);
        return panel;
    }

    private static JLabel value() {
        return Theme.label("–", Theme.TEXT);
    }

    // The panel fills the width of the scroll pane and scrolls only vertically.

    @Override
    public Dimension getPreferredScrollableViewportSize() {
        return getPreferredSize();
    }

    @Override
    public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) {
        return 24;
    }

    @Override
    public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
        return orientation == SwingConstants.VERTICAL ? visible.height : visible.width;
    }

    @Override
    public boolean getScrollableTracksViewportWidth() {
        return true;
    }

    @Override
    public boolean getScrollableTracksViewportHeight() {
        return getParent() != null && getParent().getHeight() > getPreferredSize().height;
    }

    private static final class StepsRenderer extends DefaultListCellRenderer {

        @Override
        public Component getListCellRendererComponent(
                JList<?> list, Object value, int index, boolean selected, boolean focused) {
            int steps = (Integer) value;
            String text = switch (steps) {
                case RenderSettings.UNRESTRICTED -> "Any";
                case 1 -> "1 (whole)";
                default -> Integer.toString(steps);
            };
            return super.getListCellRendererComponent(list, text, index, selected, focused);
        }
    }

    /** Sample of how an overlay looks on the canvas. */
    private static final class Legend extends JComponent {

        private final Overlay overlay;

        Legend(Overlay overlay) {
            this.overlay = overlay;
            setPreferredSize(new Dimension(34, 16));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D graphics = (Graphics2D) g.create();
            Theme.setHints(graphics);
            double x = getWidth() / 2.0;
            double y = getHeight() / 2.0;
            graphics.setColor(overlay.color);
            switch (overlay) {
                case PIXEL_GRID -> {
                    graphics.setStroke(new BasicStroke(1));
                    for (int i = -1; i <= 1; i++) {
                        graphics.draw(new Line2D.Double(x - 9, y + i * 5, x + 9, y + i * 5));
                        graphics.draw(new Line2D.Double(x + i * 5, y - 8, x + i * 5, y + 8));
                    }
                }
                case SAMPLES -> {
                    for (int i = -2; i <= 2; i++) {
                        for (int j = -1; j <= 1; j++) {
                            graphics.fillRect((int) x + i * 5 - 1, (int) y + j * 5 - 1, 2, 2);
                        }
                    }
                }
                case POINTS -> {
                    GlyphPainter.paintMarker(GlyphPainter.Marker.ON_CURVE, x - 7, y, graphics);
                    GlyphPainter.paintMarker(GlyphPainter.Marker.OFF_CURVE, x + 7, y, graphics);
                }
                case IMPLIED_POINTS -> GlyphPainter.paintMarker(GlyphPainter.Marker.IMPLIED, x, y, graphics);
                case POINT_INDICES -> {
                    graphics.setFont(Theme.font(Font.PLAIN, 0.9f));
                    var metrics = graphics.getFontMetrics();
                    graphics.drawString("12", (float) (x - metrics.stringWidth("12") / 2.0),
                            (float) (y + metrics.getAscent() / 2.0 - 1));
                }
                case OUTLINE, BASELINE, ADVANCE, COMPUTED_BOUNDS, DECLARED_BOUNDS -> {
                    boolean dashed = overlay == Overlay.ADVANCE || overlay == Overlay.DECLARED_BOUNDS;
                    graphics.setStroke(dashed
                            ? new BasicStroke(2, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10,
                                    new float[] { 6, 4 }, 0)
                            : new BasicStroke(2));
                    graphics.draw(new Line2D.Double(x - 13, y, x + 13, y));
                }
            }
            graphics.dispose();
        }
    }
}
