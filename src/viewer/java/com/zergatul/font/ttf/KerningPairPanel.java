package com.zergatul.font.ttf;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import java.awt.BorderLayout;
import java.awt.Font;
import java.awt.Insets;
import java.util.Locale;
import java.util.Optional;

/**
 * Explains the selected kerning pair of a line. It is only visible if the kerning lists any pair of the line.
 */
final class KerningPairPanel extends JPanel {

    private final JLabel title = Theme.label("KERNING PAIR", Theme.MUTED);
    private final JButton previous = new JButton("‹");
    private final JButton next = new JButton("›");
    private final JTextArea summary = ControlPanel.note(1);
    private final JTextArea details = ControlPanel.note(1);
    private final JButton zoom = new JButton("Zoom to pair");

    KerningPairPanel(ControlPanel.Listener listener) {
        super(new BorderLayout(0, 4));
        setOpaque(false);
        title.setFont(Theme.font(Font.BOLD, 0.92f));
        Theme.describe(previous, "Previous kerning pair", "Previous adjusted pair in the line (Alt+Shift+Left)");
        Theme.describe(next, "Next kerning pair", "Next adjusted pair in the line (Alt+Shift+Right)");
        previous.addActionListener(_ -> listener.kerningPairStepped(-1));
        next.addActionListener(_ -> listener.kerningPairStepped(1));
        Theme.describe(zoom, "Zoom to pair", "Show both glyphs as large as possible");
        zoom.setMargin(new Insets(2, 8, 2, 8));
        zoom.addActionListener(_ -> listener.kerningPairZoomed());

        JPanel header = new JPanel(new BorderLayout());
        header.setOpaque(false);
        header.add(title);
        header.add(ControlPanel.buttons(previous, next), BorderLayout.LINE_END);
        summary.setForeground(Theme.TEXT);
        details.setForeground(Theme.TEXT);
        JPanel texts = new JPanel(new BorderLayout(0, 4));
        texts.setOpaque(false);
        texts.add(summary, BorderLayout.PAGE_START);
        texts.add(details);
        add(header, BorderLayout.PAGE_START);
        add(texts);
        add(zoom, BorderLayout.PAGE_END);
        show(null, Optional.empty());
    }

    /** Shows a pair of the line, which can be null if there is none. */
    void show(TextRender render, Optional<KerningPair> pair) {
        setVisible(render != null && !render.pairs().isEmpty());
        if (!isVisible()) {
            return;
        }
        int adjusted = render.adjustedPairs().size();
        previous.setEnabled(render.nextAdjustedPair(pair, -1).isPresent());
        next.setEnabled(render.nextAdjustedPair(pair, 1).isPresent());
        zoom.setVisible(pair.isPresent());
        details.setVisible(pair.isPresent());
        int index = pair.map(render.adjustedPairs()::indexOf).orElse(-1);
        title.setText(index >= 0
                ? String.format(Locale.US, "KERNING PAIR %,d OF %,d", index + 1, adjusted)
                : "KERNING PAIR");
        summary.setText(pair.map(selected -> KerningText.summary(render, selected)).orElse(adjusted == 0
                ? "All pairs in this line have zero values."
                : String.format(Locale.US, "Click a glyph, or step through the adjusted pairs (%,d).", adjusted)));
        summary.setFont(Theme.font(pair.isPresent() ? Font.BOLD : Font.PLAIN, 1));
        details.setText(pair.map(selected -> KerningText.details(render, selected)).orElse(""));
    }
}
