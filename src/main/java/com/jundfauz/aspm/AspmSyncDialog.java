package com.jundfauz.aspm;

import com.intellij.diff.DiffContentFactory;
import com.intellij.diff.DiffManager;
import com.intellij.diff.chains.SimpleDiffRequestChain;
import com.intellij.diff.contents.DiffContent;
import com.intellij.diff.requests.DiffRequest;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import com.jundfauz.aspm.AspmModels.*;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

/**
 * Git-like view of one project: files that differ between the local folder and Google, shown in
 * the IDE's diff viewer (the local side is editable), plus Merge / Stash / Discard / Pull / Push.
 * All work happens in the ASPM desktop app; this dialog only asks for it and shows the result.
 */
final class AspmSyncDialog extends DialogWrapper implements AspmClientService.Listener {
    private final Project ideProject;
    private final ProjectItem item;
    private final AspmClientService client = AspmClientService.getInstance();

    private final JBLabel statusLabel = new JBLabel(" ");
    private final DefaultListModel<DiffFile> fileModel = new DefaultListModel<>();
    private final JBList<DiffFile> fileList = new JBList<>(fileModel);

    private final JButton refreshBtn = new JButton("Refresh");
    private final JButton showDiffBtn = new JButton("Show Diff");
    private final JButton mergeBtn = new JButton("Merge");
    private final JButton stashBtn = new JButton("Stash");
    private final JButton popBtn = new JButton("Stash Pop");
    private final JButton dropBtn = new JButton("Drop Stash");
    private final JButton discardBtn = new JButton("Discard");
    private final JButton pullBtn = new JButton("Pull");
    private final JButton pushBtn = new JButton("Push");

    private DiffData data = null;
    private boolean busy = false;

    static void show(Project ideProject, ProjectItem item) {
        AspmClientService svc = AspmClientService.getInstance();
        if (!svc.isConnected()) {
            AspmDialogs.showError(ideProject, "ASPM Not Running", "Open the ASPM desktop app first.");
            return;
        }
        String missing = AspmCompat.missingFeatureMessage(svc.getState(), AspmCompat.DIFF, "Diff");
        if (missing != null) {
            AspmDialogs.showError(ideProject, "Update ASPM", missing);
            return;
        }
        new AspmSyncDialog(ideProject, item).show();
    }

    private AspmSyncDialog(Project ideProject, ProjectItem item) {
        super(ideProject, true, IdeModalityType.MODELESS);
        this.ideProject = ideProject;
        this.item = item;
        setTitle("Diff - " + item.displayName());
        setCancelButtonText("Close");
        init();
        client.addListener(this);
        refresh();
    }

    @Override
    protected Action @NotNull [] createActions() {
        return new Action[]{getCancelAction()};
    }

    @Override
    protected @Nullable JComponent createCenterPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setPreferredSize(new Dimension(640, 380));

        statusLabel.setBorder(JBUI.Borders.emptyBottom(2));
        panel.add(statusLabel, BorderLayout.NORTH);

        fileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        fileList.setEmptyText("No differences");
        fileList.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) showDiff();
            }
        });
        fileList.addListSelectionListener(e -> updateButtons());
        panel.add(new JBScrollPane(fileList), BorderLayout.CENTER);

        JPanel buttons = new JPanel(new GridLayout(2, 1, 0, 4));
        JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        row1.add(showDiffBtn);
        row1.add(refreshBtn);
        row1.add(pullBtn);
        row1.add(pushBtn);
        row2.add(mergeBtn);
        row2.add(stashBtn);
        row2.add(popBtn);
        row2.add(dropBtn);
        row2.add(discardBtn);
        buttons.add(row1);
        buttons.add(row2);
        panel.add(buttons, BorderLayout.SOUTH);

        showDiffBtn.setToolTipText("Open the selected file in the diff viewer (Google on the left, local on the right)");
        mergeBtn.setToolTipText("Bring Google's changes into your local files (3-way merge, conflicts get markers)");
        stashBtn.setToolTipText("Put local changes aside and go back to the last sync");
        dropBtn.setToolTipText("Delete the newest stash");
        discardBtn.setToolTipText("Restore changed files to the last sync (new files are kept)");
        pullBtn.setToolTipText("Replace local files with the code on Google");
        pushBtn.setToolTipText("Send local files to Google (clasp push)");

        showDiffBtn.addActionListener(e -> showDiff());
        refreshBtn.addActionListener(e -> refresh());
        mergeBtn.addActionListener(e -> runOp("merge", "Merge"));
        stashBtn.addActionListener(e -> runOp("stash", "Stash"));
        popBtn.addActionListener(e -> runOp("stash_pop", "Stash Pop"));
        dropBtn.addActionListener(e -> {
            if (Messages.showYesNoDialog(ideProject, "Delete the newest stash?" + stashText(), "Drop Stash",
                    Messages.getQuestionIcon()) == Messages.YES) {
                runOp("stash_drop", "Drop Stash");
            }
        });
        discardBtn.addActionListener(e -> {
            if (Messages.showYesNoDialog(ideProject,
                    "Restore every changed file to the last sync?\nLocal changes are lost (Stash keeps them instead).",
                    "Discard Local Changes", Messages.getWarningIcon()) == Messages.YES) {
                runOp("discard", "Discard");
            }
        });
        pullBtn.addActionListener(e -> {
            setBusy(true, "Pulling...");
            client.sendPull(item).thenAccept(r -> onCmdResult("Pull Error", r));
        });
        pushBtn.addActionListener(e -> {
            // A failed push sends no event, so the dialog stays usable; a successful one refreshes it
            setStatus("Pushing... see the ASPM log. The list refreshes when the push succeeds.", false);
            client.sendPush(item).thenAccept(r -> onCmdResult("Push Error", r));
        });
        updateButtons();
        return panel;
    }

    private String stashText() {
        return data != null && data.stashLabel != null ? "\n" + data.stashLabel : "";
    }

    private void refresh() {
        setBusy(true, "Reading local files and fetching from Google...");
        client.getDiff(item).whenComplete((d, err) -> ApplicationManager.getApplication().invokeLater(() -> {
            if (isDisposed()) return;
            busy = false;
            if (err != null) {
                data = null;
                fileModel.clear();
                setStatus(AspmClientService.unwrap(err), true);
            } else if (d.error != null && !d.error.isBlank()) {
                data = null;
                fileModel.clear();
                setStatus(d.error, true);
            } else {
                showData(d);
            }
            updateButtons();
        }, ModalityState.any()));
    }

    private void refreshOnEdt() {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!isDisposed()) refresh();
        }, ModalityState.any());
    }

    private void showData(DiffData d) {
        String selected = fileList.getSelectedValue() != null ? fileList.getSelectedValue().path : null;
        data = d;
        fileModel.clear();
        int select = 0;
        for (int i = 0; i < d.files.size(); i++) {
            fileModel.addElement(d.files.get(i));
            if (d.files.get(i).path.equals(selected)) select = i;
        }
        if (!d.files.isEmpty()) fileList.setSelectedIndex(select);
        String text = d.files.isEmpty()
                ? "Local files match Google."
                : d.files.size() + " file(s) differ between local and Google. Double-click a file to see the diff.";
        if (!d.hasBase) {
            text += " No sync base yet: Pull or Push once to enable Merge, Stash and Discard.";
        }
        setStatus(text, false);
        popBtn.setText(d.stashCount > 0 ? "Stash Pop (" + d.stashCount + ")" : "Stash Pop");
        popBtn.setToolTipText(d.stashLabel != null ? "Apply the newest stash: " + d.stashLabel : "No stash saved");
    }

    private void runOp(String op, String title) {
        setBusy(true, title + "...");
        client.sendSyncOp(item, op).thenAccept(r -> onCmdResult(title + " Error", r));
    }

    /** Errors refuse the request right away; success means ASPM started it (onSyncChanged follows). */
    private void onCmdResult(String title, CmdResult r) {
        if (r.ok) return;
        ApplicationManager.getApplication().invokeLater(() -> {
            if (isDisposed()) return;
            busy = false;
            setStatus(r.error != null ? r.error : title, true);
            updateButtons();
        }, ModalityState.any());
    }

    private void setBusy(boolean value, String status) {
        busy = value;
        setStatus(status, false);
        updateButtons();
    }

    private void setStatus(String text, boolean error) {
        statusLabel.setText("<html>" + escape(text) + "</html>");
        statusLabel.setForeground(error ? JBColor.RED : JBColor.foreground());
    }

    private void updateButtons() {
        boolean connected = client.isConnected();
        boolean ready = connected && !busy;
        boolean hasBase = data != null && data.hasBase;
        refreshBtn.setEnabled(ready);
        showDiffBtn.setEnabled(data != null && fileList.getSelectedValue() != null);
        mergeBtn.setEnabled(ready && hasBase && data.anyRemote());
        stashBtn.setEnabled(ready && hasBase && data.anyLocal());
        discardBtn.setEnabled(ready && hasBase && data.anyLocal());
        popBtn.setEnabled(ready && data != null && data.stashCount > 0);
        dropBtn.setEnabled(ready && data != null && data.stashCount > 0);
        pullBtn.setEnabled(ready);
        pushBtn.setEnabled(ready);
    }

    /** All differing files as one diff chain, opened at the selected file. */
    private void showDiff() {
        if (data == null || data.files.isEmpty()) return;
        int index = Math.max(0, fileList.getSelectedIndex());
        List<DiffRequest> requests = new ArrayList<>();
        for (DiffFile f : data.files) {
            requests.add(request(f));
        }
        SimpleDiffRequestChain chain = new SimpleDiffRequestChain(requests, index);
        DiffManager.getInstance().showDiff(ideProject, chain, com.intellij.diff.DiffDialogHints.FRAME);
    }

    private DiffRequest request(DiffFile f) {
        DiffContentFactory factory = DiffContentFactory.getInstance();
        FileType type = FileTypeManager.getInstance().getFileTypeByFileName(f.path);
        DiffContent remote = f.remoteText != null
                ? factory.create(ideProject, f.remoteText, type)
                : factory.createEmpty();
        DiffContent local;
        VirtualFile vf = f.localText != null
                ? LocalFileSystem.getInstance().refreshAndFindFileByPath(
                        item.path.replace('\\', '/') + "/" + f.path)
                : null;
        if (vf != null) {
            local = factory.create(ideProject, vf); // editable: resolve conflicts right here
        } else if (f.localText != null) {
            local = factory.create(ideProject, f.localText, type);
        } else {
            local = factory.createEmpty();
        }
        return new SimpleDiffRequest(f.path + "  (" + f.summary + ")", remote, local,
                "Google (remote)", "Local");
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br/>");
    }

    // ---- AspmClientService.Listener ----

    @Override
    public void onSyncChanged(String path) {
        if (AspmModels.normalizePath(path).equals(AspmModels.normalizePath(item.path))) {
            refreshOnEdt();
        }
    }

    @Override
    public void onConnectionChanged(boolean connected) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!isDisposed()) updateButtons();
        }, ModalityState.any());
    }

    @Override
    public void onSyncPrompt(SyncPromptData prompt) {
        // Pull/Push from this dialog may need an answer; ask right here instead of via the banner
        ApplicationManager.getApplication().invokeLater(() -> {
            if (isDisposed() || prompt == null || !prompt.name.equals(AspmModels.formatNameFromPath(item.path))) return;
            busy = false;
            setStatus("Waiting for your answer: " + prompt.title, false);
            updateButtons();
            AspmDialogs.showSyncPromptDialog(ideProject, prompt);
        }, ModalityState.any());
    }

    @Override
    protected void dispose() {
        client.removeListener(this);
        super.dispose();
    }

}
