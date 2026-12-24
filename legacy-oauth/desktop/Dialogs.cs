namespace GmailpisuDesktop;

public static class Theme
{
    public static readonly Color Peach = Color.FromArgb(255, 214, 186);
    public static readonly Color Lavender = Color.FromArgb(221, 214, 254);
    public static readonly Color SoftBlue = Color.FromArgb(186, 220, 255);
    public static readonly Color SidebarBg = Color.FromArgb(243, 240, 255);
    public static readonly Color Accent = Color.FromArgb(124, 93, 250);
    public static readonly Color TextDark = Color.FromArgb(45, 42, 66);
    public static readonly Color Muted = Color.FromArgb(120, 116, 140);

    public static Button MakeButton(string text, bool primary = false)
    {
        var b = new Button
        {
            Text = text,
            AutoSize = true,
            Padding = new Padding(10, 5, 10, 5),
            FlatStyle = FlatStyle.Flat,
            BackColor = primary ? Accent : Color.White,
            ForeColor = primary ? Color.White : TextDark,
            Font = new Font("Segoe UI", 9.5f, primary ? FontStyle.Bold : FontStyle.Regular),
            Cursor = Cursors.Hand
        };
        b.FlatAppearance.BorderColor = Color.FromArgb(210, 205, 235);
        b.FlatAppearance.BorderSize = 1;
        return b;
    }

    public static Label MakeLabel(string text, bool bold = false, float size = 9.5f, Color? color = null) =>
        new()
        {
            Text = text,
            AutoSize = true,
            Font = new Font("Segoe UI", size, bold ? FontStyle.Bold : FontStyle.Regular),
            ForeColor = color ?? TextDark
        };
}

public sealed class PasswordDialog : Form
{
    private readonly TextBox _password = new() { UseSystemPasswordChar = true, Width = 320 };
    private readonly TextBox _confirm = new() { UseSystemPasswordChar = true, Width = 320 };
    private readonly bool _requireConfirm;

    public string Password => _password.Text;

    public PasswordDialog(string title, string prompt, bool requireConfirm)
    {
        _requireConfirm = requireConfirm;
        Text = title;
        FormBorderStyle = FormBorderStyle.FixedDialog;
        StartPosition = FormStartPosition.CenterParent;
        MaximizeBox = false;
        MinimizeBox = false;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        BackColor = Color.FromArgb(252, 250, 255);
        Font = new Font("Segoe UI", 9.5f);

        var layout = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            ColumnCount = 1,
            Padding = new Padding(16),
            AutoSize = true
        };
        layout.Controls.Add(new Label { Text = prompt, AutoSize = true, MaximumSize = new Size(360, 0) });
        layout.Controls.Add(Theme.MakeLabel("Password backup", bold: true));
        layout.Controls.Add(_password);
        if (requireConfirm)
        {
            layout.Controls.Add(Theme.MakeLabel("Ulangi password", bold: true));
            layout.Controls.Add(_confirm);
        }
        var buttons = new FlowLayoutPanel { FlowDirection = FlowDirection.RightToLeft, AutoSize = true, Dock = DockStyle.Fill };
        var ok = Theme.MakeButton("OK", primary: true);
        var cancel = Theme.MakeButton("Batal");
        ok.Click += (_, _) =>
        {
            if (_requireConfirm && _password.Text.Length < BackupCrypto.MinPasswordLength)
            {
                MessageBox.Show(this, $"Password minimal {BackupCrypto.MinPasswordLength} karakter.",
                    Text, MessageBoxButtons.OK, MessageBoxIcon.Warning);
                return;
            }
            if (_requireConfirm && _password.Text != _confirm.Text)
            {
                MessageBox.Show(this, "Password tidak sama.", Text,
                    MessageBoxButtons.OK, MessageBoxIcon.Warning);
                return;
            }
            DialogResult = DialogResult.OK;
            Close();
        };
        cancel.Click += (_, _) => { DialogResult = DialogResult.Cancel; Close(); };
        buttons.Controls.Add(ok);
        buttons.Controls.Add(cancel);
        layout.Controls.Add(buttons);
        Controls.Add(layout);
        AcceptButton = ok;
        CancelButton = cancel;
    }
}

public sealed class SettingsDialog : Form
{
    private readonly TextBox _backendUrl = new() { Width = 420 };
    private readonly CheckBox _unified = new() { Text = "Inbox gabungan semua akun (default)", AutoSize = true };
    private readonly CheckBox _blockImages = new() { Text = "Blokir gambar jarak jauh di email HTML", AutoSize = true };
    private readonly TextBox _signature = new() { Multiline = true, Width = 420, Height = 70, ScrollBars = ScrollBars.Vertical };
    private readonly Label _healthResult = Theme.MakeLabel("", color: Theme.Muted);

    public string BackendUrl => _backendUrl.Text.Trim();
    public bool UnifiedInbox => _unified.Checked;
    public bool BlockRemoteImages => _blockImages.Checked;
    public string Signature => _signature.Text;

    public SettingsDialog(AppData data, GmailAccount? selectedAccount, BackendClient backend)
    {
        Text = "Pengaturan Gmailpisu";
        FormBorderStyle = FormBorderStyle.FixedDialog;
        StartPosition = FormStartPosition.CenterParent;
        MaximizeBox = false;
        MinimizeBox = false;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        BackColor = Color.FromArgb(252, 250, 255);
        Font = new Font("Segoe UI", 9.5f);

        _backendUrl.Text = data.BackendUrl;
        _unified.Checked = data.Settings.UnifiedInbox;
        _blockImages.Checked = data.Settings.BlockRemoteImages;
        _signature.Text = selectedAccount?.Signature ?? "";
        _signature.Enabled = selectedAccount != null;

        var layout = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            ColumnCount = 1,
            Padding = new Padding(16),
            AutoSize = true
        };
        layout.Controls.Add(Theme.MakeLabel("Backend URL (Cloudflare Worker)", bold: true));
        layout.Controls.Add(_backendUrl);
        var testRow = new FlowLayoutPanel { AutoSize = true };
        var test = Theme.MakeButton("Tes backend");
        test.Click += async (_, _) =>
        {
            test.Enabled = false;
            _healthResult.Text = "Menghubungi backend...";
            try
            {
                var probe = new BackendClient(() => _backendUrl.Text);
                var version = await probe.HealthAsync();
                _healthResult.Text = $"Backend OK, versi {version}.";
            }
            catch (Exception ex) { _healthResult.Text = "Gagal: " + ex.Message; }
            finally { test.Enabled = true; }
        };
        testRow.Controls.Add(test);
        testRow.Controls.Add(_healthResult);
        layout.Controls.Add(testRow);
        layout.Controls.Add(_unified);
        layout.Controls.Add(_blockImages);
        layout.Controls.Add(Theme.MakeLabel(
            selectedAccount == null ? "Tanda tangan (pilih akun dulu)" : $"Tanda tangan {selectedAccount.Email}",
            bold: true));
        layout.Controls.Add(_signature);

        var buttons = new FlowLayoutPanel { FlowDirection = FlowDirection.RightToLeft, AutoSize = true, Dock = DockStyle.Fill };
        var ok = Theme.MakeButton("Simpan", primary: true);
        var cancel = Theme.MakeButton("Batal");
        ok.Click += (_, _) => { DialogResult = DialogResult.OK; Close(); };
        cancel.Click += (_, _) => { DialogResult = DialogResult.Cancel; Close(); };
        buttons.Controls.Add(ok);
        buttons.Controls.Add(cancel);
        layout.Controls.Add(buttons);
        Controls.Add(layout);
        AcceptButton = ok;
        CancelButton = cancel;
    }
}
