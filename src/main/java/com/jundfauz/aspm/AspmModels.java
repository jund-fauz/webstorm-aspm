package com.jundfauz.aspm;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure DTOs matching the JSON payloads sent by the ASPM Windows desktop app.
 * No business logic is duplicated here.
 */
public final class AspmModels {
    private AspmModels() {}

    public static final class ProjectItem {
        public String id = "";
        public String path = "";
        public String version = "latest";
        public boolean archived = false;
        public Long archived_at = null;
        public boolean pinned = false;
        public Long last_touched = null;

        public String displayName() {
            String base = formatNameFromPath(path);
            if (version != null && !version.isEmpty() && !"latest".equals(version)) {
                return base + " (v" + version + ")";
            }
            return base;
        }
    }

    public static final class SettingsData {
        public List<String> preserved = new ArrayList<>();
        public boolean auto_archive_enabled = true;
        public int auto_archive_days = 14;
        public boolean auto_delete_archived_enabled = true;
        public int auto_delete_archived_days = 30;
    }

    /** The ignore rules clasp applies to one project; {@code exists} is false while they are its defaults. */
    public static final class ClaspIgnoreData {
        public boolean exists = false;
        public List<String> entries = new ArrayList<>();
        public List<String> defaults = new ArrayList<>();
        public boolean keptOnClone = false;
    }

    public static final class StateSnapshot {
        public List<ProjectItem> projects = new ArrayList<>();
        public SettingsData settings = new SettingsData();
        public List<String> cloning = new ArrayList<>();
        /** Script ids with a function running in Chrome, and those already asked to stop */
        public List<String> running = new ArrayList<>();
        public List<String> stopping = new ArrayList<>();
        public int chromeCount = 0;
        public String bridgeStatus = "Chrome: not connected";
        public String defaultDir = "";
        public List<String> defaultPreserved = new ArrayList<>();
        public int defaultAutoArchiveDays = 14;
        public int defaultArchiveDeleteDays = 30;
        /** Version handshake (null from ASPM before 2.8.0); see AspmCompat */
        public String appVersion = null;
        /** The app's Microsoft Store version (null unless it is a Store build) */
        public String appPublicVersion = null;
        public List<String> features = null;
        public String minPluginVersion = null;
        /** First Marketplace release of minPluginVersion (null: not known yet) */
        public String minPluginPublicVersion = null;
    }

    public static final class PushPromptData {
        public String name = "";
        public String kind = "";
        public String title = "";
        public String question = "";
        public String url = null;
        public String projectPath = "";
        /** Both sides of appsscript.json (ASPM 2.14.0+; null: not a manifest question, or Google unreadable) */
        public DiffFile manifest = null;
    }

    /** A Pull/Push question with two answers besides Cancel (local changes, newer remote code). */
    public static final class SyncPromptData {
        public String name = "";
        public String kind = "";
        public String title = "";
        public String question = "";
        public String primary = "Yes";
        public String secondary = "No";
        public List<String> files = new ArrayList<>();
        public String projectPath = "";
        /** Both sides of appsscript.json when it is one of {@link #files} (ASPM 2.14.0+), else null */
        public DiffFile manifest = null;
    }

    /** One file that differs between the local project and Google. Texts are null when the file is missing. */
    public static final class DiffFile {
        public String path = "";
        public String summary = "";
        /** "added" / "modified" / "deleted" since the last sync, or null when that side is unchanged */
        public String local = null;
        public String remote = null;
        public String localText = null;
        public String remoteText = null;
        public String baseText = null;

        @Override
        public String toString() {
            return path + "   —   " + summary;
        }
    }

    /** Reply to {@code diff}: local vs remote files of one project. */
    /** A file left with conflict markers by Merge / Stash Pop: the three sides for the merge tool. */
    public static final class MergeFile {
        public String path = "";
        /** At the last sync ("" when the file did not exist) */
        public String base = "";
        /** Local, before the merge */
        public String local = "";
        /** Google (Merge) or the stash (Stash Pop) */
        public String theirs = "";
    }

    /** An unfinished Merge / Stash Pop (ASPM 2.9.0+), like git's MERGE_HEAD. */
    public static final class MergeInfo {
        /** "REMOTE" or "STASH" */
        public String theirsLabel = "REMOTE";
        public List<MergeFile> files = new ArrayList<>();

        public String theirsName() {
            return "STASH".equals(theirsLabel) ? "Stash" : "Google";
        }

        public MergeFile file(String path) {
            return files.stream().filter(f -> f.path.equals(path)).findFirst().orElse(null);
        }
    }

    public static final class DiffData {
        public String error = null;
        public boolean hasBase = false;
        public int stashCount = 0;
        public String stashLabel = null;
        public List<DiffFile> files = new ArrayList<>();
        /** null when no merge is in progress (or ASPM is older than 2.9.0) */
        public MergeInfo merge = null;

        public boolean merging() {
            return merge != null && !merge.files.isEmpty();
        }

        public boolean anyLocal() {
            return files.stream().anyMatch(f -> f.local != null);
        }

        public boolean anyRemote() {
            return files.stream().anyMatch(f -> f.remote != null);
        }
    }

    public static final class ScriptMatch {
        public String id = "";
        public String name = "";

        @Override
        public String toString() {
            return name + "  —  " + id;
        }
    }

    public static final class FunctionEntry {
        public final String name;
        public final String file;

        public FunctionEntry(String name, String file) {
            this.name = name;
            this.file = file;
        }

        @Override
        public String toString() {
            return name + "   (" + file + ".gs)";
        }
    }

    public static final class FetchResult {
        public boolean isSearch;
        public String scriptId = "";
        public String title = "";
        public List<String> versions = Collections.emptyList();
        public Map<String, String> descriptions = new LinkedHashMap<>();
        public String suggestedPath = "";
        public List<ScriptMatch> matches = Collections.emptyList();
        public String error = null;
    }

    public static final class CmdResult {
        public final boolean ok;
        public final String error;

        public CmdResult(boolean ok, String error) {
            this.ok = ok;
            this.error = error;
        }
    }

    public static String normalizePath(String p) {
        if (p == null) return "";
        String s = p.trim().replace('/', '\\');
        while (s.endsWith("\\") && s.length() > 3) {
            s = s.substring(0, s.length() - 1);
        }
        return s.toLowerCase();
    }

    public static String formatNameFromPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) return "(unnamed)";
        String trimmed = rawPath.replaceAll("[\\\\/]+$", "");
        String folder;
        try {
            Path p = Path.of(trimmed).getFileName();
            folder = p != null ? p.toString() : trimmed;
        } catch (Exception e) {
            int sep = Math.max(trimmed.lastIndexOf('\\'), trimmed.lastIndexOf('/'));
            folder = sep >= 0 ? trimmed.substring(sep + 1) : trimmed;
        }
        StringBuilder out = new StringBuilder();
        boolean prevLetter = false;
        for (int i = 0; i < folder.length(); i++) {
            char c = folder.charAt(i);
            if (c == '-' || c == '_') c = ' ';
            if (Character.isLetter(c)) {
                out.append(prevLetter ? Character.toLowerCase(c) : Character.toUpperCase(c));
                prevLetter = true;
            } else {
                out.append(c);
                prevLetter = false;
            }
        }
        return out.toString();
    }

    public static String formatAge(Long unixSecs) {
        if (unixSecs == null) return null;
        long now = System.currentTimeMillis() / 1000L;
        long days = Math.max(0, (now - unixSecs) / 86_400L);
        return days <= 0 ? "<1d ago" : days + "d ago";
    }
}
