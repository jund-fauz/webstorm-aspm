package com.jundfauz.aspm;

import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.openapi.extensions.PluginId;
import com.jundfauz.aspm.AspmModels.StateSnapshot;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

/**
 * Version handshake with the ASPM desktop app. The app, this plugin and the Chrome extension ship
 * separately, so either side can be too old for a feature: the app sends its version, the features
 * it offers and the oldest plugin it supports; this plugin sends its own version in the
 * {@code X-ASPM-Client-Version} header. See notes/compatibility.md before adding a feature.
 *
 * <p>Every side has a private (build) version, bumped on every change and used for comparisons,
 * and a public version, the one its store shows. Only store builds carry a public version, and a
 * warning about a store build names public versions, so the user sees a number the store offers.
 */
final class AspmCompat {
    private AspmCompat() {}

    static final String PLUGIN_ID = "com.jundfauz.aspm";

    /** A minimum version: private, and the first public (store) release with it (null: unknown). */
    record Req(String version, String publicVersion) {}

    /** Oldest ASPM app with every feature this plugin uses (the first that reports its features). */
    static final Req MIN_APP = new Req("2.8.0", "2.5.0");

    /** App features, as listed in the state payload's {@code features}. */
    static final String DIFF = "diff";     // Diff dialog: diff, merge, stash, stash_pop, stash_drop, discard
    static final String PULL = "pull";
    static final String SYNC_PROMPT = "sync_prompt";
    static final String MERGE_TOOL = "merge_tool"; // 3-way merge tool, abort_merge, use_local, use_remote
    static final String MANIFEST_DIFF = "manifest_diff"; // prompts carry both appsscript.json texts, "use_remote" answer

    /**
     * First app version that reports {@code feature}, for the "update the app" message. Diff, Pull
     * and the sync prompts came in 2.7.0, but only 2.8.0 reports features, so that is what counts.
     * Add a case (with the first Microsoft Store release that has it) when a feature arrives in a
     * later app version.
     */
    static Req sinceApp(String feature) {
        return switch (feature) {
            case MERGE_TOOL -> new Req("2.9.0", "2.5.0");
            case MANIFEST_DIFF -> new Req("2.14.0", "2.6.0");
            default -> MIN_APP;
        };
    }

    /** {@link #sinceApp} as the user should read it for the connected app. */
    static String sinceAppText(StateSnapshot state, String feature) {
        return appMinText(state, sinceApp(feature));
    }

    /** build.properties, written by build.ps1: this build's private and public version. */
    private static final Properties BUILD = loadBuild();

    private static Properties loadBuild() {
        Properties p = new Properties();
        try (InputStream in = AspmCompat.class.getResourceAsStream("build.properties")) {
            if (in != null) p.load(in);
        } catch (IOException ignored) {
        }
        return p;
    }

    /** This plugin's private version (a Marketplace build's plugin.xml holds its public one). */
    static String pluginVersion() {
        String v = BUILD.getProperty("version", "").trim();
        if (!v.isEmpty()) return v;
        IdeaPluginDescriptor d = PluginManagerCore.getPlugin(PluginId.getId(PLUGIN_ID));
        return d != null && d.getVersion() != null ? d.getVersion() : "0";
    }

    /** This plugin's public version in a JetBrains Marketplace build, else null. */
    static String pluginPublicVersion() {
        String v = BUILD.getProperty("publicVersion", "").trim();
        return v.isEmpty() ? null : v;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /**
     * A minimum app version as the user should read it: the Microsoft Store version for a Store
     * build of the app, or for an app too old to say what it is (most likely from the Store).
     */
    private static String appMinText(StateSnapshot state, Req min) {
        String appPublic = state != null ? blankToNull(state.appPublicVersion) : null;
        boolean fromStore = appPublic != null || state == null || blankToNull(state.appVersion) == null;
        if (!fromStore) return min.version();
        return min.publicVersion() != null ? min.publicVersion() : "the latest release";
    }

    /** The connected app's version as the user should read it, or null when it didn't say. */
    private static String appVersionText(StateSnapshot state) {
        if (state == null) return null;
        String pub = blankToNull(state.appPublicVersion);
        return pub != null ? pub : blankToNull(state.appVersion);
    }

    /** True when {@code version} is older than {@code min}; a missing version counts as older. */
    static boolean isOlder(String version, String min) {
        if (version == null || version.isBlank()) return true;
        long[] a = parts(version), b = parts(min);
        int len = Math.max(a.length, b.length);
        a = Arrays.copyOf(a, len);
        b = Arrays.copyOf(b, len);
        for (int i = 0; i < len; i++) {
            if (a[i] != b[i]) return a[i] < b[i];
        }
        return false;
    }

    private static long[] parts(String version) {
        String[] raw = version.trim().replaceFirst("^[vV]", "").split("\\.");
        long[] out = new long[raw.length];
        for (int i = 0; i < raw.length; i++) {
            String digits = raw[i].replaceFirst("\\D.*$", "");
            out[i] = digits.isEmpty() ? 0 : Long.parseLong(digits);
        }
        return out;
    }

    /** Whether the connected app offers {@code feature}. Apps before 2.8.0 send no feature list. */
    static boolean appHas(StateSnapshot state, String feature) {
        List<String> features = state != null ? state.features : null;
        return features != null && features.contains(feature);
    }

    /** Why a feature can't be used with the connected app, or null when it can. */
    static String missingFeatureMessage(StateSnapshot state, String feature, String what) {
        if (appHas(state, feature)) return null;
        String running = appVersionText(state);
        return what + " needs ASPM desktop app " + sinceAppText(state, feature) + " or newer"
                + (running != null ? " (running " + running + ")" : "")
                + ". Update ASPM from the Microsoft Store.";
    }

    /** Warning when the app is older than this plugin needs, or null. */
    static String appWarning(StateSnapshot state) {
        if (!isOlder(state != null ? state.appVersion : null, MIN_APP.version())) return null;
        String have = appVersionText(state);
        return "ASPM desktop app " + (have != null ? have : "(an older version)")
                + " is older than this plugin needs (" + appMinText(state, MIN_APP) + ")."
                + " Update it from the Microsoft Store to use every feature.";
    }

    /** Warning when this plugin is older than the app needs, or null. */
    static String pluginWarning(StateSnapshot state) {
        String min = state != null ? state.minPluginVersion : null;
        if (min == null || !isOlder(pluginVersion(), min)) return null;
        String have = pluginVersion(), need = min;
        String pub = pluginPublicVersion();
        if (pub != null) {
            // A Marketplace build: name Marketplace versions
            String minPublic = blankToNull(state.minPluginPublicVersion);
            have = pub;
            need = minPublic != null ? minPublic : "the latest release";
        }
        return "This ASPM plugin (" + have + ") is older than ASPM " + appVersionText(state)
                + " needs (" + need + "). Update it in Settings > Plugins.";
    }
}
