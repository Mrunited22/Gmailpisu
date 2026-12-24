using System.Net;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json.Nodes;

namespace GmailpisuDesktop;

/// <summary>
/// Klien Gmail API resmi. Access token hanya di memori, di-refresh
/// lewat backend sebelum kedaluwarsa, dan sekali retry setelah 401.
/// </summary>
public sealed class GmailApi
{
    private const string Base = "https://gmail.googleapis.com/gmail/v1/users/me";
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromSeconds(60) };
    private readonly BackendClient _backend;
    private readonly Dictionary<string, (string Token, DateTimeOffset Expiry)> _cache = new();
    private readonly SemaphoreSlim _tokenLock = new(1, 1);

    public GmailApi(BackendClient backend) => _backend = backend;

    public void InvalidateToken(string email) => _cache.Remove(email.ToLowerInvariant());

    public async Task<string> GetAccessTokenAsync(GmailAccount account, bool force = false, CancellationToken ct = default)
    {
        var key = account.Email.ToLowerInvariant();
        if (!force && _cache.TryGetValue(key, out var hit) &&
            hit.Expiry > DateTimeOffset.UtcNow.AddMinutes(2))
            return hit.Token;
        await _tokenLock.WaitAsync(ct);
        try
        {
            if (!force && _cache.TryGetValue(key, out hit) &&
                hit.Expiry > DateTimeOffset.UtcNow.AddMinutes(2))
                return hit.Token;
            var (token, expiresIn) = await _backend.RefreshAsync(account.RefreshToken, ct);
            _cache[key] = (token, DateTimeOffset.UtcNow.AddSeconds(Math.Max(60, expiresIn)));
            return token;
        }
        finally { _tokenLock.Release(); }
    }

    private async Task<JsonObject?> SendAsync(GmailAccount account,
        Func<string, HttpRequestMessage> makeRequest, CancellationToken ct = default)
    {
        for (int attempt = 0; attempt < 2; attempt++)
        {
            var token = await GetAccessTokenAsync(account, force: attempt == 1, ct);
            using var req = makeRequest(token);
            using var resp = await Http.SendAsync(req, ct);
            var text = await resp.Content.ReadAsStringAsync(ct);
            if (resp.StatusCode == HttpStatusCode.Unauthorized && attempt == 0)
            {
                InvalidateToken(account.Email);
                continue;
            }
            JsonObject? node = null;
            try { node = JsonNode.Parse(text) as JsonObject; } catch { /* di bawah */ }
            if (!resp.IsSuccessStatusCode)
            {
                var msg = node?["error"]?["message"]?.GetValue<string>()
                    ?? $"Gmail API error HTTP {(int)resp.StatusCode}";
                throw new InvalidOperationException(msg);
            }
            return node;
        }
        throw new InvalidOperationException("Gmail API menolak token (401).");
    }

    private static HttpRequestMessage Req(HttpMethod method, string url, string token, JsonObject? body = null)
    {
        var req = new HttpRequestMessage(method, url);
        req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);
        if (body != null)
            req.Content = new StringContent(body.ToJsonString(), Encoding.UTF8, "application/json");
        return req;
    }

    public async Task<string> GetProfileEmailAsync(GmailAccount account, CancellationToken ct = default)
    {
        var node = await SendAsync(account, t => Req(HttpMethod.Get, Base + "/profile", t), ct);
        return node?["emailAddress"]?.GetValue<string>() ?? account.Email;
    }

    /// <summary>Cek kesehatan token: refresh + profil. Tidak menampilkan token.</summary>
    public async Task<(bool Ok, string Message)> CheckTokenAsync(GmailAccount account, CancellationToken ct = default)
    {
        try
        {
            InvalidateToken(account.Email);
            await GetAccessTokenAsync(account, force: true, ct);
            var email = await GetProfileEmailAsync(account, ct);
            return (true, $"OK ({email})");
        }
        catch (Exception ex)
        {
            return (false, ex.Message);
        }
    }

    public sealed class ListResult
    {
        public List<MessageSummary> Messages = new();
        public string? NextPageToken;
    }

    public async Task<ListResult> ListMessagesAsync(GmailAccount account, string? labelId,
        string? query, string? pageToken, int maxResults = 50, CancellationToken ct = default)
    {
        var url = $"{Base}/messages?maxResults={maxResults}";
        if (!string.IsNullOrWhiteSpace(labelId))
            url += "&labelIds=" + Uri.EscapeDataString(labelId);
        if (!string.IsNullOrWhiteSpace(query))
            url += "&q=" + Uri.EscapeDataString(query);
        if (!string.IsNullOrWhiteSpace(pageToken))
            url += "&pageToken=" + Uri.EscapeDataString(pageToken);

        var node = await SendAsync(account, t => Req(HttpMethod.Get, url, t), ct);
        var result = new ListResult { NextPageToken = node?["nextPageToken"]?.GetValue<string>() };
        var ids = new List<string>();
        if (node?["messages"] is JsonArray arr)
            foreach (var m in arr)
            {
                var id = m?["id"]?.GetValue<string>();
                if (!string.IsNullOrEmpty(id)) ids.Add(id);
            }

        // Ambil metadata paralel terbatas.
        var summaries = new MessageSummary?[ids.Count];
        using var gate = new SemaphoreSlim(8);
        var tasks = ids.Select(async (id, i) =>
        {
            await gate.WaitAsync(ct);
            try { summaries[i] = await GetSummaryAsync(account, id, ct); }
            catch { summaries[i] = null; }
            finally { gate.Release(); }
        });
        await Task.WhenAll(tasks);
        result.Messages = summaries.Where(s => s != null).Select(s => s!).ToList();
        return result;
    }

    private async Task<MessageSummary> GetSummaryAsync(GmailAccount account, string id, CancellationToken ct)
    {
        var url = $"{Base}/messages/{id}?format=metadata"
            + "&metadataHeaders=From&metadataHeaders=Subject&metadataHeaders=Date";
        var node = await SendAsync(account, t => Req(HttpMethod.Get, url, t), ct)
            ?? throw new InvalidOperationException("Pesan kosong.");
        var payload = node["payload"] as JsonObject;
        var headers = MimeUtil.HeadersOf(payload);
        var labels = LabelList(node);
        return new MessageSummary
        {
            AccountEmail = account.Email,
            Id = id,
            ThreadId = node["threadId"]?.GetValue<string>() ?? "",
            From = MimeUtil.DecodeHeader(headers.GetValueOrDefault("From")),
            Subject = MimeUtil.DecodeHeader(headers.GetValueOrDefault("Subject")),
            Snippet = System.Net.WebUtility.HtmlDecode(node["snippet"]?.GetValue<string>() ?? ""),
            Date = ParseDate(headers.GetValueOrDefault("Date"), node["internalDate"]?.GetValue<string>()),
            Unread = labels.Contains("UNREAD"),
            Starred = labels.Contains("STARRED"),
            HasAttachment = PayloadHasAttachment(payload),
            LabelIds = labels
        };
    }

    private static bool PayloadHasAttachment(JsonObject? payload)
    {
        if (payload == null) return false;
        var filename = payload["filename"]?.GetValue<string>();
        if (!string.IsNullOrEmpty(filename)) return true;
        if (payload["parts"] is JsonArray parts)
            return parts.Any(p => PayloadHasAttachment(p as JsonObject));
        return false;
    }

    private static List<string> LabelList(JsonObject node)
    {
        var list = new List<string>();
        if (node["labelIds"] is JsonArray arr)
            foreach (var l in arr)
            {
                var v = l?.GetValue<string>();
                if (v != null) list.Add(v);
            }
        return list;
    }

    private static DateTimeOffset ParseDate(string? header, string? internalDate)
    {
        if (!string.IsNullOrWhiteSpace(internalDate) &&
            long.TryParse(internalDate, out var ms))
            return DateTimeOffset.FromUnixTimeMilliseconds(ms).ToLocalTime();
        if (DateTimeOffset.TryParse(header, out var dto)) return dto.ToLocalTime();
        return DateTimeOffset.Now;
    }

    public async Task<MessageDetail> GetMessageAsync(GmailAccount account, string id, CancellationToken ct = default)
    {
        var node = await SendAsync(account,
            t => Req(HttpMethod.Get, $"{Base}/messages/{id}?format=full", t), ct)
            ?? throw new InvalidOperationException("Pesan kosong.");
        var payload = node["payload"] as JsonObject;
        var headers = MimeUtil.HeadersOf(payload);
        var detail = new MessageDetail
        {
            AccountEmail = account.Email,
            Id = id,
            ThreadId = node["threadId"]?.GetValue<string>() ?? "",
            From = MimeUtil.DecodeHeader(headers.GetValueOrDefault("From")),
            To = MimeUtil.DecodeHeader(headers.GetValueOrDefault("To")),
            Cc = MimeUtil.DecodeHeader(headers.GetValueOrDefault("Cc")),
            Subject = MimeUtil.DecodeHeader(headers.GetValueOrDefault("Subject")),
            DateText = headers.GetValueOrDefault("Date") ?? "",
            MessageIdHeader = headers.GetValueOrDefault("Message-ID") ?? "",
            References = headers.GetValueOrDefault("References") ?? "",
            LabelIds = LabelList(node)
        };
        MimeUtil.ExtractBody(payload, detail);
        return detail;
    }

    public async Task ModifyAsync(GmailAccount account, string id,
        string[] addLabels, string[] removeLabels, CancellationToken ct = default)
    {
        var body = new JsonObject
        {
            ["addLabelIds"] = new JsonArray(addLabels.Select(l => (JsonNode)JsonValue.Create(l)).ToArray()),
            ["removeLabelIds"] = new JsonArray(removeLabels.Select(l => (JsonNode)JsonValue.Create(l)).ToArray())
        };
        await SendAsync(account,
            t => Req(HttpMethod.Post, $"{Base}/messages/{id}/modify", t, body), ct);
    }

    public async Task TrashAsync(GmailAccount account, string id, CancellationToken ct = default) =>
        await SendAsync(account,
            t => Req(HttpMethod.Post, $"{Base}/messages/{id}/trash", t, new JsonObject()), ct);

    public async Task SendMessageAsync(GmailAccount account, ComposeData compose, CancellationToken ct = default)
    {
        var raw = MimeUtil.BuildRawMessage(compose, account.Name);
        var body = new JsonObject { ["raw"] = raw };
        if (!string.IsNullOrWhiteSpace(compose.ThreadId)) body["threadId"] = compose.ThreadId;
        await SendAsync(account, t => Req(HttpMethod.Post, Base + "/messages/send", t, body), ct);
    }

    public async Task SaveDraftAsync(GmailAccount account, ComposeData compose, CancellationToken ct = default)
    {
        var raw = MimeUtil.BuildRawMessage(compose, account.Name);
        var message = new JsonObject { ["raw"] = raw };
        if (!string.IsNullOrWhiteSpace(compose.ThreadId)) message["threadId"] = compose.ThreadId;
        var body = new JsonObject { ["message"] = message };
        await SendAsync(account, t => Req(HttpMethod.Post, Base + "/drafts", t, body), ct);
    }

    public async Task<byte[]> DownloadAttachmentAsync(GmailAccount account, string messageId,
        AttachmentInfo attachment, CancellationToken ct = default)
    {
        if (!string.IsNullOrEmpty(attachment.InlineData))
            return MimeUtil.Base64UrlDecode(attachment.InlineData);
        var node = await SendAsync(account, t => Req(HttpMethod.Get,
            $"{Base}/messages/{messageId}/attachments/{attachment.AttachmentId}", t), ct);
        var data = node?["data"]?.GetValue<string>()
            ?? throw new InvalidOperationException("Lampiran kosong.");
        return MimeUtil.Base64UrlDecode(data);
    }
}
