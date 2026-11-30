package com.jundfauz.aspm;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.CommonShortcuts;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.JBUI;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

/**
 * An ordered list of lines edited one item at a time: a Remove button per row, plus a single-line
 * input with Add. The same editing model as the ASPM desktop Settings dialog.
 */
final class AspmListEditor extends JPanel {
    private final List<String> items = new ArrayList<>();
    private final JPanel rows = new AspmUi.WidthTrackingPanel();
    private final JBTextField input = new JBTextField();
    private final JButton addButton = new JButton("Add");
    private final JBLabel message = new JBLabel(" ");
    private final String emptyText;

    AspmListEditor(String placeholder, String emptyText) {
        super(new BorderLayout(0, JBUI.scale(6)));
        this.emptyText = emptyText;

        rows.setLayout(new BoxLayout(rows, BoxLayout.Y_AXIS));
        rows.setBorder(JBUI.Borders.empty(4, 8));
        JBScrollPane scroll = new JBScrollPane(rows);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.setPreferredSize(new Dimension(JBUI.scale(420), JBUI.scale(200)));
        add(scroll, BorderLayout.CENTER);

        input.getEmptyText().setText(placeholder);
        input.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { onTyped(); }
            @Override public void removeUpdate(DocumentEvent e) { onTyped(); }
            @Override public void changedUpdate(DocumentEvent e) { onTyped(); }
        });
        addButton.addActionListener(e -> addPending());
        addButton.setEnabled(false);

        JPanel addRow = new JPanel(new BorderLayout(JBUI.scale(6), 0));
        addRow.add(input, BorderLayout.CENTER);
        addRow.add(addButton, BorderLayout.EAST);

        message.setForeground(JBColor.GRAY);
        JPanel bottom = new JPanel(new BorderLayout(0, JBUI.scale(2)));
        bottom.add(addRow, BorderLayout.NORTH);
        bottom.add(message, BorderLayout.SOUTH);
        add(bottom, BorderLayout.SOUTH);

        rebuild();
    }

    JComponent getInput() {
        return input;
    }

    /** Makes Enter in the input add the line instead of pressing the dialog's default button. */
    void addOnEnter(Disposable parent) {
        DumbAwareAction.create(e -> addPending())
                .registerCustomShortcutSet(CommonShortcuts.ENTER, input, parent);
    }

    void setItems(List<String> next) {
        items.clear();
        items.addAll(next);
        input.setText("");
        message.setText(" ");
        rebuild();
    }

    /** Moves the typed line to the end of the list; a line already listed is not added twice. */
    void addPending() {
        String typed = input.getText().trim();
        if (typed.isEmpty()) return;
        boolean duplicate = items.contains(typed);
        if (!duplicate) items.add(typed);
        input.setText("");
        message.setText(duplicate ? "Already in the list: " + typed : " ");
        if (!duplicate) {
            rebuild();
            SwingUtilities.invokeLater(() ->
                    rows.scrollRectToVisible(new Rectangle(0, rows.getHeight() - 1, 1, 1)));
        }
    }

    /** The lines to save, including text still in the input so saving never drops it silently. */
    List<String> getItemsIncludingPending() {
        List<String> out = new ArrayList<>(items);
        String typed = input.getText().trim();
        if (!typed.isEmpty() && !out.contains(typed)) out.add(typed);
        return out;
    }

    private void onTyped() {
        boolean hasText = !input.getText().trim().isEmpty();
        addButton.setEnabled(hasText);
        if (hasText) message.setText(" ");
    }

    private void removeItem(int index) {
        items.remove(index);
        message.setText(" ");
        rebuild();
    }

    private void rebuild() {
        rows.removeAll();
        if (items.isEmpty()) {
            JBLabel empty = new JBLabel(emptyText);
            empty.setForeground(JBColor.GRAY);
            empty.setAlignmentX(Component.LEFT_ALIGNMENT);
            rows.add(empty);
        }
        for (int i = 0; i < items.size(); i++) {
            int index = i;
            String item = items.get(i);
            JPanel row = new JPanel(new BorderLayout(JBUI.scale(8), 0)) {
                @Override
                public Dimension getMaximumSize() {
                    return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
                }
            };
            row.setOpaque(false);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            row.setBorder(JBUI.Borders.empty(1, 0));

            JBLabel label = new JBLabel(item);
            label.setFont(new Font(Font.MONOSPACED, Font.PLAIN, label.getFont().getSize()));
            label.setToolTipText(item);
            // Lets a long line truncate instead of pushing the Remove button out of view.
            label.setMinimumSize(new Dimension(0, 0));
            row.add(label, BorderLayout.CENTER);

            JButton removeButton = new JButton("Remove");
            removeButton.setOpaque(false);
            removeButton.getAccessibleContext().setAccessibleName("Remove " + item);
            removeButton.addActionListener(e -> removeItem(index));
            row.add(removeButton, BorderLayout.EAST);
            rows.add(row);
        }
        rows.revalidate();
        rows.repaint();
    }
}
