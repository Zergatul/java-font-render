package com.zergatul.font.ttf;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.util.Arrays;

/**
 * Places components next to each other and continues in another row where the width is not enough. Unlike
 * {@code FlowLayout}, the preferred height takes the current width into account, and there are no gaps at the sides.
 * The parent has to set the width before it asks for the height, as {@code BorderLayout} does.
 */
final class WrapLayout implements LayoutManager {

    private final int gapX;
    private final int gapY;

    WrapLayout(int gapX, int gapY) {
        this.gapX = gapX;
        this.gapY = gapY;
    }

    @Override
    public void layoutContainer(Container parent) {
        arrange(parent, true);
    }

    @Override
    public Dimension preferredLayoutSize(Container parent) {
        return arrange(parent, false);
    }

    @Override
    public Dimension minimumLayoutSize(Container parent) {
        return arrange(parent, false);
    }

    private Dimension arrange(Container parent, boolean moves) {
        synchronized (parent.getTreeLock()) {
            Insets insets = parent.getInsets();
            int available = parent.getWidth() == 0
                    ? Integer.MAX_VALUE : parent.getWidth() - insets.left - insets.right;
            int width = 0;
            int y = insets.top;
            int count = parent.getComponentCount();
            for (int first = 0; first < count; ) {
                // Every row has at least one component, even if it is too wide.
                int end = first;
                int rowWidth = 0;
                int rowHeight = 0;
                while (end < count) {
                    Dimension size = parent.getComponent(end).getPreferredSize();
                    int next = end == first ? size.width : rowWidth + gapX + size.width;
                    if (end > first && next > available) {
                        break;
                    }
                    rowWidth = next;
                    rowHeight = Math.max(rowHeight, size.height);
                    end++;
                }
                if (moves) {
                    int x = insets.left;
                    for (Component component : Arrays.copyOfRange(parent.getComponents(), first, end)) {
                        Dimension size = component.getPreferredSize();
                        component.setBounds(x, y + (rowHeight - size.height) / 2,
                                Math.min(size.width, available), size.height);
                        x += size.width + gapX;
                    }
                }
                width = Math.max(width, rowWidth);
                y += rowHeight + (end < count ? gapY : 0);
                first = end;
            }
            return new Dimension(width + insets.left + insets.right, y + insets.bottom);
        }
    }

    @Override
    public void addLayoutComponent(String name, Component component) {}

    @Override
    public void removeLayoutComponent(Component component) {}
}
