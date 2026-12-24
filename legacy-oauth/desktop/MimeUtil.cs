using System.Net;
using System.Text;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace GmailpisuDesktop;

/// <summary>Utilitas MIME/base64url murni (bisa diuji tanpa GUI).</summary>
public static partial class MimeUtil
{
    public static string Base64UrlEncode(byte[] data) =>
        Convert.ToBase64String(data).TrimEnd('=').Replace('+', '-').Replace('/', '_');

    public static byte[] Base64UrlDecode(string text)
    {
        var s = text.Replace('-', '+').Replace('_', '/');
        switch (s.Length % 4)
        {
            case 2: s += "=="; break;
            case 3: s += "="; break;
        }
        return Convert.FromBase64String(s);
    }

    [GeneratedRegex(@"=\?([^?]+)\?([BbQq])\?([^?]*)\?=")]
    private static partial Regex EncodedWordRegex();

    /// <summary>Dekode header RFC2047 encoded-word (B/Q) sederhana.</summary>
    public static string DecodeHeader(string? value)
    {
        if (string.IsNullOrEmpty(value)) return "";
        return EncodedWordRegex().Replace(value, m =>
        {
            try
            {
                var charset = m.Groups[1].Value;
                var encoding = Encoding.GetEncoding(charset);
                byte[] bytes;
                if (m.Groups[2].Value.Equals("B", StringComparison.OrdinalIgnoreCase))
                    bytes = Convert.FromBase64String(m.Groups[3].Value);
                else
                {
                    var q = m.Groups[3].Value.Replace('_', ' ');
                    var list = new List<byte>();
                    for (int i = 0; i < q.Length; i++)
                    {
                        if (q[i] == '=' && i + 2 < q.Length &&
                            int.TryParse(q.AsSpan(i + 1, 2), System.Globalization.NumberStyles.HexNumber, null, out int b))
                        { list.Add((byte)b); i += 2; }
                        else list.Add((byte)q[i]);
                    }
                    bytes = list.ToArray();
                }
                return encoding.GetString(bytes);
            }
            catch { return m.Value; }
        }).Trim();
    }

    public static string EncodeHeader(string value)
    {
        if (value.All(c => c < 128)) return value;
        return "=?UTF-8?B?" + Convert.ToBase64String(Encoding.UTF8.GetBytes(value)) + "?=";
    }

    public static Dictionary<string, string> HeadersOf(JsonObject? payload)
    {
        var dict = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        if (payload?["headers"] is JsonArray arr)
            foreach (var h in arr)
                if (h is JsonObject o)
                {
                    var name = o["name"]?.GetValue<string>() ?? "";
                    if (!dict.ContainsKey(name))
                        dict[name] = o["value"]?.GetValue<string>() ?? "";
                }
        return dict;
    }

    /// <summary>Ekstrak body teks/HTML + lampiran dari payload Gmail API.</summary>
    public static void ExtractBody(JsonObject? payload, MessageDetail detail)
    {
        if (payload == null) return;
        var mime = payload["mimeType"]?.GetValue<string>() ?? "";
        var filename = payload["filename"]?.GetValue<string>() ?? "";
        var body = payload["body"] as JsonObject;
        var data = body?["data"]?.GetValue<string>();
        var attachmentId = body?["attachmentId"]?.GetValue<string>();

        if (!string.IsNullOrEmpty(filename) && (attachmentId != null || data != null))
        {
            detail.Attachments.Add(new AttachmentInfo
            {
                FileName = filename,
                MimeType = mime,
                AttachmentId = attachmentId ?? "",
                Size = body?["size"]?.GetValue<long>() ?? 0,
                InlineData = attachmentId == null ? data : null
            });
        }
        else if (mime.Equals("text/plain", StringComparison.OrdinalIgnoreCase) && data != null && detail.TextBody == null)
        {
            detail.TextBody = DecodeBodyText(data, payload);
        }
        else if (mime.Equals("text/html", StringComparison.OrdinalIgnoreCase) && data != null && detail.HtmlBody == null)
        {
            detail.HtmlBody = DecodeBodyText(data, payload);
        }

        if (payload["parts"] is JsonArray parts)
            foreach (var p in parts)
                ExtractBody(p as JsonObject, detail);
    }

    private static string DecodeBodyText(string base64Url, JsonObject payload)
    {
        var bytes = Base64UrlDecode(base64Url);
        var headers = HeadersOf(payload);
        var charset = "utf-8";
        if (headers.TryGetValue("Content-Type", out var ct))
        {
            var m = Regex.Match(ct, @"charset=""?([^"";\s]+)", RegexOptions.IgnoreCase);
            if (m.Success) charset = m.Groups[1].Value;
        }
        try { return Encoding.GetEncoding(charset).GetString(bytes); }
        catch { return Encoding.UTF8.GetString(bytes); }
    }

    /// <summary>Bangun raw MIME untuk messages.send / drafts.create.</summary>
    public static string BuildRawMessage(ComposeData c, string fromName)
    {
        var sb = new StringBuilder();
        var from = string.IsNullOrWhiteSpace(fromName)
            ? c.FromEmail
            : $"{EncodeHeader(fromName)} <{c.FromEmail}>";
        sb.Append("From: ").Append(from).Append("\r\n");
        sb.Append("To: ").Append(c.To).Append("\r\n");
        if (!string.IsNullOrWhiteSpace(c.Cc)) sb.Append("Cc: ").Append(c.Cc).Append("\r\n");
        if (!string.IsNullOrWhiteSpace(c.Bcc)) sb.Append("Bcc: ").Append(c.Bcc).Append("\r\n");
        sb.Append("Subject: ").Append(EncodeHeader(c.Subject)).Append("\r\n");
        if (!string.IsNullOrWhiteSpace(c.InReplyTo))
            sb.Append("In-Reply-To: ").Append(c.InReplyTo).Append("\r\n");
        if (!string.IsNullOrWhiteSpace(c.References))
            sb.Append("References: ").Append(c.References).Append("\r\n");
        sb.Append("MIME-Version: 1.0\r\n");

        var bodyText = c.Body.Replace("\r\n", "\n").Replace("\n", "\r\n");
        if (c.AttachmentPaths.Count == 0)
        {
            sb.Append("Content-Type: text/plain; charset=\"UTF-8\"\r\n");
            sb.Append("Content-Transfer-Encoding: base64\r\n\r\n");
            sb.Append(WrapBase64(Convert.ToBase64String(Encoding.UTF8.GetBytes(bodyText))));
        }
        else
        {
            var boundary = "gmailpisu-" + Guid.NewGuid().ToString("N");
            sb.Append($"Content-Type: multipart/mixed; boundary=\"{boundary}\"\r\n\r\n");
            sb.Append($"--{boundary}\r\n");
            sb.Append("Content-Type: text/plain; charset=\"UTF-8\"\r\n");
            sb.Append("Content-Transfer-Encoding: base64\r\n\r\n");
            sb.Append(WrapBase64(Convert.ToBase64String(Encoding.UTF8.GetBytes(bodyText))));
            foreach (var path in c.AttachmentPaths)
            {
                var name = Path.GetFileName(path);
                var bytes = File.ReadAllBytes(path);
                sb.Append($"\r\n--{boundary}\r\n");
                sb.Append($"Content-Type: application/octet-stream; name=\"{name}\"\r\n");
                sb.Append("Content-Transfer-Encoding: base64\r\n");
                sb.Append($"Content-Disposition: attachment; filename=\"{name}\"\r\n\r\n");
                sb.Append(WrapBase64(Convert.ToBase64String(bytes)));
            }
            sb.Append($"\r\n--{boundary}--\r\n");
        }
        return Base64UrlEncode(Encoding.UTF8.GetBytes(sb.ToString()));
    }

    private static string WrapBase64(string b64)
    {
        var sb = new StringBuilder();
        for (int i = 0; i < b64.Length; i += 76)
            sb.Append(b64.AsSpan(i, Math.Min(76, b64.Length - i))).Append("\r\n");
        return sb.ToString();
    }

    /// <summary>
    /// Bersihkan HTML email sebelum dirender: buang script/iframe/object/
    /// embed/form/meta/base/link, atribut on*, dan URL javascript:.
    /// Renderer juga mematikan JavaScript sepenuhnya (lapis kedua).
    /// </summary>
    public static string SanitizeHtml(string html)
    {
        var s = html;
        s = Regex.Replace(s, @"<\s*(script|iframe|object|embed|form|base|link|meta|title|noscript)[\s\S]*?(?:</\s*\1\s*>|/>)",
            "", RegexOptions.IgnoreCase);
        s = Regex.Replace(s, @"<\s*(script|iframe|object|embed|form|base|link|meta)[^>]*>", "",
            RegexOptions.IgnoreCase);
        s = Regex.Replace(s, @"\son\w+\s*=\s*(""[^""]*""|'[^']*'|[^\s>]+)", "",
            RegexOptions.IgnoreCase);
        s = Regex.Replace(s, @"(href|src|xlink:href)\s*=\s*(""|')\s*javascript:[\s\S]*?\2",
            "$1=\"#\"", RegexOptions.IgnoreCase);
        return s;
    }

    public static string HtmlToPlainText(string html)
    {
        var s = Regex.Replace(html, @"<\s*(script|style)[\s\S]*?</\s*\1\s*>", "",
            RegexOptions.IgnoreCase);
        s = Regex.Replace(s, @"<\s*br\s*/?>", "\n", RegexOptions.IgnoreCase);
        s = Regex.Replace(s, @"</\s*(p|div|tr|li|h[1-6])\s*>", "\n", RegexOptions.IgnoreCase);
        s = Regex.Replace(s, @"<[^>]+>", "");
        s = WebUtility.HtmlDecode(s);
        s = Regex.Replace(s, @"\n{3,}", "\n\n");
        return s.Trim();
    }
}
