package com.jundfauz.aspm;

import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.event.DocumentEvent;
import com.intellij.openapi.editor.event.DocumentListener;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.EditorNotificationPanel;
import com.intellij.ui.EditorNotificationProvider;
import com.intellij.ui.EditorNotifications;
import com.jundfauz.aspm.AspmModels.MergeFile;
import com.jundfauz.aspm.AspmModels.ProjectItem;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Function;

/**
 * Banner above a file of an ASPM project that still holds conflict markers from Merge / Stash Pop,
 * like git's "Resolve conflicts" in the IDE: open the 3-way merge tool, take one side, or abort.
 */
public final class AspmConflictBanner implements EditorNotificationProvider {

    @Override
    public @Nullable Function<? super @NotNull FileEditor, ? extends @Nullable JComponent> collectNotificationData(
            @NotNull Project project, @NotNull VirtualFile file) {
        if (file.isDirectory() || !file.isInLocalFileSystem()) return null;
        Document doc = FileDocumentManager.getInstance().getDocument(file);
        if (doc == null || !hasMarkers(doc.getCharsSequence())) return null;
        AspmClientService client = AspmClientService.getInstance();
        ProjectItem item = client.findProjectForFile(file.getPath());
        if (item == null) return null;
        String rel = relativePath(item, file);
        String theirs = doc.getCharsSequence().toString().contains("\n>>>>>>> STASH") ? "Stash" : "Google";
        return editor -> {
            EditorNotificationPanel panel = new EditorNotificationPanel(editor, EditorNotificationPanel.Status.Warning);
            panel.setText("ASPM: this file has merge conflicts (local vs " + theirs + ").");
            boolean tool = AspmCompat.appHas(client.getState(), AspmCompat.MERGE_TOOL);
            if (tool) {
                panel.createActionLabel("Resolve in merge tool...", () -> resolve(project, item, rel));
                panel.createActionLabel("Use Local", () -> takeSide(project, item, rel, false, theirs));
                panel.createActionLabel("Use " + theirs, () -> takeSide(project, item, rel, true, theirs));
                panel.createActionLabel("Abort Merge", () -> abort(project, item));
            } else {
                panel.setText("ASPM: this file has merge conflicts. Edit the <<<<<<< / ======= / >>>>>>> blocks, "
                        + "or update ASPM for the 3-way merge tool.");
            }
            panel.createActionLabel("Diff...", () -> AspmSyncDialog.show(project, item));
            return panel;
        };
    }

    /** Lines starting with the three git-style markers, in order. */
    static boolean hasMarkers(CharSequence text) {
        String s = text.toString();
        int start = lineStart(s, "<<<<<<< ", 0);
        if (start < 0) return false;
        int mid = lineStart(s, "=======", start);
        return mid >= 0 && lineStart(s, ">>>>>>> ", mid) >= 0;
    }

    private static int lineStart(String s, String marker, int from) {
        int i = from;
        while ((i = s.indexOf(marker, i)) >= 0) {
            if (i == 0 || s.charAt(i - 1) == '\n') return i;
            i += marker.length();
        }
        return -1;
    }

    private static String relativePath(ProjectItem item, VirtualFile file) {
        String root = item.path.replace('\\', '/');
        while (root.endsWith("/")) root = root.substring(0, root.length() - 1);
        return file.getPath().substring(root.length() + 1);
    }

    private static void resolve(Project project, ProjectItem item, String rel) {
        AspmClientService client = AspmClientService.getInstance();
        if (!client.isConnected()) {
            notify(project, "Open the ASPM desktop app first.", NotificationType.WARNING);
            return;
        }
        notify(project, "Reading the merge from ASPM...", NotificationType.INFORMATION);
        client.getDiff(item).whenComplete((d, err) -> ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed()) return;
            String error = err != null ? AspmClientService.unwrap(err)
                    : d.error != null && !d.error.isBlank() ? d.error : null;
            if (error != null) {
                notify(project, error, NotificationType.ERROR);
                return;
            }
            MergeFile f = d.merging() ? d.merge.file(rel) : null;
            if (f == null) {
                notify(project, "ASPM has no unfinished merge for " + rel + ", so there is nothing to compare. "
                        + "Edit the <<<<<<< / ======= / >>>>>>> blocks by hand.", NotificationType.WARNING);
                return;
            }
            String openError = AspmMergeTool.open(project, item.path, d.merge, f, null);
            if (openError != null) notify(project, openError, NotificationType.ERROR);
        }, ModalityState.any()));
    }

    private static void takeSide(Project project, ProjectItem item, String rel, boolean remote, String theirs) {
        String side = remote ? theirs : "local";
        if (Messages.showYesNoDialog(project, "Keep the " + side + " version of " + rel + " whole?\n"
                        + "The other side's changes to this file are dropped.",
                "Resolve " + rel, Messages.getQuestionIcon()) != Messages.YES) return;
        AspmClientService.getInstance().sendSyncOp(item, remote ? "use_remote" : "use_local", rel)
                .thenAccept(r -> showError(project, r));
    }

    private static void abort(Project project, ProjectItem item) {
        if (Messages.showYesNoDialog(project,
                "Undo the merge? Every file it changed goes back to how it was before,\n"
                        + "including your conflict fixes so far.",
                "Abort Merge", Messages.getWarningIcon()) != Messages.YES) return;
        AspmClientService.getInstance().sendSyncOp(item, "abort_merge").thenAccept(r -> showError(project, r));
    }

    private static void showError(Project project, AspmModels.CmdResult r) {
        if (!r.ok) notify(project, r.error != null ? r.error : "ASPM refused the request.", NotificationType.ERROR);
    }

    private static void notify(Project project, String text, NotificationType type) {
        NotificationGroupManager.getInstance().getNotificationGroup("ASPM Notifications")
                .createNotification(text, type).notify(project);
    }

    /** Shows or hides the banner as markers appear or go away while the file is edited or reloaded. */
    public static final class MarkerWatcher implements DocumentListener {
        private final Map<Document, Boolean> last = new WeakHashMap<>();

        @Override
        public void documentChanged(@NotNull DocumentEvent event) {
            Document doc = event.getDocument();
            boolean now = hasMarkers(doc.getCharsSequence());
            Boolean before;
            synchronized (last) {
                before = last.put(doc, now);
            }
            if (before != null && before == now) return;
            if (before == null && !now) return;
            VirtualFile file = FileDocumentManager.getInstance().getFile(doc);
            if (file == null) return;
            for (Project p : ProjectManager.getInstance().getOpenProjects()) {
                EditorNotifications.getInstance(p).updateNotifications(file);
            }
        }
    }
}
