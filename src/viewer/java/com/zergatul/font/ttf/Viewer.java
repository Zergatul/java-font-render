package com.zergatul.font.ttf;

import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Desktop tool that shows how a single glyph or a line of text is rasterized.
 */
final class Viewer {

    private Viewer() {}

    /** Accepts an optional path to a font file. */
    static void main(String[] args) {
        if (args.length > 1) {
            exit("Expected at most one font file, but got " + args.length + " arguments. Quote paths with spaces.");
        }
        Path file = null;
        if (args.length == 1) {
            try {
                file = Path.of(args[0]).toAbsolutePath();
            } catch (InvalidPathException e) {
                exit("Invalid path: " + e.getMessage());
            }
        }
        Path initialFile = file;
        SwingUtilities.invokeLater(() -> {
            prepareLookAndFeel();
            ViewerFrame frame = new ViewerFrame();
            frame.setVisible(true);
            frame.openInitialFont(initialFile);
        });
    }

    /** Has to be called before creating any components. */
    static void prepareLookAndFeel() {
        Locale.setDefault(Locale.US); // All texts are in English, so number fields should match them.
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception _) {
            // The default look and feel works too.
        }
    }

    private static void exit(String message) {
        System.err.println(message);
        System.exit(2);
    }
}
