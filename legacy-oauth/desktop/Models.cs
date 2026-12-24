namespace GmailpisuDesktop;

public sealed class GmailAccount
{
    public string Id { get; set; } = "";
    public string Email { get; set; } = "";
    public string Name { get; set; } = "";
    public string Picture { get; set; } = "";
    /// <summary>Refresh token Google. Jangan pernah ditampilkan di UI/log.</summary>
    public string RefreshToken { get; set; } = "";
    public string Scope { get; set; } = "";
    public string ConnectedAt { get; set; } = "";
    public int SortOrder { get; set; }
    public string Color { get; set; } = "#7FB3D5";
    public string Signature { get; set; } = "";

    public string DisplayName => string.IsNullOrWhiteSpace(Name) ? Email : $"{Name} <{Email}>";
}

public sealed class AppSettings
{
    public bool UnifiedInbox { get; set; }
    public bool BlockRemoteImages { get; set; } = true;
}

public sealed class AppData
{
    public string BackendUrl { get; set; } = "";
    public List<GmailAccount> Accounts { get; set; } = new();
    public AppSettings Settings { get; set; } = new();
}

public sealed class MessageSummary
{
    public string AccountEmail { get; set; } = "";
    public string Id { get; set; } = "";
    public string ThreadId { get; set; } = "";
    public string From { get; set; } = "";
    public string Subject { get; set; } = "";
    public string Snippet { get; set; } = "";
    public DateTimeOffset Date { get; set; }
    public bool Unread { get; set; }
    public bool Starred { get; set; }
    public bool HasAttachment { get; set; }
    public List<string> LabelIds { get; set; } = new();
}

public sealed class AttachmentInfo
{
    public string FileName { get; set; } = "";
    public string MimeType { get; set; } = "";
    public string AttachmentId { get; set; } = "";
    public long Size { get; set; }
    /// <summary>Data inline base64url bila Gmail menyertakannya langsung.</summary>
    public string? InlineData { get; set; }
}

public sealed class MessageDetail
{
    public string AccountEmail { get; set; } = "";
    public string Id { get; set; } = "";
    public string ThreadId { get; set; } = "";
    public string From { get; set; } = "";
    public string To { get; set; } = "";
    public string Cc { get; set; } = "";
    public string Subject { get; set; } = "";
    public string DateText { get; set; } = "";
    public string MessageIdHeader { get; set; } = "";
    public string References { get; set; } = "";
    public string? TextBody { get; set; }
    public string? HtmlBody { get; set; }
    public List<AttachmentInfo> Attachments { get; set; } = new();
    public List<string> LabelIds { get; set; } = new();
}

public sealed class ComposeData
{
    public string FromEmail { get; set; } = "";
    public string To { get; set; } = "";
    public string Cc { get; set; } = "";
    public string Bcc { get; set; } = "";
    public string Subject { get; set; } = "";
    public string Body { get; set; } = "";
    public string? ThreadId { get; set; }
    public string? InReplyTo { get; set; }
    public string? References { get; set; }
    public List<string> AttachmentPaths { get; set; } = new();
}
