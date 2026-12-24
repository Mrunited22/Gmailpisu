# Gmailpisu v0.1.0 — langkah tes pertama

Status: backend + source Android + desktop selesai. Backend belum dideploy, APK belum dibangun GitHub Actions, akun Gmail asli belum dihubungkan.

## Urutan paling aman

1. **Setup backend dulu** mengikuti `backend/README.md`:
   - Buat project Google Cloud `Gmailpisu`.
   - Aktifkan Gmail API.
   - OAuth consent screen External, scope `openid`, `email`, `profile`, `https://www.googleapis.com/auth/gmail.modify`.
   - Buat Web OAuth client.
   - Deploy Cloudflare Worker + KV, isi client ID/secret sebagai secret Cloudflare.
   - Redirect URI Google: `https://URL-WORKER/oauth/callback`.
   - Buka `https://URL-WORKER/health`, pastikan `ok:true`.
   - Jangan kirim client secret, claim encryption key, token, atau file `.dev.vars` ke chat/GitHub.

2. **Desktop dulu untuk bukti cepat**:
   - Jalankan portable `Gmailpisu.exe` di Windows.
   - Pengaturan → isi Backend URL → Tes backend.
   - Tambah **1 akun tes** → setujui izin Google → inbox harus tampil.
   - Export backup dengan password kuat minimal 8 karakter.
   - Simpan file backup dan password terpisah.

3. **Bukti restore langsung masuk**:
   - Di desktop lain / data Gmailpisu kosong, import backup + password.
   - Inbox akun tes harus tampil tanpa login Google dan tanpa konfirmasi HP lama.
   - Kalau gagal, catat pesan error persisnya dan screenshot; jangan import berulang-ulang.

4. **Android**:
   - Source perlu masuk repo GitHub agar Actions membangun APK, atau dibangun Android Studio.
   - Install APK, isi Backend URL yang sama, import backup dari desktop.
   - Inbox harus langsung tampil hanya dengan password backup.
   - Export dari Android lalu import kembali ke desktop kosong untuk bukti dua arah.

5. **Setelah bukti 1 akun lolos**:
   - Ubah OAuth consent screen ke **Production** sebelum mengandalkan jangka panjang. Status Testing membuat refresh token kedaluwarsa 7 hari.
   - Hubungkan ulang akun bila perlu agar token berasal dari status Production.
   - Baru tambahkan akun 2–4, export backup terbaru, simpan salinan di laptop + Drive/flashdisk.
   - Cek token berkala, misalnya sebulan sekali, lalu export backup terbaru.
   - Siapkan backup codes Google sebagai jalan darurat terakhir.

## Batas jujur

- Restore langsung bergantung refresh token masih berlaku; token bisa kedaluwarsa/dicabut.
- Backend harus online saat menghubungkan akun dan refresh access token.
- APK belum terbangun sampai GitHub Actions hijau.
- Desktop portable sudah ter-build dan test logika lolos, tetapi render/jalan di Windows asli perlu screenshot pengguna.
- Installer desktop belum terbuat; portable zip yang siap dipakai. Exe unsigned dapat memunculkan SmartScreen: More info → Run anyway.
