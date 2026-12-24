using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace GmailpisuDesktop;

/// <summary>
/// Format backup bersama Gmailpisu (lihat shared/SPEC.md):
/// JSON UTF-8, PBKDF2-HMAC-SHA256 210000 iterasi, salt 16 byte,
/// AES-256-GCM nonce 12 byte, ciphertext+tag base64.
/// Logika murni tanpa GUI/DPAPI supaya bisa diuji di Linux.
/// </summary>
public static class BackupCrypto
{
    public const string OuterFormat = "gmailpisu-backup-encrypted";
    public const string InnerFormat = "gmailpisu-backup";
    public const int FormatVersion = 1;
    public const int Iterations = 210000;
    public const int MinPasswordLength = 8;

    public sealed class BackupPayload
    {
        public string BackendUrl { get; set; } = "";
        public List<GmailAccount> Accounts { get; set; } = new();
        public AppSettings Settings { get; set; } = new();
    }

    public sealed class MergeResult
    {
        public int Added { get; set; }
        public int KeptLocal { get; set; }
        public int Replaced { get; set; }
    }

    public static string StableId(string email)
    {
        var hash = SHA256.HashData(Encoding.UTF8.GetBytes(email.Trim().ToLowerInvariant()));
        return Convert.ToHexString(hash)[..16].ToLowerInvariant();
    }

    public static string Export(AppData data, string password)
    {
        if (password.Length < MinPasswordLength)
            throw new ArgumentException($"Password backup minimal {MinPasswordLength} karakter.");

        var now = DateTime.UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ");
        var accounts = new JsonArray();
        foreach (var a in data.Accounts.OrderBy(a => a.SortOrder))
        {
            accounts.Add(new JsonObject
            {
                ["id"] = string.IsNullOrWhiteSpace(a.Id) ? StableId(a.Email) : a.Id,
                ["email"] = a.Email,
                ["name"] = a.Name,
                ["picture"] = a.Picture,
                ["refresh_token"] = a.RefreshToken,
                ["scope"] = a.Scope,
                ["connected_at"] = a.ConnectedAt,
                ["sort_order"] = a.SortOrder,
                ["color"] = a.Color,
                ["signature"] = a.Signature
            });
        }
        var plain = new JsonObject
        {
            ["format"] = InnerFormat,
            ["version"] = FormatVersion,
            ["exported_at"] = now,
            ["backend_url"] = data.BackendUrl,
            ["accounts"] = accounts,
            ["settings"] = new JsonObject
            {
                ["unified_inbox"] = data.Settings.UnifiedInbox,
                ["block_remote_images"] = data.Settings.BlockRemoteImages
            }
        };

        var salt = RandomNumberGenerator.GetBytes(16);
        var nonce = RandomNumberGenerator.GetBytes(12);
        var key = Rfc2898DeriveBytes.Pbkdf2(password, salt, Iterations, HashAlgorithmName.SHA256, 32);
        var plainBytes = Encoding.UTF8.GetBytes(plain.ToJsonString());
        var cipher = new byte[plainBytes.Length];
        var tag = new byte[16];
        using (var aes = new AesGcm(key, 16))
            aes.Encrypt(nonce, plainBytes, cipher, tag);
        CryptographicOperations.ZeroMemory(key);

        var combined = new byte[cipher.Length + tag.Length];
        Buffer.BlockCopy(cipher, 0, combined, 0, cipher.Length);
        Buffer.BlockCopy(tag, 0, combined, cipher.Length, tag.Length);

        var outer = new JsonObject
        {
            ["format"] = OuterFormat,
            ["version"] = FormatVersion,
            ["created_at"] = now,
            ["kdf"] = new JsonObject
            {
                ["name"] = "PBKDF2-HMAC-SHA256",
                ["iterations"] = Iterations,
                ["salt"] = Convert.ToBase64String(salt)
            },
            ["cipher"] = new JsonObject
            {
                ["name"] = "AES-256-GCM",
                ["nonce"] = Convert.ToBase64String(nonce),
                ["ciphertext"] = Convert.ToBase64String(combined)
            }
        };
        return outer.ToJsonString(new JsonSerializerOptions { WriteIndented = true });
    }

    public static BackupPayload Import(string json, string password)
    {
        JsonObject root;
        try { root = JsonNode.Parse(json) as JsonObject ?? throw new InvalidDataException(); }
        catch { throw new InvalidDataException("File backup tidak dikenal (bukan JSON Gmailpisu)."); }

        if (root["format"]?.GetValue<string>() != OuterFormat)
            throw new InvalidDataException("Format file tidak dikenal. Ini bukan backup Gmailpisu.");
        if (root["version"]?.GetValue<int>() != FormatVersion)
            throw new InvalidDataException("Versi backup tidak didukung aplikasi ini.");

        var kdf = root["kdf"] as JsonObject ?? throw new InvalidDataException("Backup rusak: kdf hilang.");
        var cipherNode = root["cipher"] as JsonObject ?? throw new InvalidDataException("Backup rusak: cipher hilang.");
        if (kdf["name"]?.GetValue<string>() != "PBKDF2-HMAC-SHA256" ||
            cipherNode["name"]?.GetValue<string>() != "AES-256-GCM")
            throw new InvalidDataException("Metode enkripsi backup tidak dikenal.");

        int iterations = kdf["iterations"]?.GetValue<int>() ?? 0;
        if (iterations < 10000 || iterations > 5000000)
            throw new InvalidDataException("Parameter backup tidak wajar.");
        byte[] salt, nonce, combined;
        try
        {
            salt = Convert.FromBase64String(kdf["salt"]!.GetValue<string>());
            nonce = Convert.FromBase64String(cipherNode["nonce"]!.GetValue<string>());
            combined = Convert.FromBase64String(cipherNode["ciphertext"]!.GetValue<string>());
        }
        catch { throw new InvalidDataException("Backup rusak: data enkripsi tidak valid."); }
        if (salt.Length != 16 || nonce.Length != 12 || combined.Length <= 16)
            throw new InvalidDataException("Backup rusak: ukuran salt/nonce/ciphertext salah.");

        var key = Rfc2898DeriveBytes.Pbkdf2(password, salt, iterations, HashAlgorithmName.SHA256, 32);
        var cipher = combined[..^16];
        var tag = combined[^16..];
        var plainBytes = new byte[cipher.Length];
        try
        {
            using var aes = new AesGcm(key, 16);
            aes.Decrypt(nonce, cipher, tag, plainBytes);
        }
        catch (CryptographicException)
        {
            throw new InvalidDataException("Password backup salah atau file rusak.");
        }
        finally { CryptographicOperations.ZeroMemory(key); }

        JsonObject plain;
        try { plain = JsonNode.Parse(Encoding.UTF8.GetString(plainBytes)) as JsonObject ?? throw new InvalidDataException(); }
        catch { throw new InvalidDataException("Isi backup tidak dikenal."); }
        if (plain["format"]?.GetValue<string>() != InnerFormat ||
            plain["version"]?.GetValue<int>() != FormatVersion)
            throw new InvalidDataException("Isi backup versi tidak didukung.");

        var payload = new BackupPayload
        {
            BackendUrl = plain["backend_url"]?.GetValue<string>() ?? ""
        };
        if (plain["settings"] is JsonObject s)
        {
            payload.Settings.UnifiedInbox = s["unified_inbox"]?.GetValue<bool>() ?? false;
            payload.Settings.BlockRemoteImages = s["block_remote_images"]?.GetValue<bool>() ?? true;
        }
        if (plain["accounts"] is JsonArray arr)
        {
            foreach (var node in arr)
            {
                if (node is not JsonObject o) continue;
                var email = o["email"]?.GetValue<string>() ?? "";
                var token = o["refresh_token"]?.GetValue<string>() ?? "";
                if (string.IsNullOrWhiteSpace(email) || string.IsNullOrWhiteSpace(token)) continue;
                payload.Accounts.Add(new GmailAccount
                {
                    Id = o["id"]?.GetValue<string>() ?? StableId(email),
                    Email = email,
                    Name = o["name"]?.GetValue<string>() ?? "",
                    Picture = o["picture"]?.GetValue<string>() ?? "",
                    RefreshToken = token,
                    Scope = o["scope"]?.GetValue<string>() ?? "",
                    ConnectedAt = o["connected_at"]?.GetValue<string>() ?? "",
                    SortOrder = o["sort_order"]?.GetValue<int>() ?? payload.Accounts.Count,
                    Color = o["color"]?.GetValue<string>() ?? "#7FB3D5",
                    Signature = o["signature"]?.GetValue<string>() ?? ""
                });
            }
        }
        return payload;
    }

    /// <summary>
    /// Gabungkan akun backup ke data lokal. Default (replaceTokens=false):
    /// akun yang sudah ada mempertahankan token lokal; hanya akun baru
    /// yang ditambahkan. replaceTokens=true hanya bila pengguna memilih
    /// eksplisit "pakai token dari file".
    /// </summary>
    public static MergeResult Merge(AppData local, BackupPayload payload, bool replaceTokens)
    {
        var result = new MergeResult();
        foreach (var incoming in payload.Accounts.OrderBy(a => a.SortOrder))
        {
            var existing = local.Accounts.FirstOrDefault(a =>
                string.Equals(a.Email, incoming.Email, StringComparison.OrdinalIgnoreCase));
            if (existing == null)
            {
                incoming.SortOrder = local.Accounts.Count;
                local.Accounts.Add(incoming);
                result.Added++;
            }
            else if (replaceTokens)
            {
                existing.RefreshToken = incoming.RefreshToken;
                existing.Name = incoming.Name;
                existing.Picture = incoming.Picture;
                existing.Scope = incoming.Scope;
                existing.ConnectedAt = incoming.ConnectedAt;
                if (string.IsNullOrWhiteSpace(existing.Signature)) existing.Signature = incoming.Signature;
                result.Replaced++;
            }
            else
            {
                result.KeptLocal++;
            }
        }
        return result;
    }
}
