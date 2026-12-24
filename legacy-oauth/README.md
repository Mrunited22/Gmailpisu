# Legacy: Gmailpisu 0.1.0 (OAuth / Gmail API)

Ini versi lama Gmailpisu sebelum diganti ke IMAP + App Password
pada 2026-12-24 WITA. **Disimpan sebagai cadangan, bukan proyek
utama lagi.** Proyek utama sekarang ada di root repo (Android IMAP
1.0.0) dan desktop portable lewat Google Drive.

Isi folder ini:
- `android/` — aplikasi Android 0.1.0 (Gmail API resmi, login
  OAuth lewat backend, refresh token di backup terenkripsi).
- `backend/` — Cloudflare Worker penukar OAuth (menyimpan Google
  Web OAuth client secret sebagai secret Worker; tidak ada secret
  asli di folder ini, hanya contoh `.dev.vars.example`).
- `desktop/` — Gmailpisu Desktop 0.1.0 (WinForms, Gmail API).
- `shared/SPEC.md` — spesifikasi lama, termasuk format backup
  isi versi 1 (refresh token). Backup versi lama itu ditolak
  aplikasi IMAP dengan pesan jelas.
- `docs/` — panduan setup backend dan tes versi lama.

Kenapa disimpan: kalau suatu hari Google mematikan App Password,
jalur OAuth resmi ini adalah cadangan yang sudah pernah dibangun
dan diuji logikanya (backend 8 test, desktop 31 logic test pada
2026-12-24 WITA). Menghidupkannya lagi butuh setup Google Cloud +
deploy backend seperti di `docs/SETUP-BACKEND.md`, dan bukti
restore sungguhan yang waktu itu belum sempat dilakukan.
