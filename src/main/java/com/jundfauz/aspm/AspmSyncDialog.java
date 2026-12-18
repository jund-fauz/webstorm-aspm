package com.jundfauz.aspm;

import com.intellij.diff.DiffContentFactory;
import com.intellij.diff.DiffManager;
import com.intellij.diff.DiffRequestFactory;
import com.intellij.diff.InvalidDiffRequestException;
import com.intellij.diff.merge.MergeRequest;
import com.intellij.diff.merge.MergeResult;
import com.intellij.diff.chains.SimpleDiffRequestChain;
import com.intellij.diff.contents.DiffContent;
import com.intellij.diff.requests.DiffRequest;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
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
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.List;

/**
 * Git-like view of one project: files that differ between the local folder and Google, shown in
 * the IDE's diff viewer (the local side is editable), plus Merge / Stash / Discard / Pull / Push.
 * Conflicts left by Merge or Stash Pop open in the IDE's 3-way merge tool, as with git.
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

    // Shown while a Merge / Stash Pop has unresolved conflicts
    private final JPanel mergePanel = new JPanel(new BorderLayout(8, 4));
    private final JBLabel mergeLabel = new JBLabel();
    private final JButton resolveBtn = new JButton("Resolve...");
    private final JButton useLocalBtn = new JButton("Use Local");
    private final JButton useTheirsBtn = new JButton("Use Google");
    private final JButton abortBtn = new JButton("Abort Merge");
    /** Open the merge tool on the next refresh: set when this dialog started a Merge / Stash Pop */
    private boolean resolveAfterRefresh = false;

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
        JPanel north = new JPanel();
        north.setLayout(new BoxLayout(north, BoxLayout.Y_AXIS));
        statusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        north.add(statusLabel);

        mergePanel.setBackground(new JBColor(new Color(0xFFF4E5), new Color(0x4A3A22)));
        mergePanel.setOpaque(true);
        mergePanel.setBorder(JBUI.Borders.compound(
                JBUI.Borders.customLine(new JBColor(new Color(0xE0A040), new Color(0x8A6420)), 1),
                JBUI.Borders.empty(6, 8)));
        mergePanel.setAlignmentX(Component.LEFT_ALIGNMENT);
        mergePanel.add(mergeLabel, BorderLayout.CENTER);
        JPanel mergeButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        mergeButtons.setOpaque(false);
        mergeButtons.add(resolveBtn);
        mergeButtons.add(useLocalBtn);
        mergeButtons.add(useTheirsBtn);
        mergeButtons.add(abortBtn);
        mergePanel.add(mergeButtons, BorderLayout.SOUTH);
        mergePanel.setVisible(false);
        north.add(mergePanel);
        panel.add(north, BorderLayout.NORTH);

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

        resolveBtn.setToolTipText("Open the selected conflicted file in the 3-way merge tool");
        abortBtn.setToolTipText("Put every file back as it was before the merge");

        showDiffBtn.addActionListener(e -> showDiff());
        refreshBtn.addActionListener(e -> refresh());
        mergeBtn.addActionListener(e -> {
            resolveAfterRefresh = true;
            runOp("merge", "Merge");
        });
        stashBtn.addActionListener(e -> runOp("stash", "Stash"));
        popBtn.addActionListener(e -> {
            resolveAfterRefresh = true;
            runOp("stash_pop", "Stash Pop");
        });
        resolveBtn.addActionListener(e -> {
            MergeFile f = selectedConflict();
            if (f != null) openMergeTool(f);
        });
        useLocalBtn.addActionListener(e -> takeSide(false));
        useTheirsBtn.addActionListener(e -> takeSide(true));
        abortBtn.addActionListener(e -> {
            if (Messages.showYesNoDialog(ideProject,
                    "Undo the merge? Every file it changed goes back to how it was before,\n"
                            + "including your conflict fixes so far.",
                    "Abort Merge", Messages.getWarningIcon()) == Messages.YES) {
                runOp("abort_merge", "Abort Merge");
            }
        });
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
        if (!AspmCompat.appHas(client.getState(), AspmCompat.MERGE_TOOL)) {
            text += " Update ASPM to " + AspmCompat.sinceApp(AspmCompat.MERGE_TOOL)
                    + " or newer for the 3-way merge tool and Abort Merge.";
        }
        setStatus(text, false);
        showMergeState(d);
        popBtn.setText(d.stashCount > 0 ? "Stash Pop (" + d.stashCount + ")" : "Stash Pop");
        popBtn.setToolTipText(d.stashLabel != null ? "Apply the newest stash: " + d.stashLabel : "No stash saved");
    }

    private void showMergeState(DiffData d) {
        boolean merging = d.merging();
        mergePanel.setVisible(merging);
        if (!merging) {
            resolveAfterRefresh = false;
            return;
        }
        String theirs = d.merge.theirsName();
        List<String> paths = d.merge.files.stream().map(f -> f.path).toList();
        mergeLabel.setText("<html><b>Merge in progress</b>: " + paths.size() + " file(s) still in conflict: "
                + escape(String.join(", ", paths)) + "<br/>Resolve each one, then Push. "
                + "Abort Merge undoes the whole merge.</html>");
        useTheirsBtn.setText("Use " + theirs);
        useLocalBtn.setToolTipText("Keep your local version of the selected file (drops " + theirs + "'s change)");
        useTheirsBtn.setToolTipText("Take " + theirs + "'s version of the selected file (drops your change)");
        // Select a conflicted file, so Resolve / Use ... act on it
        if (selectedConflict() == null) {
            for (int i = 0; i < fileModel.size(); i++) {
                if (d.merge.file(fileModel.get(i).path) != null) {
                    fileList.setSelectedIndex(i);
                    break;
                }
            }
        }
        if (resolveAfterRefresh) {
            resolveAfterRefresh = false;
            MergeFile first = selectedConflict() != null ? selectedConflict() : d.merge.files.get(0);
            ApplicationManager.getApplication().invokeLater(() -> {
                if (!isDisposed()) openMergeTool(first);
            }, ModalityState.any());
        }
    }

    /** The selected file when it is in conflict, else null. */
    private MergeFile selectedConflict() {
        DiffFile f = fileList.getSelectedValue();
        return data != null && data.merging() && f != null ? data.merge.file(f.path) : null;
    }

    private void takeSide(boolean theirs) {
        MergeFile f = selectedConflict();
        if (f == null) return;
        String side = theirs ? data.merge.theirsName() : "local";
        if (Messages.showYesNoDialog(ideProject, "Keep the " + side + " version of " + f.path + " whole?\n"
                        + "The other side's changes to this file are dropped.",
                "Resolve " + f.path, Messages.getQuestionIcon()) == Messages.YES) {
            runOp(theirs ? "use_remote" : "use_local", "Resolve", f.path);
        }
    }

    /**
     * The IDE's 3-way merge tool for one conflicted file: local on the left, the result (written to
     * the local file) in the middle, Google or the stash on the right, against the last sync.
     */
    private void openMergeTool(MergeFile f) {
        VirtualFile vf = LocalFileSystem.getInstance().refreshAndFindFileByPath(
                item.path.replace('\\', '/') + "/" + f.path);
        if (vf == null) {
            setStatus(f.path + " is missing from the project folder. Refresh and try again.", true);
            return;
        }
        Charset cs = vf.getCharset();
        String theirs = data.merge.theirsName();
        List<byte[]> contents = List.of(f.local.getBytes(cs), f.base.getBytes(cs), f.theirs.getBytes(cs));
        List<String> titles = List.of("Local (yours)", "Last sync", theirs.equals("Google") ? "Google (remote)" : "Stash");
        try {
            MergeRequest request = DiffRequestFactory.getInstance().createMergeRequest(
                    ideProject, vf, contents, "Merge " + f.path, titles, result -> {
                        if (result == MergeResult.CANCEL) return;
                        // ASPM reads the files from disk
                        FileDocumentManager fdm = FileDocumentManager.getInstance();
                        Document doc = fdm.getDocument(vf);
                        if (doc != null) fdm.saveDocument(doc);
                        refreshOnEdt();
                    });
            DiffManager.getInstance().showMerge(ideProject, request);
        } catch (InvalidDiffRequestException e) {
            setStatus("Could not open the merge tool: " + e.getMessage(), true);
        }
    }

    private void runOp(String op, String title) {
        runOp(op, title, null);
    }

    private void runOp(String op, String title, String file) {
        setBusy(true, title + "...");
        client.sendSyncOp(item, op, file).thenAccept(r -> onCmdResult(title + " Error", r));
    }

    /** Errors refuse the request right away; success means ASPM started it (onSyncChanged follows). */
    private void onCmdResult(String title, CmdResult r) {
        if (r.ok) return;
        ApplicationManager.getApplication().invokeLater(() -> {
            if (isDisposed()) return;
            busy = false;
            resolveAfterRefresh = false;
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
        boolean conflict = ready && selectedConflict() != null;
        resolveBtn.setEnabled(conflict);
        useLocalBtn.setEnabled(conflict);
        useTheirsBtn.setEnabled(conflict);
        abortBtn.setEnabled(ready && data != null && data.merging());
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
