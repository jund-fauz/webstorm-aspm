package com.jundfauz.aspm;

import com.intellij.util.ui.JBUI;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;

/** Small plain-Swing layout pieces shared by the tool window and dialogs. */
final class AspmUi {
    private AspmUi() {}

    /** A project card: the title alone at the top left, then nothing but its buttons in an even grid. */
    static JPanel projectCard(JComponent title, JButton... buttons) {
        JPanel card = new JPanel(new BorderLayout(0, JBUI.scale(8))) {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        card.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel grid = new JPanel(new ButtonGridLayout(4, JBUI.scale(4)));
        grid.setOpaque(false);
        for (JButton button : buttons) {
            // Opaque buttons paint a box of the default background behind their rounded shape.
            button.setOpaque(false);
            grid.add(button);
        }
        // The row count depends on the width, so the height has to be asked again after a resize.
        grid.addComponentListener(new ComponentAdapter() {
            @Override
            public void componentResized(ComponentEvent e) {
                grid.revalidate();
            }
        });

        card.add(title, BorderLayout.NORTH);
        card.add(grid, BorderLayout.CENTER);
        return card;
    }

    /** Equal-sized cells in {@code maxColumns} columns, halving the columns while they don't fit. */
    static final class ButtonGridLayout implements LayoutManager {
        private final int maxColumns;
        private final int gap;

        ButtonGridLayout(int maxColumns, int gap) {
            this.maxColumns = maxColumns;
            this.gap = gap;
        }

        private static Dimension cell(Container parent) {
            Dimension cell = new Dimension();
            for (Component c : parent.getComponents()) {
                Dimension d = c.getPreferredSize();
                cell.width = Math.max(cell.width, d.width);
                cell.height = Math.max(cell.height, d.height);
            }
            return cell;
        }

        private int columns(int width, int cellWidth) {
            int columns = maxColumns;
            while (columns > 1 && width > 0 && columns * cellWidth + (columns - 1) * gap > width) {
                columns /= 2;
            }
            return columns;
        }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            Dimension cell = cell(parent);
            int columns = columns(parent.getWidth(), cell.width);
            int rows = (parent.getComponentCount() + columns - 1) / columns;
            return new Dimension(
                    columns * cell.width + (columns - 1) * gap,
                    rows * cell.height + Math.max(0, rows - 1) * gap);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return new Dimension(cell(parent).width, preferredLayoutSize(parent).height);
        }

        @Override
        public void layoutContainer(Container parent) {
            Dimension cell = cell(parent);
            int columns = columns(parent.getWidth(), cell.width);
            int fitted = (parent.getWidth() - (columns - 1) * gap) / columns;
            // Fill narrow panels, but don't stretch buttons across a very wide one.
            int width = Math.min(fitted, cell.width + JBUI.scale(32));
            for (int i = 0; i < parent.getComponentCount(); i++) {
                parent.getComponent(i).setBounds(
                        (i % columns) * (width + gap),
                        (i / columns) * (cell.height + gap),
                        width,
                        cell.height);
            }
        }

        @Override public void addLayoutComponent(String name, Component comp) {}
        @Override public void removeLayoutComponent(Component comp) {}
    }

    /** A scroll pane view that follows the viewport's width, so its content wraps instead of clipping. */
    static final class WidthTrackingPanel extends JPanel implements Scrollable {
        @Override public Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 16; }
        @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) { return visible.height; }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }
}
