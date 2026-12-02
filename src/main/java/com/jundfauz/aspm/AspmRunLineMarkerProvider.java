package com.jundfauz.aspm;

import com.intellij.codeInsight.daemon.LineMarkerInfo;
import com.intellij.codeInsight.daemon.LineMarkerProviderDescriptor;
import com.intellij.icons.AllIcons;
import com.intellij.lang.javascript.psi.JSFile;
import com.intellij.lang.javascript.psi.JSFunction;
import com.intellij.lang.javascript.psi.ecma6.JSFunctionSignature;
import com.intellij.openapi.editor.markup.GutterIconRenderer;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;

/**
 * Run icon in the gutter beside every global function of a clasp project. Clicking it asks the ASPM
 * Windows app to run that function in the Apps Script editor.
 */
public final class AspmRunLineMarkerProvider extends LineMarkerProviderDescriptor {

    @Override
    public @NotNull String getName() {
        return "Run function in Apps Script (ASPM)";
    }

    @Override
    public @NotNull Icon getIcon() {
        return AllIcons.RunConfigurations.TestState.Run;
    }

    @Override
    public @Nullable LineMarkerInfo<?> getLineMarkerInfo(@NotNull PsiElement element) {
        // Line markers belong on leaf elements: here, the name of a function declared directly in the file
        if (element.getFirstChild() != null) return null;
        if (!(element.getParent() instanceof JSFunction function)) return null;
        if (function instanceof JSFunctionSignature || function.getNameIdentifier() != element) return null;
        if (!(function.getParent() instanceof JSFile)) return null;

        // The Apps Script editor treats names ending in '_' as private and won't run them
        String name = function.getName();
        if (name == null || name.endsWith("_")) return null;

        VirtualFile file = element.getContainingFile().getOriginalFile().getVirtualFile();
        if (file == null || !file.isInLocalFileSystem() || !isScriptSource(file.getName())) return null;
        VirtualFile root = findClaspRoot(file);
        if (root == null) return null;
        String relative = VfsUtilCore.getRelativePath(file, root, '/');
        if (relative == null || ("/" + relative).contains("/node_modules/")) return null;

        // Start connecting now, so the first click doesn't find a service that was only just created
        AspmClientService.getInstance();

        String rootPath = root.getPath();
        String fileHint = relative.substring(0, relative.lastIndexOf('.'));
        String label = "Push & Run '" + name + "' in Apps Script";
        return new LineMarkerInfo<>(
                element,
                element.getTextRange(),
                getIcon(),
                e -> label,
                (event, e) -> AspmActions.runFunction(e.getProject(), rootPath, name, fileHint),
                GutterIconRenderer.Alignment.LEFT,
                () -> label
        );
    }

    private static boolean isScriptSource(String fileName) {
        return (fileName.endsWith(".js") || fileName.endsWith(".gs") || fileName.endsWith(".ts"))
                && !fileName.endsWith(".d.ts");
    }

    /** The nearest parent folder holding .clasp.json, i.e. the Apps Script project the file belongs to. */
    private static VirtualFile findClaspRoot(VirtualFile file) {
        for (VirtualFile dir = file.getParent(); dir != null; dir = dir.getParent()) {
            if (dir.findChild(".clasp.json") != null) return dir;
        }
        return null;
    }
}
