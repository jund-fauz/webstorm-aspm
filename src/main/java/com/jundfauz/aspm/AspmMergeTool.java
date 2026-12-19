package com.jundfauz.aspm;

import com.intellij.diff.DiffManager;
import com.intellij.diff.DiffRequestFactory;
import com.intellij.diff.InvalidDiffRequestException;
import com.intellij.diff.merge.MergeRequest;
import com.intellij.diff.merge.MergeResult;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.jundfauz.aspm.AspmModels.MergeFile;
import com.jundfauz.aspm.AspmModels.MergeInfo;

import java.nio.charset.Charset;
import java.util.List;

/** The IDE's 3-way merge tool for a file left in conflict by an ASPM Merge / Stash Pop. */
final class AspmMergeTool {
    private AspmMergeTool() {}

    /**
     * Local on the left, the result (written to the local file) in the middle, Google or the stash
     * on the right, against the last sync. {@code onDone} runs after Apply (not after Cancel).
     * Returns an error message, or null when the tool opened. Call on the EDT.
     */
    static String open(Project ideProject, String projectPath, MergeInfo merge, MergeFile f, Runnable onDone) {
        VirtualFile vf = LocalFileSystem.getInstance().refreshAndFindFileByPath(
                projectPath.replace('\\', '/') + "/" + f.path);
        if (vf == null) return f.path + " is missing from the project folder. Refresh and try again.";
        Charset cs = vf.getCharset();
        String theirs = merge.theirsName();
        List<byte[]> contents = List.of(f.local.getBytes(cs), f.base.getBytes(cs), f.theirs.getBytes(cs));
        List<String> titles = List.of("Local (yours)", "Last sync", theirs.equals("Google") ? "Google (remote)" : "Stash");
        try {
            MergeRequest request = DiffRequestFactory.getInstance().createMergeRequest(
                    ideProject, vf, contents, "Merge " + f.path, titles, result -> {
                        if (result == MergeResult.CANCEL) return;
                        // ASPM reads the files from disk (saving needs the write-intent lock)
                        AspmClientService.saveAllDocuments();
                        if (onDone != null) onDone.run();
                    });
            DiffManager.getInstance().showMerge(ideProject, request);
            return null;
        } catch (InvalidDiffRequestException e) {
            return "Could not open the merge tool: " + e.getMessage();
        }
    }
}
