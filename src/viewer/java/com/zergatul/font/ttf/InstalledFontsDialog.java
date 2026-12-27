package com.zergatul.font.ttf;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Window;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Lets the user pick one of the installed font files by its name.
 */
final class InstalledFontsDialog extends JDialog {

    private final List<Path> fonts;
    private final JTextField filter = new JTextField();
    private final JList<Path> list = new JList<>();
    private final JLabel count = Theme.label("", Theme.MUTED);
    private final JButton open = new JButton("Open");
    private Path chosen;

    /** Blocks until the user chooses a font or closes the dialog. */
    static Optional<Path> choose(Window owner, List<Path> fonts, Path current) {
        InstalledFontsDialog dialog = new InstalledFontsDialog(owner, fonts, current);
        dialog.setLocationRelativeTo(owner);
        dialog.setVisible(true);
        return Optional.ofNullable(dialog.chosen);
    }

    InstalledFontsDialog(Window owner, List<Path> fonts, Path current) {
        super(owner, "Installed font files", Dialog.ModalityType.APPLICATION_MODAL);
        this.fonts = fonts;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        Theme.describe(filter, "Filter by file name", "Part of a file name");
        filter.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                update(list.getSelectedValue());
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                update(list.getSelectedValue());
            }

            @Override
            public void changedUpdate(DocumentEvent e) {}
        });
        filter.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                int direction = switch (e.getKeyCode()) {
                    case KeyEvent.VK_DOWN -> 1;
                    case KeyEvent.VK_UP -> -1;
                    default -> 0;
                };
                if (direction != 0) {
                    select(list.getSelectedIndex() + direction);
                    e.consume();
                }
            }
        });

        list.getAccessibleContext().setAccessibleName("Font files");
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new FileRenderer());
        list.addListSelectionListener(_ -> open.setEnabled(!list.isSelectionEmpty()));
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int index = list.locationToIndex(e.getPoint());
                if (e.getClickCount() == 2 && index >= 0 && list.getCellBounds(index, index).contains(e.getPoint())) {
                    accept();
                }
            }
        });
        open.addActionListener(_ -> accept());
        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(_ -> dispose());
        getRootPane().setDefaultButton(open);
        getRootPane().registerKeyboardAction(
                _ -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        JPanel top = new JPanel(new BorderLayout(10, 0));
        top.add(new JLabel("Filter"), BorderLayout.LINE_START);
        top.add(filter);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING, 8, 0));
        buttons.add(open);
        buttons.add(cancel);
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(count);
        bottom.add(buttons, BorderLayout.LINE_END);
        JPanel content = new JPanel(new BorderLayout(0, 10));
        content.setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
        content.add(top, BorderLayout.PAGE_START);
        content.add(scroll);
        content.add(bottom, BorderLayout.PAGE_END);
        content.setPreferredSize(new Dimension(420, 440));
        setContentPane(content);
        update(current);
        pack();
    }

    private void update(Path selected) {
        List<Path> matching = InstalledFonts.filter(fonts, filter.getText());
        list.setListData(matching.toArray(Path[]::new));
        select(Math.max(matching.indexOf(selected), 0));
        open.setEnabled(!matching.isEmpty());
        count.setText(matching.size() + (matching.size() == 1 ? " file" : " files"));
    }

    private void select(int index) {
        if (index >= 0 && index < list.getModel().getSize()) {
            list.setSelectedIndex(index);
            list.ensureIndexIsVisible(index);
        }
    }

    private void accept() {
        chosen = list.getSelectedValue();
        if (chosen != null) {
            dispose();
        }
    }

    private static final class FileRenderer extends DefaultListCellRenderer {

        @Override
        public Component getListCellRendererComponent(
                JList<?> list, Object value, int index, boolean selected, boolean focused) {
            Path path = (Path) value;
            super.getListCellRendererComponent(list, path.getFileName().toString(), index, selected, focused);
            setBorder(BorderFactory.createEmptyBorder(3, 8, 3, 8));
            setToolTipText(path.toString());
            return this;
        }
    }
}
