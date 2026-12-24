using System.Diagnostics;
using System.Drawing.Drawing2D;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.RegularExpressions;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace GmailpisuDesktop;

public sealed class MainForm : Form
{
    private AppData _data = new();
    private readonly BackendClient _backend;
    private readonly GmailApi _api;

    private readonly ComboBox _accountCombo = new() { DropDownStyle = ComboBoxStyle.DropDownList, Width = 300 };
    private readonly TextBox _searchBox = new() { Width = 260 };
    private readonly ListBox _labelList = new() { Dock = DockStyle.Fill, BorderStyle = BorderStyle.None, Font = new Font("Segoe UI", 10.5f) };
    private readonly Label _accountsInfo = Theme.MakeLabel("", color: Theme.Muted, size: 8.5f);
    private readonly ListView _messageList = new()
    {
        Dock = DockStyle.Fill,
        View = View.Details,
        FullRowSelect = true,
        MultiSelect = false,
        HideSelection = false,
        Font = new Font("Segoe UI", 9.5f)
    };
    private readonly Label _subjectLabel = Theme.MakeLabel("(pilih email)", bold: true, size: 13f);
    private readonly Label _metaLabel = Theme.MakeLabel("", color: Theme.Muted, size: 9f);
    private readonly WebView2 _webView = new() { Dock = DockStyle.Fill, Visible = false };
    private readonly RichTextBox _plainText = new()
    {
        Dock = DockStyle.Fill,
        ReadOnly = true,
        BorderStyle = BorderStyle.None,
        Font = new Font("Segoe UI", 10.5f),
        BackColor = Color.White
    };
    private readonly ListBox _attachmentList = new() { Height = 58, Dock = DockStyle.Fill };
    private readonly Label _status = Theme.MakeLabel("Siap.", color: Theme.Muted);
    private readonly Button _loadMoreButton = Theme.MakeButton("Muat lagi");

    private static readonly (string Name, string? LabelId)[] Labels =
    {
        ("📥 Inbox", "INBOX"),
        ("⭐ Berbintang", "STARRED"),
        ("📤 Terkirim", "SENT"),
        ("📝 Draft", "DRAFT"),
        ("🗑 Sampah", "TRASH"),
        ("🚫 Spam", "SPAM"),
        ("🗂 Semua email", null)
    };

    private string? _currentLabelId = "INBOX";
    private readonly Dictionary<string, string?> _nextTokens = new();
    private MessageDetail? _currentDetail;
    private bool _webReady;
    private bool _loading;

    public MainForm()
    {
        _backend = new BackendClient(() => _data.BackendUrl);
        _api = new GmailApi(_backend);

        Text = "Gmailpisu Desktop v0.1.0";
        Width = 1280;
        Height = 800;
        MinimumSize = new Size(900, 560);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Color.FromArgb(252, 250, 255);
        Font = new Font("Segoe UI", 9.5f);

        _data = LocalStore.LoadAppData(out var loadError);
        BuildUi();
        RefreshAccountCombo(selectUnified: _data.Settings.UnifiedInbox);
        Shown += async (_, _) =>
        {
            ClampSplitters();
            await InitWebViewAsync();
            if (loadError != null)
                MessageBox.Show(this, loadError + "\n\nData lama tidak ditimpa. Periksa folder data sebelum menyimpan perubahan.",
                    Text, MessageBoxButtons.OK, MessageBoxIcon.Warning);
            if (_data.Accounts.Count == 0)
                SetStatus("Belum ada akun. Atur Backend URL di Pengaturan, lalu klik + Akun — atau Import backup.");
            else
                await LoadMessagesAsync(append: false);
        };
    }

    // ---------- UI ----------

    private SplitContainer _outerSplit = null!;
    private SplitContainer _rightSplit = null!;

    private void BuildUi()
    {
        var root = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 1, RowCount = 4 };
        root.RowStyles.Add(new RowStyle(SizeType.Absolute, 58));
        root.RowStyles.Add(new RowStyle(SizeType.Absolute, 46));
        root.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.Absolute, 28));

        // Header pastel peach -> lavender -> biru
        var header = new Panel { Dock = DockStyle.Fill };
        header.Paint += (_, e) =>
        {
            using var brush = new LinearGradientBrush(header.ClientRectangle,
                Theme.Peach, Theme.SoftBlue, LinearGradientMode.Horizontal);
            var blend = new ColorBlend
            {
                Colors = new[] { Theme.Peach, Theme.Lavender, Theme.SoftBlue },
                Positions = new[] { 0f, 0.5f, 1f }
            };
            brush.InterpolationColors = blend;
            e.Graphics.FillRectangle(brush, header.ClientRectangle);
        };
        var headerFlow = new FlowLayoutPanel
        {
            Dock = DockStyle.Fill,
            Padding = new Padding(14, 12, 14, 8),
            BackColor = Color.Transparent,
            WrapContents = false
        };
        headerFlow.Controls.Add(new Label
        {
            Text = "✉ Gmailpisu",
            Font = new Font("Segoe UI", 16f, FontStyle.Bold),
            ForeColor = Theme.TextDark,
            AutoSize = true,
            BackColor = Color.Transparent
        });
        headerFlow.Controls.Add(_accountCombo);
        _searchBox.PlaceholderText = "Cari email (query Gmail)...";
        _searchBox.KeyDown += async (_, e) =>
        {
            if (e.KeyCode == Keys.Enter) { e.SuppressKeyPress = true; await LoadMessagesAsync(false); }
        };
        headerFlow.Controls.Add(_searchBox);
        var searchButton = Theme.MakeButton("Cari");
        searchButton.Click += async (_, _) => await LoadMessagesAsync(false);
        headerFlow.Controls.Add(searchButton);
        header.Controls.Add(headerFlow);
        root.Controls.Add(header, 0, 0);

        // Toolbar
        var toolbar = new FlowLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(10, 6, 10, 4), WrapContents = false };
        var compose = Theme.MakeButton("✏ Tulis", primary: true);
        compose.Click += (_, _) => OpenCompose();
        var addAccount = Theme.MakeButton("+ Akun");
        addAccount.Click += async (_, _) => await AddAccountAsync();
        var refresh = Theme.MakeButton("↻ Muat ulang");
        refresh.Click += async (_, _) => await LoadMessagesAsync(false);
        var export = Theme.MakeButton("Export backup");
        export.Click += (_, _) => ExportBackup();
        var import = Theme.MakeButton("Import backup");
        import.Click += async (_, _) => await ImportBackupAsync();
        var check = Theme.MakeButton("Cek token");
        check.Click += async (_, _) => await CheckTokensAsync();
        var settings = Theme.MakeButton("Pengaturan");
        settings.Click += (_, _) => OpenSettings();
        var deleteAccount = Theme.MakeButton("Hapus akun");
        deleteAccount.Click += async (_, _) => await DeleteAccountAsync();
        toolbar.Controls.AddRange(new Control[]
            { compose, addAccount, refresh, export, import, check, settings, deleteAccount });
        root.Controls.Add(toolbar, 0, 1);

        // Sidebar label
        foreach (var (name, _) in Labels) _labelList.Items.Add(name);
        _labelList.SelectedIndex = 0;
        _labelList.BackColor = Theme.SidebarBg;
        _labelList.SelectedIndexChanged += async (_, _) =>
        {
            if (_labelList.SelectedIndex < 0) return;
            _currentLabelId = Labels[_labelList.SelectedIndex].LabelId;
            await LoadMessagesAsync(false);
        };
        var sidebar = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 1, RowCount = 2, BackColor = Theme.SidebarBg };
        sidebar.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        sidebar.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        sidebar.Controls.Add(_labelList, 0, 0);
        _accountsInfo.Padding = new Padding(10, 6, 10, 10);
        _accountsInfo.MaximumSize = new Size(210, 0);
        sidebar.Controls.Add(_accountsInfo, 0, 1);

        // Daftar pesan
        _messageList.Columns.Add("★", 30);
        _messageList.Columns.Add("Dari", 200);
        _messageList.Columns.Add("Subjek", 460);
        _messageList.Columns.Add("Waktu", 120);
        _messageList.Columns.Add("📎", 34);
        _messageList.SelectedIndexChanged += async (_, _) =>
        {
            if (_messageList.SelectedItems.Count == 1 &&
                _messageList.SelectedItems[0].Tag is MessageSummary summary)
                await OpenMessageAsync(summary);
        };
        var listPanel = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 1, RowCount = 2 };
        listPanel.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        listPanel.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        listPanel.Controls.Add(_messageList, 0, 0);
        _loadMoreButton.Visible = false;
        _loadMoreButton.Click += async (_, _) => await LoadMessagesAsync(append: true);
        listPanel.Controls.Add(_loadMoreButton, 0, 1);

        // Panel baca
        var reading = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 1, RowCount = 5, Padding = new Padding(12, 8, 12, 8) };
        reading.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        reading.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        reading.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        reading.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        reading.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        _subjectLabel.MaximumSize = new Size(900, 0);
        reading.Controls.Add(_subjectLabel, 0, 0);
        _metaLabel.MaximumSize = new Size(900, 0);
        reading.Controls.Add(_metaLabel, 0, 1);

        var actions = new FlowLayoutPanel { AutoSize = true, Dock = DockStyle.Fill };
        var reply = Theme.MakeButton("↩ Balas");
        reply.Click += (_, _) => ReplyOrForward(forward: false);
        var forward = Theme.MakeButton("↪ Teruskan");
        forward.Click += (_, _) => ReplyOrForward(forward: true);
        var star = Theme.MakeButton("⭐ Bintang");
        star.Click += async (_, _) => await ToggleStarAsync();
        var archive = Theme.MakeButton("🗄 Arsip");
        archive.Click += async (_, _) => await ArchiveAsync();
        var trash = Theme.MakeButton("🗑 Sampah");
        trash.Click += async (_, _) => await TrashAsync();
        var unread = Theme.MakeButton("Tandai belum dibaca");
        unread.Click += async (_, _) => await MarkUnreadAsync();
        actions.Controls.AddRange(new Control[] { reply, forward, star, archive, trash, unread });
        reading.Controls.Add(actions, 0, 2);

        var bodyHost = new Panel { Dock = DockStyle.Fill, BackColor = Color.White };
        bodyHost.Controls.Add(_plainText);
        bodyHost.Controls.Add(_webView);
        reading.Controls.Add(bodyHost, 0, 3);

        var attachPanel = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2, RowCount = 1, AutoSize = true };
        attachPanel.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        attachPanel.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        attachPanel.Controls.Add(_attachmentList, 0, 0);
        var download = Theme.MakeButton("⬇ Unduh lampiran");
        download.Click += async (_, _) => await DownloadAttachmentAsync();
        attachPanel.Controls.Add(download, 1, 0);
        _attachmentList.DoubleClick += async (_, _) => await DownloadAttachmentAsync();
        reading.Controls.Add(attachPanel, 0, 4);

        _rightSplit = new SplitContainer
        {
            Dock = DockStyle.Fill,
            Orientation = Orientation.Vertical,
            Panel1MinSize = 0,
            Panel2MinSize = 0,
            SplitterWidth = 6
        };
        _rightSplit.Panel1.Controls.Add(listPanel);
        _rightSplit.Panel2.Controls.Add(reading);

        _outerSplit = new SplitContainer
        {
            Dock = DockStyle.Fill,
            Orientation = Orientation.Vertical,
            Panel1MinSize = 0,
            Panel2MinSize = 0,
            SplitterWidth = 6
        };
        _outerSplit.Panel1.Controls.Add(sidebar);
        _outerSplit.Panel2.Controls.Add(_rightSplit);
        root.Controls.Add(_outerSplit, 0, 2);

        var statusBar = new Panel { Dock = DockStyle.Fill, BackColor = Theme.SidebarBg, Padding = new Padding(12, 5, 12, 4) };
        statusBar.Controls.Add(_status);
        root.Controls.Add(statusBar, 0, 3);

        Controls.Add(root);
        Resize += (_, _) => ClampSplitters();
        _accountCombo.SelectedIndexChanged += async (_, _) =>
        {
            if (IsHandleCreated && Visible) await LoadMessagesAsync(false);
        };
    }

    private void ClampSplitters()
    {
        try
        {
            if (_outerSplit.Width > 400)
                _outerSplit.SplitterDistance = Math.Clamp(_outerSplit.SplitterDistance == 0 ? 220 : _outerSplit.SplitterDistance,
                    160, Math.Max(161, _outerSplit.Width - 500));
            if (_rightSplit.Width > 500)
                _rightSplit.SplitterDistance = Math.Clamp(_rightSplit.SplitterDistance == 0 ? 560 : _rightSplit.SplitterDistance,
                    320, Math.Max(321, _rightSplit.Width - 320));
        }
        catch { /* layout belum siap */ }
    }

    private void SetStatus(string text) => _status.Text = text;

    private async Task InitWebViewAsync()
    {
        try
        {
            var userData = Path.Combine(LocalStore.DataDir, "WebView2");
            Directory.CreateDirectory(userData);
            var env = await CoreWebView2Environment.CreateAsync(null, userData);
            await _webView.EnsureCoreWebView2Async(env);
            var core = _webView.CoreWebView2;
            core.Settings.IsScriptEnabled = false;
            core.Settings.AreDevToolsEnabled = false;
            core.Settings.IsStatusBarEnabled = false;
            core.Settings.AreDefaultContextMenusEnabled = false;
            core.NavigationStarting += (_, e) =>
            {
                if (!e.Uri.StartsWith("about:blank", StringComparison.OrdinalIgnoreCase) &&
                    !e.Uri.StartsWith("data:", StringComparison.OrdinalIgnoreCase))
                    e.Cancel = true;
            };
            core.NewWindowRequested += (_, e) => e.Handled = true;
            core.AddWebResourceRequestedFilter("*", CoreWebView2WebResourceContext.All);
            core.WebResourceRequested += (_, e) =>
            {
                if (_data.Settings.BlockRemoteImages &&
                    (e.Request.Uri.StartsWith("http://", StringComparison.OrdinalIgnoreCase) ||
                     e.Request.Uri.StartsWith("https://", StringComparison.OrdinalIgnoreCase)))
                {
                    e.Response = env.CreateWebResourceResponse(null, 403, "Blocked", "");
                }
            };
            _webReady = true;
        }
        catch
        {
            _webReady = false; // fallback teks biasa
        }
    }

    // ---------- Akun ----------

    private void RefreshAccountCombo(bool selectUnified = false, string? selectEmail = null)
    {
        _accountCombo.Items.Clear();
        if (_data.Accounts.Count > 1) _accountCombo.Items.Add("Semua akun");
        foreach (var a in _data.Accounts.OrderBy(a => a.SortOrder))
            _accountCombo.Items.Add(a.Email);
        if (selectEmail != null && _accountCombo.Items.Contains(selectEmail))
            _accountCombo.SelectedItem = selectEmail;
        else if (selectUnified && _accountCombo.Items.Contains("Semua akun"))
            _accountCombo.SelectedItem = "Semua akun";
        else if (_accountCombo.Items.Count > 0)
            _accountCombo.SelectedIndex = _data.Accounts.Count > 1 && !selectUnified ? 1 : 0;

        _accountsInfo.Text = _data.Accounts.Count == 0
            ? "Belum ada akun terhubung."
            : $"{_data.Accounts.Count} akun:\n" + string.Join("\n",
                _data.Accounts.OrderBy(a => a.SortOrder).Select(a => "• " + a.Email));
    }

    private List<GmailAccount> SelectedAccounts()
    {
        var selected = _accountCombo.SelectedItem?.ToString();
        if (selected == null || selected == "Semua akun")
            return _data.Accounts.OrderBy(a => a.SortOrder).ToList();
        var account = _data.Accounts.FirstOrDefault(a =>
            string.Equals(a.Email, selected, StringComparison.OrdinalIgnoreCase));
        return account == null ? new List<GmailAccount>() : new List<GmailAccount> { account };
    }

    private GmailAccount? AccountByEmail(string email) => _data.Accounts.FirstOrDefault(a =>
        string.Equals(a.Email, email, StringComparison.OrdinalIgnoreCase));

    private void Save() => LocalStore.SaveAppData(_data);

    private async Task AddAccountAsync()
    {
        if (!_backend.IsConfigured)
        {
            MessageBox.Show(this, "Isi Backend URL dulu di Pengaturan.", Text,
                MessageBoxButtons.OK, MessageBoxIcon.Information);
            OpenSettings();
            if (!_backend.IsConfigured) return;
        }

        // Loopback listener 127.0.0.1 port acak untuk callback claim_code.
        var probe = new TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        int port = ((IPEndPoint)probe.LocalEndpoint).Port;
        probe.Stop();

        var returnUri = $"http://127.0.0.1:{port}/oauth";
        var (secret, challenge) = BackendClient.NewClaimSecret();
        var startUrl = _backend.BuildOAuthStartUrl(returnUri, challenge);

        using var listener = new HttpListener();
        listener.Prefixes.Add($"http://127.0.0.1:{port}/");
        listener.Start();
        SetStatus("Membuka browser untuk menghubungkan akun Google...");
        try
        {
            Process.Start(new ProcessStartInfo(startUrl) { UseShellExecute = true });
            using var timeout = new CancellationTokenSource(TimeSpan.FromMinutes(5));
            var context = await listener.GetContextAsync().WaitAsync(timeout.Token);
            var query = context.Request.QueryString;
            var claimCode = query["claim_code"];
            var error = query["error"];
            var html = error == null
                ? "<html><body style='font-family:sans-serif'><h2>Akun terhubung ✓</h2><p>Kembali ke Gmailpisu Desktop.</p></body></html>"
                : "<html><body style='font-family:sans-serif'><h2>Gagal menghubungkan</h2><p>Kembali ke Gmailpisu Desktop dan coba lagi.</p></body></html>";
            var bytes = Encoding.UTF8.GetBytes(html);
            context.Response.ContentType = "text/html; charset=utf-8";
            context.Response.ContentLength64 = bytes.Length;
            await context.Response.OutputStream.WriteAsync(bytes);
            context.Response.Close();

            if (error != null) throw new InvalidOperationException("Google/backend menolak: " + error);
            if (string.IsNullOrWhiteSpace(claimCode))
                throw new InvalidOperationException("Callback tidak membawa claim_code.");

            SetStatus("Menukar claim code...");
            var claim = await _backend.ClaimAsync(claimCode, secret);
            var existing = AccountByEmail(claim.Email);
            if (existing != null)
            {
                // Hubungkan ulang secara eksplisit = token baru menggantikan lama.
                existing.RefreshToken = claim.RefreshToken;
                existing.Name = claim.Name;
                existing.Picture = claim.Picture;
                existing.Scope = claim.Scope;
                existing.ConnectedAt = claim.ConnectedAt;
            }
            else
            {
                _data.Accounts.Add(new GmailAccount
                {
                    Id = BackupCrypto.StableId(claim.Email),
                    Email = claim.Email,
                    Name = claim.Name,
                    Picture = claim.Picture,
                    RefreshToken = claim.RefreshToken,
                    Scope = claim.Scope,
                    ConnectedAt = claim.ConnectedAt,
                    SortOrder = _data.Accounts.Count,
                    Color = PickColor(_data.Accounts.Count)
                });
            }
            _api.InvalidateToken(claim.Email);
            Save();
            RefreshAccountCombo(selectEmail: claim.Email);
            SetStatus($"Akun {claim.Email} terhubung. Export backup supaya aman bila HP/laptop berganti.");
            await LoadMessagesAsync(false);
        }
        catch (OperationCanceledException)
        {
            SetStatus("Menunggu login Google habis waktu (5 menit). Coba lagi.");
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, "Gagal menambah akun:\n" + ex.Message, Text,
                MessageBoxButtons.OK, MessageBoxIcon.Error);
            SetStatus("Gagal menambah akun.");
        }
        finally
        {
            try { listener.Stop(); } catch { /* sudah berhenti */ }
        }
    }

    private static string PickColor(int index)
    {
        string[] colors = { "#7FB3D5", "#F5B7B1", "#A9DFBF", "#F9E79F", "#D2B4DE", "#F5CBA7" };
        return colors[index % colors.Length];
    }

    private async Task DeleteAccountAsync()
    {
        var selected = _accountCombo.SelectedItem?.ToString();
        var account = selected == null ? null : AccountByEmail(selected);
        if (account == null)
        {
            MessageBox.Show(this, "Pilih satu akun dulu (bukan Semua akun).", Text,
                MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }
        var answer = MessageBox.Show(this,
            $"Hapus akun {account.Email} dari Gmailpisu Desktop?\n\n" +
            "Yes = hapus + cabut izin Google (token dimatikan)\n" +
            "No = hapus dari aplikasi ini saja\n" +
            "Cancel = batal",
            Text, MessageBoxButtons.YesNoCancel, MessageBoxIcon.Warning);
        if (answer == DialogResult.Cancel) return;
        if (answer == DialogResult.Yes)
        {
            try { await _backend.RevokeAsync(account.RefreshToken); }
            catch (Exception ex)
            {
                MessageBox.Show(this, "Cabut izin gagal: " + ex.Message +
                    "\nAkun tetap dihapus dari aplikasi ini.", Text,
                    MessageBoxButtons.OK, MessageBoxIcon.Warning);
            }
        }
        _data.Accounts.Remove(account);
        for (int i = 0; i < _data.Accounts.Count; i++)
            _data.Accounts.OrderBy(a => a.SortOrder).ElementAt(i).SortOrder = i;
        _api.InvalidateToken(account.Email);
        Save();
        RefreshAccountCombo();
        await LoadMessagesAsync(false);
    }

    private async Task CheckTokensAsync()
    {
        if (_data.Accounts.Count == 0)
        {
            MessageBox.Show(this, "Belum ada akun.", Text, MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }
        SetStatus("Mengecek kesehatan token...");
        var lines = new List<string>();
        foreach (var account in _data.Accounts.OrderBy(a => a.SortOrder))
        {
            var (ok, message) = await _api.CheckTokenAsync(account);
            lines.Add($"{(ok ? "✓" : "✗")} {account.Email}: {message}");
        }
        SetStatus("Cek token selesai.");
        MessageBox.Show(this, string.Join("\n", lines), "Kesehatan token",
            MessageBoxButtons.OK, MessageBoxIcon.Information);
    }

    // ---------- Backup ----------

    private void ExportBackup()
    {
        if (_data.Accounts.Count == 0)
        {
            MessageBox.Show(this, "Belum ada akun untuk dibackup.", Text,
                MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }
        using var pw = new PasswordDialog("Export backup",
            "Backup berisi token izin emailmu. Buat password kuat dan simpan file + password di tempat berbeda.",
            requireConfirm: true);
        if (pw.ShowDialog(this) != DialogResult.OK) return;
        using var dlg = new SaveFileDialog
        {
            Title = "Simpan backup Gmailpisu",
            Filter = "Backup Gmailpisu (*.gmailpisu-backup.json)|*.gmailpisu-backup.json|Semua file (*.*)|*.*",
            FileName = $"gmailpisu-backup-{DateTime.Now:yyyyMMdd-HHmm}.gmailpisu-backup.json"
        };
        if (dlg.ShowDialog(this) != DialogResult.OK) return;
        try
        {
            File.WriteAllText(dlg.FileName, BackupCrypto.Export(_data, pw.Password), Encoding.UTF8);
            SetStatus($"Backup tersimpan: {dlg.FileName} ({_data.Accounts.Count} akun).");
            MessageBox.Show(this,
                $"Backup {_data.Accounts.Count} akun tersimpan.\n\nSimpan juga salinannya di luar laptop ini (Drive/flashdisk). " +
                "Di HP/desktop lain, import file ini + password backup, inbox langsung tampil tanpa konfirmasi perangkat lama.",
                Text, MessageBoxButtons.OK, MessageBoxIcon.Information);
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, "Export gagal: " + ex.Message, Text,
                MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }

    private async Task ImportBackupAsync()
    {
        using var dlg = new OpenFileDialog
        {
            Title = "Pilih file backup Gmailpisu",
            Filter = "Backup Gmailpisu (*.gmailpisu-backup.json)|*.gmailpisu-backup.json|Semua file (*.*)|*.*"
        };
        if (dlg.ShowDialog(this) != DialogResult.OK) return;
        using var pw = new PasswordDialog("Import backup",
            "Masukkan password backup. Akun yang sudah ada di aplikasi ini tidak akan ditimpa tokennya kecuali kamu memilihnya.",
            requireConfirm: false);
        if (pw.ShowDialog(this) != DialogResult.OK) return;

        try
        {
            var payload = BackupCrypto.Import(File.ReadAllText(dlg.FileName, Encoding.UTF8), pw.Password);
            if (payload.Accounts.Count == 0)
                throw new InvalidDataException("Backup tidak berisi akun.");

            var duplicates = payload.Accounts.Count(a => AccountByEmail(a.Email) != null);
            bool replaceTokens = false;
            if (duplicates > 0)
            {
                var answer = MessageBox.Show(this,
                    $"{duplicates} akun di file sudah ada di aplikasi ini.\n\n" +
                    "Yes = pakai token dari file untuk akun tersebut\n" +
                    "No = pertahankan token lokal yang sekarang (disarankan)\n" +
                    "Cancel = batal import",
                    Text, MessageBoxButtons.YesNoCancel, MessageBoxIcon.Question);
                if (answer == DialogResult.Cancel) return;
                replaceTokens = answer == DialogResult.Yes;
            }

            if (!string.IsNullOrWhiteSpace(payload.BackendUrl))
            {
                if (string.IsNullOrWhiteSpace(_data.BackendUrl))
                {
                    _data.BackendUrl = payload.BackendUrl;
                }
                else if (!string.Equals(BackendClient.Normalize(_data.BackendUrl),
                             BackendClient.Normalize(payload.BackendUrl), StringComparison.OrdinalIgnoreCase))
                {
                    var answer = MessageBox.Show(this,
                        "Backend URL di backup berbeda dengan yang sekarang.\n\n" +
                        "Yes = pakai backend dari backup\nNo = tetap backend sekarang",
                        Text, MessageBoxButtons.YesNo, MessageBoxIcon.Question);
                    if (answer == DialogResult.Yes) _data.BackendUrl = payload.BackendUrl;
                }
            }

            var result = BackupCrypto.Merge(_data, payload, replaceTokens);
            _data.Settings.UnifiedInbox = payload.Settings.UnifiedInbox;
            _data.Settings.BlockRemoteImages = payload.Settings.BlockRemoteImages;
            foreach (var a in payload.Accounts) _api.InvalidateToken(a.Email);
            Save();
            RefreshAccountCombo(selectUnified: _data.Settings.UnifiedInbox);
            SetStatus($"Import selesai: {result.Added} akun baru, {result.KeptLocal} dipertahankan lokal, {result.Replaced} token diganti dari file.");
            await LoadMessagesAsync(false);
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, "Import gagal: " + ex.Message, Text,
                MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }

    private void OpenSettings()
    {
        var selected = _accountCombo.SelectedItem?.ToString();
        var account = selected == null ? null : AccountByEmail(selected);
        using var dlg = new SettingsDialog(_data, account, _backend);
        if (dlg.ShowDialog(this) != DialogResult.OK) return;
        _data.BackendUrl = BackendClient.Normalize(dlg.BackendUrl);
        _data.Settings.UnifiedInbox = dlg.UnifiedInbox;
        _data.Settings.BlockRemoteImages = dlg.BlockRemoteImages;
        if (account != null) account.Signature = dlg.Signature;
        Save();
        SetStatus("Pengaturan tersimpan.");
    }

    // ---------- Daftar & baca pesan ----------

    private async Task LoadMessagesAsync(bool append)
    {
        if (_loading) return;
        var accounts = SelectedAccounts();
        if (accounts.Count == 0)
        {
            _messageList.Items.Clear();
            _loadMoreButton.Visible = false;
            return;
        }
        _loading = true;
        SetStatus(append ? "Memuat email berikutnya..." : "Memuat email...");
        try
        {
            var query = _searchBox.Text.Trim();
            // Pencarian Gmail berlaku semua email, kecuali Sampah/Spam.
            var labelId = !string.IsNullOrEmpty(query) && _currentLabelId is not ("TRASH" or "SPAM")
                ? null : _currentLabelId;

            var all = new List<MessageSummary>();
            foreach (var account in accounts)
            {
                var pageToken = append ? _nextTokens.GetValueOrDefault(account.Email) : null;
                if (append && pageToken == null && accounts.Count > 1) continue;
                var result = await _api.ListMessagesAsync(account, labelId,
                    string.IsNullOrEmpty(query) ? null : query, pageToken);
                _nextTokens[account.Email] = result.NextPageToken;
                all.AddRange(result.Messages);
            }
            all = all.OrderByDescending(m => m.Date).ToList();

            if (!append) _messageList.Items.Clear();
            foreach (var m in all)
            {
                var item = new ListViewItem(m.Starred ? "★" : "☆");
                var from = accounts.Count > 1 ? $"{m.From}  [{m.AccountEmail}]" : m.From;
                item.SubItems.Add(from);
                item.SubItems.Add(string.IsNullOrWhiteSpace(m.Subject)
                    ? "(tanpa subjek)  " + m.Snippet
                    : m.Subject + "  —  " + m.Snippet);
                item.SubItems.Add(FormatDate(m.Date));
                item.SubItems.Add(m.HasAttachment ? "📎" : "");
                item.Tag = m;
                if (m.Unread) item.Font = new Font("Segoe UI", 9.5f, FontStyle.Bold);
                _messageList.Items.Add(item);
            }
            _loadMoreButton.Visible = _nextTokens.Values.Any(t => t != null);
            SetStatus($"{_messageList.Items.Count} email ditampilkan" +
                (string.IsNullOrEmpty(query) ? "." : $" untuk pencarian \"{query}\"."));
        }
        catch (Exception ex)
        {
            SetStatus("Gagal memuat email: " + ex.Message);
            MessageBox.Show(this, "Gagal memuat email:\n" + ex.Message, Text,
                MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
        finally { _loading = false; }
    }

    private static string FormatDate(DateTimeOffset date) =>
        date.Date == DateTimeOffset.Now.Date
            ? date.ToString("HH:mm")
            : date.Year == DateTimeOffset.Now.Year
                ? date.ToString("dd MMM")
                : date.ToString("dd MMM yyyy");

    private async Task OpenMessageAsync(MessageSummary summary)
    {
        var account = AccountByEmail(summary.AccountEmail);
        if (account == null) return;
        SetStatus("Membuka email...");
        try
        {
            var detail = await _api.GetMessageAsync(account, summary.Id);
            _currentDetail = detail;
            _subjectLabel.Text = string.IsNullOrWhiteSpace(detail.Subject) ? "(tanpa subjek)" : detail.Subject;
            _metaLabel.Text =
                $"Dari: {detail.From}\nKepada: {detail.To}" +
                (string.IsNullOrWhiteSpace(detail.Cc) ? "" : $"\nCc: {detail.Cc}") +
                $"\n{detail.DateText}  •  akun {detail.AccountEmail}";
            _attachmentList.Items.Clear();
            foreach (var att in detail.Attachments)
                _attachmentList.Items.Add($"{att.FileName}  ({FormatSize(att.Size)})");
            RenderBody(detail);
            SetStatus("Siap.");

            if (summary.Unread)
            {
                summary.Unread = false;
                if (_messageList.SelectedItems.Count == 1)
                    _messageList.SelectedItems[0].Font = new Font("Segoe UI", 9.5f);
                await _api.ModifyAsync(account, summary.Id,
                    Array.Empty<string>(), new[] { "UNREAD" });
            }
        }
        catch (Exception ex)
        {
            SetStatus("Gagal membuka email: " + ex.Message);
        }
    }

    private static string FormatSize(long bytes) =>
        bytes <= 0 ? "?" :
        bytes < 1024 ? bytes + " B" :
        bytes < 1024 * 1024 ? (bytes / 1024.0).ToString("0.#") + " KB" :
        (bytes / 1024.0 / 1024.0).ToString("0.#") + " MB";

    private void RenderBody(MessageDetail detail)
    {
        if (!string.IsNullOrWhiteSpace(detail.HtmlBody) && _webReady)
        {
            var safe = MimeUtil.SanitizeHtml(detail.HtmlBody);
            var wrapped = "<html><head><meta charset='utf-8'>" +
                "<style>body{font-family:'Segoe UI',sans-serif;font-size:14px;color:#2d2a42;" +
                "margin:14px;line-height:1.5;word-wrap:break-word}img{max-width:100%}</style></head>" +
                "<body>" + safe + "</body></html>";
            _plainText.Visible = false;
            _webView.Visible = true;
            _webView.CoreWebView2.NavigateToString(wrapped);
        }
        else
        {
            _webView.Visible = false;
            _plainText.Visible = true;
            _plainText.Text = detail.TextBody
                ?? (detail.HtmlBody != null ? MimeUtil.HtmlToPlainText(detail.HtmlBody) : "(isi kosong)");
        }
    }

    // ---------- Aksi pesan ----------

    private (GmailAccount Account, MessageDetail Detail)? Current()
    {
        if (_currentDetail == null) return null;
        var account = AccountByEmail(_currentDetail.AccountEmail);
        return account == null ? null : (account, _currentDetail);
    }

    private async Task ToggleStarAsync()
    {
        if (Current() is not { } cur) return;
        var starred = cur.Detail.LabelIds.Contains("STARRED");
        try
        {
            await _api.ModifyAsync(cur.Account, cur.Detail.Id,
                starred ? Array.Empty<string>() : new[] { "STARRED" },
                starred ? new[] { "STARRED" } : Array.Empty<string>());
            if (starred) cur.Detail.LabelIds.Remove("STARRED");
            else cur.Detail.LabelIds.Add("STARRED");
            SetStatus(starred ? "Bintang dihapus." : "Diberi bintang.");
            await LoadMessagesAsync(false);
        }
        catch (Exception ex) { SetStatus("Gagal: " + ex.Message); }
    }

    private async Task ArchiveAsync()
    {
        if (Current() is not { } cur) return;
        try
        {
            await _api.ModifyAsync(cur.Account, cur.Detail.Id,
                Array.Empty<string>(), new[] { "INBOX" });
            SetStatus("Email diarsipkan.");
            await LoadMessagesAsync(false);
        }
        catch (Exception ex) { SetStatus("Gagal: " + ex.Message); }
    }

    private async Task TrashAsync()
    {
        if (Current() is not { } cur) return;
        try
        {
            await _api.TrashAsync(cur.Account, cur.Detail.Id);
            SetStatus("Email dipindah ke Sampah.");
            await LoadMessagesAsync(false);
        }
        catch (Exception ex) { SetStatus("Gagal: " + ex.Message); }
    }

    private async Task MarkUnreadAsync()
    {
        if (Current() is not { } cur) return;
        try
        {
            await _api.ModifyAsync(cur.Account, cur.Detail.Id,
                new[] { "UNREAD" }, Array.Empty<string>());
            SetStatus("Ditandai belum dibaca.");
            await LoadMessagesAsync(false);
        }
        catch (Exception ex) { SetStatus("Gagal: " + ex.Message); }
    }

    private async Task DownloadAttachmentAsync()
    {
        if (Current() is not { } cur) return;
        int index = _attachmentList.SelectedIndex;
        if (index < 0 || index >= cur.Detail.Attachments.Count)
        {
            MessageBox.Show(this, "Pilih lampiran dulu.", Text,
                MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }
        var att = cur.Detail.Attachments[index];
        using var dlg = new SaveFileDialog { Title = "Simpan lampiran", FileName = att.FileName };
        if (dlg.ShowDialog(this) != DialogResult.OK) return;
        try
        {
            SetStatus("Mengunduh lampiran...");
            var bytes = await _api.DownloadAttachmentAsync(cur.Account, cur.Detail.Id, att);
            await File.WriteAllBytesAsync(dlg.FileName, bytes);
            SetStatus("Lampiran tersimpan: " + dlg.FileName);
            if (MessageBox.Show(this, "Lampiran tersimpan. Buka sekarang?", Text,
                    MessageBoxButtons.YesNo, MessageBoxIcon.Question) == DialogResult.Yes)
                Process.Start(new ProcessStartInfo(dlg.FileName) { UseShellExecute = true });
        }
        catch (Exception ex)
        {
            MessageBox.Show(this, "Gagal mengunduh lampiran: " + ex.Message, Text,
                MessageBoxButtons.OK, MessageBoxIcon.Error);
        }
    }

    // ---------- Tulis / balas / teruskan ----------

    private void OpenCompose(string to = "", string subject = "", string body = "",
        string? fromEmail = null, string? threadId = null, string? inReplyTo = null, string? references = null)
    {
        if (_data.Accounts.Count == 0)
        {
            MessageBox.Show(this, "Hubungkan akun dulu.", Text,
                MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
        }
        var preferred = fromEmail
            ?? (_accountCombo.SelectedItem?.ToString() is { } s && s != "Semua akun" ? s : null)
            ?? _data.Accounts.OrderBy(a => a.SortOrder).First().Email;
        var account = AccountByEmail(preferred);
        if (string.IsNullOrWhiteSpace(body) && !string.IsNullOrWhiteSpace(account?.Signature))
            body = "\n\n--\n" + account.Signature;

        var form = new ComposeForm(_data.Accounts.OrderBy(a => a.SortOrder).ToList(),
            preferred, to, subject, body)
        {
            ThreadId = threadId,
            InReplyTo = inReplyTo,
            References = references
        };
        form.OnSubmit = async (data, asDraft) =>
        {
            var from = AccountByEmail(data.FromEmail)
                ?? throw new InvalidOperationException("Akun pengirim tidak ditemukan.");
            if (asDraft)
            {
                await _api.SaveDraftAsync(from, data);
                SetStatus("Draft tersimpan.");
            }
            else
            {
                await _api.SendMessageAsync(from, data);
                SetStatus("Email terkirim.");
            }
        };
        form.Show(this);
    }

    private void ReplyOrForward(bool forward)
    {
        if (Current() is not { } cur) return;
        var d = cur.Detail;
        var plain = d.TextBody ?? (d.HtmlBody != null ? MimeUtil.HtmlToPlainText(d.HtmlBody) : "");
        if (forward)
        {
            var body = $"\n\n---------- Pesan diteruskan ----------\nDari: {d.From}\nTanggal: {d.DateText}\nSubjek: {d.Subject}\nKepada: {d.To}\n\n{plain}";
            var subject = d.Subject.StartsWith("Fwd:", StringComparison.OrdinalIgnoreCase)
                ? d.Subject : "Fwd: " + d.Subject;
            OpenCompose(to: "", subject: subject, body: body, fromEmail: d.AccountEmail);
        }
        else
        {
            var quoted = string.Join("\n", plain.Split('\n').Select(l => "> " + l));
            var body = $"\n\nPada {d.DateText}, {d.From} menulis:\n{quoted}";
            var subject = d.Subject.StartsWith("Re:", StringComparison.OrdinalIgnoreCase)
                ? d.Subject : "Re: " + d.Subject;
            var references = string.IsNullOrWhiteSpace(d.References)
                ? d.MessageIdHeader
                : d.References + " " + d.MessageIdHeader;
            OpenCompose(to: ExtractEmail(d.From), subject: subject, body: body,
                fromEmail: d.AccountEmail, threadId: d.ThreadId,
                inReplyTo: string.IsNullOrWhiteSpace(d.MessageIdHeader) ? null : d.MessageIdHeader,
                references: string.IsNullOrWhiteSpace(references.Trim()) ? null : references.Trim());
        }
    }

    private static string ExtractEmail(string from)
    {
        var m = Regex.Match(from, @"[\w.+-]+@[\w-]+\.[\w.-]+");
        return m.Success ? m.Value : from;
    }
}
