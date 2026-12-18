package com.jundfauz.aspm;

import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.openapi.extensions.PluginId;
import com.jundfauz.aspm.AspmModels.StateSnapshot;

import java.util.Arrays;
import java.util.List;

/**
 * Version handshake with the ASPM desktop app. The app, this plugin and the Chrome extension ship
 * separately, so either side can be too old for a feature: the app sends its version, the features
 * it offers and the oldest plugin it supports; this plugin sends its own version in the
 * {@code X-ASPM-Client-Version} header. See notes/compatibility.md before adding a feature.
 */
final class AspmCompat {
    private AspmCompat() {}

    static final String PLUGIN_ID = "com.jundfauz.aspm";

    /** Oldest ASPM app with every feature this plugin uses (the first that reports its features). */
    static final String MIN_APP_VERSION = "2.8.0";

    /** App features, as listed in the state payload's {@code features}. */
    static final String DIFF = "diff";     // Diff dialog: diff, merge, stash, stash_pop, stash_drop, discard
    static final String PULL = "pull";
    static final String SYNC_PROMPT = "sync_prompt";
    static final String MERGE_TOOL = "merge_tool"; // 3-way merge tool, abort_merge, use_local, use_remote

    /**
     * First app version that reports {@code feature}, for the "update the app" message. Diff, Pull
     * and the sync prompts came in 2.7.0, but only 2.8.0 reports features, so that is what counts.
     * Add a case when a feature arrives in a later app version.
     */
    static String sinceApp(String feature) {
        return switch (feature) {
            case MERGE_TOOL -> "2.9.0";
            default -> MIN_APP_VERSION;
        };
    }

    /** This plugin's version, from plugin.xml. */
    static String pluginVersion() {
        IdeaPluginDescriptor d = PluginManagerCore.getPlugin(PluginId.getId(PLUGIN_ID));
        return d != null && d.getVersion() != null ? d.getVersion() : "0";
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
        return what + " needs ASPM desktop app " + sinceApp(feature) + " or newer"
                + (state != null && state.appVersion != null ? " (running " + state.appVersion + ")" : "")
                + ". Update ASPM from the Microsoft Store.";
    }

    /** Warning when the app is older than this plugin needs, or null. */
    static String appWarning(StateSnapshot state) {
        String have = state != null ? state.appVersion : null;
        if (!isOlder(have, MIN_APP_VERSION)) return null;
        return "ASPM desktop app " + (have != null ? have : "(older than 2.8.0)")
                + " is older than this plugin needs (" + MIN_APP_VERSION + "). Update it to use every feature.";
    }

    /** Warning when this plugin is older than the app needs, or null. */
    static String pluginWarning(StateSnapshot state) {
        String min = state != null ? state.minPluginVersion : null;
        if (min == null || !isOlder(pluginVersion(), min)) return null;
        return "This ASPM plugin (" + pluginVersion() + ") is older than ASPM " + state.appVersion
                + " needs (" + min + "). Update it in Settings > Plugins.";
    }
}
