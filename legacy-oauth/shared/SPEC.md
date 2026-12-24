# Gmailpisu — spesifikasi bersama v0.1.0

Tujuan utama: aplikasi Gmail multi-akun mobile + desktop. Setelah akun dihubungkan sekali, backup terenkripsi dapat diimport ke HP/desktop lain dan inbox langsung tampil hanya dengan password backup, tanpa konfirmasi HP lama, selama refresh token Google masih berlaku.

## Arsitektur

- Gmail API resmi, bukan WebView Gmail dan bukan cookie.
- Scope: `openid email profile https://www.googleapis.com/auth/gmail.modify`.
- Backend kecil Cloudflare Worker menyimpan Google Web OAuth client secret sebagai secret. Backend tidak menyimpan email, password, refresh token permanen, atau isi mailbox.
- OAuth dimulai dari aplikasi melalui browser sistem/Custom Tab ke backend. Backend meneruskan ke Google dengan `access_type=offline`, `prompt=consent`, state acak, dan PKCE bila memungkinkan.
- Callback backend menukar authorization code, mengambil profil, lalu membuat claim code sekali pakai berumur pendek. Aplikasi menukar claim code + claim secret yang dibuat aplikasi untuk menerima email, nama, foto, scope, dan refresh token. Data claim dihapus setelah diambil/kedaluwarsa.
- Refresh access token: aplikasi mengirim refresh token melalui HTTPS ke backend; backend menambahkan client secret, memanggil Google, mengembalikan access token + expiry. Backend tidak mencatat token.
- Jika Google tidak mengembalikan refresh token, backend/aplikasi harus gagal jelas dan meminta hubungkan ulang dengan consent, bukan menyimpan akun setengah jadi.

## Kontrak backend

Base URL dikonfigurasi pengguna di aplikasi, contoh `https://gmailpisu-auth.<subdomain>.workers.dev`.

- `GET /health` -> `{ok:true, service:"gmailpisu-auth", version:"0.1.0"}`
- `GET /oauth/start?platform=android|desktop&return_uri=<uri>&claim_challenge=<base64url-sha256-claim-secret>`
  - `return_uri` hanya `gmailpisu://oauth` untuk Android atau `http://127.0.0.1:<port>/oauth` untuk desktop.
  - Backend membuat state + PKCE verifier, menyimpan sementara di KV, redirect ke Google.
- `GET /oauth/callback?code=...&state=...`
  - Tukar code, ambil userinfo + Gmail profile bila bisa, simpan payload claim terenkripsi/berumur pendek di KV, redirect ke return_uri dengan `claim_code` atau `error`.
- `POST /oauth/claim` JSON `{claim_code, claim_secret}` -> `{email,name,picture,refresh_token,scope,connected_at}`; sekali pakai.
- `POST /oauth/refresh` JSON `{refresh_token}` -> `{access_token,expires_in,scope,token_type}`. Error Google diteruskan sebagai status + kode aman tanpa token.
- `POST /oauth/revoke` JSON `{refresh_token}` -> `{ok:true}`.
- CORS hanya untuk kebutuhan desktop loopback tidak diperlukan karena desktop memakai HttpClient; jangan buka CORS lebar kecuali perlu.
- Semua respons `Cache-Control: no-store`. Jangan log body/token/claim secret.

Secret/env Worker:
- `GOOGLE_CLIENT_ID`
- `GOOGLE_CLIENT_SECRET` (secret)
- `PUBLIC_BASE_URL`
- KV binding `OAUTH_KV`
- Opsional `CLAIM_ENCRYPTION_KEY` untuk mengenkripsi payload claim di KV.

## Format backup bersama

File JSON UTF-8, ekstensi `.gmailpisu-backup.json`.

```json
{
  "format": "gmailpisu-backup-encrypted",
  "version": 1,
  "created_at": "2026-12-24T00:00:00Z",
  "kdf": {
    "name": "PBKDF2-HMAC-SHA256",
    "iterations": 210000,
    "salt": "base64 16 byte"
  },
  "cipher": {
    "name": "AES-256-GCM",
    "nonce": "base64 12 byte",
    "ciphertext": "base64 ciphertext+tag"
  }
}
```

Plaintext JSON:

```json
{
  "format": "gmailpisu-backup",
  "version": 1,
  "exported_at": "...",
  "backend_url": "https://...",
  "accounts": [
    {
      "id": "stable-random-or-email-hash",
      "email": "...",
      "name": "...",
      "picture": "...",
      "refresh_token": "...",
      "scope": "...",
      "connected_at": "...",
      "sort_order": 0,
      "color": "#...",
      "signature": ""
    }
  ],
  "settings": {
    "unified_inbox": false,
    "block_remote_images": true
  }
}
```

Aturan import:
- Password backup minimum 8 karakter saat export.
- Import ke aplikasi kosong: semua akun langsung aktif.
- Import ke aplikasi yang sudah punya akun sama: default pertahankan token lokal yang sudah ada; hanya tambahkan akun yang belum ada. UI boleh menawarkan ganti token dari file secara eksplisit.
- Backend URL dari backup dipakai bila aplikasi belum punya backend URL; bila berbeda, tanyakan/beri pilihan jelas.
- File lama/format tidak dikenal ditolak dengan pesan jelas.
- Jangan pernah menampilkan refresh token di UI/log/diagnostik. Diagnostik hanya jumlah akun dan status token.

## Penyimpanan lokal

- Android: refresh token dan setting sensitif terenkripsi AES-GCM dengan kunci Android Keystore.
- Desktop: data lokal terenkripsi DPAPI CurrentUser.
- Access token hanya di memori, refresh otomatis sebelum kedaluwarsa dan sekali retry setelah 401.

## Fitur v0.1.0

Mobile + desktop:
- Tambah/hubungkan akun, daftar akun, ganti akun, hapus akun lokal, putuskan izin Google opsional.
- Inbox dan label dasar: Inbox, Starred, Sent, Drafts, Trash, Spam, All Mail.
- Daftar pesan: pengirim, subjek, cuplikan, waktu, belum dibaca, bintang, lampiran.
- Pencarian Gmail query.
- Baca pesan teks/HTML aman, lampiran dapat diunduh/dibuka.
- Tandai dibaca/belum, bintang, arsip, trash.
- Tulis, balas, teruskan, kirim, simpan draft; lampiran file.
- Export/import backup terenkripsi format bersama.
- Cek kesehatan token semua akun tanpa menampilkan token.
- Tema pastel biru-peach khas pengguna, UI sederhana, tombol utama jelas.

Di luar v0.1.0: notifikasi push real-time, snooze, Smart Compose, Google Chat/Meet, filter/settings Gmail lengkap.

## Batas jujur

- Restore langsung bergantung refresh token masih berlaku. Token dapat kedaluwarsa/dicabut; project Google harus Production, bukan Testing.
- Backend harus online saat menghubungkan akun dan saat refresh access token. Isi email diambil langsung dari Gmail API ke aplikasi.
- APK Android dibangun GitHub Actions; desktop dibangun di lingkungan ini dan diuji logika/build, render Windows final tetap perlu screenshot pengguna.
