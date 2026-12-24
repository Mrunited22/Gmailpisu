# Gmailpisu — spesifikasi bersama v1.0.0 (IMAP)

Tujuan utama: aplikasi Gmail multi-akun mobile + desktop berbasis
IMAP + App Password. Tambah akun = isi email + App Password 16 digit
di dalam aplikasi. Backup terenkripsi dapat diimport ke HP/desktop
lain dan semua akun langsung aktif hanya dengan password backup,
tanpa login Google dan tanpa konfirmasi HP lama.

Versi OAuth/Gmail API + Cloudflare Worker (0.1.0) digantikan versi
ini atas keputusan pengguna 2026-12-24 WITA, disimpan sebagai
cadangan di `legacy-oauth/`, repo yang sama `Mrunited22/Gmailpisu`.

## Arsitektur

- IMAP `imap.gmail.com:993` SSL untuk membaca, SMTP
  `smtp.gmail.com:465` SSL untuk mengirim. App Password yang sama.
- Tidak ada backend, tidak ada OAuth, tidak ada WebView Gmail,
  tidak ada cookie, password utama tidak pernah diminta.
- Android: Angus Mail 2.0.5 (Jakarta Mail, EPL-2.0).
  Desktop: MailKit 4.17.0 (MIT).
- Tarik 50 email terakhir per akun; isi teks untuk cuplikan/OTP
  hanya 15 terbaru per akun agar ringan.
- Layar Semua Inbox menggabungkan semua akun dengan label akun
  tujuan, refresh manual + otomatis 15 detik hanya saat layar
  itu terbuka.
- Deteksi OTP: (1) kode 3+3 digit berkelompok dekat kata kunci,
  (2) angka 4-6 digit dekat kata kunci
  (kode/otp/verifikasi/verification/code/pin) dalam jarak
  <= 40 karakter, (3) angka 6 digit berdiri sendiri. Selain itu
  tidak ada kode. Logika sama persis Android + desktop.

## Format backup bersama

File JSON UTF-8, ekstensi `.gmailpisu-backup.json`.
Format SAMA PERSIS antara Android dan desktop.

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

Plaintext JSON (isi versi 2):

```json
{
  "format": "gmailpisu-backup",
  "version": 2,
  "exported_at": "...",
  "accounts": [
    {
      "id": "stable-random-or-email-hash",
      "email": "...",
      "name": "...",
      "app_password": "16 digit tanpa spasi",
      "sort_order": 0,
      "color": "#...",
      "signature": ""
    }
  ],
  "settings": {
    "unified_inbox": true,
    "block_remote_images": true
  }
}
```

Aturan import:
- Password backup minimum 8 karakter saat export.
- Import ke aplikasi kosong: semua akun langsung aktif.
- Import ke aplikasi yang sudah punya akun email yang sama:
  default pertahankan App Password lokal; hanya tambahkan akun
  yang belum ada. UI menawarkan ganti dari file secara eksplisit.
- Isi versi 1 (backup OAuth lama) ditolak dengan pesan jelas.
- File lama/format tidak dikenal ditolak dengan pesan jelas.
- Jangan pernah menampilkan App Password di UI/log/diagnostik.

## Penyimpanan lokal

- Android: App Password + setting terenkripsi AES-GCM dengan
  kunci Android Keystore, `allowBackup=false`.
- Desktop: data lokal terenkripsi DPAPI CurrentUser.

## Fitur v1.0.0

Mobile + desktop:
- Tambah akun (email + App Password, uji koneksi saat tambah),
  daftar akun gaya Musepisu, hapus akun, ganti App Password.
- Semua Inbox gabungan + label akun, inbox per akun 50 terakhir.
- Baca email teks; HTML disanitasi, tanpa script, gambar jarak
  jauh diblokir default.
- Kirim email, balas (Re:, In-Reply-To/References).
- Cari sederhana di email yang sudah ditarik.
- Deteksi OTP + tombol Salin OTP sekali tap.
- Refresh manual + auto-refresh 15 detik di layar Semua Inbox.
- Export/import backup terenkripsi format bersama.
- Tema pastel biru-peach, UI Indonesia sederhana, tombol besar.

Di luar v1.0.0: notifikasi push, lampiran, label/folder selain
Inbox, arsip/hapus di server, filter Gmail.

## Batas jujur

- File backup berisi kunci semua akun email. File + password
  backup jatuh ke orang lain = email bisa dibaca/dikirim atas
  nama pemilik. Lupa password backup = file tidak bisa dibuka.
- App Password mensyaratkan Verifikasi 2 Langkah aktif, dan
  harus dibuat selagi pemilik masih bisa masuk ke akun Google.
  Backup codes Google tetap disiapkan sebagai jalan masuk akun.
- Google mendorong meninggalkan App Password; hari ini masih
  bisa dibuat untuk akun biasa, tanpa jaminan selamanya.
  `legacy-oauth/` adalah cadangan bila dimatikan.
- APK Android dibangun GitHub Actions; desktop dibangun di
  environment pengembangan dan diuji logika/build, render
  Windows final tetap perlu screenshot pengguna.
- Koneksi IMAP sungguhan ke Gmail hanya terbukti setelah tes
  satu akun dengan App Password pengguna.
