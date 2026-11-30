package com.jundfauz.aspm;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.content.Content;
import com.intellij.ui.content.ContentFactory;
import com.intellij.util.ui.JBUI;
import com.jundfauz.aspm.AspmModels.*;
import org.jetbrains.annotations.NotNull;

import javax.swing.*;
import java.awt.*;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Dockable ASPM Tool Window inside WebStorm.
 * Thin UI layer: displays live state from the running ASPM Windows app and forwards all actions to it.
 */
public final class AspmToolWindowFactory implements ToolWindowFactory, DumbAware {

    @Override
    public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
        AspmPanel panel = new AspmPanel(project);
        Content content = ContentFactory.getInstance().createContent(panel, "", false);
        Disposer.register(content, panel);
        toolWindow.getContentManager().addContent(content);
    }

    private static final class AspmPanel extends JPanel implements AspmClientService.Listener, Disposable {
        private static final Color PIN_TEAL = new JBColor(new Color(0x16, 0xa0, 0x85), new Color(0x1a, 0xbc, 0x9c));
        private static final Color OK_GREEN = new JBColor(new Color(0x27, 0xae, 0x60), new Color(0x2e, 0xcc, 0x71));
        private static final Color ERR_RED = new JBColor(new Color(0xc0, 0x39, 0x2b), new Color(0xe7, 0x4c, 0x3c));
        private static final Color CURRENT_BG = new JBColor(new Color(0xe8, 0xf4, 0xfd), new Color(0x23, 0x34, 0x45));
        private static final Color PROMPT_BG = new JBColor(new Color(0xff, 0xf3, 0xcd), new Color(0x4a, 0x3b, 0x15));

        private final Project ideProject;
        private final AspmClientService client = AspmClientService.getInstance();

        private final JBLabel statusLabel = new JBLabel();
        private final JButton openAspmBtn = new JButton("Open ASPM");
        private final JButton setPathBtn = new JButton("Set Path...");
        private final JButton addBtn = new JButton("Add Project");
        private final JButton settingsBtn = new JButton("Settings");
        private final JButton refreshBtn = new JButton("Refresh");

        private final JPanel promptBanner = new JPanel(new BorderLayout(8, 0));
        private final JBLabel promptLabel = new JBLabel();
        private final JButton promptAnswerBtn = new JButton("Answer Prompt...");

        private final JPanel listContainer = new JPanel();
        private final JTextArea logArea = new JTextArea();

        AspmPanel(Project ideProject) {
            super(new BorderLayout());
            this.ideProject = ideProject;

            // ---- Top bar ----
            JPanel header = new JPanel();
            header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
            header.setBorder(JBUI.Borders.empty(6, 8, 4, 8));

            JPanel statusRow = new JPanel(new BorderLayout(6, 0));
            statusRow.setAlignmentX(Component.LEFT_ALIGNMENT);
            statusLabel.setFont(statusLabel.getFont().deriveFont(Font.BOLD, 12f));
            statusRow.add(statusLabel, BorderLayout.CENTER);

            JPanel launchBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
            launchBtns.setOpaque(false);
            openAspmBtn.addActionListener(e -> {
                AspmLauncher.launch(ideProject);
                client.triggerReconnectNow();
            });
            setPathBtn.addActionListener(e -> AspmLauncher.chooseExePath(ideProject));
            launchBtns.add(openAspmBtn);
            launchBtns.add(setPathBtn);
            statusRow.add(launchBtns, BorderLayout.EAST);
            header.add(statusRow);

            JPanel actionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 4));
            actionRow.setAlignmentX(Component.LEFT_ALIGNMENT);
            addBtn.addActionListener(e -> AspmDialogs.showAddOrEditDialog(ideProject, null));
            settingsBtn.addActionListener(e -> AspmDialogs.showSettingsDialog(ideProject));
            refreshBtn.addActionListener(e -> client.sendRefresh()
                    .thenAccept(r -> AspmDialogs.handleCmdResult(ideProject, "Refresh Error", r)));
            actionRow.add(addBtn);
            actionRow.add(settingsBtn);
            actionRow.add(refreshBtn);
            header.add(actionRow);

            // Pending push prompt banner
            promptBanner.setBackground(PROMPT_BG);
            promptBanner.setOpaque(true);
            promptBanner.setBorder(JBUI.Borders.empty(6, 8));
            promptBanner.setAlignmentX(Component.LEFT_ALIGNMENT);
            promptBanner.add(promptLabel, BorderLayout.CENTER);
            promptAnswerBtn.addActionListener(e -> AspmDialogs.showPushPromptDialog(ideProject, client.getActivePrompt()));
            promptBanner.add(promptAnswerBtn, BorderLayout.EAST);
            promptBanner.setVisible(false);
            header.add(promptBanner);

            add(header, BorderLayout.NORTH);

            // ---- Center split: project list + log ----
            listContainer.setLayout(new BoxLayout(listContainer, BoxLayout.Y_AXIS));
            listContainer.setBorder(JBUI.Borders.empty(4, 6));
            JBScrollPane listScroll = new JBScrollPane(listContainer);
            listScroll.getVerticalScrollBar().setUnitIncrement(16);

            JPanel logPanel = new JPanel(new BorderLayout());
            JPanel logHeader = new JPanel(new BorderLayout());
            logHeader.setBorder(JBUI.Borders.empty(2, 8));
            JBLabel logTitle = new JBLabel("ASPM Log");
            logTitle.setFont(logTitle.getFont().deriveFont(Font.BOLD, 11.5f));
            logTitle.setForeground(JBColor.GRAY);
            JButton clearBtn = new JButton("Clear");
            clearBtn.setFont(clearBtn.getFont().deriveFont(11f));
            clearBtn.addActionListener(e -> client.clearLocalLog());
            logHeader.add(logTitle, BorderLayout.WEST);
            logHeader.add(clearBtn, BorderLayout.EAST);
            logPanel.add(logHeader, BorderLayout.NORTH);

            logArea.setEditable(false);
            logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            logArea.setLineWrap(true);
            logArea.setWrapStyleWord(true);
            logPanel.add(new JBScrollPane(logArea), BorderLayout.CENTER);

            JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, listScroll, logPanel);
            split.setResizeWeight(0.28);
            split.setDividerSize(5);
            add(split, BorderLayout.CENTER);

            client.addListener(this);
            refreshUi();
            logArea.setText(client.getLogText());
            scrollLogToBottom();
        }

        private void refreshUi() {
            boolean connected = client.isConnected();
            StateSnapshot state = client.getState();
            PushPromptData prompt = client.getActivePrompt();

            if (!connected) {
                statusLabel.setText("ASPM: Not running");
                statusLabel.setForeground(ERR_RED);
            } else {
                String chrome = state.bridgeStatus != null && !state.bridgeStatus.isBlank()
                        ? state.bridgeStatus
                        : (state.chromeCount > 0 ? "Chrome: connected (" + state.chromeCount + ")" : "Chrome: not connected");
                statusLabel.setText("ASPM: Connected  •  " + chrome);
                statusLabel.setForeground(state.chromeCount > 0 ? OK_GREEN : JBColor.foreground());
            }

            openAspmBtn.setVisible(!connected);
            setPathBtn.setVisible(!connected);
            addBtn.setEnabled(connected);
            settingsBtn.setEnabled(connected);
            refreshBtn.setEnabled(connected);

            if (connected && prompt != null) {
                promptLabel.setText("Waiting for answer: " + prompt.title + " (" + prompt.name + ")");
                promptBanner.setVisible(true);
            } else {
                promptBanner.setVisible(false);
            }

            rebuildProjectList(connected, state);
            revalidate();
            repaint();
        }

        private void rebuildProjectList(boolean connected, StateSnapshot state) {
            listContainer.removeAll();
            if (!connected) {
                JPanel offline = new JPanel();
                offline.setLayout(new BoxLayout(offline, BoxLayout.Y_AXIS));
                offline.setBorder(JBUI.Borders.empty(18, 12));
                offline.setAlignmentX(Component.LEFT_ALIGNMENT);

                JBLabel msg = new JBLabel("<html><b>ASPM Windows app is not running.</b><br/>"
                        + "This plugin delegates all actions to the single ASPM Windows service.<br/>"
                        + "Click <b>Open ASPM</b> above to launch it — connection resumes automatically.</html>");
                msg.setForeground(JBColor.GRAY);
                msg.setAlignmentX(Component.LEFT_ALIGNMENT);
                offline.add(msg);
                listContainer.add(offline);
                return;
            }

            String basePath = ideProject.getBasePath();
            ProjectItem current = client.findProjectForBasePath(basePath);
            Set<String> cloning = new HashSet<>(state.cloning != null ? state.cloning : List.of());

            if (current == null) {
                JPanel missing = new JPanel();
                missing.setLayout(new BoxLayout(missing, BoxLayout.Y_AXIS));
                missing.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(JBColor.border(), 1),
                        JBUI.Borders.empty(12, 12)
                ));
                missing.setAlignmentX(Component.LEFT_ALIGNMENT);

                JBLabel title = new JBLabel("Project ini tidak ada di list ASPM.");
                title.setFont(title.getFont().deriveFont(Font.BOLD));
                title.setAlignmentX(Component.LEFT_ALIGNMENT);
                missing.add(title);

                if (basePath != null && !basePath.isBlank()) {
                    JBLabel pathLbl = new JBLabel(basePath.replace('/', '\\'));
                    pathLbl.setForeground(JBColor.GRAY);
                    pathLbl.setFont(pathLbl.getFont().deriveFont(11.5f));
                    pathLbl.setBorder(JBUI.Borders.empty(4, 0, 6, 0));
                    pathLbl.setAlignmentX(Component.LEFT_ALIGNMENT);
                    missing.add(pathLbl);
                }

                JBLabel hint = new JBLabel("<html>Klik <b>Add Project</b> di atas untuk mendaftarkannya ke ASPM.</html>");
                hint.setForeground(JBColor.GRAY);
                hint.setAlignmentX(Component.LEFT_ALIGNMENT);
                missing.add(hint);

                missing.setMaximumSize(new Dimension(Integer.MAX_VALUE, missing.getPreferredSize().height));
                listContainer.add(missing);
            } else if (current.archived) {
                listContainer.add(buildArchivedCard(current));
            } else {
                listContainer.add(buildActiveCard(current, cloning.contains(current.path)));
            }

            listContainer.add(Box.createVerticalGlue());
        }

        private JPanel buildActiveCard(ProjectItem p, boolean isCloning) {
            JPanel card = new JPanel();
            card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
            card.setAlignmentX(Component.LEFT_ALIGNMENT);
            card.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(JBColor.border(), 1),
                    JBUI.Borders.empty(6, 8)
            ));
            card.setBackground(CURRENT_BG);
            card.setOpaque(true);

            // Line 1: Pin button + Name + Current badge
            JPanel top = new JPanel(new BorderLayout(6, 0));
            top.setOpaque(false);
            top.setAlignmentX(Component.LEFT_ALIGNMENT);

            JButton pinBtn = compactButton(p.pinned ? "Pinned" : "Pin");
            if (p.pinned) {
                pinBtn.setForeground(PIN_TEAL);
                pinBtn.setFont(pinBtn.getFont().deriveFont(Font.BOLD));
                pinBtn.setToolTipText("Pinned to top & excluded from archive. Click to unpin.");
            } else {
                pinBtn.setToolTipText("Pin script to top & exclude from archive");
            }
            pinBtn.addActionListener(e -> client.sendTogglePin(p)
                    .thenAccept(r -> AspmDialogs.handleCmdResult(ideProject, "Pin Error", r)));
            top.add(pinBtn, BorderLayout.WEST);

            JBLabel nameLbl = new JBLabel(p.displayName());
            nameLbl.setFont(nameLbl.getFont().deriveFont(Font.BOLD));
            nameLbl.setToolTipText(p.path);
            top.add(nameLbl, BorderLayout.CENTER);
            card.add(top);

            // Path subtitle
            JBLabel pathLbl = new JBLabel(p.path);
            pathLbl.setForeground(JBColor.GRAY);
            pathLbl.setFont(pathLbl.getFont().deriveFont(11f));
            pathLbl.setAlignmentX(Component.LEFT_ALIGNMENT);
            pathLbl.setBorder(JBUI.Borders.empty(2, 0, 4, 0));
            card.add(pathLbl);

            // Line 2: All ASPM actions except Open WebStorm
            JPanel btns = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
            btns.setOpaque(false);
            btns.setAlignmentX(Component.LEFT_ALIGNMENT);

            JButton cloneBtn = compactButton(isCloning ? "Cloning..." : "Clone Ulang");
            cloneBtn.setEnabled(!isCloning);
            cloneBtn.addActionListener(e -> client.sendClone(p)
                    .thenAccept(r -> AspmDialogs.handleCmdResult(ideProject, "Clone Error", r)));

            JButton pushBtn = compactButton("Push");
            pushBtn.addActionListener(e -> client.sendPush(p)
                    .thenAccept(r -> AspmDialogs.handleCmdResult(ideProject, "Push Error", r)));

            JButton runBtn = compactButton("Run");
            runBtn.addActionListener(e -> AspmDialogs.showRunDialog(ideProject, p));

            JButton editBtn = compactButton("Edit");
            editBtn.addActionListener(e -> AspmDialogs.showAddOrEditDialog(ideProject, p));

            JButton archiveBtn = compactButton("Archive");
            archiveBtn.setEnabled(!isCloning && !p.pinned);
            archiveBtn.setToolTipText(p.pinned ? "Pinned scripts cannot be archived" : "Move to Archived section");
            archiveBtn.addActionListener(e -> client.sendArchive(p)
                    .thenAccept(r -> AspmDialogs.handleCmdResult(ideProject, "Archive Error", r)));

            JButton delBtn = compactButton("Del");
            delBtn.setForeground(ERR_RED);
            delBtn.addActionListener(e -> AspmDialogs.confirmAndDelete(ideProject, p));

            btns.add(cloneBtn);
            btns.add(pushBtn);
            btns.add(runBtn);
            btns.add(editBtn);
            btns.add(archiveBtn);
            btns.add(delBtn);
            card.add(btns);

            card.setMaximumSize(new Dimension(Integer.MAX_VALUE, card.getPreferredSize().height));
            return card;
        }

        private JPanel buildArchivedCard(ProjectItem p) {
            JPanel card = new JPanel(new BorderLayout(6, 2));
            card.setAlignmentX(Component.LEFT_ALIGNMENT);
            card.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(JBColor.border(), 1),
                    JBUI.Borders.empty(4, 7)
            ));

            String age = AspmModels.formatAge(p.archived_at);
            if (age == null) age = AspmModels.formatAge(p.last_touched);
            String label = p.displayName() + (age != null ? "  [archived " + age + "]" : "");

            JPanel left = new JPanel();
            left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
            left.setOpaque(false);
            JBLabel nameLbl = new JBLabel(label);
            nameLbl.setForeground(JBColor.GRAY);
            JBLabel pathLbl = new JBLabel(p.path);
            pathLbl.setForeground(JBColor.GRAY);
            pathLbl.setFont(pathLbl.getFont().deriveFont(11f));
            left.add(nameLbl);
            left.add(pathLbl);
            card.add(left, BorderLayout.CENTER);

            JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
            right.setOpaque(false);
            JButton restoreBtn = compactButton("Restore");
            restoreBtn.addActionListener(e -> client.sendRestore(p)
                    .thenAccept(r -> AspmDialogs.handleCmdResult(ideProject, "Restore Error", r)));
            JButton delBtn = compactButton("Del");
            delBtn.setForeground(ERR_RED);
            delBtn.addActionListener(e -> AspmDialogs.confirmAndDelete(ideProject, p));
            right.add(restoreBtn);
            right.add(delBtn);
            card.add(right, BorderLayout.EAST);

            card.setMaximumSize(new Dimension(Integer.MAX_VALUE, card.getPreferredSize().height));
            return card;
        }

        private static JButton compactButton(String text) {
            JButton b = new JButton(text);
            b.setMargin(JBUI.insets(2, 6));
            b.setFont(b.getFont().deriveFont(11.5f));
            return b;
        }

        private void scrollLogToBottom() {
            logArea.setCaretPosition(logArea.getDocument().getLength());
        }

        // ---- AspmClientService.Listener ----

        @Override
        public void onConnectionChanged(boolean connected) {
            ApplicationManager.getApplication().invokeLater(this::refreshUi);
        }

        @Override
        public void onStateUpdated(StateSnapshot state) {
            ApplicationManager.getApplication().invokeLater(this::refreshUi);
        }

        @Override
        public void onLogReplaced(String fullText) {
            ApplicationManager.getApplication().invokeLater(() -> {
                logArea.setText(fullText);
                scrollLogToBottom();
            });
        }

        @Override
        public void onLogAppended(String line) {
            ApplicationManager.getApplication().invokeLater(() -> {
                logArea.append(line);
                scrollLogToBottom();
            });
        }

        @Override
        public void onPushPrompt(PushPromptData prompt) {
            ApplicationManager.getApplication().invokeLater(this::refreshUi);
        }

        @Override
        public void onPushPromptCleared() {
            ApplicationManager.getApplication().invokeLater(this::refreshUi);
        }

        @Override
        public void dispose() {
            client.removeListener(this);
        }
    }
}
