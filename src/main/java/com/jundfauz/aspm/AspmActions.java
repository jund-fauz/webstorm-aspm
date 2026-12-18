package com.jundfauz.aspm;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import com.jundfauz.aspm.AspmModels.ProjectItem;
import org.jetbrains.annotations.NotNull;

/**
 * Tools -> ASPM quick actions operating on the currently open WebStorm project
 * (or global ASPM dialogs / launching the ASPM desktop app).
 */
public final class AspmActions {
    private AspmActions() {}

    /** Whether ASPM is reachable; when it isn't, offers to launch it. */
    private static boolean requireConnection(Project project) {
        AspmClientService svc = AspmClientService.getInstance();
        if (svc.isConnected()) return true;
        int ans = Messages.showYesNoDialog(
                project,
                "ASPM Windows desktop app is not running.\nLaunch ASPM now?",
                "ASPM Not Running",
                "Open ASPM",
                "Cancel",
                Messages.getWarningIcon()
        );
        if (ans == Messages.YES) {
            AspmLauncher.launch(project);
            svc.triggerReconnectNow();
        }
        return false;
    }

    /** Runs one function of the project cloned in {@code projectPath}, as clicked in the editor gutter. */
    static void runFunction(Project project, String projectPath, String functionName, String fileHint) {
        if (!requireConnection(project)) return;
        AspmClientService svc = AspmClientService.getInstance();
        ProjectItem item = svc.findProjectForBasePath(projectPath);
        if (item == null) {
            Messages.showInfoMessage(
                    project,
                    "This folder is not registered in ASPM:\n" + projectPath
                            + "\n\nUse 'ASPM -> Add Project...' or open the ASPM Tool Window.",
                    "Project Not Found in ASPM"
            );
            return;
        }
        // Progress and execution logs show up in the tool window
        ToolWindow toolWindow = ToolWindowManager.getInstance(project).getToolWindow("ASPM");
        if (toolWindow != null) toolWindow.show();
        svc.sendRun(item, functionName, fileHint, true, true)
                .thenAccept(r -> AspmDialogs.handleCmdResult(project, "Run Error", r));
    }

    private static ProjectItem requireCurrentProject(AnActionEvent e) {
        Project project = e.getProject();
        if (!requireConnection(project)) return null;
        AspmClientService svc = AspmClientService.getInstance();
        String basePath = project != null ? project.getBasePath() : null;
        ProjectItem item = svc.findProjectForBasePath(basePath);
        if (item == null) {
            Messages.showInfoMessage(
                    project,
                    "This WebStorm folder is not registered in ASPM:\n" + (basePath != null ? basePath : "(none)")
                            + "\n\nUse 'ASPM -> Add Project...' or open the ASPM Tool Window.",
                    "Project Not Found in ASPM"
            );
        }
        return item;
    }

    public static final class PushCurrentAction extends AnAction implements DumbAware {
        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            ProjectItem item = requireCurrentProject(e);
            if (item == null) return;
            AspmClientService.getInstance().sendPush(item)
                    .thenAccept(r -> AspmDialogs.handleCmdResult(e.getProject(), "Push Error", r));
        }
    }

    public static final class RunCurrentAction extends AnAction implements DumbAware {
        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            ProjectItem item = requireCurrentProject(e);
            if (item == null) return;
            AspmDialogs.showRunDialog(e.getProject(), item);
        }
    }

    public static final class StopCurrentAction extends AnAction implements DumbAware {
        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            ProjectItem item = requireCurrentProject(e);
            if (item == null) return;
            AspmClientService.getInstance().sendStop(item)
                    .thenAccept(r -> AspmDialogs.handleCmdResult(e.getProject(), "Stop Error", r));
        }
    }

    public static final class PullCurrentAction extends AnAction implements DumbAware {
        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            ProjectItem item = requireCurrentProject(e);
            if (item == null) return;
            AspmClientService.getInstance().sendPull(item)
                    .thenAccept(r -> AspmDialogs.handleCmdResult(e.getProject(), "Pull Error", r));
        }
    }

    public static final class DiffCurrentAction extends AnAction implements DumbAware {
        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            ProjectItem item = requireCurrentProject(e);
            if (item == null) return;
            ApplicationManager.getApplication().invokeLater(() -> AspmSyncDialog.show(e.getProject(), item));
        }
    }

    public static final class TogglePinCurrentAction extends AnAction implements DumbAware {
        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            ProjectItem item = requireCurrentProject(e);
            if (item == null) return;
            AspmClientService.getInstance().sendTogglePin(item)
                    .thenAccept(r -> AspmDialogs.handleCmdResult(e.getProject(), "Pin Error", r));
        }
    }

    public static final class AddProjectAction extends AnAction implements DumbAware {
        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            AspmDialogs.showAddOrEditDialog(e.getProject(), null);
        }
    }

    public static final class SettingsAction extends AnAction implements DumbAware {
        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            AspmDialogs.showSettingsDialog(e.getProject());
        }
    }

    public static final class OpenAspmAppAction extends AnAction implements DumbAware {
        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            AspmLauncher.launch(e.getProject());
            AspmClientService.getInstance().triggerReconnectNow();
        }
    }

    public static final class SetAspmExePathAction extends AnAction implements DumbAware {
        @Override
        public @NotNull ActionUpdateThread getActionUpdateThread() {
            return ActionUpdateThread.BGT;
        }

        @Override
        public void actionPerformed(@NotNull AnActionEvent e) {
            AspmLauncher.chooseExePath(e.getProject());
        }
    }
}
