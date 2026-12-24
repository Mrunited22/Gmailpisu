using System.Text.Json.Nodes;
using GmailpisuDesktop;

int passed = 0, failed = 0;
void Check(string name, bool condition)
{
    if (condition) { passed++; Console.WriteLine($"PASS {name}"); }
    else { failed++; Console.WriteLine($"FAIL {name}"); }
}
void Throws(string name, Action action)
{
    try { action(); Check(name, false); }
    catch { Check(name, true); }
}

var data = new AppData
{
    BackendUrl = "https://gmailpisu-auth.contoh.workers.dev",
    Settings = new AppSettings { UnifiedInbox = true, BlockRemoteImages = false },
    Accounts = new List<GmailAccount>
    {
        new() { Id = "a1", Email = "satu@example.com", Name = "Satu", RefreshToken = "token-rahasia-1",
                Scope = "openid email", ConnectedAt = "2026-12-24T00:00:00Z", SortOrder = 0, Signature = "Salam" },
        new() { Id = "a2", Email = "dua@example.com", Name = "Dua", RefreshToken = "token-rahasia-2",
                ConnectedAt = "2026-12-24T00:00:00Z", SortOrder = 1 }
    }
};

// Export: format persis SPEC
var json = BackupCrypto.Export(data, "password-backup-kuat");
var outer = JsonNode.Parse(json) as JsonObject;
Check("format luar", outer?["format"]?.GetValue<string>() == "gmailpisu-backup-encrypted");
Check("versi 1", outer?["version"]?.GetValue<int>() == 1);
Check("kdf nama", outer?["kdf"]?["name"]?.GetValue<string>() == "PBKDF2-HMAC-SHA256");
Check("kdf iterasi 210000", outer?["kdf"]?["iterations"]?.GetValue<int>() == 210000);
Check("salt 16 byte", Convert.FromBase64String(outer!["kdf"]!["salt"]!.GetValue<string>()).Length == 16);
Check("cipher nama", outer?["cipher"]?["name"]?.GetValue<string>() == "AES-256-GCM");
Check("nonce 12 byte", Convert.FromBase64String(outer!["cipher"]!["nonce"]!.GetValue<string>()).Length == 12);
Check("token tidak bocor plaintext", !json.Contains("token-rahasia-1") && !json.Contains("satu@example.com"));

// Import roundtrip
var payload = BackupCrypto.Import(json, "password-backup-kuat");
Check("import 2 akun", payload.Accounts.Count == 2);
Check("import token utuh", payload.Accounts[0].RefreshToken == "token-rahasia-1");
Check("import backend url", payload.BackendUrl == data.BackendUrl);
Check("import settings", payload.Settings.UnifiedInbox && !payload.Settings.BlockRemoteImages);
Check("import signature", payload.Accounts[0].Signature == "Salam");

// Password salah / format asing / password pendek
Throws("password salah ditolak", () => BackupCrypto.Import(json, "password-salah"));
Throws("format asing ditolak", () => BackupCrypto.Import("{\"format\":\"lain\"}", "password-backup-kuat"));
Throws("bukan JSON ditolak", () => BackupCrypto.Import("halo", "password-backup-kuat"));
Throws("export password < 8 ditolak", () => BackupCrypto.Export(data, "pendek"));

// Merge default: token lokal dipertahankan
var local = new AppData
{
    Accounts = new List<GmailAccount>
    {
        new() { Email = "SATU@example.com", RefreshToken = "token-lokal-fresh", SortOrder = 0 }
    }
};
var mergeDefault = BackupCrypto.Merge(local, payload, replaceTokens: false);
Check("merge default tambah 1", mergeDefault.Added == 1);
Check("merge default pertahankan 1", mergeDefault.KeptLocal == 1);
Check("merge default token lokal utuh",
    local.Accounts.First(a => a.Email.Equals("satu@example.com", StringComparison.OrdinalIgnoreCase)).RefreshToken == "token-lokal-fresh");
Check("merge default total 2 akun", local.Accounts.Count == 2);

// Merge eksplisit ganti token
var mergeReplace = BackupCrypto.Merge(local, payload, replaceTokens: true);
Check("merge ganti token 2", mergeReplace.Replaced == 2);
Check("merge ganti token dari file",
    local.Accounts.First(a => a.Email.Equals("satu@example.com", StringComparison.OrdinalIgnoreCase)).RefreshToken == "token-rahasia-1");

// Import ke aplikasi kosong: semua langsung aktif
var empty = new AppData();
var mergeEmpty = BackupCrypto.Merge(empty, BackupCrypto.Import(json, "password-backup-kuat"), false);
Check("import kosong semua masuk", mergeEmpty.Added == 2 && empty.Accounts.Count == 2);

// Claim secret/challenge
var (secret, challenge) = BackendClient.NewClaimSecret();
var expected = MimeUtil.Base64UrlEncode(
    System.Security.Cryptography.SHA256.HashData(System.Text.Encoding.UTF8.GetBytes(secret)));
Check("claim challenge = sha256(secret) base64url", challenge == expected);
Check("claim secret cukup panjang", secret.Length >= 40);

// MIME: base64url, header, raw message, sanitasi
Check("base64url roundtrip",
    System.Text.Encoding.UTF8.GetString(MimeUtil.Base64UrlDecode(
        MimeUtil.Base64UrlEncode(System.Text.Encoding.UTF8.GetBytes("halo?+/=")))) == "halo?+/=");
Check("decode header encoded-word",
    MimeUtil.DecodeHeader("=?UTF-8?B?SGFsb8O2?=") == "Haloö");
var raw = MimeUtil.BuildRawMessage(new ComposeData
{
    FromEmail = "satu@example.com", To = "tujuan@example.com",
    Subject = "Halo ö", Body = "Isi pesan"
}, "Satu");
var rawText = System.Text.Encoding.UTF8.GetString(MimeUtil.Base64UrlDecode(raw));
Check("raw MIME header", rawText.Contains("To: tujuan@example.com") && rawText.Contains("Subject: =?UTF-8?B?"));
var dirty = "<p onclick='x()'>halo</p><script>alert(1)</script><a href=\"javascript:alert(1)\">klik</a><iframe src='https://jahat'></iframe>";
var clean = MimeUtil.SanitizeHtml(dirty);
Check("sanitasi buang script/iframe/onclick/javascript",
    !clean.Contains("script") && !clean.Contains("iframe") &&
    !clean.Contains("onclick") && !clean.Contains("javascript:"));
Check("html ke teks", MimeUtil.HtmlToPlainText("<p>Satu</p><p>Dua<br>Tiga</p>") == "Satu\nDua\nTiga");

Console.WriteLine($"\nHasil: {passed} PASS, {failed} FAIL");
return failed == 0 ? 0 : 1;
