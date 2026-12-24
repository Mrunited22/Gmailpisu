# Gmailpisu Desktop v0.1.0

Aplikasi Gmail multi-akun untuk Windows (WinForms .NET 8), memakai Gmail API
resmi — bukan WebView Gmail, bukan cookie. Pasangan Gmailpisu Mobile dengan
format backup terenkripsi yang sama persis (`../shared/SPEC.md`).

Tujuan utama: hubungkan akun sekali, export backup terenkripsi, lalu di
HP/desktop lain import file + password backup dan inbox langsung tampil —
tanpa konfirmasi perangkat lama — selama refresh token Google masih berlaku.

## Cara pakai

1. Jalankan `Gmailpisu.exe` (portable) atau install lewat Setup.
2. **Pengaturan** → isi Backend URL (Cloudflare Worker Gmailpisu Auth,
   contoh `https://gmailpisu-auth.<subdomain>.workers.dev`) → **Tes backend**.
   Atau langsung **Import backup** dari HP/desktop lain; backend URL ikut
   dari file bila belum diatur.
3. **+ Akun** → browser sistem terbuka ke Google → setujui izin → kembali
   otomatis ke aplikasi lewat loopback `127.0.0.1`. Ulangi untuk akun lain.
4. **Export backup** → buat password (minimal 8 karakter) → simpan file
   `.gmailpisu-backup.json` di luar laptop ini juga (Drive/flashdisk).
   File + password = kunci emailmu; simpan terpisah.
5. **Cek token** berkala (mis. sebulan sekali) supaya token tetap hidup,
   lalu export backup terbaru.

## Fitur v0.1.0

- Multi-akun + inbox gabungan ("Semua akun"), ganti akun cepat.
- Label dasar: Inbox, Berbintang, Terkirim, Draft, Sampah, Spam, Semua email.
- Daftar pesan (pengirim, subjek, cuplikan, waktu, belum dibaca, bintang,
  lampiran), pencarian query Gmail, muat lagi (pagination).
- Baca pesan: HTML dirender WebView2 dengan JavaScript mati, navigasi
  diblokir, gambar jarak jauh diblokir (bisa dimatikan di Pengaturan);
  fallback teks biasa. Lampiran bisa diunduh dan dibuka.
- Tandai dibaca/belum, bintang, arsip, sampah.
- Tulis, balas (thread + In-Reply-To/References), teruskan, kirim,
  simpan draft, lampiran file, tanda tangan per akun.
- Export/import backup format bersama (PBKDF2-HMAC-SHA256 210000,
  AES-256-GCM). Import default mempertahankan token lokal akun yang sudah
  ada; mengganti token dari file hanya bila dipilih eksplisit.
- Cek kesehatan token semua akun tanpa menampilkan token.
- Hapus akun lokal, dengan opsi cabut izin Google (revoke).

## Data & keamanan

- Data lokal: `%LOCALAPPDATA%\GmailpisuDesktop\data.json`, terenkripsi
  DPAPI CurrentUser (terikat akun Windows ini). Uninstall tidak menghapusnya.
- Access token hanya di memori; refresh lewat backend (client secret hanya
  di backend). Backend tidak menyimpan email/token permanen.
- Refresh token tidak pernah ditampilkan di UI/log/diagnostik.

## Batas jujur

- Restore langsung bergantung refresh token masih berlaku. Token bisa
  kedaluwarsa/dicabut; project Google harus Production, bukan Testing
  (Testing = token mati 7 hari). Siapkan juga backup codes Google.
- Backend harus online saat menghubungkan akun dan refresh access token.
- Installer belum ditandatangani (unsigned): SmartScreen mungkin muncul,
  pilih "More info" → "Run anyway".
- Render Windows final perlu screenshot pengguna; build diuji di Linux
  (publish win-x64 + test logika), belum dijalankan di Windows asli.

## Build

```powershell
~/.dotnet/dotnet publish Gmailpisu.csproj -c Release -r win-x64 --self-contained true -o publish
makensis installer.nsi
```

Test logika (backup/MIME/claim, jalan di Linux):

```bash
~/.dotnet/dotnet run --project Tests/Gmailpisu.Tests.csproj
```
