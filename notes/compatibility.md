# Kompatibilitas versi dengan app ASPM dan ekstensi Chrome

Catatan lengkap + checklist ada di repo app: `main-aspm/notes/compatibility.md`. Ringkasnya:

- **Dua versi**: private = `<version>` di `plugin.xml`, naik di setiap perubahan; publik =
  `PUBLIC_VERSION`, versi untuk upload JetBrains Marketplace berikutnya, jadi tidak lompat.
  `build.ps1` membuat dua zip dari satu compile: `aspm-webstorm-plugin-<private>.zip` (install
  lokal) dan `aspm-webstorm-plugin-<publik>-marketplace.zip` (upload; `plugin.xml` berisi versi
  publik). Keduanya membawa `build.properties` (versi private + publik) yang dibaca `AspmCompat`.
- Plugin mengirim versi private di header `X-ASPM-Client-Version`, dan di build Marketplace juga
  `X-ASPM-Client-Public-Version`. App mengirim `appVersion`, `appPublicVersion`, `features`,
  `minPluginVersion` dan `minPluginPublicVersion` di payload `state`.
- Perbandingan selalu memakai versi private. Pesan peringatan menyebut versi publik kalau sisi yang
  dimaksud adalah build store (atau terlalu tua untuk menyebut versinya).
- `AspmCompat.java` adalah sumber kebenaran di sisi plugin:
  - `MIN_APP`: app tertua yang punya semua fitur yang dipakai plugin (private + rilis Microsoft
    Store pertama yang memuatnya).
  - Konstanta nama fitur (`DIFF`, `PULL`, ...) harus sama dengan `APP_FEATURES` di app.
  - `sinceApp(feature)`: versi app pertama yang melaporkan fitur itu, juga berpasangan.
- **Setiap fitur baru yang butuh app baru**: tambah konstanta fitur, nonaktifkan tombol/action
  dengan `AspmCompat.missingFeatureMessage(...)` kalau app belum punya, dan jangan biarkan user
  hanya melihat "Unknown command."
- Plugin terlalu tua / app terlalu tua → banner di tool window + balon sekali per sesi IDE.
- Bump versi di `plugin.xml`, dan perbarui tabel riwayat di catatan app. Setelah upload ke
  Marketplace, catat di tabel "Rilis publik" di catatan app dan naikkan `PUBLIC_VERSION`.

## Versi yang sudah rilis di JetBrains Marketplace

| Publik | Private | Status (dicek 2026-12-23) |
|---|---|---|
| 1.4.0 | 1.4.0 | Rilis lama |
| 1.5.0 | 1.6.0 (`fb7f239`) | Digantikan 1.6.0 |
| 1.6.0 | 1.12.2 (`0f118b2`) | **Tayang** |
| 1.7.0 | 1.14.0 (`96de7e0`) | Di-upload 2026-12-23, menunggu review |

- **Jangan di-build ulang atau ditimpa.** `PUBLIC_VERSION` harus lebih tinggi dari versi yang tayang
  sebelum menjalankan `build.ps1`; sekarang 1.7.1.
- **Deskripsi halaman Marketplace diambil dari `plugin.xml` setiap upload** (`preserveUIEdits` = `false`), jadi
  ubah `<description>` dan `<change-notes>` di sana, bukan lewat web: editan web tertimpa.
- `dist/aspm-webstorm-plugin-1.5.0-marketplace.zip` di PC `uli` **bukan** isi yang tayang: file itu
  tertimpa build private 1.12.0. Jangan di-upload atau dibagikan.
- Cek versi yang tayang: `https://plugins.jetbrains.com/api/plugins/36612/updates`.
