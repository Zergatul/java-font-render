package com.zergatul.font.ttf;

import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.KeyStroke;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.KeyEvent;

/**
 * Compares a glyph with and without hinting, and shows its TrueType instructions. It does not block the main window and
 * follows its glyph and size while it is open.
 */
final class HintDialog extends JDialog {

    private final HintPanel panel;

    /** @param task runs everything that takes time */
    HintDialog(Window owner, LatestTask task) {
        super(owner, "Hinting", Dialog.ModalityType.MODELESS);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        getRootPane().registerKeyboardAction(
                _ -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        panel = new HintPanel(task, HintedRasterizer::find);
        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        panel.setPreferredSize(new Dimension(Math.min(1100, screen.width - 80), Math.min(800, screen.height - 120)));
        setContentPane(panel);
        setMinimumSize(new Dimension(680, 520));
        pack();
    }

    /** Shows another glyph, see {@link HintPanel#show}. */
    void show(ViewerFont font, int glyphId, RenderSettings settings, boolean isDefaultInstance) {
        panel.show(font, glyphId, settings, isDefaultInstance);
    }

    @Override
    public void dispose() {
        panel.close();
        super.dispose();
    }
}
