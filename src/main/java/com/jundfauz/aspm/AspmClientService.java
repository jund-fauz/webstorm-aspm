package com.jundfauz.aspm;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.WriteIntentReadAction;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.EditorNotifications;
import com.jundfauz.aspm.AspmModels.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Application-level thin WebSocket client connecting WebStorm to the single running
 * ASPM Windows desktop service on ws://127.0.0.1:47821.
 */
@Service(Service.Level.APP)
public final class AspmClientService implements Disposable {
    public static final int PORT = 47821;
    private static final String WS_URL = "ws://127.0.0.1:" + PORT;
    private static final int MAX_LOG_CHARS = 200_000;

    public interface Listener {
        default void onConnectionChanged(boolean connected) {}
        default void onStateUpdated(StateSnapshot state) {}
        default void onLogReplaced(String fullText) {}
        default void onLogAppended(String line) {}
        default void onPushPrompt(PushPromptData prompt) {}
        default void onPushPromptCleared() {}
        default void onSyncPrompt(SyncPromptData prompt) {}
        default void onSyncPromptCleared() {}
        /** ASPM finished a Pull, Push, Merge, Stash... of the project at {@code path}. */
        default void onSyncChanged(String path) {}
    }

    private final Gson gson = new Gson();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "aspm-ws-supervisor");
        t.setDaemon(true);
        return t;
    });
    private final ExecutorService sendExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "aspm-ws-sender");
        t.setDaemon(true);
        return t;
    });

    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<String, CompletableFuture<JsonObject>> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean disposed = new AtomicBoolean(false);
    private final AtomicBoolean connecting = new AtomicBoolean(false);

    private volatile WebSocket socket;
    private volatile boolean connected = false;
    private volatile StateSnapshot latestState = new StateSnapshot();
    private volatile PushPromptData activePrompt = null;
    private volatile SyncPromptData activeSyncPrompt = null;
    private final StringBuilder logBuffer = new StringBuilder();

    public static AspmClientService getInstance() {
        return ApplicationManager.getApplication().getService(AspmClientService.class);
    }

    public AspmClientService() {
        scheduler.scheduleWithFixedDelay(this::ensureConnected, 0, 2, TimeUnit.SECONDS);
    }

    public void addListener(Listener listener) {
        listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public boolean isConnected() {
        return connected;
    }

    public StateSnapshot getState() {
        return latestState;
    }

    public PushPromptData getActivePrompt() {
        return activePrompt;
    }

    public SyncPromptData getActiveSyncPrompt() {
        return activeSyncPrompt;
    }

    public String getLogText() {
        synchronized (logBuffer) {
            return logBuffer.toString();
        }
    }

    public void clearLocalLog() {
        synchronized (logBuffer) {
            logBuffer.setLength(0);
        }
        notifyListeners(l -> l.onLogReplaced(""));
    }

    /**
     * The ASPM project at {@code basePath}, or null. ASPM can list one folder more than once (an
     * archived script and its replacement), so an active entry goes before an archived one.
     */
    public ProjectItem findProjectForBasePath(String basePath) {
        if (basePath == null || basePath.isBlank()) return null;
        String target = AspmModels.normalizePath(basePath);
        StateSnapshot state = latestState;
        if (state == null || state.projects == null) return null;
        ProjectItem archived = null;
        for (ProjectItem p : state.projects) {
            if (!AspmModels.normalizePath(p.path).equals(target)) continue;
            if (!p.archived) return p;
            if (archived == null) archived = p;
        }
        return archived;
    }

    /** The ASPM project whose folder holds {@code filePath} (the deepest one, active before archived), or null. */
    public ProjectItem findProjectForFile(String filePath) {
        if (filePath == null || filePath.isBlank()) return null;
        String target = AspmModels.normalizePath(filePath);
        StateSnapshot state = latestState;
        if (state == null || state.projects == null) return null;
        ProjectItem best = null;
        for (ProjectItem p : state.projects) {
            String root = AspmModels.normalizePath(p.path);
            if (root.isEmpty() || !target.startsWith(root + "\\")) continue;
            int deeper = best == null ? 1 : root.length() - AspmModels.normalizePath(best.path).length();
            if (deeper > 0 || (deeper == 0 && best.archived && !p.archived)) best = p;
        }
        return best;
    }

    public void triggerReconnectNow() {
        if (!disposed.get() && !connected) {
            scheduler.execute(this::ensureConnected);
        }
    }

    // ---- Commands forwarded directly to ASPM Windows app ----------------------------------------

    /** Pull (formerly "Clone Ulang"): replace the local files with the code on Google. */
    public CompletableFuture<CmdResult> sendPull(ProjectItem p) {
        saveAllDocuments();
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "pull");
        req.addProperty("id", p.id);
        req.addProperty("path", p.path);
        return sendCmd(req).thenCompose(result -> {
            // ASPM before 2.7.0 only knows the old name
            if (!result.ok && "Unknown command.".equals(result.error)) {
                JsonObject old = new JsonObject();
                old.addProperty("cmd", "clone");
                old.addProperty("id", p.id);
                old.addProperty("path", p.path);
                return sendCmd(old);
            }
            return CompletableFuture.completedFuture(result);
        });
    }

    /** Local vs Google for one project. Fetching from Google takes a few seconds. */
    public CompletableFuture<DiffData> getDiff(ProjectItem p) {
        saveAllDocuments();
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "diff");
        req.addProperty("id", p.id);
        req.addProperty("path", p.path);
        return sendRequest(req, 120).thenApply(resp -> {
            if ("cmd_result".equals(str(resp, "type"))) {
                String error = str(resp, "error");
                DiffData d = new DiffData();
                d.error = "Unknown command.".equals(error)
                        ? "Update the ASPM desktop app to 2.7.0 or newer to use Diff."
                        : error;
                return d;
            }
            DiffData d = gson.fromJson(resp, DiffData.class);
            if (d.files == null) d.files = new ArrayList<>();
            return d;
        });
    }

    /** {@code op}: merge, stash, stash_pop, stash_drop or discard. The outcome arrives as a notification. */
    public CompletableFuture<CmdResult> sendSyncOp(ProjectItem p, String op) {
        return sendSyncOp(p, op, null);
    }

    /** {@code file}: the conflicted file for "use_local" / "use_remote". */
    public CompletableFuture<CmdResult> sendSyncOp(ProjectItem p, String op, String file) {
        saveAllDocuments();
        JsonObject req = new JsonObject();
        req.addProperty("cmd", op);
        req.addProperty("id", p.id);
        req.addProperty("path", p.path);
        if (file != null) req.addProperty("file", file);
        return sendCmd(req);
    }

    /** {@code answer}: "primary", "secondary" or "cancel". */
    public void answerSyncPrompt(String answer) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "sync_prompt_answer");
        req.addProperty("answer", answer);
        sendRaw(req);
    }

    /**
     * Saves all open documents, because ASPM reads the files from disk. Safe from any thread:
     * saving needs the write-intent lock, which a Swing listener on the EDT does not hold.
     */
    static void saveAllDocuments() {
        Runnable save = () -> WriteIntentReadAction.run((Runnable) () ->
                FileDocumentManager.getInstance().saveAllDocuments());
        Application app = ApplicationManager.getApplication();
        if (app.isDispatchThread()) save.run();
        else app.invokeAndWait(save);
    }

    public CompletableFuture<CmdResult> sendPush(ProjectItem p) {
        saveAllDocuments();
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "push");
        req.addProperty("id", p.id);
        req.addProperty("path", p.path);
        return sendCmd(req);
    }

    public CompletableFuture<List<FunctionEntry>> listFunctions(ProjectItem p) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "list_functions");
        req.addProperty("id", p.id);
        req.addProperty("path", p.path);
        return sendRequest(req, 10).thenApply(resp -> {
            List<FunctionEntry> out = new ArrayList<>();
            JsonArray arr = resp.getAsJsonArray("functions");
            if (arr != null) {
                for (JsonElement el : arr) {
                    if (el.isJsonArray()) {
                        JsonArray pair = el.getAsJsonArray();
                        if (pair.size() >= 2) {
                            out.add(new FunctionEntry(pair.get(0).getAsString(), pair.get(1).getAsString()));
                        }
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<CmdResult> sendRun(ProjectItem p, String functionName, String fileHint, boolean reload, boolean pushFirst) {
        if (pushFirst) {
            saveAllDocuments();
        }
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "run");
        req.addProperty("id", p.id);
        req.addProperty("path", p.path);
        req.addProperty("functionName", functionName);
        req.addProperty("fileHint", fileHint != null ? fileHint : "");
        req.addProperty("reload", reload || pushFirst);
        req.addProperty("pushFirst", pushFirst);
        return sendCmd(req);
    }

    /** Stops the function running in Chrome for this project (or presses Stop in its open editor tab). */
    public CompletableFuture<CmdResult> sendStop(ProjectItem p) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "stop");
        req.addProperty("id", p.id);
        req.addProperty("path", p.path);
        return sendCmd(req);
    }

    public CompletableFuture<CmdResult> sendTogglePin(ProjectItem p) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "toggle_pin");
        req.addProperty("id", p.id);
        req.addProperty("path", p.path);
        return sendCmd(req);
    }

    public CompletableFuture<CmdResult> sendArchive(ProjectItem p) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "archive");
        req.addProperty("id", p.id);
        req.addProperty("path", p.path);
        return sendCmd(req);
    }

    public CompletableFuture<CmdResult> sendRestore(ProjectItem p) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "restore");
        req.addProperty("id", p.id);
        req.addProperty("path", p.path);
        return sendCmd(req);
    }

    public CompletableFuture<CmdResult> sendDelete(ProjectItem p) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "delete");
        req.addProperty("id", p.id);
        req.addProperty("path", p.path);
        return sendCmd(req);
    }

    public CompletableFuture<FetchResult> fetchInfo(String input) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "fetch_info");
        req.addProperty("input", input);
        return sendRequest(req, 45).thenApply(resp -> {
            FetchResult r = new FetchResult();
            String type = str(resp, "type");
            if ("cmd_result".equals(type)) {
                r.error = str(resp, "error");
                return r;
            }
            if ("searched".equals(type)) {
                r.isSearch = true;
                if (resp.has("error") && !resp.get("error").isJsonNull()) {
                    r.error = resp.get("error").getAsString();
                } else {
                    List<ScriptMatch> matches = new ArrayList<>();
                    JsonArray arr = resp.getAsJsonArray("matches");
                    if (arr != null) {
                        for (JsonElement el : arr) {
                            matches.add(gson.fromJson(el, ScriptMatch.class));
                        }
                    }
                    r.matches = matches;
                }
                return r;
            }
            r.isSearch = false;
            r.scriptId = str(resp, "scriptId");
            r.title = str(resp, "title");
            r.suggestedPath = str(resp, "suggestedPath");
            List<String> versions = new ArrayList<>();
            JsonArray vArr = resp.getAsJsonArray("versions");
            if (vArr != null) {
                for (JsonElement el : vArr) versions.add(el.getAsString());
            }
            r.versions = versions;
            Map<String, String> descs = new LinkedHashMap<>();
            JsonObject dObj = resp.getAsJsonObject("descriptions");
            if (dObj != null) {
                for (Map.Entry<String, JsonElement> e : dObj.entrySet()) {
                    descs.put(e.getKey(), e.getValue().getAsString());
                }
            }
            r.descriptions = descs;
            return r;
        });
    }

    public CompletableFuture<String> suggestPath(String title, String version) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "suggest_path");
        req.addProperty("title", title);
        req.addProperty("version", version);
        return sendRequest(req, 5).thenApply(resp -> str(resp, "path"));
    }

    public CompletableFuture<CmdResult> addProject(String id, String path, String version, String title) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "add_project");
        req.addProperty("id", id);
        req.addProperty("path", path != null ? path : "");
        req.addProperty("version", version != null ? version : "latest");
        if (title != null) req.addProperty("title", title);
        return sendCmd(req);
    }

    public CompletableFuture<CmdResult> editProject(String oldId, String oldPath, String id, String path, String version) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "edit_project");
        req.addProperty("oldId", oldId);
        req.addProperty("oldPath", oldPath);
        req.addProperty("id", id);
        req.addProperty("path", path);
        req.addProperty("version", version);
        return sendCmd(req);
    }

    public CompletableFuture<CmdResult> saveSettings(SettingsData settings) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "save_settings");
        req.add("settings", gson.toJsonTree(settings));
        return sendCmd(req);
    }

    public CompletableFuture<ClaspIgnoreData> getClaspIgnore(ProjectItem p) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "get_claspignore");
        req.addProperty("id", p.id);
        req.addProperty("path", p.path);
        return sendRequest(req, 10).thenApply(resp -> {
            if (!"claspignore".equals(str(resp, "type"))) {
                String error = str(resp, "error");
                throw new IllegalStateException("Unknown command.".equals(error)
                        ? "Update the ASPM desktop app to 2.1.0 or newer to edit .claspignore."
                        : error);
            }
            return gson.fromJson(resp, ClaspIgnoreData.class);
        });
    }

    public CompletableFuture<CmdResult> saveClaspIgnore(ProjectItem p, List<String> entries, boolean keepOnClone) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "save_claspignore");
        req.addProperty("id", p.id);
        req.addProperty("path", p.path);
        req.add("entries", gson.toJsonTree(entries));
        req.addProperty("keepOnClone", keepOnClone);
        return sendCmd(req).thenApply(result -> {
            if (result.ok) refreshFolder(p.path);
            return result;
        });
    }

    public CompletableFuture<CmdResult> sendRefresh() {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "refresh");
        return sendCmd(req);
    }

    public void answerPushPrompt(boolean answer) {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "push_prompt_answer");
        req.addProperty("answer", answer);
        sendRaw(req);
    }

    /** Answers a manifest question: take Google's appsscript.json into the project, then push. */
    public void answerPushPromptUseRemote() {
        JsonObject req = new JsonObject();
        req.addProperty("cmd", "push_prompt_answer");
        req.addProperty("answer", false); // what an app without "choice" would read
        req.addProperty("choice", "use_remote");
        sendRaw(req);
    }

    // ---- WebSocket transport --------------------------------------------------------------------

    private CompletableFuture<CmdResult> sendCmd(JsonObject req) {
        return sendRequest(req, 15).thenApply(resp -> {
            boolean ok = resp.has("ok") && resp.get("ok").getAsBoolean();
            String err = resp.has("error") && !resp.get("error").isJsonNull() ? resp.get("error").getAsString() : null;
            return new CmdResult(ok, err);
        }).exceptionally(ex -> new CmdResult(false, unwrap(ex)));
    }

    private CompletableFuture<JsonObject> sendRequest(JsonObject req, long timeoutSec) {
        if (!connected || socket == null) {
            return CompletableFuture.failedFuture(new IllegalStateException("ASPM desktop app is not running."));
        }
        String reqId = UUID.randomUUID().toString().substring(0, 8);
        req.addProperty("reqId", reqId);
        CompletableFuture<JsonObject> fut = new CompletableFuture<>();
        pending.put(reqId, fut);
        fut.orTimeout(timeoutSec, TimeUnit.SECONDS).whenComplete((r, t) -> pending.remove(reqId));
        sendRaw(req);
        return fut;
    }

    private void sendRaw(JsonObject obj) {
        String text = gson.toJson(obj);
        sendExecutor.execute(() -> {
            WebSocket ws = socket;
            if (ws == null || !connected) return;
            try {
                ws.sendText(text, true).get(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                handleDisconnect(ws);
            }
        });
    }

    private void ensureConnected() {
        if (disposed.get() || connected || !connecting.compareAndSet(false, true)) {
            return;
        }
        WebSocket.Builder builder = httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .header("X-ASPM-Client", "webstorm")
                .header("X-ASPM-Client-Version", AspmCompat.pluginVersion());
        if (AspmCompat.pluginPublicVersion() != null) {
            builder.header("X-ASPM-Client-Public-Version", AspmCompat.pluginPublicVersion());
        }
        builder.buildAsync(URI.create(WS_URL), new WsListener())
                .whenComplete((ws, err) -> {
                    connecting.set(false);
                    if (err != null || ws == null || disposed.get()) {
                        if (ws != null) ws.abort();
                        return;
                    }
                    socket = ws;
                    connected = true;
                    notifyListeners(l -> l.onConnectionChanged(true));
                });
    }

    private void handleDisconnect(WebSocket ws) {
        if (socket != ws && socket != null) return;
        socket = null;
        boolean wasConnected = connected;
        connected = false;
        activePrompt = null;
        activeSyncPrompt = null;
        for (Map.Entry<String, CompletableFuture<JsonObject>> e : pending.entrySet()) {
            e.getValue().completeExceptionally(new IllegalStateException("Disconnected from ASPM."));
        }
        pending.clear();
        AspmDialogs.closePromptDialog(null);
        if (wasConnected) {
            notifyListeners(l -> {
                l.onPushPromptCleared();
                l.onSyncPromptCleared();
                l.onConnectionChanged(false);
            });
        }
    }

    private void handleIncoming(String text) {
        JsonObject msg;
        try {
            msg = JsonParser.parseString(text).getAsJsonObject();
        } catch (Exception e) {
            return;
        }
        String type = str(msg, "type");
        if ("ping".equals(type) || "pong".equals(type)) return;

        // Check request-response correlation first
        String reqId = str(msg, "reqId");
        if (!reqId.isEmpty()) {
            CompletableFuture<JsonObject> fut = pending.remove(reqId);
            if (fut != null) {
                fut.complete(msg);
                return;
            }
        }

        switch (type) {
            case "state" -> {
                StateSnapshot snap = gson.fromJson(msg, StateSnapshot.class);
                if (snap != null) {
                    if (snap.projects == null) snap.projects = new ArrayList<>();
                    if (snap.settings == null) snap.settings = new SettingsData();
                    if (snap.cloning == null) snap.cloning = new ArrayList<>();
                    if (snap.running == null) snap.running = new ArrayList<>();
                    if (snap.stopping == null) snap.stopping = new ArrayList<>();
                    if (snap.defaultPreserved == null) snap.defaultPreserved = new ArrayList<>();
                    boolean first = latestState == null;
                    latestState = snap;
                    // Banners on conflicted files need the project list
                    if (first) updateEditorBanners();
                    warnVersionOnce(snap);
                    notifyListeners(l -> l.onStateUpdated(snap));
                }
            }
            case "log_snapshot" -> {
                String full = str(msg, "text");
                synchronized (logBuffer) {
                    logBuffer.setLength(0);
                    logBuffer.append(full);
                    trimLogLocked();
                }
                notifyListeners(l -> l.onLogReplaced(getLogText()));
            }
            case "log" -> {
                String line = str(msg, "line");
                synchronized (logBuffer) {
                    logBuffer.append(line);
                    trimLogLocked();
                }
                notifyListeners(l -> l.onLogAppended(line));
            }
            case "clone_finished" -> {
                String path = str(msg, "path");
                if (!path.isEmpty()) {
                    refreshFolder(path);
                    notifyListeners(l -> l.onSyncChanged(path));
                }
            }
            case "sync_changed" -> {
                String path = str(msg, "path");
                if (!path.isEmpty()) {
                    refreshFolder(path); // ASPM may have replaced appsscript.json
                    notifyListeners(l -> l.onSyncChanged(path));
                }
                updateEditorBanners();
            }
            case "sync_prompt" -> {
                SyncPromptData prompt = gson.fromJson(msg, SyncPromptData.class);
                activeSyncPrompt = prompt;
                notifyListeners(l -> l.onSyncPrompt(prompt));
                AspmDialogs.showPromptWhenItArrives(prompt);
            }
            case "sync_prompt_cleared" -> {
                activeSyncPrompt = null;
                notifyListeners(Listener::onSyncPromptCleared);
                AspmDialogs.closePromptDialog(SyncPromptData.class);
            }
            case "push_prompt" -> {
                PushPromptData prompt = gson.fromJson(msg, PushPromptData.class);
                activePrompt = prompt;
                notifyListeners(l -> l.onPushPrompt(prompt));
                AspmDialogs.showPromptWhenItArrives(prompt);
            }
            case "push_prompt_cleared" -> {
                activePrompt = null;
                notifyListeners(Listener::onPushPromptCleared);
                AspmDialogs.closePromptDialog(PushPromptData.class);
            }
            case "notice" -> {
                String title = str(msg, "title");
                String body = str(msg, "body");
                ApplicationManager.getApplication().invokeLater(() ->
                        NotificationGroupManager.getInstance()
                                .getNotificationGroup("ASPM Notifications")
                                .createNotification(title, body, NotificationType.INFORMATION)
                                .notify(null)
                );
            }
            default -> {}
        }
    }

    private final java.util.Set<String> versionWarnings = ConcurrentHashMap.newKeySet();

    /** One balloon per IDE session for each outdated app/plugin combination; the tool window keeps a banner. */
    private void warnVersionOnce(StateSnapshot snap) {
        for (String warning : new String[]{AspmCompat.pluginWarning(snap), AspmCompat.appWarning(snap)}) {
            if (warning == null || !versionWarnings.add(warning)) continue;
            ApplicationManager.getApplication().invokeLater(() ->
                    NotificationGroupManager.getInstance()
                            .getNotificationGroup("ASPM Notifications")
                            .createNotification("ASPM update needed", warning, NotificationType.WARNING)
                            .notify(null)
            );
        }
    }

    /** Makes WebStorm re-read a project folder that ASPM changed on disk. */
    private void refreshFolder(String path) {
        ApplicationManager.getApplication().invokeLater(() -> {
            VirtualFile vf = LocalFileSystem.getInstance().refreshAndFindFileByPath(path.replace('\\', '/'));
            if (vf != null) {
                VfsUtil.markDirtyAndRefresh(true, true, true, vf);
            }
        });
    }

    private void trimLogLocked() {
        if (logBuffer.length() > MAX_LOG_CHARS) {
            logBuffer.delete(0, logBuffer.length() - MAX_LOG_CHARS);
        }
    }

    private void notifyListeners(java.util.function.Consumer<Listener> fn) {
        for (Listener l : listeners) {
            try {
                fn.accept(l);
            } catch (Exception ignored) {}
        }
    }

    private static String str(JsonObject obj, String key) {
        return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : "";
    }

    private static void updateEditorBanners() {
        ApplicationManager.getApplication().invokeLater(() -> {
            for (Project p : ProjectManager.getInstance().getOpenProjects()) {
                EditorNotifications.getInstance(p).updateAllNotifications();
            }
        });
    }

    static String unwrap(Throwable t) {
        while (t.getCause() != null && (t instanceof CompletionException || t instanceof ExecutionException)) {
            t = t.getCause();
        }
        return t.getMessage() != null ? t.getMessage() : t.toString();
    }

    @Override
    public void dispose() {
        disposed.set(true);
        WebSocket ws = socket;
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "IDE closing");
            } catch (Exception ignored) {}
        }
        scheduler.shutdownNow();
        sendExecutor.shutdownNow();
    }

    private final class WsListener implements WebSocket.Listener {
        private final StringBuilder buffer = new StringBuilder();

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String full = buffer.toString();
                buffer.setLength(0);
                handleIncoming(full);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            handleDisconnect(webSocket);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            handleDisconnect(webSocket);
        }
    }
}
