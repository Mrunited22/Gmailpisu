using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace GmailpisuDesktop;

/// <summary>
/// Klien backend Cloudflare Worker Gmailpisu (kontrak di shared/SPEC.md).
/// Backend hanya menukar kode OAuth dan me-refresh access token;
/// tidak menyimpan email/token permanen. Token tidak pernah dilog.
/// </summary>
public sealed class BackendClient
{
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromSeconds(30) };
    private readonly Func<string> _baseUrl;

    public BackendClient(Func<string> baseUrl) => _baseUrl = baseUrl;

    public string BaseUrl => Normalize(_baseUrl());

    public static string Normalize(string? url)
    {
        var u = (url ?? "").Trim().TrimEnd('/');
        return u;
    }

    public bool IsConfigured => Uri.TryCreate(BaseUrl, UriKind.Absolute, out var uri)
        && (uri.Scheme == Uri.UriSchemeHttps ||
            (uri.Scheme == Uri.UriSchemeHttp && uri.IsLoopback));

    private void EnsureConfigured()
    {
        if (!IsConfigured)
            throw new InvalidOperationException(
                "Backend URL belum diatur. Buka Pengaturan dan isi alamat backend Gmailpisu (https://...workers.dev).");
    }

    public async Task<string> HealthAsync(CancellationToken ct = default)
    {
        EnsureConfigured();
        using var resp = await Http.GetAsync(BaseUrl + "/health", ct);
        var node = await ReadJsonAsync(resp, ct);
        if (node?["ok"]?.GetValue<bool>() != true)
            throw new InvalidOperationException("Backend menjawab, tapi bukan Gmailpisu Auth.");
        return node?["version"]?.GetValue<string>() ?? "?";
    }

    /// <summary>Buat claim secret acak + challenge SHA-256 base64url.</summary>
    public static (string Secret, string Challenge) NewClaimSecret()
    {
        var secret = MimeUtil.Base64UrlEncode(RandomNumberGenerator.GetBytes(32));
        var challenge = MimeUtil.Base64UrlEncode(
            SHA256.HashData(Encoding.UTF8.GetBytes(secret)));
        return (secret, challenge);
    }

    public string BuildOAuthStartUrl(string returnUri, string claimChallenge)
    {
        EnsureConfigured();
        return BaseUrl + "/oauth/start?platform=desktop"
            + "&return_uri=" + Uri.EscapeDataString(returnUri)
            + "&claim_challenge=" + Uri.EscapeDataString(claimChallenge);
    }

    public sealed class ClaimResult
    {
        public string Email = "";
        public string Name = "";
        public string Picture = "";
        public string RefreshToken = "";
        public string Scope = "";
        public string ConnectedAt = "";
    }

    public async Task<ClaimResult> ClaimAsync(string claimCode, string claimSecret, CancellationToken ct = default)
    {
        EnsureConfigured();
        var node = await PostJsonAsync("/oauth/claim",
            new JsonObject { ["claim_code"] = claimCode, ["claim_secret"] = claimSecret }, ct);
        var result = new ClaimResult
        {
            Email = node?["email"]?.GetValue<string>() ?? "",
            Name = node?["name"]?.GetValue<string>() ?? "",
            Picture = node?["picture"]?.GetValue<string>() ?? "",
            RefreshToken = node?["refresh_token"]?.GetValue<string>() ?? "",
            Scope = node?["scope"]?.GetValue<string>() ?? "",
            ConnectedAt = node?["connected_at"]?.GetValue<string>()
                ?? DateTime.UtcNow.ToString("yyyy-MM-ddTHH:mm:ssZ")
        };
        if (string.IsNullOrWhiteSpace(result.Email))
            throw new InvalidOperationException("Backend tidak mengembalikan email akun.");
        if (string.IsNullOrWhiteSpace(result.RefreshToken))
            throw new InvalidOperationException(
                "Google tidak mengembalikan refresh token. Hubungkan ulang akun dan setujui izin sampai selesai.");
        return result;
    }

    public async Task<(string AccessToken, int ExpiresIn)> RefreshAsync(
        string refreshToken, CancellationToken ct = default)
    {
        EnsureConfigured();
        var node = await PostJsonAsync("/oauth/refresh",
            new JsonObject { ["refresh_token"] = refreshToken }, ct);
        var token = node?["access_token"]?.GetValue<string>() ?? "";
        if (string.IsNullOrWhiteSpace(token))
            throw new InvalidOperationException("Backend tidak mengembalikan access token.");
        return (token, node?["expires_in"]?.GetValue<int>() ?? 3600);
    }

    public async Task RevokeAsync(string refreshToken, CancellationToken ct = default)
    {
        EnsureConfigured();
        await PostJsonAsync("/oauth/revoke",
            new JsonObject { ["refresh_token"] = refreshToken }, ct);
    }

    private async Task<JsonObject?> PostJsonAsync(string path, JsonObject body, CancellationToken ct)
    {
        using var content = new StringContent(body.ToJsonString(), Encoding.UTF8, "application/json");
        using var resp = await Http.PostAsync(BaseUrl + path, content, ct);
        return await ReadJsonAsync(resp, ct);
    }

    private static async Task<JsonObject?> ReadJsonAsync(HttpResponseMessage resp, CancellationToken ct)
    {
        var text = await resp.Content.ReadAsStringAsync(ct);
        JsonObject? node = null;
        try { node = JsonNode.Parse(text) as JsonObject; } catch { /* di bawah */ }
        if (!resp.IsSuccessStatusCode)
        {
            var code = node?["error"]?.GetValue<string>()
                ?? node?["code"]?.GetValue<string>()
                ?? ("HTTP " + (int)resp.StatusCode);
            var message = node?["message"]?.GetValue<string>() ?? "";
            throw new BackendException(code, message, (int)resp.StatusCode);
        }
        return node;
    }
}

public sealed class BackendException : Exception
{
    public string Code { get; }
    public int Status { get; }
    public BackendException(string code, string message, int status)
        : base(string.IsNullOrWhiteSpace(message) ? $"Backend error: {code}" : message)
    {
        Code = code;
        Status = status;
    }
}
