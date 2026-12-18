package com.jundfauz.aspm;

import com.intellij.ide.BrowserUtil;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Finds and launches the ASPM Windows desktop application (MSIX Store install, saved exe path,
 * standard local locations, or user-selected aspm.exe).
 */
public final class AspmLauncher {
    private static final String PROP_EXE_PATH = "com.jundfauz.aspm.exePath";
    private static final String MSIX_APP_ID = "shell:AppsFolder\\JundFauz.ASPM_xaz89ks5nhb3m!ASPM";
    /** Microsoft Store page of the ASPM desktop app (Store ID 9P116KDPH87J). */
    public static final String STORE_URL = "https://apps.microsoft.com/detail/9P116KDPH87J";

    private AspmLauncher() {}

    public static void openStore() {
        BrowserUtil.browse(STORE_URL);
    }

    public static void launch(Project project) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            // 1. User-configured executable path
            String saved = PropertiesComponent.getInstance().getValue(PROP_EXE_PATH);
            if (saved != null && !saved.isBlank() && Files.isRegularFile(Path.of(saved))) {
                if (spawnExe(saved)) return;
            }

            // 2. Installed MSIX / Microsoft Store package
            if (isMsixInstalled()) {
                try {
                    new ProcessBuilder("explorer.exe", MSIX_APP_ID).start();
                    return;
                } catch (IOException ignored) {}
            }

            // 3. Common local build / install locations
            for (Path candidate : candidateExePaths()) {
                if (Files.isRegularFile(candidate) && spawnExe(candidate.toString())) {
                    PropertiesComponent.getInstance().setValue(PROP_EXE_PATH, candidate.toString());
                    return;
                }
            }

            // 4. PATH lookup
            String onPath = findOnPath();
            if (onPath != null && spawnExe(onPath)) {
                return;
            }

            // 5. Not installed (or not found): offer the Microsoft Store, or locate aspm.exe once
            ApplicationManager.getApplication().invokeLater(() -> {
                int choice = Messages.showYesNoCancelDialog(
                        project,
                        "Could not find the ASPM Windows app (MSIX or aspm.exe).\n"
                                + "Install it from the Microsoft Store, or locate aspm.exe if you already have it.",
                        "Open ASPM",
                        "Get from Microsoft Store",
                        "Locate aspm.exe...",
                        "Cancel",
                        Messages.getQuestionIcon()
                );
                if (choice == Messages.YES) {
                    openStore();
                } else if (choice == Messages.NO) {
                    Path picked = chooseExePath(project);
                    if (picked != null) {
                        spawnExe(picked.toString());
                    }
                }
            });
        });
    }

    public static Path chooseExePath(Project project) {
        FileChooserDescriptor descriptor = FileChooserDescriptorFactory.createSingleFileDescriptor("exe");
        descriptor.setTitle("Select ASPM Executable (aspm.exe)");
        descriptor.setDescription("Choose aspm.exe so WebStorm can launch the ASPM desktop app.");
        VirtualFile vf = FileChooser.chooseFile(descriptor, project, null);
        if (vf == null) return null;
        Path path = Path.of(vf.getPath());
        PropertiesComponent.getInstance().setValue(PROP_EXE_PATH, path.toString());
        return path;
    }

    private static boolean spawnExe(String exePath) {
        try {
            new ProcessBuilder(exePath).start();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean isMsixInstalled() {
        try {
            Process p = new ProcessBuilder(
                    "powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden",
                    "-Command", "if (Get-AppxPackage -Name 'JundFauz.ASPM') { exit 0 } else { exit 1 }"
            ).start();
            return p.waitFor(4, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static List<Path> candidateExePaths() {
        String localAppData = System.getenv("LOCALAPPDATA");
        String userHome = System.getProperty("user.home", ".");
        return List.of(
                Path.of("D:\\PROGRAM\\@Tools\\internal-tools\\ASPM\\target\\release\\aspm.exe"),
                Path.of(localAppData != null ? localAppData : userHome, "Programs", "ASPM", "aspm.exe"),
                Path.of(userHome, "ASPM", "aspm.exe")
        );
    }

    private static String findOnPath() {
        try {
            Process p = new ProcessBuilder("cmd.exe", "/c", "where aspm.exe").start();
            if (p.waitFor(2, TimeUnit.SECONDS) && p.exitValue() == 0) {
                String out = new String(p.getInputStream().readAllBytes()).trim();
                if (!out.isEmpty()) {
                    return out.lines().findFirst().orElse(null);
                }
            }
        } catch (Exception ignored) {}
        return null;
    }
}
