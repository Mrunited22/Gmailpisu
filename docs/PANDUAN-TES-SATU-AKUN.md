# Panduan Tes Gmailpisu — Satu Akun Dulu

Versi IMAP 1.0.0. Kita tes **satu akun dulu** sampai terbukti jalan,
baru akun-akun berikutnya. Kerjakan pelan-pelan, berhenti di tengah
aman, tidak ada yang kedaluwarsa.

**Aturan paling penting:** App Password jangan dikirim lewat chat ke
siapa pun, termasuk ke Muse. Langsung tempel ke aplikasi Gmailpisu
saja. Password utama Google juga jangan pernah dikirim ke siapa pun.

---

## Bagian 1 — Siapkan akun Google (di HP yang sekarang)

Lakukan untuk **satu akun Gmail** yang mau dites dulu.

1. Buka aplikasi **Gmail** atau **Pengaturan** HP, masuk ke akun
   Google tersebut.
2. Buka **Kelola Akun Google Anda** → tab **Keamanan**.
3. Cari **Verifikasi 2 Langkah**. Kalau belum aktif, aktifkan dan
   ikuti langkahnya sampai selesai.
   - Ini syarat wajib dari Google sebelum App Password bisa dibuat.
   - Menu App Password tidak akan muncul kalau ini belum aktif.
4. Masih di bagian Verifikasi 2 Langkah, cari **Kode cadangan**
   (backup codes). Buat kodenya, lalu **simpan di tempat aman di
   luar HP ini** (misalnya ditulis di kertas atau disimpan di
   laptop). Kode ini jalan masuk akunmu kalau HP ini mati.
5. Kembali ke **Keamanan**, cari **Sandi aplikasi** (App passwords).
   Kalau tidak ketemu, buka browser dan ketik:
   `myaccount.google.com/apppasswords`
6. Beri nama, misalnya `Gmailpisu`, lalu tap **Buat**.
7. Google menampilkan **16 huruf** dalam 4 kelompok. Itu App
   Password-nya. Jangan ditutup dulu layarnya, langsung lanjut
   Bagian 2. Kalau layar tertutup, buat lagi yang baru, yang lama
   tidak bisa dilihat ulang.

## Bagian 2 — Tambah akun di Gmailpisu HP

1. Install APK Gmailpisu 1.0.0 (dari GitHub Actions, artifact
   `Gmailpisu-release-apk`, atau link yang diberikan Muse).
   Kalau HP memperingatkan aplikasi dari luar Play Store, itu
   wajar untuk aplikasi pribadi; lanjutkan instalasi.
2. Buka Gmailpisu, tap **+ Tambah Akun**.
3. Isi:
   - Nama tampilan: boleh kosong.
   - Alamat Gmail: email akun yang dites.
   - App Password: tempel 16 huruf dari Bagian 1 (spasi boleh).
4. Tap **Tes & Simpan**. Aplikasi mengetes koneksi ke Gmail dulu.
   - Berhasil: langsung masuk inbox akun itu.
   - Gagal ditolak Google: periksa App Password tidak salah ketik,
     Verifikasi 2 Langkah aktif, dan IMAP aktif (Gmail di browser →
     Pengaturan → Lihat semua setelan → Penerusan dan POP/IMAP →
     Akses IMAP: Aktifkan).

## Bagian 3 — Cek email lama masuk

1. Di inbox akun itu, tap **Refresh**.
2. Email lama harus muncul, paling baru di atas, sampai 50 email
   terakhir. Ini bukti penarikan email lama jalan.
3. Tap satu email untuk membacanya. Isi email tampil, dan email
   itu tertandai sudah dibaca.
4. Kembali, tap **Semua Inbox** di layar utama. Email akun ini
   tampil dengan label alamat emailnya. Layar ini refresh otomatis
   tiap 15 detik selama terbuka.

## Bagian 4 — Tes kirim + deteksi OTP

1. Dari inbox akun, tap **Tulis Email**.
2. Kirim ke **alamat emailmu sendiri** (akun yang sama boleh):
   - Subjek: `Tes Gmailpisu`
   - Isi: `Kode verifikasi kamu adalah 123456. Jangan berikan ke siapa pun.`
3. Tap **Kirim**, tunggu sebentar, lalu **Refresh** inbox.
4. Email tes itu harus masuk (bukti kirim + terima jalan), dan di
   daftar email muncul tombol **Salin OTP: 123456**.
5. Tap tombol itu, lalu tempel di catatan untuk memastikan yang
   tersalin `123456`.
6. Balas email tes itu dengan tombol **Balas**, kirim, dan cek
   balasannya masuk. Ini bukti balas jalan.

Catatan: angka 123456 di atas hanya contoh tes buatanmu sendiri,
bukan kode sungguhan.

## Bagian 5 — Export backup dari HP

1. Di layar utama tap **Backup**.
2. Buat password backup minimal 8 karakter, ulangi sekali lagi.
   Password ini yang membuka file backup di HP/desktop lain.
   **Jangan sampai lupa**, dan jangan sama dengan password Google.
3. Tap **Export Backup**, pilih tempat simpan file
   `gmailpisu-backup.gmailpisu-backup.json`.
4. Simpan file itu di tempat aman (misalnya Google Drive pribadi
   atau laptop), dan passwordnya **di tempat berbeda** dari file.
   File ini berisi kunci semua akun emailmu.

## Bagian 6 — Import backup di desktop

1. Di laptop, buka folder Gmailpisu Desktop portable, jalankan
   `Gmailpisu.exe`. Kalau SmartScreen muncul (aplikasi belum
   ditandatangani): klik **More info** lalu **Run anyway**.
2. Klik **Import Backup**, pilih file dari Bagian 5, isi password
   backup-nya.
3. Akun yang dites harus langsung muncul **tanpa login Google**.
4. Klik akunnya, Refresh, email lama tampil. Coba juga Semua
   Inbox dan tombol Salin OTP dari email tes Bagian 4.
5. Kalau ini berhasil, bukti utamanya lolos: **backup dari HP
   membuka akun yang sama di desktop hanya dengan password backup.**

## Kalau semua lolos

Baru ulangi Bagian 1–2 untuk akun Gmail berikutnya satu per satu,
lalu export backup baru yang berisi semua akun. Backup lama boleh
dihapus setelah backup baru terbukti bisa diimport.

## Yang perlu diingat

- File backup + passwordnya = kunci semua emailmu. Jaga seperti
  kunci rumah.
- Backup codes Google (Bagian 1 langkah 4) tetap disimpan, itu
  jalan masuk akun Google-nya sendiri kalau HP mati.
- Google bisa suatu hari mematikan App Password. Hari ini masih
  bisa dibuat untuk akun biasa. Kalau itu terjadi, versi lama
  Gmailpisu (OAuth) masih disimpan sebagai cadangan.
- Ada langkah yang gagal? Catat pesan error persisnya dan di
  langkah nomor berapa, lalu tanya Muse. Jangan kirim App
  Password atau password apa pun di chat.
