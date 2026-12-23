package com.jundfauz.aspm;

import com.intellij.diff.DiffManager;
import com.intellij.diff.DiffRequestPanel;
import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.JBUI;
import com.jundfauz.aspm.AspmModels.*;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.event.HierarchyListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.function.BiConsumer;

/**
 * Thin Swing/IntelliJ dialogs delegating all execution & validation to the ASPM Windows app.
 */
public final class AspmDialogs {
    private AspmDialogs() {}

    public static void showError(Project project, String title, String message) {
        ApplicationManager.getApplication().invokeLater(() ->
                Messages.showErrorDialog(project, message != null ? message : "Unknown error", title)
        );
    }

    public static void handleCmdResult(Project project, String title, CmdResult res) {
        if (res != null && !res.ok && res.error != null && !res.error.isBlank()) {
            showError(project, title, res.error);
        }
    }

    public static void confirmAndDelete(Project ideProject, ProjectItem item) {
        int ans = Messages.showYesNoDialog(
                ideProject,
                "Delete \"" + item.displayName() + "\" from the ASPM list?\n\nThe project folder on disk is not touched.",
                "Confirm Delete",
                "Delete",
                "Cancel",
                Messages.getWarningIcon()
        );
        if (ans == Messages.YES) {
            AspmClientService.getInstance().sendDelete(item)
                    .thenAccept(r -> handleCmdResult(ideProject, "Delete Error", r));
        }
    }

    /** The prompt dialog on screen (EDT only), so a prompt opens once and closes when answered elsewhere. */
    private static DialogWrapper openPromptDialog = null;
    private static Object openPromptData = null;

    /** Opens a newly arrived ASPM prompt right away, over whatever IDE window or dialog is in front. */
    static void showPromptWhenItArrives(Object prompt) {
        ApplicationManager.getApplication().invokeLater(() -> {
            AspmClientService client = AspmClientService.getInstance();
            if (prompt != client.getActiveSyncPrompt() && prompt != client.getActivePrompt()) return;
            // A dialog opened from an any() runnable can't edit files ("Write-unsafe context"), and the
            // appsscript.json diff can: open it from the modality that is on screen now instead
            ApplicationManager.getApplication().invokeLater(() -> {
                if (prompt != client.getActiveSyncPrompt() && prompt != client.getActivePrompt()) return;
                Project ideProject = projectFor(prompt instanceof SyncPromptData s ? s.name : ((PushPromptData) prompt).name);
                if (prompt instanceof SyncPromptData s) showSyncPromptDialog(ideProject, s);
                else showPushPromptDialog(ideProject, (PushPromptData) prompt);
            }, ModalityState.current());
        }, ModalityState.any());
    }

    /** Closes the prompt dialog of this kind (null: any) without answering: ASPM answered or withdrew it. */
    static void closePromptDialog(Class<?> kind) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (kind != null && !kind.isInstance(openPromptData)) return;
            DialogWrapper dlg = openPromptDialog;
            openPromptDialog = null;
            openPromptData = null;
            if (dlg != null && !dlg.isDisposed()) dlg.close(DialogWrapper.CLOSE_EXIT_CODE);
        }, ModalityState.any());
    }

    /** The open IDE project whose folder is the prompt's ASPM project, else null (the focused window). */
    private static Project projectFor(String name) {
        for (Project p : com.intellij.openapi.project.ProjectManager.getInstance().getOpenProjects()) {
            if (p.getBasePath() != null && AspmModels.formatNameFromPath(p.getBasePath()).equals(name)) return p;
        }
        return null;
    }

    /** Brings the dialog of this prompt to the front if it is open; true when it was. */
    private static boolean focusOpenPrompt(Object prompt) {
        if (openPromptDialog == null || openPromptDialog.isDisposed() || openPromptData != prompt) return false;
        openPromptDialog.toFront();
        return true;
    }

    private static void showPromptModal(DialogWrapper dlg, Object prompt) {
        DialogWrapper previous = openPromptDialog;
        openPromptDialog = dlg;
        openPromptData = prompt;
        // A newer prompt replaces the one still on screen (ASPM keeps only one of each kind)
        if (previous != null && !previous.isDisposed()) previous.close(DialogWrapper.CLOSE_EXIT_CODE);
        dlg.show();
        if (openPromptDialog == dlg) {
            openPromptDialog = null;
            openPromptData = null;
        }
    }

    public static void showPushPromptDialog(Project ideProject, PushPromptData prompt) {
        if (prompt == null || focusOpenPrompt(prompt)) return;
        showPromptModal(new PushPromptDialog(ideProject, prompt), prompt);
    }

    /** Asks a Pull/Push question (local changes / newer remote code) with ASPM's two answers. */
    public static void showSyncPromptDialog(Project ideProject, SyncPromptData prompt) {
        if (prompt == null || focusOpenPrompt(prompt)) return;
        showPromptModal(new SyncPromptDialog(ideProject, prompt), prompt);
    }

    public static void showRunDialog(Project ideProject, ProjectItem item) {
        AspmClientService svc = AspmClientService.getInstance();
        if (!svc.isConnected()) {
            showError(ideProject, "ASPM Not Running", "Open the ASPM desktop app first.");
            return;
        }
        svc.listFunctions(item).whenComplete((functions, err) ->
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (err != null) {
                        showError(ideProject, "Run Error", err.getMessage());
                        return;
                    }
                    RunFunctionDialog dlg = new RunFunctionDialog(ideProject, item, functions != null ? functions : List.of());
                    dlg.show();
                })
        );
    }

    public static void showAddOrEditDialog(Project ideProject, ProjectItem editing) {
        AspmClientService svc = AspmClientService.getInstance();
        if (!svc.isConnected()) {
            showError(ideProject, "ASPM Not Running", "Open the ASPM desktop app first.");
            return;
        }
        AddEditProjectDialog dlg = new AddEditProjectDialog(ideProject, editing);
        dlg.show();
    }

    public static void showClaspIgnoreDialog(Project ideProject, ProjectItem item) {
        AspmClientService svc = AspmClientService.getInstance();
        if (!svc.isConnected()) {
            showError(ideProject, "ASPM Not Running", "Open the ASPM desktop app first.");
            return;
        }
        // ASPM reads the file from disk, so unsaved editor changes must land there first
        AspmClientService.saveAllDocuments();
        svc.getClaspIgnore(item).whenComplete((data, err) ->
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (err != null) {
                        showError(ideProject, ".claspignore Error", AspmClientService.unwrap(err));
                        return;
                    }
                    new ClaspIgnoreDialog(ideProject, item, data).show();
                })
        );
    }

    public static void showSettingsDialog(Project ideProject) {
        AspmClientService svc = AspmClientService.getInstance();
        if (!svc.isConnected()) {
            showError(ideProject, "ASPM Not Running", "Open the ASPM desktop app first.");
            return;
        }
        SettingsDialog dlg = new SettingsDialog(ideProject, svc.getState());
        dlg.show();
    }

    /** A dialog that stays open while ASPM answers one of its requests. */
    private abstract static class ReplyDialog extends DialogWrapper {
        ReplyDialog(Project ideProject) {
            super(ideProject);
        }

        /**
         * Handles a reply on the UI thread while this dialog is open. Call it on the UI thread of
         * the visible dialog: without its modality the reply is queued until the dialog is gone.
         */
        <T> BiConsumer<T, Throwable> replyHandler(BiConsumer<T, Throwable> handler) {
            ModalityState modality = ModalityState.stateForComponent(getContentPanel());
            return (result, error) -> ApplicationManager.getApplication().invokeLater(() -> {
                if (!isDisposed()) handler.accept(result, error);
            }, modality);
        }
    }

    // ---- Run Function Dialog --------------------------------------------------------------------

    private static final class RunFunctionDialog extends DialogWrapper {
        private final Project ideProject;
        private final ProjectItem item;
        private final List<FunctionEntry> allFunctions;
        private final JBTextField nameField = new JBTextField();
        private final JBLabel hintLabel = new JBLabel();
        private final DefaultListModel<FunctionEntry> listModel = new DefaultListModel<>();
        private final JBList<FunctionEntry> fnList = new JBList<>(listModel);
        private final JBCheckBox pushBox = new JBCheckBox("Push local code first (save & clasp push)", true);
        private final JBCheckBox reloadBox = new JBCheckBox("Reload the editor tab first (picks up pushed code)", true);

        RunFunctionDialog(Project ideProject, ProjectItem item, List<FunctionEntry> functions) {
            super(ideProject);
            this.ideProject = ideProject;
            this.item = item;
            this.allFunctions = functions;
            setTitle("Run Function — " + item.displayName());
            setOKButtonText("Run in Chrome");
            if (!functions.isEmpty()) {
                nameField.setText(functions.get(0).name);
            }
            reloadBox.setEnabled(false);
            reloadBox.setToolTipText("Always reloaded when pushing before run");
            pushBox.addActionListener(e -> {
                boolean push = pushBox.isSelected();
                if (push) reloadBox.setSelected(true);
                reloadBox.setEnabled(!push);
            });
            init();
            refreshList();
        }

        @Override
        protected JComponent createCenterPanel() {
            JPanel panel = new JPanel(new BorderLayout(8, 8));
            panel.setPreferredSize(new Dimension(460, 300));

            JPanel top = new JPanel(new BorderLayout(6, 4));
            JPanel row = new JPanel(new BorderLayout(6, 0));
            row.add(new JBLabel("Function:"), BorderLayout.WEST);
            row.add(nameField, BorderLayout.CENTER);
            top.add(row, BorderLayout.NORTH);

            hintLabel.setForeground(JBColor.GRAY);
            hintLabel.setFont(hintLabel.getFont().deriveFont(11.5f));
            top.add(hintLabel, BorderLayout.SOUTH);
            panel.add(top, BorderLayout.NORTH);

            fnList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            fnList.addListSelectionListener(e -> {
                if (!e.getValueIsAdjusting()) {
                    FunctionEntry sel = fnList.getSelectedValue();
                    if (sel != null && !sel.name.equals(nameField.getText().trim())) {
                        nameField.setText(sel.name);
                    }
                }
            });
            fnList.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2 && fnList.getSelectedValue() != null) {
                        doOKAction();
                    }
                }
            });

            if (!allFunctions.isEmpty()) {
                panel.add(new JBScrollPane(fnList), BorderLayout.CENTER);
            } else {
                JBLabel empty = new JBLabel("No local .gs/.js/.ts functions found; enter a function name above.");
                empty.setForeground(JBColor.GRAY);
                panel.add(empty, BorderLayout.CENTER);
            }

            JPanel options = new JPanel();
            options.setLayout(new BoxLayout(options, BoxLayout.Y_AXIS));
            pushBox.setAlignmentX(Component.LEFT_ALIGNMENT);
            reloadBox.setAlignmentX(Component.LEFT_ALIGNMENT);
            options.add(pushBox);
            options.add(reloadBox);
            panel.add(options, BorderLayout.SOUTH);

            nameField.getDocument().addDocumentListener(simpleDocListener(this::refreshList));
            return panel;
        }

        private void refreshList() {
            String typed = nameField.getText().trim();
            FunctionEntry exact = allFunctions.stream().filter(f -> f.name.equals(typed)).findFirst().orElse(null);
            hintLabel.setText(exact != null
                    ? "in " + exact.file + ".gs"
                    : "Not in the local clone: the extension will search every file");

            String filter = typed.toLowerCase();
            listModel.clear();
            for (FunctionEntry f : allFunctions) {
                if (exact != null || filter.isEmpty() || f.name.toLowerCase().contains(filter)) {
                    listModel.addElement(f);
                }
            }
        }

        @Override
        protected void doOKAction() {
            String fnName = nameField.getText().trim();
            if (!fnName.matches("^[A-Za-z_$][\\w$]*$")) {
                showError(ideProject, "Error", "Enter a valid function name.");
                return;
            }
            String hint = allFunctions.stream()
                    .filter(f -> f.name.equals(fnName))
                    .map(f -> f.file)
                    .findFirst()
                    .orElse("");
            boolean pushFirst = pushBox.isSelected();
            boolean reload = pushFirst || reloadBox.isSelected();
            super.doOKAction();
            AspmClientService.getInstance().sendRun(item, fnName, hint, reload, pushFirst)
                    .thenAccept(r -> handleCmdResult(ideProject, "Run Error", r));
        }
    }

    // ---- Add / Edit Project Dialog --------------------------------------------------------------

    private static final class AddEditProjectDialog extends ReplyDialog {
        private final Project ideProject;
        private final ProjectItem editing;
        private final JBTextField inputField = new JBTextField();
        private final JButton fetchButton = new JButton("Fetch Info");
        private final JBTextField titleField = new JBTextField();
        private final JComboBox<String> versionBox = new JComboBox<>(new String[]{"latest"});
        private final JBTextArea descArea = new JBTextArea(2, 30);
        private final JBTextField pathField = new JBTextField();
        private final JPanel detailsPanel = new JPanel(new GridBagLayout());
        private Map<String, String> descriptions = new LinkedHashMap<>();
        private boolean loaded = false;
        private boolean keepSavedPath;
        private boolean updatingUi = false;

        AddEditProjectDialog(Project ideProject, ProjectItem editing) {
            super(ideProject);
            this.ideProject = ideProject;
            this.editing = editing;
            this.keepSavedPath = editing != null;
            setTitle(editing != null ? "Edit Project" : "Add New Project");
            setOKButtonText("Save Project");
            if (editing != null) {
                inputField.setText(editing.id);
                pathField.setText(editing.path);
            }
            init();
            getOKAction().setEnabled(false);
            if (editing != null) {
                fetchOnceShown();
            }
        }

        /** Fetches when the dialog is on screen: only then can the reply be delivered to it. */
        private void fetchOnceShown() {
            JComponent content = getContentPanel();
            content.addHierarchyListener(new HierarchyListener() {
                @Override
                public void hierarchyChanged(HierarchyEvent e) {
                    if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && content.isShowing()) {
                        content.removeHierarchyListener(this);
                        SwingUtilities.invokeLater(AddEditProjectDialog.this::doFetch);
                    }
                }
            });
        }

        @Override
        protected JComponent createCenterPanel() {
            JPanel root = new JPanel(new BorderLayout(8, 10));
            root.setPreferredSize(new Dimension(520, 290));

            JPanel top = new JPanel(new GridBagLayout());
            GridBagConstraints g = gbc();
            g.gridx = 0; g.gridy = 0; g.weightx = 0;
            top.add(new JBLabel("ID / URL / Title:"), g);
            g.gridx = 1; g.weightx = 1; g.fill = GridBagConstraints.HORIZONTAL;
            top.add(inputField, g);
            g.gridx = 2; g.weightx = 0; g.fill = GridBagConstraints.NONE;
            top.add(fetchButton, g);
            root.add(top, BorderLayout.NORTH);

            fetchButton.addActionListener(e -> doFetch());
            inputField.addActionListener(e -> doFetch());

            descArea.setEditable(false);
            descArea.setLineWrap(true);
            descArea.setWrapStyleWord(true);
            descArea.setOpaque(false);
            descArea.setForeground(JBColor.GRAY);

            GridBagConstraints d = gbc();
            d.gridx = 0; d.gridy = 0; d.weightx = 0;
            detailsPanel.add(new JBLabel("Script Title:"), d);
            d.gridx = 1; d.weightx = 1; d.fill = GridBagConstraints.HORIZONTAL;
            detailsPanel.add(titleField, d);

            d.gridx = 0; d.gridy = 1; d.weightx = 0; d.fill = GridBagConstraints.NONE;
            detailsPanel.add(new JBLabel("Version:"), d);
            d.gridx = 1; d.weightx = 1; d.fill = GridBagConstraints.HORIZONTAL;
            detailsPanel.add(versionBox, d);

            d.gridx = 0; d.gridy = 2; d.weightx = 0; d.fill = GridBagConstraints.NONE;
            detailsPanel.add(new JBLabel("Description:"), d);
            d.gridx = 1; d.weightx = 1; d.fill = GridBagConstraints.HORIZONTAL;
            detailsPanel.add(descArea, d);

            d.gridx = 0; d.gridy = 3; d.weightx = 0; d.fill = GridBagConstraints.NONE;
            detailsPanel.add(new JBLabel("Local Path:"), d);
            d.gridx = 1; d.weightx = 1; d.fill = GridBagConstraints.HORIZONTAL;
            detailsPanel.add(pathField, d);

            detailsPanel.setVisible(false);
            root.add(detailsPanel, BorderLayout.CENTER);

            versionBox.addActionListener(e -> {
                if (!updatingUi) {
                    updateDescription();
                    requestSuggestedPath();
                }
            });
            titleField.getDocument().addDocumentListener(simpleDocListener(() -> {
                if (!updatingUi) requestSuggestedPath();
            }));
            return root;
        }

        private void doFetch() {
            String query = inputField.getText().trim();
            if (query.isEmpty()) {
                showError(ideProject, "Error", "Please enter a Script ID, editor URL or title first.");
                return;
            }
            fetchButton.setEnabled(false);
            fetchButton.setText("Fetching...");
            AspmClientService.getInstance().fetchInfo(query).whenComplete(this.<FetchResult>replyHandler((res, err) -> {
                fetchButton.setEnabled(true);
                fetchButton.setText("Fetch Info");
                if (err != null) {
                    showError(ideProject, "Fetch Error", AspmClientService.unwrap(err));
                    return;
                }
                if (res.error != null && !res.error.isBlank()) {
                    showError(ideProject, "Error", res.error);
                    return;
                }
                if (res.isSearch) {
                    handleSearchMatches(query, res.matches);
                } else {
                    applyFetched(res);
                }
            }));
        }

        private void handleSearchMatches(String query, List<ScriptMatch> matches) {
            if (matches == null || matches.isEmpty()) {
                showError(ideProject, "Not Found",
                        "No standalone Apps Script project titled \"" + query + "\" found in your Drive.\n\n"
                                + "Scripts attached to a Spreadsheet/Doc can't be searched by title. "
                                + "Open the script in the browser and paste its URL (or ID) here instead.");
                return;
            }
            ScriptMatch chosen = null;
            if (matches.size() == 1) {
                ScriptMatch m = matches.get(0);
                int ans = Messages.showYesNoDialog(
                        ideProject,
                        "Is this the right project?\n\nTitle: " + m.name + "\nID: " + m.id,
                        "Confirm Project",
                        "Yes", "No", Messages.getQuestionIcon()
                );
                if (ans == Messages.YES) chosen = m;
            } else {
                PickScriptDialog pick = new PickScriptDialog(ideProject, matches);
                if (pick.showAndGet()) {
                    chosen = pick.getSelected();
                }
            }
            if (chosen == null) return;

            if (editing != null) {
                inputField.setText(chosen.id);
                keepSavedPath = false;
                doFetch();
            } else {
                ScriptMatch picked = chosen;
                AspmClientService.getInstance().addProject(picked.id, "", "latest", picked.name)
                        .whenComplete(this.<CmdResult>replyHandler((r, err) -> {
                            if (r.ok) {
                                close(OK_EXIT_CODE);
                            } else {
                                handleCmdResult(ideProject, "Add Project", r);
                            }
                        }));
            }
        }

        private void applyFetched(FetchResult res) {
            updatingUi = true;
            try {
                loaded = true;
                if (res.scriptId != null && !res.scriptId.isBlank()) {
                    inputField.setText(res.scriptId);
                }
                titleField.setText(res.title);
                descriptions = res.descriptions != null ? res.descriptions : new LinkedHashMap<>();
                versionBox.removeAllItems();
                List<String> versions = res.versions != null && !res.versions.isEmpty() ? res.versions : List.of("latest");
                for (String v : versions) versionBox.addItem(v);
                String targetVer = (editing != null && versions.contains(editing.version)) ? editing.version : "latest";
                versionBox.setSelectedItem(targetVer);
                updateDescription();
                if (keepSavedPath) {
                    keepSavedPath = false;
                } else if (res.suggestedPath != null && !res.suggestedPath.isBlank()) {
                    pathField.setText(res.suggestedPath);
                }
                detailsPanel.setVisible(true);
                getOKAction().setEnabled(true);
            } finally {
                updatingUi = false;
            }
        }

        private void updateDescription() {
            String ver = (String) versionBox.getSelectedItem();
            String raw = ver != null ? descriptions.get(ver) : null;
            descArea.setText(raw != null && !raw.isBlank() ? raw : "Latest version from Google Apps Script");
        }

        private void requestSuggestedPath() {
            if (!loaded) return;
            String title = titleField.getText().trim();
            String ver = (String) versionBox.getSelectedItem();
            if (title.isEmpty()) return;
            AspmClientService.getInstance().suggestPath(title, ver != null ? ver : "latest")
                    .whenComplete(this.<String>replyHandler((path, err) -> {
                        if (path != null && !path.isBlank() && !updatingUi) pathField.setText(path);
                    }));
        }

        @Override
        protected void doOKAction() {
            String id = inputField.getText().trim();
            String path = pathField.getText().trim();
            String version = versionBox.getSelectedItem() != null ? versionBox.getSelectedItem().toString() : "latest";
            if (id.isEmpty() || path.isEmpty()) {
                showError(ideProject, "Error", "All fields are required.");
                return;
            }
            setOKActionEnabled(false);
            var fut = (editing != null)
                    ? AspmClientService.getInstance().editProject(editing.id, editing.path, id, path, version)
                    : AspmClientService.getInstance().addProject(id, path, version, titleField.getText().trim());
            fut.whenComplete(this.<CmdResult>replyHandler((r, err) -> {
                if (r.ok) {
                    close(OK_EXIT_CODE);
                } else {
                    setOKActionEnabled(true);
                    handleCmdResult(ideProject, "Save Project", r);
                }
            }));
        }
    }

    // ---- Pick Script Dialog (multiple title search matches) -------------------------------------

    private static final class PickScriptDialog extends DialogWrapper {
        private final JBList<ScriptMatch> list;

        PickScriptDialog(Project ideProject, List<ScriptMatch> matches) {
            super(ideProject);
            this.list = new JBList<>(matches);
            this.list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            this.list.setSelectedIndex(0);
            this.list.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getClickCount() == 2 && list.getSelectedValue() != null) {
                        doOKAction();
                    }
                }
            });
            setTitle("Choose Project");
            setOKButtonText("Use Selected");
            init();
        }

        ScriptMatch getSelected() {
            return list.getSelectedValue();
        }

        @Override
        protected JComponent createCenterPanel() {
            JPanel panel = new JPanel(new BorderLayout(6, 6));
            panel.setPreferredSize(new Dimension(540, 260));
            panel.add(new JBLabel(list.getItemsCount() + " projects match. Pick the right one:"), BorderLayout.NORTH);
            panel.add(new JBScrollPane(list), BorderLayout.CENTER);
            return panel;
        }
    }

    // ---- .claspignore Dialog --------------------------------------------------------------------

    private static final class ClaspIgnoreDialog extends ReplyDialog {
        private final Project ideProject;
        private final ProjectItem item;
        private final ClaspIgnoreData data;
        private final AspmListEditor editor = new AspmListEditor(
                "e.g. **/test/**",
                "No rules: saving removes .claspignore, so clasp uses its defaults.");
        private final JBCheckBox keepBox =
                new JBCheckBox("Keep .claspignore on Pull (applies to all projects)");

        ClaspIgnoreDialog(Project ideProject, ProjectItem item, ClaspIgnoreData data) {
            super(ideProject);
            this.ideProject = ideProject;
            this.item = item;
            this.data = data;
            setTitle(".claspignore — " + item.displayName());
            setOKButtonText("Save");
            editor.setItems(data.entries);
            keepBox.setSelected(data.keptOnClone);
            init();
            editor.addOnEnter(getDisposable());
        }

        @Override
        protected JComponent createCenterPanel() {
            JPanel root = new JPanel(new BorderLayout(0, 8));

            JBLabel title = new JBLabel("Files clasp push should ignore");
            title.setFont(title.getFont().deriveFont(Font.BOLD));
            JBLabel sub = new JBLabel("<html>Rules apply from top to bottom; start a rule with <b>!</b> to push matching files."
                    + (data.exists ? "" : "<br/>This project has no .claspignore yet: these are clasp's defaults,"
                    + " and a saved file replaces all of them.")
                    + "</html>");
            sub.setForeground(JBColor.GRAY);
            JPanel top = new JPanel(new BorderLayout(0, 4));
            top.add(title, BorderLayout.NORTH);
            top.add(sub, BorderLayout.SOUTH);
            root.add(top, BorderLayout.NORTH);

            root.add(editor, BorderLayout.CENTER);
            root.add(keepBox, BorderLayout.SOUTH);
            return root;
        }

        @Override
        public JComponent getPreferredFocusedComponent() {
            return editor.getInput();
        }

        @Override
        protected Action[] createLeftSideActions() {
            return new Action[]{
                    new AbstractAction("Reset Default") {
                        @Override
                        public void actionPerformed(java.awt.event.ActionEvent e) {
                            editor.setItems(data.defaults);
                        }
                    }
            };
        }

        @Override
        protected void doOKAction() {
            setOKActionEnabled(false);
            AspmClientService.getInstance()
                    .saveClaspIgnore(item, editor.getItemsIncludingPending(), keepBox.isSelected())
                    .whenComplete(this.<CmdResult>replyHandler((r, err) -> {
                        if (r.ok) {
                            close(OK_EXIT_CODE);
                        } else {
                            setOKActionEnabled(true);
                            showError(ideProject, ".claspignore Error", r.error);
                        }
                    }));
        }
    }

    // ---- Settings Dialog ------------------------------------------------------------------------

    private static final class SettingsDialog extends ReplyDialog {
        private final Project ideProject;
        private final StateSnapshot state;
        private final AspmListEditor preservedEditor = new AspmListEditor(
                "e.g. docs/notes.txt",
                "No entries: Pull removes everything.");
        private final JBCheckBox archiveBox = new JBCheckBox("Archive untouched scripts after");
        private final JBTextField archiveDaysField = new JBTextField(5);
        private final JBCheckBox deleteBox = new JBCheckBox("Delete from archive list after");
        private final JBTextField deleteDaysField = new JBTextField(5);

        SettingsDialog(Project ideProject, StateSnapshot state) {
            super(ideProject);
            this.ideProject = ideProject;
            this.state = state;
            setTitle("ASPM Settings");
            setOKButtonText("Save");

            SettingsData s = state.settings != null ? state.settings : new SettingsData();
            preservedEditor.setItems(s.preserved != null ? s.preserved : List.of());
            archiveBox.setSelected(s.auto_archive_enabled);
            archiveDaysField.setText(String.valueOf(Math.max(1, s.auto_archive_days)));
            archiveDaysField.setEnabled(s.auto_archive_enabled);
            deleteBox.setSelected(s.auto_delete_archived_enabled);
            deleteDaysField.setText(String.valueOf(Math.max(1, s.auto_delete_archived_days)));
            deleteDaysField.setEnabled(s.auto_delete_archived_enabled);

            archiveBox.addActionListener(e -> archiveDaysField.setEnabled(archiveBox.isSelected()));
            deleteBox.addActionListener(e -> deleteDaysField.setEnabled(deleteBox.isSelected()));
            init();
            preservedEditor.addOnEnter(getDisposable());
        }

        @Override
        protected JComponent createCenterPanel() {
            JPanel root = new JPanel(new BorderLayout(8, 10));

            JPanel top = new JPanel(new BorderLayout(4, 4));
            JBLabel title = new JBLabel("Files/folders to keep on Pull");
            title.setFont(title.getFont().deriveFont(Font.BOLD));
            JBLabel sub = new JBLabel("Paths are relative to the project folder.");
            sub.setForeground(JBColor.GRAY);
            sub.setFont(sub.getFont().deriveFont(11.5f));
            top.add(title, BorderLayout.NORTH);
            top.add(sub, BorderLayout.SOUTH);
            root.add(top, BorderLayout.NORTH);

            root.add(preservedEditor, BorderLayout.CENTER);

            JPanel bottom = new JPanel();
            bottom.setLayout(new BoxLayout(bottom, BoxLayout.Y_AXIS));

            JBLabel archTitle = new JBLabel("Auto-Archive");
            archTitle.setFont(archTitle.getFont().deriveFont(Font.BOLD));
            archTitle.setAlignmentX(Component.LEFT_ALIGNMENT);
            bottom.add(archTitle);

            JPanel row1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
            row1.setAlignmentX(Component.LEFT_ALIGNMENT);
            row1.add(archiveBox);
            row1.add(archiveDaysField);
            row1.add(new JBLabel("days"));
            bottom.add(row1);

            JPanel row2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
            row2.setAlignmentX(Component.LEFT_ALIGNMENT);
            row2.add(deleteBox);
            row2.add(deleteDaysField);
            row2.add(new JBLabel("days"));
            bottom.add(row2);

            JBLabel note = new JBLabel("<html>Pinned scripts are excluded. Local folders on disk are never deleted.</html>");
            note.setForeground(JBColor.GRAY);
            note.setFont(note.getFont().deriveFont(11.5f));
            note.setAlignmentX(Component.LEFT_ALIGNMENT);
            bottom.add(note);

            root.add(bottom, BorderLayout.SOUTH);
            return root;
        }

        @Override
        protected Action[] createLeftSideActions() {
            return new Action[]{
                    new AbstractAction("Reset Default") {
                        @Override
                        public void actionPerformed(java.awt.event.ActionEvent e) {
                            List<String> defPreserved = !state.defaultPreserved.isEmpty()
                                    ? state.defaultPreserved
                                    : List.of(".idea", ".gitignore", "global.d.ts", "index.d.ts", "tsconfig.json");
                            preservedEditor.setItems(defPreserved);
                            archiveBox.setSelected(true);
                            archiveDaysField.setEnabled(true);
                            archiveDaysField.setText(String.valueOf(state.defaultAutoArchiveDays));
                            deleteBox.setSelected(true);
                            deleteDaysField.setEnabled(true);
                            deleteDaysField.setText(String.valueOf(state.defaultArchiveDeleteDays));
                        }
                    }
            };
        }

        @Override
        protected void doOKAction() {
            int archiveDays;
            try {
                archiveDays = Integer.parseInt(archiveDaysField.getText().trim());
                if (archiveBox.isSelected() && archiveDays < 1) throw new NumberFormatException();
            } catch (NumberFormatException ex) {
                if (archiveBox.isSelected()) {
                    showError(ideProject, "Error", "Auto-archive duration must be a whole number of at least 1 day.");
                    return;
                }
                archiveDays = Math.max(1, state.settings.auto_archive_days);
            }

            int deleteDays;
            try {
                deleteDays = Integer.parseInt(deleteDaysField.getText().trim());
                if (deleteBox.isSelected() && deleteDays < 1) throw new NumberFormatException();
            } catch (NumberFormatException ex) {
                if (deleteBox.isSelected()) {
                    showError(ideProject, "Error", "Auto-delete archive duration must be a whole number of at least 1 day.");
                    return;
                }
                deleteDays = Math.max(1, state.settings.auto_delete_archived_days);
            }

            SettingsData next = new SettingsData();
            next.preserved = preservedEditor.getItemsIncludingPending();
            next.auto_archive_enabled = archiveBox.isSelected();
            next.auto_archive_days = Math.max(1, archiveDays);
            next.auto_delete_archived_enabled = deleteBox.isSelected();
            next.auto_delete_archived_days = Math.max(1, deleteDays);

            setOKActionEnabled(false);
            AspmClientService.getInstance().saveSettings(next)
                    .whenComplete(this.<CmdResult>replyHandler((r, err) -> {
                        if (r.ok) {
                            close(OK_EXIT_CODE);
                        } else {
                            setOKActionEnabled(true);
                            handleCmdResult(ideProject, "Settings Error", r);
                        }
                    }));
        }
    }

    // ---- Push Prompt Dialog ---------------------------------------------------------------------

    /** A prompt's text above the appsscript.json diff (Google left, local right). */
    private static JComponent withManifestDiff(JPanel text, @org.jetbrains.annotations.Nullable Project ideProject,
                                               DialogWrapper dialog, String projectPath, DiffFile manifest, boolean editable) {
        DiffRequestPanel diff = DiffManager.getInstance()
                .createRequestPanel(ideProject, dialog.getDisposable(), dialog.getWindow());
        diff.setRequest(AspmSyncDialog.request(ideProject, projectPath, manifest, editable));
        diff.getComponent().setPreferredSize(JBUI.size(820, 340));
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.add(text, BorderLayout.NORTH);
        root.add(diff.getComponent(), BorderLayout.CENTER);
        return root;
    }

    /** The question as a label; next to a diff it wraps at the diff's width. */
    private static JBLabel questionLabel(String question, boolean wrap) {
        String html = escapeHtml(question).replace("\n", "<br/>");
        JBLabel q = new JBLabel(wrap
                ? "<html><body style='width:" + JBUI.scale(580) + "px'>" + html + "</body></html>"
                : "<html>" + html + "</html>");
        q.setAlignmentX(Component.LEFT_ALIGNMENT);
        return q;
    }

    private static final class PushPromptDialog extends DialogWrapper {
        private final Project ideProject;
        private final PushPromptData prompt;

        PushPromptDialog(Project ideProject, PushPromptData prompt) {
            super(ideProject);
            this.ideProject = ideProject;
            this.prompt = prompt;
            setTitle(prompt.title != null && !prompt.title.isBlank() ? prompt.title : "ASPM Push Prompt");
            switch (prompt.kind != null ? prompt.kind : "") {
                case "manifest_overwrite" -> {
                    setOKButtonText("Push & Overwrite");
                    setCancelButtonText("Skip Push");
                }
                case "login" -> {
                    setOKButtonText("Login");
                    setCancelButtonText("Cancel");
                }
                case "enable_api" -> {
                    setOKButtonText("Retry Push");
                    setCancelButtonText("Cancel");
                }
                default -> {
                    setOKButtonText("Yes");
                    setCancelButtonText("Cancel");
                }
            }
            init();
        }

        @Override
        protected Action @org.jetbrains.annotations.NotNull [] createActions() {
            if (prompt.manifest == null) return super.createActions();
            Action useRemote = new DialogWrapperAction("Use Google's & Push") {
                @Override
                protected void doAction(java.awt.event.ActionEvent e) {
                    // Nothing unsaved may be left over the file ASPM is about to replace
                    AspmClientService.saveAllDocuments();
                    AspmClientService.getInstance().answerPushPromptUseRemote();
                    close(NEXT_USER_EXIT_CODE);
                }
            };
            return new Action[]{getOKAction(), useRemote, getCancelAction()};
        }

        @Override
        protected JComponent createCenterPanel() {
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
            if (prompt.manifest == null) panel.setPreferredSize(new Dimension(440, 140));

            JBLabel name = new JBLabel(prompt.name);
            name.setFont(name.getFont().deriveFont(Font.BOLD));
            name.setAlignmentX(Component.LEFT_ALIGNMENT);
            panel.add(name);
            panel.add(Box.createVerticalStrut(6));

            panel.add(questionLabel(prompt.question, prompt.manifest != null));

            if (prompt.manifest != null) {
                panel.add(Box.createVerticalStrut(6));
                JBLabel hint = new JBLabel("The local side is editable: Push & Overwrite sends it as you leave it here.");
                hint.setForeground(JBColor.GRAY);
                hint.setAlignmentX(Component.LEFT_ALIGNMENT);
                panel.add(hint);
                return withManifestDiff(panel, ideProject, this, prompt.projectPath, prompt.manifest, true);
            }
            if ("manifest_overwrite".equals(prompt.kind)) {
                String missing = AspmCompat.missingFeatureMessage(AspmClientService.getInstance().getState(),
                        AspmCompat.MANIFEST_DIFF, "Showing what differs");
                if (missing != null) {
                    panel.add(Box.createVerticalStrut(6));
                    JBLabel update = questionLabel(missing, false);
                    update.setForeground(JBColor.GRAY);
                    panel.add(update);
                }
            }

            if (prompt.url != null && !prompt.url.isBlank()) {
                panel.add(Box.createVerticalStrut(8));
                JButton link = new JButton("Open Apps Script Settings (" + prompt.url + ")");
                link.setAlignmentX(Component.LEFT_ALIGNMENT);
                link.addActionListener(e -> BrowserUtil.browse(prompt.url));
                panel.add(link);
            }
            return panel;
        }

        @Override
        protected void doOKAction() {
            // clasp reads the file from disk, and it may have been edited in the diff
            if (prompt.manifest != null) AspmClientService.saveAllDocuments();
            AspmClientService.getInstance().answerPushPrompt(true);
            super.doOKAction();
        }

        @Override
        public void doCancelAction() {
            AspmClientService.getInstance().answerPushPrompt(false);
            super.doCancelAction();
        }
    }

    // ---- Sync Prompt Dialog ---------------------------------------------------------------------

    private static final class SyncPromptDialog extends DialogWrapper {
        private final Project ideProject;
        private final SyncPromptData prompt;

        SyncPromptDialog(Project ideProject, SyncPromptData prompt) {
            super(ideProject);
            this.ideProject = ideProject;
            this.prompt = prompt;
            setTitle(prompt.title != null && !prompt.title.isBlank() ? prompt.title : "ASPM");
            setOKButtonText(prompt.primary);
            init();
        }

        @Override
        protected Action @org.jetbrains.annotations.NotNull [] createActions() {
            Action secondary = new DialogWrapperAction(prompt.secondary) {
                @Override
                protected void doAction(java.awt.event.ActionEvent e) {
                    AspmClientService.getInstance().answerSyncPrompt("secondary");
                    close(NEXT_USER_EXIT_CODE);
                }
            };
            return new Action[]{getOKAction(), secondary, getCancelAction()};
        }

        @Override
        protected JComponent createCenterPanel() {
            JPanel panel = new JPanel();
            panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));

            JBLabel name = new JBLabel(prompt.name);
            name.setFont(name.getFont().deriveFont(Font.BOLD));
            name.setAlignmentX(Component.LEFT_ALIGNMENT);
            panel.add(name);
            panel.add(Box.createVerticalStrut(6));

            JBLabel q = questionLabel(prompt.question, prompt.manifest != null);
            q.setIcon(Messages.getQuestionIcon());
            panel.add(q);
            if (prompt.manifest == null) return panel;
            // Read-only: Merge brings the two sides together, and conflicts open in the merge tool
            return withManifestDiff(panel, ideProject, this, prompt.projectPath, prompt.manifest, false);
        }

        @Override
        protected void doOKAction() {
            AspmClientService.getInstance().answerSyncPrompt("primary");
            super.doOKAction();
        }

        @Override
        public void doCancelAction() {
            AspmClientService.getInstance().answerSyncPrompt("cancel");
            super.doCancelAction();
        }
    }

    private static GridBagConstraints gbc() {
        GridBagConstraints g = new GridBagConstraints();
        g.insets = new Insets(4, 4, 4, 4);
        g.anchor = GridBagConstraints.WEST;
        return g;
    }

    private static DocumentListener simpleDocListener(Runnable r) {
        return new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { r.run(); }
            @Override public void removeUpdate(DocumentEvent e) { r.run(); }
            @Override public void changedUpdate(DocumentEvent e) { r.run(); }
        };
    }

    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
