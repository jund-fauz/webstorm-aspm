# Kompatibilitas versi dengan app ASPM dan ekstensi Chrome

Catatan lengkap + checklist ada di repo app: `main-aspm/notes/compatibility.md`. Ringkasnya:

- Plugin mengirim versinya di header `X-ASPM-Client-Version`; app mengirim `appVersion`,
  `features` dan `minPluginVersion` di payload `state`.
- `AspmCompat.java` adalah sumber kebenaran di sisi plugin:
  - `MIN_APP_VERSION`: app tertua yang punya semua fitur yang dipakai plugin.
  - Konstanta nama fitur (`DIFF`, `PULL`, ...) harus sama dengan `APP_FEATURES` di app.
  - `sinceApp(feature)`: versi app pertama yang melaporkan fitur itu (untuk pesan update).
- **Setiap fitur baru yang butuh app baru**: tambah konstanta fitur, nonaktifkan tombol/action
  dengan `AspmCompat.missingFeatureMessage(...)` kalau app belum punya, dan jangan biarkan user
  hanya melihat "Unknown command."
- Plugin terlalu tua / app terlalu tua → banner di tool window + balon sekali per sesi IDE.
- Bump versi di `plugin.xml`, dan perbarui tabel riwayat di catatan app.
