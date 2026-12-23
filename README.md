# Gmailpisu Mobile Android 0.1.0

Aplikasi Gmail multi-akun native (Gmail API resmi, bukan WebView/cookie),
package `com.mrunited.gmailpisu`, minSdk 26, target/compile SDK 34.

## Cara pakai singkat

1. Deploy backend Cloudflare Worker Gmailpisu dan isi URL-nya di
   Pengaturan → Backend OAuth → Simpan & Tes Backend.
2. Hubungkan akun Gmail lewat tombol "Hubungkan Akun Gmail"
   (browser sistem/Custom Tab, deep link `gmailpisu://oauth`).
3. Export backup terenkripsi dari Pengaturan. Import backup yang sama di
   HP/desktop lain cukup dengan password backup, tanpa konfirmasi HP lama,
   selama refresh token Google masih berlaku.

## Build

APK dibangun lewat GitHub Actions (`.github/workflows/build.yml`,
`gradle assembleRelease`, artifact `Gmailpisu-release-apk`).
Release memakai debug signing untuk pengujian pribadi; ganti dengan
keystore rilis sebelum distribusi publik.

## Keamanan

- Refresh token + setting sensitif terenkripsi AES-GCM dengan kunci
  Android Keystore; `allowBackup=false`.
- Backup bersama: PBKDF2-HMAC-SHA256 210.000 iterasi + AES-256-GCM,
  format persis `shared/SPEC.md`.
- Import default tidak menimpa token lokal akun yang sama.
- Email HTML dirender dengan JavaScript mati dan gambar jarak jauh
  diblokir secara default.
- Access token hanya di memori, refresh otomatis + sekali retry 401.
