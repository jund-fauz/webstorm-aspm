# ASPM WebStorm Plugin

Thin WebStorm client for **ASPM — Apps Script Project Manager** (Windows desktop app).

## Architecture

- **Single running service**: All logic (`clasp`, Pull/Diff/Merge/Stash, Chrome Bridge, auto-archive, auto-delete archived, pin, config/settings storage) lives exclusively in the ASPM Windows desktop app on `ws://127.0.0.1:47821`.
- **Thin IDE client**: This plugin connects to the running ASPM Windows app over WebSocket (`X-ASPM-Client: webstorm`), mirrors live state & logs, and forwards commands.
- **App status & launcher**: When ASPM is not running, the plugin shows `ASPM: Not running` and provides an **Open ASPM** button (launches the MSIX Store app, local `aspm.exe`, or a user-selected executable path). If the app isn't installed, the tool window and the launcher link to its [Microsoft Store page](https://apps.microsoft.com/detail/9P116KDPH87J).

## Features

All ASPM actions except *Open WebStorm*:
- **Tool Window (`ASPM`)**:
  - Live ASPM & Chrome Bridge connection status + **Open ASPM** button when offline.
  - Project list with **Pinned** on top, `[Current]` highlight for the active WebStorm folder, and collapsible **Archived (N)** section.
  - Per-project buttons: **Pin/Pinned**, **Pull** (formerly *Clone Ulang*; auto-refreshes WebStorm VFS), **Diff** (local vs Google in the IDE diff viewer, with the local side editable, plus **Merge**, **Stash**, **Stash Pop**, **Drop Stash**, **Discard**, **Pull**, **Push**; requires ASPM desktop app 2.8.0 or newer). Conflicts left by Merge / Stash Pop open in the IDE's **3-way merge tool** (local | result | Google, like git), with **Use Local**, **Use Google** and **Abort Merge** (requires ASPM 2.9.0 or newer), **Push** (auto-saves open WebStorm files; ASPM questions during Push / Pull open as a dialog by themselves, and close if answered in the ASPM window), **Run** (function picker + Chrome execution logs), **Edit**, **.claspignore**, **Archive / Restore**, **Del**.
  - **.claspignore** editor: one rule per row (add / remove), clasp's defaults when the file doesn't exist yet, and an option to keep the file on Pull. Requires ASPM desktop app 2.1.0 or newer.
  - Global buttons: **Add Project** (ID / URL / title search), **Settings** (preserved files as an add / remove list, auto-archive, auto-delete archived), **Refresh**, and **Live Log**.
- **Gutter run icon** (▶) left of every global function in `.js` / `.ts` files (and `.gs`, if WebStorm treats it as JavaScript) inside a folder with `.clasp.json`. One click reloads the Apps Script editor tab and runs that function, with logs in the tool window. It runs the code already on Apps Script, so **Push** first after editing. Functions ending in `_` are private in Apps Script and get no icon. Turn the icons off under **Settings → Editor → General → Gutter Icons**.
- **Tools → ASPM** menu actions for the currently open WebStorm project (`Push`, `Run Function in Chrome...`, `Pull`, `Diff / Merge / Stash...`, `Toggle Pin`, `Add Project...`, `Settings...`, `Open ASPM Desktop App`).

## Compatibility

WebStorm **2024.2 (build 242)** or newer.

The plugin ID is `com.jundfauz.aspm`, listed as **ASPM - Apps Script Manager**. If you installed a build up to 1.1.0
(ID `com.jundfauz.aspm.webstorm`), uninstall it before installing this one; otherwise both load side by side.

Marketplace rules to keep in `plugin.xml`: the ID must not contain `webstorm`; the name is at most 30 characters, uses
no em dash, and contains neither "Plugin", "IntelliJ" nor a JetBrains product name.

## Build

Requires WebStorm installed (uses its bundled JBR `javac` and platform JARs; no Gradle/Maven download required):

```powershell
.\build.ps1
```

Output:

- `dist\aspm-webstorm-plugin-<version>.zip`: local install (version from `plugin.xml`)
- `dist\aspm-webstorm-plugin-<public>-marketplace.zip`: JetBrains Marketplace upload (version from `PUBLIC_VERSION`,
  which only moves when a release is uploaded)

## Install in WebStorm

1. Open **Settings → Plugins**.
2. Click the gear icon (**⚙️**) → **Install Plugin from Disk...**
3. Select `dist\aspm-webstorm-plugin-<version>.zip` and restart WebStorm if prompted.
4. Open the **ASPM** tool window on the right sidebar. Make sure ASPM desktop app is running (or click **Open ASPM** in the tool window).
