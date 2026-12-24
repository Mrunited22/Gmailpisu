namespace GmailpisuDesktop;

public sealed class ComposeForm : Form
{
    private readonly ComboBox _from = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 340 };
    private readonly TextBox _to = new() { Dock = DockStyle.Fill };
    private readonly TextBox _cc = new() { Dock = DockStyle.Fill };
    private readonly TextBox _bcc = new() { Dock = DockStyle.Fill };
    private readonly TextBox _subject = new() { Dock = DockStyle.Fill };
    private readonly TextBox _body = new()
    {
        Multiline = true,
        Dock = DockStyle.Fill,
        ScrollBars = ScrollBars.Vertical,
        Font = new Font("Segoe UI", 10.5f)
    };
    private readonly ListBox _attachments = new() { Height = 64, Dock = DockStyle.Fill };
    private readonly Label _status = Theme.MakeLabel("", color: Theme.Muted);

    /// <summary>Dipanggil MainForm: (data, simpanDraft) -> selesai.</summary>
    public Func<ComposeData, bool, Task>? OnSubmit { get; set; }
    public string? ThreadId { get; set; }
    public string? InReplyTo { get; set; }
    public string? References { get; set; }

    public ComposeForm(List<GmailAccount> accounts, string? preferredFrom,
        string to = "", string subject = "", string body = "", string cc = "")
    {
        Text = "Tulis email — Gmailpisu";
        Width = 820;
        Height = 640;
        StartPosition = FormStartPosition.CenterParent;
        BackColor = Color.FromArgb(252, 250, 255);
        Font = new Font("Segoe UI", 9.5f);
        MinimumSize = new Size(560, 460);

        foreach (var a in accounts) _from.Items.Add(a.Email);
        _from.SelectedItem = preferredFrom != null && _from.Items.Contains(preferredFrom)
            ? preferredFrom
            : (_from.Items.Count > 0 ? _from.Items[0] : null);
        _to.Text = to;
        _cc.Text = cc;
        _subject.Text = subject;
        _body.Text = body;

        var layout = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            ColumnCount = 2,
            Padding = new Padding(14),
            RowCount = 9
        };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 90));
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));

        void Row(int r, string label, Control control)
        {
            layout.Controls.Add(Theme.MakeLabel(label, bold: true), 0, r);
            layout.Controls.Add(control, 1, r);
        }
        Row(0, "Dari", _from);
        Row(1, "Kepada", _to);
        Row(2, "Cc", _cc);
        Row(3, "Bcc", _bcc);
        Row(4, "Subjek", _subject);
        layout.Controls.Add(_body, 0, 5);
        layout.SetColumnSpan(_body, 2);
        layout.Controls.Add(_attachments, 0, 6);
        layout.SetColumnSpan(_attachments, 2);

        var attachRow = new FlowLayoutPanel { AutoSize = true, Dock = DockStyle.Fill };
        var addAttach = Theme.MakeButton("📎 Lampirkan file");
        addAttach.Click += (_, _) =>
        {
            using var dlg = new OpenFileDialog { Multiselect = true, Title = "Pilih lampiran" };
            if (dlg.ShowDialog(this) == DialogResult.OK)
                foreach (var f in dlg.FileNames)
                    if (!_attachments.Items.Contains(f)) _attachments.Items.Add(f);
        };
        var removeAttach = Theme.MakeButton("Hapus lampiran");
        removeAttach.Click += (_, _) =>
        {
            if (_attachments.SelectedItem != null) _attachments.Items.Remove(_attachments.SelectedItem);
        };
        attachRow.Controls.Add(addAttach);
        attachRow.Controls.Add(removeAttach);
        layout.Controls.Add(attachRow, 0, 7);
        layout.SetColumnSpan(attachRow, 2);

        var buttons = new FlowLayoutPanel
        {
            FlowDirection = FlowDirection.RightToLeft,
            AutoSize = true,
            Dock = DockStyle.Fill
        };
        var send = Theme.MakeButton("Kirim", primary: true);
        var draft = Theme.MakeButton("Simpan draft");
        var cancel = Theme.MakeButton("Batal");
        send.Click += async (_, _) => await SubmitAsync(false, send, draft);
        draft.Click += async (_, _) => await SubmitAsync(true, send, draft);
        cancel.Click += (_, _) => Close();
        buttons.Controls.Add(send);
        buttons.Controls.Add(draft);
        buttons.Controls.Add(cancel);
        buttons.Controls.Add(_status);
        layout.Controls.Add(buttons, 0, 8);
        layout.SetColumnSpan(buttons, 2);

        Controls.Add(layout);
    }

    private async Task SubmitAsync(bool asDraft, Button send, Button draft)
    {
        if (OnSubmit == null) return;
        if (!asDraft && string.IsNullOrWhiteSpace(_to.Text))
        {
            MessageBox.Show(this, "Isi alamat tujuan dulu.", Text,
                MessageBoxButtons.OK, MessageBoxIcon.Warning);
            return;
        }
        var data = new ComposeData
        {
            FromEmail = _from.SelectedItem?.ToString() ?? "",
            To = _to.Text.Trim(),
            Cc = _cc.Text.Trim(),
            Bcc = _bcc.Text.Trim(),
            Subject = _subject.Text.Trim(),
            Body = _body.Text,
            ThreadId = ThreadId,
            InReplyTo = InReplyTo,
            References = References,
            AttachmentPaths = _attachments.Items.Cast<string>().ToList()
        };
        send.Enabled = draft.Enabled = false;
        _status.Text = asDraft ? "Menyimpan draft..." : "Mengirim...";
        try
        {
            await OnSubmit(data, asDraft);
            Close();
        }
        catch (Exception ex)
        {
            _status.Text = "";
            MessageBox.Show(this, "Gagal: " + ex.Message, Text,
                MessageBoxButtons.OK, MessageBoxIcon.Error);
            send.Enabled = draft.Enabled = true;
        }
    }
}
