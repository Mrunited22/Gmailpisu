# Gmailpisu 1.0.1 — Gmail multi-akun via IMAP + App Password

Aplikasi Gmail multi-akun untuk HP Android + desktop Windows.
Tampilan daftar akun seperti Musepisu: tambah akun, tap akun,
langsung masuk inbox-nya. Ada layar **Semua Inbox** gabungan semua
akun dengan label akun tujuan, supaya kode OTP masuk ke akun mana
pun langsung kelihatan, lengkap tombol **Salin OTP** sekali tap.

## Gmailpisu + Gmailpisu 2 (dua aplikasi berdampingan)

Ada dua aplikasi Android yang bisa diinstall berdampingan di HP
yang sama, seperti Musepisu 1 & 2:

- **Gmailpisu** — package `com.mrunited.gmailpisu`, ikon amplop biasa.
- **Gmailpisu 2** — package `com.mrunited.gmailpisu2`, nama
  "Gmailpisu 2", ikon amplop dengan badge angka **2** merah muda.

Package berbeda = **data akun terpisah sendiri-sendiri**. Menambah
atau menghapus akun di Gmailpisu 2 tidak mengubah apa pun di
Gmailpisu 1, dan update salah satu tidak menimpa yang lain.
Cocok untuk tes tanpa mengganggu aplikasi utama.

**File backup-nya sama persis.** Kedua aplikasi memakai kode yang
sama (`src/main`, termasuk format backup di `data/Crypto.kt`);
flavor kedua hanya beda package, nama, dan ikon. Jadi backup yang
diexport dari Gmailpisu 1 bisa diimport ke Gmailpisu 2, dari
Gmailpisu 2 ke Gmailpisu 1, dan keduanya juga bisa saling import
dengan Gmailpisu Desktop. Password backup-nya tetap password yang
dibuat saat export.

Cara install keduanya: download dua artifact dari GitHub Actions
(`Gmailpisu-release-apk` dan `Gmailpisu2-release-apk`), unzip,
install kedua APK-nya. Di layar HP akan ada dua ikon: Gmailpisu
dan Gmailpisu 2 (badge 2).

## Cara masuk akun

Tidak ada halaman login Google dan password utama tidak pernah
diminta. Tambah akun = isi alamat Gmail + **App Password** 16 digit
(kunci khusus dari pengaturan Google, syaratnya Verifikasi 2
Langkah aktif). Aplikasi mengetes koneksi IMAP sebelum menyimpan.

- Baca email: IMAP `imap.gmail.com:993` SSL, jumlah email
  terakhir per akun dipilih user (1/2/3/5/10/20/50, default 5),
  tombol Muat lebih banyak untuk yang lebih lama.
- Kirim/balas email: SMTP `smtp.gmail.com:465` SSL, App Password
  yang sama.
- Semua Inbox refresh otomatis tiap 15 detik selama layarnya
  terbuka; di luar itu tidak ada proses latar yang menguras baterai.

## Kecepatan ambil email (v1.0.1)

Mengambil 50 email sekaligus terasa lama, jadi jumlahnya sekarang
**dipilih sendiri oleh user, tidak dipatok**:

- Pilihan **Ambil email terakhir per akun: 1 / 2 / 3 / 5 / 10 / 20 /
  50**, tampil sebagai tombol pilihan di layar utama, inbox per
  akun, dan Semua Inbox. Default awal **5** supaya pertama buka
  langsung ringan; naikkan kapan pun. Pilihan tersimpan di
  perangkat dan diingat antar buka aplikasi (tidak masuk file
  backup, format backup tidak berubah).
- Pilihan berlaku untuk inbox per akun dan Semua Inbox gabungan
  (per akun). Email lebih lama diambil lewat tombol **Muat lebih
  banyak** tanpa mengubah pengaturan.
- Daftar tampil begitu header (pengirim, subjek, tanggal) sampai;
  cuplikan dan deteksi OTP menyusul. Isi teks mengikuti pilihan
  user dan tidak pernah ditarik melebihi pilihan itu (maksimal 10
  per akun, Semua Inbox maksimal 5; pilih 1 berarti 1 email terbaru
  lengkap dengan deteksi OTP-nya).
- Akun di Semua Inbox ditarik paralel (maksimal 3 bersamaan).
- Tampilan inbox terakhir disimpan sebagai cache terenkripsi di
  perangkat (tanpa App Password), jadi membuka aplikasi lagi
  langsung tampil sambil refresh jalan di belakang.

## Backup pindah HP/desktop

Satu file backup terenkripsi password buatanmu (PBKDF2-HMAC-SHA256
210.000 iterasi + AES-256-GCM) berisi daftar akun + App Password.
Import di HP baru atau desktop = semua akun langsung aktif tanpa
login Google dan tanpa konfirmasi HP lama. Format file sama persis
antara Android dan desktop, lihat `shared/SPEC.md`.

Panduan tes satu akun langkah demi langkah:
`docs/PANDUAN-TES-SATU-AKUN.md`.

## Struktur repo

- Root repo ini: aplikasi Android (Kotlin + Compose, Angus Mail),
  dua flavor `gmailpisu` + `gmailpisu2`. APK dibangun GitHub
  Actions (`.github/workflows/main.yml`, artifact
  `Gmailpisu-release-apk` + `Gmailpisu2-release-apk`; teks
  workflow dua APK ada di `docs/WORKFLOW-DUA-APK.txt`).
- `shared/SPEC.md`: spesifikasi bersama Android + desktop,
  termasuk format backup.
- `docs/`: panduan tes.
- `tools/uji-format-backup.js`: uji independen format backup +
  deteksi OTP (Node, tanpa dependensi).
- `legacy-oauth/`: versi lama 0.1.0 (OAuth/Gmail API + backend
  Cloudflare Worker + desktop lama), disimpan sebagai cadangan.
- Desktop Windows portable dibagikan lewat Google Drive, source-nya
  tidak di repo ini (pola yang sama seperti versi sebelumnya).

## Kenapa ganti dari OAuth ke IMAP?

Versi 0.1.0 memakai Gmail API resmi + backend OAuth. Setup-nya
berat (project Google Cloud, izin OAuth, deploy backend) dan
modelnya tidak seperti aplikasi multi-akun yang diinginkan.
Versi IMAP jauh lebih sederhana: tanpa backend, tanpa Google
Cloud, cukup App Password per akun, dan backup-nya memulihkan
semua akun di perangkat baru hanya dengan password backup.

## Risiko yang harus diketahui

- **File backup berisi kunci semua akun email.** Siapa pun yang
  dapat file + password backupnya bisa membaca dan mengirim email
  atas namamu. Simpan file dan password di tempat berbeda. Lupa
  password backup = file tidak bisa dibuka.
- **App Password harus dibuat selagi masih bisa masuk akun
  Google**, dan mensyaratkan Verifikasi 2 Langkah aktif. Backup
  codes Google tetap disiapkan sebagai jalan masuk akun.
- **Google bisa suatu hari mematikan App Password.** Hari ini
  masih bisa dibuat untuk akun biasa, tapi tidak ada jaminan
  selamanya. Karena itu versi OAuth lama tidak dibuang, disimpan
  di `legacy-oauth/` sebagai cadangan.
- App Password jangan pernah dikirim lewat chat ke siapa pun.
  Di aplikasi tersimpan terenkripsi (Android Keystore di HP,
  DPAPI di desktop) dan tidak pernah ditulis ke log.
