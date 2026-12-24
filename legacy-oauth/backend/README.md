# Gmailpisu Auth Backend

Backend kecil Cloudflare Worker untuk Gmailpisu Mobile dan Desktop.

Tugas backend ini hanya:

1. Memulai login Google OAuth.
2. Menukar authorization code menjadi refresh token.
3. Menyerahkan refresh token ke aplikasi lewat claim sekali pakai.
4. Membantu refresh access token.
5. Membantu mencabut token bila pengguna memilih putuskan izin.

Backend **tidak menyimpan** email, password, isi mailbox, atau refresh token permanen. Isi email diambil aplikasi langsung dari Gmail API.

> Jangan kirim `GOOGLE_CLIENT_SECRET`, `CLAIM_ENCRYPTION_KEY`, refresh token, atau file `.dev.vars` ke chat/GitHub.

---

## Endpoint

| Method | Endpoint | Fungsi |
|---|---|---|
| `GET` | `/health` | Cek backend hidup |
| `GET` | `/oauth/start` | Mulai OAuth Google |
| `GET` | `/oauth/callback` | Callback dari Google |
| `POST` | `/oauth/claim` | Aplikasi mengambil hasil OAuth sekali pakai |
| `POST` | `/oauth/refresh` | Tukar refresh token menjadi access token |
| `POST` | `/oauth/revoke` | Cabut refresh token |

Semua respons memakai `Cache-Control: no-store`. CORS tidak dibuka lebar.

---

## Gambaran alur

```text
Aplikasi membuat claim_secret acak
        |
        | claim_challenge = SHA-256(claim_secret)
        v
Browser membuka /oauth/start di backend
        |
        v
Google meminta login + izin Gmail
        |
        v
Google kembali ke /oauth/callback
        |
        v
Backend membuat claim_code sekali pakai, umur 5 menit
        |
        v
Aplikasi POST /oauth/claim dengan claim_code + claim_secret
        |
        v
Aplikasi menerima profil + refresh token, lalu menyimpannya terenkripsi lokal
```

State OAuth berumur 10 menit. Claim berumur 5 menit dan langsung dihapus setelah diambil. Payload claim di KV dienkripsi AES-256-GCM bila `CLAIM_ENCRYPTION_KEY` tersedia. Untuk pemakaian sungguhan, kunci ini **wajib dipasang**.

---

# Bagian 1 — Siapkan Google Cloud

Lakukan bagian ini dengan akun Google milikmu sendiri.

## 1. Buat project

1. Buka Google Cloud Console.
2. Klik pilihan project di bagian atas.
3. Klik **New Project**.
4. Nama contoh: `Gmailpisu`.
5. Klik **Create**.
6. Pastikan project `Gmailpisu` yang sedang aktif.

## 2. Aktifkan Gmail API

1. Di menu Google Cloud, buka **APIs & Services → Library**.
2. Cari **Gmail API**.
3. Klik **Gmail API**.
4. Klik **Enable**.

## 3. Atur OAuth consent screen

Nama menu Google bisa sedikit berubah, biasanya **APIs & Services → OAuth consent screen** atau **Google Auth Platform**.

1. Pilih **External**.
2. Isi nama aplikasi: `Gmailpisu`.
3. Isi email dukungan pengguna dengan email milikmu.
4. Isi email kontak developer dengan email milikmu.
5. Simpan dan lanjutkan.

## 4. Tambahkan scope

Tambahkan scope berikut:

```text
openid
email
profile
https://www.googleapis.com/auth/gmail.modify
```

Scope `gmail.modify` termasuk restricted karena aplikasi dapat membaca, menulis, dan mengirim email. Untuk pemakaian pribadi, Google dapat menampilkan layar peringatan aplikasi belum terverifikasi.

## 5. Tambahkan test user saat pengujian awal

1. Buka bagian **Audience** atau **Test users**.
2. Klik **Add users**.
3. Masukkan alamat Gmail yang akan dihubungkan.
4. Simpan.

Ulangi untuk akun lain yang akan dites.

## 6. Penting: ubah ke Production sebelum mengandalkan backup

Project yang masih berstatus **Testing** dapat membuat refresh token kedaluwarsa dalam 7 hari.

Setelah alur awal terbukti:

1. Buka **Audience** pada OAuth consent screen.
2. Klik **Publish app**.
3. Ubah status menjadi **In production**.

Untuk pemakaian pribadi, aplikasi mungkin tetap belum terverifikasi dan Google tetap menampilkan peringatan. Itu berbeda dari status Testing. Jangan mengandalkan backup jangka panjang sebelum statusnya Production dan restore sudah diuji.

## 7. Buat OAuth Client ID tipe Web application

Backend membutuhkan **Web application**, bukan Android dan bukan Desktop.

1. Buka **APIs & Services → Credentials**.
2. Klik **Create Credentials → OAuth client ID**.
3. Application type: **Web application**.
4. Nama contoh: `Gmailpisu Backend`.
5. Pada **Authorized redirect URIs**, tambahkan URL callback backend.

Contoh bila URL Worker nanti:

```text
https://gmailpisu-auth.nama-subdomain.workers.dev/oauth/callback
```

Harus persis sama, termasuk `https`, nama domain, dan `/oauth/callback`. Jangan tambahkan garis miring di akhir.

6. Klik **Create**.
7. Catat **Client ID** dan **Client Secret** di tempat aman milikmu.

Kalau URL Worker belum diketahui, bagian redirect URI bisa dilengkapi setelah deploy pertama. Setelah URL final diketahui, kembali ke Google Cloud, tambahkan redirect URI final, lalu tes lagi.

---

# Bagian 2 — Siapkan Cloudflare Worker

## 1. Masuk folder backend

```bash
cd ~/workspace/gmailpisu/backend
```

Di Windows PowerShell, sesuaikan path foldernya.

## 2. Login Wrangler

```bash
npx wrangler login
```

Browser akan terbuka. Login dengan akun Cloudflare milikmu dan setujui akses Wrangler.

## 3. Buat KV namespace

```bash
npx wrangler kv namespace create OAUTH_KV
```

Hasilnya memberi `id`. Salin ID tersebut.

## 4. Edit `wrangler.toml`

Buka `wrangler.toml`, lalu ganti:

```toml
[vars]
PUBLIC_BASE_URL = "https://gmailpisu-auth.nama-subdomain.workers.dev"
GOOGLE_CLIENT_ID = "CLIENT_ID_DARI_GOOGLE.apps.googleusercontent.com"

[[kv_namespaces]]
binding = "OAUTH_KV"
id = "ID_KV_DARI_WRANGLER"
```

Catatan:

- `PUBLIC_BASE_URL` hanya origin, tanpa `/oauth/callback`.
- Jangan tulis client secret di `wrangler.toml`.
- Bila subdomain Workers belum pernah dibuat, Cloudflare akan memintamu membuat subdomain saat deploy pertama. Setelah URL final diketahui, sesuaikan `PUBLIC_BASE_URL` dan redirect URI Google.

## 5. Buat CLAIM_ENCRYPTION_KEY

Kunci harus 32 byte acak dalam format base64url.

Di Linux/macOS:

```bash
node -e "console.log(require('crypto').randomBytes(32).toString('base64url'))"
```

Di PowerShell, bila Node tersedia, perintah yang sama bisa dipakai:

```powershell
node -e "console.log(require('crypto').randomBytes(32).toString('base64url'))"
```

Simpan hasil kunci itu di password manager/catatan aman milikmu. Jangan kirim ke chat.

## 6. Masukkan secret ke Cloudflare

```bash
npx wrangler secret put GOOGLE_CLIENT_SECRET
```

Tempel client secret dari Google saat diminta. Teks secret tidak akan tampil jelas di terminal.

Lalu:

```bash
npx wrangler secret put CLAIM_ENCRYPTION_KEY
```

Tempel kunci 32 byte yang baru dibuat.

## 7. Deploy

```bash
npx wrangler deploy
```

Catat URL Worker yang tampil, contoh:

```text
https://gmailpisu-auth.nama-subdomain.workers.dev
```

## 8. Samakan tiga URL ini

Pastikan semuanya menunjuk backend yang sama:

1. `PUBLIC_BASE_URL` di `wrangler.toml`:

   ```text
   https://gmailpisu-auth.nama-subdomain.workers.dev
   ```

2. Authorized redirect URI di Google Cloud:

   ```text
   https://gmailpisu-auth.nama-subdomain.workers.dev/oauth/callback
   ```

3. Backend URL yang dimasukkan ke aplikasi Gmailpisu:

   ```text
   https://gmailpisu-auth.nama-subdomain.workers.dev
   ```

Kalau `PUBLIC_BASE_URL` diubah, deploy ulang:

```bash
npx wrangler deploy
```

## 9. Tes health

Buka di browser:

```text
https://gmailpisu-auth.nama-subdomain.workers.dev/health
```

Hasil yang benar:

```json
{"ok":true,"service":"gmailpisu-auth","version":"0.1.0"}
```

Setelah itu, hubungkan satu akun dari aplikasi Gmailpisu dan uji inbox. Jangan langsung mengandalkan empat akun sebelum satu akun dan restore backup terbukti.

---

# Tes lokal

Unit test helper dan alur mock:

```bash
npm test
```

Menjalankan Worker lokal:

```bash
npx wrangler dev
```

Untuk tes OAuth lokal penuh:

1. Salin `.dev.vars.example` menjadi `.dev.vars`.
2. Isi nilai lokal milikmu. File `.dev.vars` sudah masuk `.gitignore`.
3. Tambahkan redirect URI lokal di Google Cloud:

   ```text
   http://localhost:8787/oauth/callback
   ```

4. Pastikan `PUBLIC_BASE_URL=http://localhost:8787` di `.dev.vars`.
5. Jalankan `npx wrangler dev`.

Jangan memakai secret produksi untuk eksperimen yang tidak perlu. Bila ragu, buat OAuth client terpisah untuk lokal.

---

# Kontrak aplikasi

## Mulai OAuth

Aplikasi membuat `claim_secret` acak minimal 32 karakter, lalu menghitung:

```text
claim_challenge = base64url(SHA-256(claim_secret))
```

Browser/Custom Tab dibuka ke:

```text
GET /oauth/start?platform=android&return_uri=gmailpisu%3A%2F%2Foauth&claim_challenge=...
```

Desktop memakai loopback, contoh:

```text
GET /oauth/start?platform=desktop&return_uri=http%3A%2F%2F127.0.0.1%3A49152%2Foauth&claim_challenge=...
```

`return_uri` lain ditolak.

## Ambil claim

```http
POST /oauth/claim
Content-Type: application/json

{
  "claim_code": "...",
  "claim_secret": "..."
}
```

Respons sukses:

```json
{
  "email": "user@example.com",
  "name": "Nama",
  "picture": "https://...",
  "refresh_token": "...",
  "scope": "...",
  "connected_at": "2026-12-24T00:00:00.000Z"
}
```

Claim hanya bisa diambil sekali. Claim secret salah membuat claim dimusnahkan.

## Refresh access token

```http
POST /oauth/refresh
Content-Type: application/json

{
  "refresh_token": "..."
}
```

Respons sukses:

```json
{
  "access_token": "...",
  "expires_in": 3600,
  "scope": "...",
  "token_type": "Bearer"
}
```

Bila refresh token mati, backend mengembalikan HTTP `401` dengan `error: "invalid_grant"`. Aplikasi harus meminta pengguna menghubungkan ulang akun tersebut.

## Cabut token

```http
POST /oauth/revoke
Content-Type: application/json

{
  "refresh_token": "..."
}
```

Respons:

```json
{"ok":true}
```

---

# Error yang mungkin muncul

| Error | Arti sederhana | Tindakan |
|---|---|---|
| `access_denied` | Pengguna membatalkan izin Google | Ulangi hubungkan akun |
| `no_refresh_token` | Google tidak memberi refresh token | Hubungkan ulang dan setujui consent |
| `insufficient_scope` | Izin Gmail tidak diberikan lengkap | Hubungkan ulang dan setujui izin Gmail |
| `invalid_state` | Proses OAuth terlalu lama atau state tidak cocok | Mulai ulang dari aplikasi |
| `claim_not_found` | Claim sudah diambil/kedaluwarsa | Hubungkan ulang akun |
| `invalid_claim_secret` | Claim secret aplikasi tidak cocok | Hubungkan ulang akun |
| `invalid_grant` | Refresh token kedaluwarsa/dicabut | Hubungkan ulang akun |
| `server_not_configured` | Env/secret/KV backend belum benar | Periksa `wrangler.toml` dan secret Cloudflare |
| `redirect_uri_mismatch` dari Google | Redirect URI Google tidak sama persis | Samakan URL callback di Google dan `PUBLIC_BASE_URL` |

---

# Batas keamanan yang harus dipahami

- Backend harus online saat menghubungkan akun dan saat refresh access token.
- Backend melihat refresh token sebentar di memori saat callback, refresh, dan revoke. Backend tidak menyimpannya permanen dan kode ini tidak mencatat token ke log.
- File backup Gmailpisu berisi refresh token terenkripsi. Siapa pun yang punya file backup **dan** password backup dapat membuka akun email di aplikasi. Simpan keduanya terpisah dan aman.
- Refresh token tetap bisa kedaluwarsa atau dicabut Google. Project Google harus Production, bukan Testing.
- Jangan membagikan backend ini sebagai layanan publik tanpa verifikasi OAuth Google, rate limit, pemantauan penyalahgunaan, dan peninjauan keamanan tambahan.
- Bila client secret atau claim encryption key bocor, segera buat secret/kunci baru di Google/Cloudflare. Mengganti claim key hanya memengaruhi claim yang sedang menunggu; claim lama yang belum diambil akan gagal dan pengguna cukup menghubungkan ulang.
