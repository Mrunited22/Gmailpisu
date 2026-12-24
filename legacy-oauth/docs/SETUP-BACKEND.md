# Setup Backend Gmailpisu — checklist singkat

Panduan lengkap ada di `../backend/README.md`.

Urutan aman:

1. Buat project Google Cloud `Gmailpisu`.
2. Aktifkan **Gmail API**.
3. Atur OAuth consent screen **External**.
4. Tambahkan scope `openid`, `email`, `profile`, dan `https://www.googleapis.com/auth/gmail.modify`.
5. Tambahkan akun yang dites sebagai test user.
6. Buat OAuth Client ID tipe **Web application**.
7. Buat KV Cloudflare `OAUTH_KV`.
8. Isi `PUBLIC_BASE_URL`, `GOOGLE_CLIENT_ID`, dan ID KV di `backend/wrangler.toml`.
9. Masukkan `GOOGLE_CLIENT_SECRET` dan `CLAIM_ENCRYPTION_KEY` lewat `wrangler secret put`.
10. Deploy Worker.
11. Samakan redirect URI Google dengan:

    ```text
    https://URL-WORKER/oauth/callback
    ```

12. Buka `https://URL-WORKER/health` dan pastikan `ok:true`.
13. Hubungkan **satu akun dulu** dari Gmailpisu, uji inbox.
14. Uji export backup lalu import ke aplikasi/perangkat lain.
15. Setelah bukti awal lolos, ubah OAuth consent screen ke **Production** sebelum mengandalkan backup jangka panjang, lalu hubungkan ulang akun bila perlu agar refresh token berasal dari status Production.

Jangan kirim client secret, claim encryption key, refresh token, atau `.dev.vars` ke chat/GitHub.
