package com.zergatul.font.ttf;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.UIManager;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.util.Map;

/**
 * Colors and fonts shared by the parts of the viewer.
 */
final class Theme {

    static final Color PAPER = Color.WHITE;
    static final Color INK = new Color(0x27303D);
    static final Color PANEL = new Color(0xF6F8FA);
    static final Color BORDER = new Color(0xD5DCE4);
    static final Color TEXT = new Color(0x1C2430);
    static final Color MUTED = new Color(0x586474);
    static final Color WARNING = new Color(0x8A4B00);
    static final Color WARNING_BACKGROUND = new Color(0xFFF4DC);
    static final Color ERROR = new Color(0xB3261E);
    static final Color ERROR_BACKGROUND = new Color(0xFDECEA);

    private Theme() {}

    static Font font(int style, float relativeSize) {
        Font base = UIManager.getFont("Label.font");
        return base.deriveFont(style, base.getSize2D() * relativeSize);
    }

    static JLabel label(String text, Color color) {
        JLabel label = new JLabel(text);
        label.setForeground(color);
        return label;
    }

    /** Names a control for assistive technologies and shows a tooltip. */
    static <T extends JComponent> T describe(T component, String name, String tooltip) {
        component.getAccessibleContext().setAccessibleName(name);
        component.setToolTipText(tooltip);
        return component;
    }

    /** Enables smooth and exactly positioned shapes, and the text rendering used by the rest of the desktop. */
    static void setHints(Graphics2D graphics) {
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        Object desktopHints = Toolkit.getDefaultToolkit().getDesktopProperty("awt.font.desktophints");
        if (desktopHints instanceof Map<?, ?> hints) {
            graphics.addRenderingHints(hints);
        } else {
            graphics.setRenderingHint(
                    RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        }
    }
}
