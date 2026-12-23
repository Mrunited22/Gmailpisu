package com.mrunited.gmailpisu

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.mrunited.gmailpisu.data.Account
import com.mrunited.gmailpisu.data.AppState
import com.mrunited.gmailpisu.data.Backend
import com.mrunited.gmailpisu.data.BackupPayload
import com.mrunited.gmailpisu.data.Crypto
import com.mrunited.gmailpisu.data.DraftData
import com.mrunited.gmailpisu.data.GmailApi
import com.mrunited.gmailpisu.data.Http
import com.mrunited.gmailpisu.data.MailLabel
import com.mrunited.gmailpisu.data.MailMessage
import com.mrunited.gmailpisu.data.OutgoingAttachment
import com.mrunited.gmailpisu.data.Store
import com.mrunited.gmailpisu.ui.AccentBlue
import com.mrunited.gmailpisu.ui.GmailpisuTheme
import com.mrunited.gmailpisu.ui.PastelBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val claimCode = mutableStateOf<String?>(null)
    private val claimError = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        setContent {
            GmailpisuTheme {
                GmailpisuApp(
                    claimCode = claimCode.value,
                    claimError = claimError.value,
                    onClaimConsumed = { claimCode.value = null; claimError.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme == "gmailpisu" && uri.host == "oauth") {
            claimCode.value = uri.getQueryParameter("claim_code")
            claimError.value = uri.getQueryParameter("error")
        }
    }
}

private enum class Screen { LIST, DETAIL, COMPOSE, SETTINGS }

private val basicLabels = listOf(
    MailLabel("INBOX", "Inbox"),
    MailLabel("STARRED", "Berbintang"),
    MailLabel("SENT", "Terkirim"),
    MailLabel("DRAFT", "Draft"),
    MailLabel("TRASH", "Sampah"),
    MailLabel("SPAM", "Spam"),
    MailLabel("ALL", "Semua Mail")
)
private val accountColors = listOf("#7FB6E8", "#F2A65A", "#9BC53D", "#C084FC", "#F472B6", "#2EC4B6")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GmailpisuApp(
    claimCode: String?,
    claimError: String?,
    onClaimConsumed: () -> Unit
) {
    val context = LocalContext.current
    val store = remember { Store(context) }
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(store.load()) }
    val backend = remember(state.backendUrl) { Backend(state.backendUrl) }
    val api = remember(backend) { GmailApi(backend) }

    var screen by remember { mutableStateOf(Screen.LIST) }
    var loading by remember { mutableStateOf(false) }
    var banner by remember { mutableStateOf<String?>(null) }
    var messages by remember { mutableStateOf<List<MailMessage>>(emptyList()) }
    var customLabels by remember { mutableStateOf<List<MailLabel>>(emptyList()) }
    var selectedLabel by remember { mutableStateOf("INBOX") }
    var searchInput by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<MailMessage?>(null) }
    var composeAccountId by remember { mutableStateOf("") }
    var composeDraft by remember { mutableStateOf(DraftData()) }
    var healthResults by remember { mutableStateOf<List<String>>(emptyList()) }

    var showExportDialog by remember { mutableStateOf(false) }
    var pendingExportText by remember { mutableStateOf<String?>(null) }
    var importFileText by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<BackupPayload?>(null) }
    var importReplaceTokens by remember { mutableStateOf(false) }
    var accountToDelete by remember { mutableStateOf<Account?>(null) }

    fun update(newState: AppState) {
        state = newState
        store.save(newState)
    }

    fun activeAccount(): Account? =
        state.accounts.firstOrNull { it.id == state.activeAccountId } ?: state.accounts.firstOrNull()

    fun showError(e: Throwable) {
        banner = e.message ?: "Terjadi kesalahan"
    }

    fun loadMessages() {
        val accounts = if (state.settings.unifiedInbox) state.accounts
        else listOfNotNull(activeAccount())
        if (accounts.isEmpty() || state.backendUrl.isBlank()) {
            messages = emptyList()
            return
        }
        loading = true
        val labelId = if (selectedLabel == "ALL") null else selectedLabel
        val query = searchQuery
        scope.launch {
            try {
                val errors = mutableListOf<String>()
                val result = withContext(Dispatchers.IO) {
                    accounts.flatMap { account ->
                        try {
                            api.listMessages(account, labelId, query)
                        } catch (e: Exception) {
                            errors += "${account.email}: ${e.message}"
                            emptyList()
                        }
                    }.sortedByDescending { it.internalDate }
                }
                messages = result
                if (errors.isNotEmpty()) banner = errors.joinToString("\n")
                activeAccount()?.let { account ->
                    customLabels = withContext(Dispatchers.IO) {
                        try { api.listLabels(account) } catch (e: Exception) { emptyList() }
                    }
                }
            } catch (e: Exception) {
                showError(e)
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(
        state.accounts.map { it.id },
        state.activeAccountId,
        state.settings.unifiedInbox,
        state.backendUrl,
        selectedLabel,
        searchQuery
    ) { loadMessages() }

    // OAuth claim from deep link
    LaunchedEffect(claimCode, claimError) {
        if (claimError != null) {
            banner = "Hubungkan akun gagal: $claimError"
            onClaimConsumed()
        } else if (claimCode != null) {
            val secret = state.pendingClaimSecret
            if (secret.isBlank()) {
                banner = "Sesi hubungkan akun tidak ditemukan. Coba tambah akun lagi."
                onClaimConsumed()
            } else {
                loading = true
                try {
                    val result = withContext(Dispatchers.IO) { backend.claim(claimCode, secret) }
                    val existing = state.accounts.firstOrNull {
                        it.email.equals(result.email, ignoreCase = true)
                    }
                    val account = if (existing != null) {
                        existing.copy(
                            name = result.name.ifBlank { existing.name },
                            picture = result.picture.ifBlank { existing.picture },
                            refreshToken = result.refreshToken,
                            scope = result.scope,
                            connectedAt = result.connectedAt
                        )
                    } else {
                        Account(
                            id = Account.stableId(result.email),
                            email = result.email,
                            name = result.name,
                            picture = result.picture,
                            refreshToken = result.refreshToken,
                            scope = result.scope,
                            connectedAt = result.connectedAt,
                            sortOrder = (state.accounts.maxOfOrNull { it.sortOrder } ?: -1) + 1,
                            color = accountColors[state.accounts.size % accountColors.size]
                        )
                    }
                    val accounts = if (existing != null) {
                        state.accounts.map { if (it.id == existing.id) account else it }
                    } else state.accounts + account
                    update(
                        state.copy(
                            accounts = accounts,
                            activeAccountId = account.id,
                            pendingClaimSecret = "",
                            pendingClaimAt = 0L
                        )
                    )
                    banner = "Akun ${result.email} terhubung."
                    screen = Screen.LIST
                } catch (e: Exception) {
                    showError(e)
                } finally {
                    loading = false
                    onClaimConsumed()
                }
            }
        }
    }

    fun startAddAccount() {
        if (state.backendUrl.isBlank()) {
            banner = "Isi URL backend dulu di Pengaturan."
            screen = Screen.SETTINGS
            return
        }
        val secret = Crypto.base64Url(Crypto.randomBytes(32))
        update(state.copy(pendingClaimSecret = secret, pendingClaimAt = System.currentTimeMillis()))
        val url = backend.oauthStartUrl(Crypto.sha256Base64Url(secret))
        try {
            CustomTabsIntent.Builder().setShowTitle(true).build()
                .launchUrl(context, Uri.parse(url))
        } catch (e: Exception) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e2: Exception) {
                banner = "Tidak ada browser untuk membuka halaman login Google."
            }
        }
    }

    fun accountById(id: String): Account? = state.accounts.firstOrNull { it.id == id }

    fun openMessage(message: MailMessage) {
        val account = accountById(message.accountId) ?: return
        loading = true
        scope.launch {
            try {
                val full = withContext(Dispatchers.IO) { api.getMessage(account, message.id, full = true) }
                selected = full
                screen = Screen.DETAIL
                if (full.unread) {
                    withContext(Dispatchers.IO) {
                        api.modify(account, full.id, emptyList(), listOf("UNREAD"))
                    }
                    val updated = full.copy(labelIds = full.labelIds - "UNREAD")
                    selected = updated
                    messages = messages.map {
                        if (it.id == full.id && it.accountId == full.accountId) {
                            it.copy(labelIds = it.labelIds - "UNREAD")
                        } else it
                    }
                }
            } catch (e: Exception) {
                showError(e)
            } finally { loading = false }
        }
    }

    fun modifyMessage(message: MailMessage, add: List<String>, remove: List<String>, after: () -> Unit = {}) {
        val account = accountById(message.accountId) ?: return
        loading = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { api.modify(account, message.id, add, remove) }
                val newLabels = (message.labelIds + add).distinct() - remove.toSet()
                val updated = message.copy(labelIds = newLabels)
                if (selected?.id == message.id) selected = updated
                messages = messages.map {
                    if (it.id == message.id && it.accountId == message.accountId) {
                        it.copy(labelIds = newLabels)
                    } else it
                }
                after()
            } catch (e: Exception) { showError(e) } finally { loading = false }
        }
    }

    fun trashMessage(message: MailMessage) {
        val account = accountById(message.accountId) ?: return
        loading = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { api.trash(account, message.id) }
                messages = messages.filterNot { it.id == message.id && it.accountId == message.accountId }
                banner = "Pesan dipindah ke Sampah."
                screen = Screen.LIST
            } catch (e: Exception) { showError(e) } finally { loading = false }
        }
    }

    fun downloadAttachment(message: MailMessage, attachmentId: String, filename: String, mime: String) {
        val account = accountById(message.accountId) ?: return
        loading = true
        scope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    api.downloadAttachment(account, message.id, attachmentId)
                }
                val dir = File(context.cacheDir, "attachments").apply { mkdirs() }
                val safeName = filename.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    .ifBlank { "lampiran" }
                val file = File(dir, safeName)
                withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                val uri = FileProvider.getUriForFile(
                    context, "${context.packageName}.fileprovider", file
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    context.startActivity(Intent.createChooser(intent, "Buka lampiran"))
                } catch (e: Exception) {
                    banner = "Lampiran tersimpan di cache aplikasi: $safeName"
                }
            } catch (e: Exception) { showError(e) } finally { loading = false }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val text = pendingExportText
        pendingExportText = null
        if (uri != null && text != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use {
                            it.write(text.toByteArray(Charsets.UTF_8))
                        } ?: throw IllegalStateException("Tidak bisa menulis file backup")
                    }
                    banner = "Backup terenkripsi tersimpan. Simpan passwordnya terpisah dari file."
                } catch (e: Exception) { showError(e) }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    importFileText = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: throw IllegalStateException("Tidak bisa membaca file backup")
                    }
                } catch (e: Exception) { showError(e) }
            }
        }
    }

    val attachmentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                try {
                    val added = withContext(Dispatchers.IO) {
                        uris.map { uri ->
                            var name = "lampiran"
                            context.contentResolver.query(
                                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
                            )?.use { cursor ->
                                if (cursor.moveToFirst()) {
                                    name = cursor.getString(0) ?: name
                                }
                            }
                            val mime = context.contentResolver.getType(uri)
                                ?: "application/octet-stream"
                            val bytes = context.contentResolver.openInputStream(uri)?.use {
                                it.readBytes()
                            } ?: throw IllegalStateException("Tidak bisa membaca lampiran $name")
                            require(bytes.size <= 20 * 1024 * 1024) {
                                "Lampiran $name lebih dari 20 MB"
                            }
                            OutgoingAttachment(name, mime, bytes)
                        }
                    }
                    composeDraft = composeDraft.copy(
                        attachments = composeDraft.attachments + added
                    )
                } catch (e: Exception) { showError(e) }
            }
        }
    }

    fun applyImport(payload: BackupPayload, replaceTokens: Boolean, useBackendFromFile: Boolean) {
        val merged = state.accounts.toMutableList()
        var added = 0
        var replaced = 0
        var kept = 0
        for (incoming in payload.accounts) {
            val idx = merged.indexOfFirst { it.email.equals(incoming.email, ignoreCase = true) }
            if (idx < 0) {
                merged += incoming.copy(
                    sortOrder = (merged.maxOfOrNull { it.sortOrder } ?: -1) + 1
                )
                added++
            } else if (replaceTokens) {
                val local = merged[idx]
                merged[idx] = local.copy(
                    name = incoming.name.ifBlank { local.name },
                    picture = incoming.picture.ifBlank { local.picture },
                    refreshToken = incoming.refreshToken,
                    scope = incoming.scope,
                    connectedAt = incoming.connectedAt
                )
                replaced++
            } else {
                kept++
            }
        }
        val newBackend = when {
            state.backendUrl.isBlank() -> Http.normalizeBackend(payload.backendUrl)
            useBackendFromFile && payload.backendUrl.isNotBlank() ->
                Http.normalizeBackend(payload.backendUrl)
            else -> state.backendUrl
        }
        update(
            state.copy(
                backendUrl = newBackend,
                accounts = merged.sortedBy { it.sortOrder },
                settings = payload.settings,
                activeAccountId = state.activeAccountId.ifBlank {
                    merged.firstOrNull()?.id ?: ""
                }
            )
        )
        banner = "Import selesai: $added akun baru, $kept akun lokal dipertahankan" +
            if (replaced > 0) ", $replaced token diganti dari file." else "."
        screen = Screen.LIST
    }

    fun checkHealth() {
        if (state.accounts.isEmpty()) {
            banner = "Belum ada akun."
            return
        }
        loading = true
        scope.launch {
            healthResults = withContext(Dispatchers.IO) {
                state.accounts.map { account ->
                    try {
                        api.checkToken(account)
                        "✓ ${account.email} — token sehat"
                    } catch (e: Exception) {
                        "✗ ${account.email} — ${e.message}"
                    }
                }
            }
            loading = false
        }
    }

    BackHandler(enabled = screen != Screen.LIST) { screen = Screen.LIST }

    PastelBackground {
        Scaffold(
            containerColor = Color.Transparent,
            floatingActionButton = {
                if (screen == Screen.LIST && state.accounts.isNotEmpty()) {
                    ExtendedFloatingActionButton(
                        onClick = {
                            composeAccountId = activeAccount()?.id ?: ""
                            composeDraft = DraftData()
                            screen = Screen.COMPOSE
                        }
                    ) { Text("✎ Tulis") }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Gmailpisu", fontSize = 26.sp,
                            fontWeight = FontWeight.Bold, color = Color(0xFF263238)
                        )
                        Text(
                            "Multi-akun • backup langsung masuk",
                            fontSize = 13.sp, color = Color(0xFF546E7A)
                        )
                    }
                    if (screen != Screen.SETTINGS) {
                        OutlinedButton(onClick = { screen = Screen.SETTINGS }) {
                            Text("Pengaturan")
                        }
                    } else {
                        OutlinedButton(onClick = { screen = Screen.LIST }) { Text("Kembali") }
                    }
                }
                if (loading) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                banner?.let { text ->
                    Spacer(Modifier.height(8.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3E0)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().clickable { banner = null }
                    ) {
                        Text(text, modifier = Modifier.padding(12.dp), fontSize = 14.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))

                when (screen) {
                    Screen.LIST -> ListScreen(
                        state = state,
                        messages = messages,
                        customLabels = customLabels,
                        selectedLabel = selectedLabel,
                        searchInput = searchInput,
                        onSearchInput = { searchInput = it },
                        onSearch = { searchQuery = searchInput },
                        onClearSearch = { searchInput = ""; searchQuery = "" },
                        onLabel = { selectedLabel = it },
                        onAccount = { account ->
                            update(
                                state.copy(
                                    activeAccountId = account.id,
                                    settings = state.settings.copy(unifiedInbox = false)
                                )
                            )
                        },
                        onUnified = {
                            update(
                                state.copy(
                                    settings = state.settings.copy(
                                        unifiedInbox = !state.settings.unifiedInbox
                                    )
                                )
                            )
                        },
                        onRefresh = { loadMessages() },
                        onOpen = { openMessage(it) },
                        onStar = { message ->
                            if (message.starred) {
                                modifyMessage(message, emptyList(), listOf("STARRED"))
                            } else {
                                modifyMessage(message, listOf("STARRED"), emptyList())
                            }
                        },
                        onAddAccount = { startAddAccount() },
                        onImport = { importLauncher.launch(arrayOf("*/*")) },
                        onSettings = { screen = Screen.SETTINGS }
                    )
                    Screen.DETAIL -> selected?.let { message ->
                        DetailScreen(
                            message = message,
                            blockRemoteImages = state.settings.blockRemoteImages,
                            onBack = { screen = Screen.LIST },
                            onStar = {
                                if (message.starred) {
                                    modifyMessage(message, emptyList(), listOf("STARRED"))
                                } else {
                                    modifyMessage(message, listOf("STARRED"), emptyList())
                                }
                            },
                            onArchive = {
                                modifyMessage(message, emptyList(), listOf("INBOX")) {
                                    messages = messages.filterNot {
                                        it.id == message.id && it.accountId == message.accountId
                                    }
                                    banner = "Pesan diarsipkan."
                                    screen = Screen.LIST
                                }
                            },
                            onTrash = { trashMessage(message) },
                            onMarkUnread = {
                                modifyMessage(message, listOf("UNREAD"), emptyList()) {
                                    banner = "Ditandai belum dibaca."
                                    screen = Screen.LIST
                                }
                            },
                            onReply = {
                                composeAccountId = message.accountId
                                composeDraft = DraftData(
                                    to = extractEmail(message.from),
                                    subject = replySubject(message.subject),
                                    body = "\n\n--- Pesan sebelumnya ---\n${message.textBody.ifBlank { message.snippet }}",
                                    threadId = message.threadId,
                                    inReplyTo = message.messageIdHeader,
                                    references = message.references
                                )
                                screen = Screen.COMPOSE
                            },
                            onForward = {
                                composeAccountId = message.accountId
                                composeDraft = DraftData(
                                    subject = forwardSubject(message.subject),
                                    body = "--- Diteruskan ---\nDari: ${message.from}\nSubjek: ${message.subject}\n\n${message.textBody.ifBlank { message.snippet }}"
                                )
                                screen = Screen.COMPOSE
                            },
                            onDownload = { att ->
                                downloadAttachment(message, att.attachmentId, att.filename, att.mimeType)
                            }
                        )
                    } ?: Text("Pesan tidak ditemukan.")
                    Screen.COMPOSE -> ComposeScreen(
                        accounts = state.accounts,
                        accountId = composeAccountId,
                        draft = composeDraft,
                        onAccount = { composeAccountId = it },
                        onDraft = { composeDraft = it },
                        onAttach = { attachmentLauncher.launch(arrayOf("*/*")) },
                        onBack = { screen = Screen.LIST },
                        onSend = {
                            val account = accountById(composeAccountId)
                            if (account == null) {
                                banner = "Pilih akun pengirim dulu."
                            } else if (composeDraft.to.isBlank()) {
                                banner = "Isi alamat tujuan dulu."
                            } else {
                                loading = true
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) { api.send(account, composeDraft) }
                                        banner = "Email terkirim dari ${account.email}."
                                        screen = Screen.LIST
                                        loadMessages()
                                    } catch (e: Exception) { showError(e) } finally { loading = false }
                                }
                            }
                        },
                        onSaveDraft = {
                            val account = accountById(composeAccountId)
                            if (account == null) {
                                banner = "Pilih akun dulu."
                            } else {
                                loading = true
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            api.createDraft(account, composeDraft)
                                        }
                                        banner = "Draft tersimpan di ${account.email}."
                                        screen = Screen.LIST
                                    } catch (e: Exception) { showError(e) } finally { loading = false }
                                }
                            }
                        }
                    )
                    Screen.SETTINGS -> SettingsScreen(
                        state = state,
                        healthResults = healthResults,
                        onSaveBackend = { url ->
                            val normalized = Http.normalizeBackend(url)
                            update(state.copy(backendUrl = normalized))
                            loading = true
                            scope.launch {
                                try {
                                    val health = withContext(Dispatchers.IO) {
                                        Backend(normalized).health()
                                    }
                                    banner = if (health.optBoolean("ok")) {
                                        "Backend terhubung: ${health.optString("service")} ${health.optString("version")}"
                                    } else "Backend menjawab, tapi status tidak ok."
                                } catch (e: Exception) { showError(e) } finally { loading = false }
                            }
                        },
                        onAddAccount = { startAddAccount() },
                        onToggleUnified = { value ->
                            update(state.copy(settings = state.settings.copy(unifiedInbox = value)))
                        },
                        onToggleBlockImages = { value ->
                            update(
                                state.copy(
                                    settings = state.settings.copy(blockRemoteImages = value)
                                )
                            )
                        },
                        onExport = {
                            if (state.accounts.isEmpty()) banner = "Belum ada akun untuk dibackup."
                            else showExportDialog = true
                        },
                        onImport = { importLauncher.launch(arrayOf("*/*")) },
                        onCheckHealth = { checkHealth() },
                        onDeleteAccount = { accountToDelete = it },
                        onRevokeAccount = { account ->
                            loading = true
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { backend.revoke(account.refreshToken) }
                                    api.invalidate(account.id)
                                    update(
                                        state.copy(
                                            accounts = state.accounts.filterNot { it.id == account.id },
                                            activeAccountId = state.accounts
                                                .firstOrNull { it.id != account.id }?.id ?: ""
                                        )
                                    )
                                    banner = "Izin ${account.email} diputus dan akun dihapus dari aplikasi."
                                } catch (e: Exception) { showError(e) } finally { loading = false }
                            }
                        }
                    )
                }
            }
        }
    }

    if (showExportDialog) {
        PasswordDialog(
            title = "Export Backup",
            message = "Buat password backup minimal 8 karakter. File ini berisi token izin email, jaga seperti kunci rumah.",
            confirmText = "Buat Backup",
            requireConfirm = true,
            onDismiss = { showExportDialog = false },
            onConfirm = { password ->
                showExportDialog = false
                loading = true
                scope.launch {
                    try {
                        pendingExportText = withContext(Dispatchers.IO) {
                            Crypto.exportBackup(state, password)
                        }
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
                        exportLauncher.launch("gmailpisu-$stamp.gmailpisu-backup.json")
                    } catch (e: Exception) { showError(e) } finally { loading = false }
                }
            }
        )
    }

    importFileText?.let { text ->
        PasswordDialog(
            title = "Import Backup",
            message = "Masukkan password backup. Akun yang sudah ada di HP ini tidak akan ditimpa tokennya kecuali kamu centang pilihan ganti token.",
            confirmText = "Import",
            requireConfirm = false,
            extra = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = importReplaceTokens,
                        onCheckedChange = { importReplaceTokens = it }
                    )
                    Text("Ganti token akun yang sama dari file", fontSize = 14.sp)
                }
            },
            onDismiss = { importFileText = null },
            onConfirm = { password ->
                importFileText = null
                loading = true
                scope.launch {
                    try {
                        val payload = withContext(Dispatchers.IO) {
                            Crypto.importBackup(text, password)
                        }
                        val backendDiffers = state.backendUrl.isNotBlank() &&
                            payload.backendUrl.isNotBlank() &&
                            Http.normalizeBackend(payload.backendUrl) != state.backendUrl
                        if (backendDiffers) {
                            pendingImport = payload
                        } else {
                            applyImport(payload, importReplaceTokens, false)
                        }
                    } catch (e: Exception) { showError(e) } finally { loading = false }
                }
            }
        )
    }

    pendingImport?.let { payload ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Backend Berbeda") },
            text = {
                Text(
                    "Backup memakai backend:\n${payload.backendUrl}\n\n" +
                        "Aplikasi ini memakai:\n${state.backendUrl}\n\nPakai yang mana?"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    applyImport(payload, importReplaceTokens, true)
                }) { Text("Pakai dari Backup") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingImport = null
                    applyImport(payload, importReplaceTokens, false)
                }) { Text("Tetap yang Ini") }
            }
        )
    }

    accountToDelete?.let { account ->
        AlertDialog(
            onDismissRequest = { accountToDelete = null },
            title = { Text("Hapus Akun Lokal?") },
            text = {
                Text(
                    "${account.email} akan dihapus dari Gmailpisu di HP ini. " +
                        "Izin Google tidak diputus, jadi backup lama masih bisa dipakai."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    accountToDelete = null
                    api.invalidate(account.id)
                    update(
                        state.copy(
                            accounts = state.accounts.filterNot { it.id == account.id },
                            activeAccountId = state.accounts
                                .firstOrNull { it.id != account.id }?.id ?: ""
                        )
                    )
                    banner = "Akun ${account.email} dihapus dari aplikasi."
                }) { Text("Hapus") }
            },
            dismissButton = {
                TextButton(onClick = { accountToDelete = null }) { Text("Batal") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListScreen(
    state: AppState,
    messages: List<MailMessage>,
    customLabels: List<MailLabel>,
    selectedLabel: String,
    searchInput: String,
    onSearchInput: (String) -> Unit,
    onSearch: () -> Unit,
    onClearSearch: () -> Unit,
    onLabel: (String) -> Unit,
    onAccount: (Account) -> Unit,
    onUnified: () -> Unit,
    onRefresh: () -> Unit,
    onOpen: (MailMessage) -> Unit,
    onStar: (MailMessage) -> Unit,
    onAddAccount: () -> Unit,
    onImport: () -> Unit,
    onSettings: () -> Unit
) {
    if (state.accounts.isEmpty()) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.92f)),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Selamat datang di Gmailpisu", fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (state.backendUrl.isBlank()) {
                        "Langkah pertama: isi URL backend di Pengaturan, lalu hubungkan akun Gmail. " +
                            "Atau import backup supaya akun langsung masuk hanya dengan password backup."
                    } else {
                        "Hubungkan akun Gmail pertamamu, atau import backup supaya akun langsung masuk."
                    }
                )
                Button(onClick = onAddAccount, modifier = Modifier.fillMaxWidth()) {
                    Text("＋ Hubungkan Akun Gmail")
                }
                OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                    Text("Import Backup")
                }
                OutlinedButton(onClick = onSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Pengaturan Backend")
                }
            }
        }
        return
    }

    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = state.settings.unifiedInbox,
            onClick = onUnified,
            label = { Text("Gabungan (${state.accounts.size})") }
        )
        state.accounts.forEach { account ->
            FilterChip(
                selected = !state.settings.unifiedInbox &&
                    (state.activeAccountId == account.id ||
                        (state.activeAccountId.isBlank() && account == state.accounts.first())),
                onClick = { onAccount(account) },
                label = { Text(account.email) }
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        (basicLabels + customLabels).forEach { label ->
            FilterChip(
                selected = selectedLabel == label.id,
                onClick = { onLabel(label.id) },
                label = { Text(label.name) }
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = searchInput,
            onValueChange = onSearchInput,
            label = { Text("Cari email") },
            placeholder = { Text("from:..., subject:..., has:attachment") },
            singleLine = true,
            modifier = Modifier.weight(1f)
        )
        Button(onClick = onSearch) { Text("Cari") }
        OutlinedButton(onClick = onRefresh) { Text("↻") }
    }
    if (searchInput.isNotBlank()) {
        TextButton(onClick = onClearSearch) { Text("Bersihkan pencarian") }
    }
    Spacer(Modifier.height(6.dp))

    if (messages.isEmpty()) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.88f)),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                "Tidak ada pesan di sini, atau masih memuat. Tarik tombol ↻ untuk memuat ulang.",
                modifier = Modifier.padding(18.dp)
            )
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(messages, key = { it.accountId + ":" + it.id }) { message ->
                MessageRow(
                    message = message,
                    showAccount = state.settings.unifiedInbox,
                    onOpen = { onOpen(message) },
                    onStar = { onStar(message) }
                )
            }
            item { Spacer(Modifier.height(72.dp)) }
        }
    }
}

@Composable
private fun MessageRow(
    message: MailMessage,
    showAccount: Boolean,
    onOpen: () -> Unit,
    onStar: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (message.unread) Color.White else Color.White.copy(alpha = 0.78f)
        ),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().clickable { onOpen() }
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier.size(42.dp).clip(CircleShape).background(AccentBlue),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    displayName(message.from).take(1).uppercase().ifBlank { "?" },
                    color = Color.White, fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        displayName(message.from),
                        fontWeight = if (message.unread) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(formatDate(message.internalDate), fontSize = 12.sp, color = Color.Gray)
                }
                Text(
                    message.subject,
                    fontWeight = if (message.unread) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    message.snippet, fontSize = 13.sp, color = Color(0xFF607D8B),
                    maxLines = 2, overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (message.hasAttachment) Text("📎", fontSize = 13.sp)
                    if (showAccount) {
                        Text(message.accountEmail, fontSize = 12.sp, color = AccentBlue)
                    }
                }
            }
            Text(
                if (message.starred) "★" else "☆",
                fontSize = 24.sp,
                color = if (message.starred) Color(0xFFF2A65A) else Color.Gray,
                modifier = Modifier.clickable { onStar() }.padding(4.dp)
            )
        }
    }
}

@Composable
private fun DetailScreen(
    message: MailMessage,
    blockRemoteImages: Boolean,
    onBack: () -> Unit,
    onStar: () -> Unit,
    onArchive: () -> Unit,
    onTrash: () -> Unit,
    onMarkUnread: () -> Unit,
    onReply: () -> Unit,
    onForward: () -> Unit,
    onDownload: (com.mrunited.gmailpisu.data.AttachmentMeta) -> Unit
) {
    var showHtml by remember(message.id) { mutableStateOf(message.htmlBody.isNotBlank()) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = onBack) { Text("← Kembali") }
            OutlinedButton(onClick = onReply) { Text("↩ Balas") }
            OutlinedButton(onClick = onForward) { Text("➡ Teruskan") }
            OutlinedButton(onClick = onStar) { Text(if (message.starred) "★" else "☆ Bintang") }
            OutlinedButton(onClick = onArchive) { Text("Arsip") }
            OutlinedButton(onClick = onMarkUnread) { Text("Belum dibaca") }
            OutlinedButton(onClick = onTrash) { Text("Sampah") }
        }
        Spacer(Modifier.height(10.dp))
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.95f)),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(message.subject, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("Dari: ${message.from}", fontSize = 14.sp)
                if (message.to.isNotBlank()) Text("Ke: ${message.to}", fontSize = 14.sp)
                if (message.cc.isNotBlank()) Text("Cc: ${message.cc}", fontSize = 14.sp)
                Text(
                    "Akun: ${message.accountEmail} • ${formatDate(message.internalDate)}",
                    fontSize = 13.sp, color = Color.Gray
                )
                if (message.htmlBody.isNotBlank() && message.textBody.isNotBlank()) {
                    TextButton(onClick = { showHtml = !showHtml }) {
                        Text(if (showHtml) "Lihat versi teks" else "Lihat versi HTML")
                    }
                }
                if (showHtml && message.htmlBody.isNotBlank()) {
                    if (blockRemoteImages) {
                        Text(
                            "Gambar jarak jauh diblokir demi keamanan/privasi.",
                            fontSize = 12.sp, color = Color.Gray
                        )
                    }
                    SafeHtmlView(message.htmlBody, blockRemoteImages)
                } else {
                    Text(
                        message.textBody.ifBlank { message.snippet },
                        fontSize = 15.sp, lineHeight = 22.sp
                    )
                }
                if (message.attachments.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("Lampiran", fontWeight = FontWeight.Bold)
                    message.attachments.forEach { att ->
                        OutlinedButton(
                            onClick = { onDownload(att) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("📎 ${att.filename} (${formatSize(att.size)})")
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SafeHtmlView(html: String, blockRemoteImages: Boolean) {
    val context = LocalContext.current
    val wrapped = remember(html) {
        """
        <html><head><meta name="viewport" content="width=device-width, initial-scale=1">
        <meta http-equiv="Content-Security-Policy" content="default-src 'none'; img-src data: https: http:; style-src 'unsafe-inline'">
        <style>body{font-family:sans-serif;font-size:15px;line-height:1.5;color:#263238;word-wrap:break-word}
        img{max-width:100%;height:auto} table{max-width:100%}</style></head>
        <body>$html</body></html>
        """.trimIndent()
    }
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = false
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkImage = blockRemoteImages
                settings.loadsImagesAutomatically = !blockRemoteImages
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?, request: WebResourceRequest?
                    ): Boolean {
                        val url = request?.url?.toString() ?: return true
                        if (url.startsWith("http://") || url.startsWith("https://") ||
                            url.startsWith("mailto:")
                        ) {
                            try {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            } catch (e: Exception) { /* abaikan */ }
                        }
                        return true
                    }
                }
            }
        },
        update = { webView ->
            webView.settings.blockNetworkImage = blockRemoteImages
            webView.settings.loadsImagesAutomatically = !blockRemoteImages
            if (webView.tag != wrapped) {
                webView.tag = wrapped
                webView.loadDataWithBaseURL(null, wrapped, "text/html", "UTF-8", null)
            }
        },
        modifier = Modifier.fillMaxWidth().height(460.dp)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComposeScreen(
    accounts: List<Account>,
    accountId: String,
    draft: DraftData,
    onAccount: (String) -> Unit,
    onDraft: (DraftData) -> Unit,
    onAttach: () -> Unit,
    onBack: () -> Unit,
    onSend: () -> Unit,
    onSaveDraft: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            accounts.forEach { account ->
                FilterChip(
                    selected = accountId == account.id,
                    onClick = { onAccount(account.id) },
                    label = { Text("Dari: ${account.email}") }
                )
            }
        }
        OutlinedTextField(
            value = draft.to, onValueChange = { onDraft(draft.copy(to = it)) },
            label = { Text("Ke") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = draft.cc, onValueChange = { onDraft(draft.copy(cc = it)) },
            label = { Text("Cc (opsional)") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = draft.subject, onValueChange = { onDraft(draft.copy(subject = it)) },
            label = { Text("Subjek") }, singleLine = true, modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = draft.body, onValueChange = { onDraft(draft.copy(body = it)) },
            label = { Text("Isi email") },
            modifier = Modifier.fillMaxWidth().height(220.dp)
        )
        draft.attachments.forEachIndexed { index, att ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "📎 ${att.filename} (${formatSize(att.bytes.size.toLong())})",
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                TextButton(onClick = {
                    onDraft(draft.copy(
                        attachments = draft.attachments.filterIndexed { i, _ -> i != index }
                    ))
                }) { Text("Hapus") }
            }
        }
        OutlinedButton(onClick = onAttach, modifier = Modifier.fillMaxWidth()) {
            Text("📎 Tambah Lampiran")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onSend, modifier = Modifier.weight(1f)) { Text("Kirim") }
            OutlinedButton(onClick = onSaveDraft, modifier = Modifier.weight(1f)) {
                Text("Simpan Draft")
            }
        }
        TextButton(onClick = onBack) { Text("Batal / Kembali") }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SettingsScreen(
    state: AppState,
    healthResults: List<String>,
    onSaveBackend: (String) -> Unit,
    onAddAccount: () -> Unit,
    onToggleUnified: (Boolean) -> Unit,
    onToggleBlockImages: (Boolean) -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onCheckHealth: () -> Unit,
    onDeleteAccount: (Account) -> Unit,
    onRevokeAccount: (Account) -> Unit
) {
    var backendInput by remember(state.backendUrl) { mutableStateOf(state.backendUrl) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SettingsCard("Backend OAuth") {
            Text(
                "Backend kecil Cloudflare Worker yang menyimpan client secret Google. " +
                    "Email diambil langsung dari Gmail API ke aplikasi ini.",
                fontSize = 14.sp
            )
            OutlinedTextField(
                value = backendInput, onValueChange = { backendInput = it },
                label = { Text("URL Backend") },
                placeholder = { Text("https://gmailpisu-auth.xxx.workers.dev") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { onSaveBackend(backendInput) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Simpan & Tes Backend") }
        }

        SettingsCard("Akun Gmail (${state.accounts.size})") {
            if (state.accounts.isEmpty()) Text("Belum ada akun terhubung.")
            state.accounts.forEach { account ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        account.name.ifBlank { account.email },
                        fontWeight = FontWeight.Bold
                    )
                    Text(account.email, fontSize = 14.sp, color = Color.Gray)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onDeleteAccount(account) }) {
                            Text("Hapus Lokal")
                        }
                        OutlinedButton(onClick = { onRevokeAccount(account) }) {
                            Text("Putuskan Izin")
                        }
                    }
                }
            }
            Button(onClick = onAddAccount, modifier = Modifier.fillMaxWidth()) {
                Text("＋ Hubungkan Akun Gmail")
            }
            OutlinedButton(onClick = onCheckHealth, modifier = Modifier.fillMaxWidth()) {
                Text("Cek Kesehatan Token")
            }
            healthResults.forEach { Text(it, fontSize = 14.sp) }
        }

        SettingsCard("Backup Langsung Masuk") {
            Text(
                "Export membuat file terenkripsi berisi akun + token izin. " +
                    "Import di HP/desktop lain cukup password backup, tanpa konfirmasi HP lama, " +
                    "selama token Google masih berlaku.",
                fontSize = 14.sp
            )
            Button(onClick = onExport, modifier = Modifier.fillMaxWidth()) {
                Text("Export Backup Terenkripsi")
            }
            OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                Text("Import Backup")
            }
        }

        SettingsCard("Tampilan & Keamanan") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Inbox gabungan", fontWeight = FontWeight.Bold)
                    Text("Tampilkan semua akun dalam satu daftar.", fontSize = 13.sp)
                }
                Switch(
                    checked = state.settings.unifiedInbox,
                    onCheckedChange = onToggleUnified
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Blokir gambar jarak jauh", fontWeight = FontWeight.Bold)
                    Text("Mencegah pelacakan lewat gambar di email HTML.", fontSize = 13.sp)
                }
                Switch(
                    checked = state.settings.blockRemoteImages,
                    onCheckedChange = onToggleBlockImages
                )
            }
            Text("Gmailpisu Mobile 0.1.0", fontSize = 13.sp, color = Color.Gray)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = 0.94f)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun PasswordDialog(
    title: String,
    message: String,
    confirmText: String,
    requireConfirm: Boolean,
    extra: (@Composable () -> Unit)? = null,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(message, fontSize = 14.sp)
                OutlinedTextField(
                    value = password, onValueChange = { password = it },
                    label = { Text("Password backup") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                if (requireConfirm) {
                    OutlinedTextField(
                        value = confirm, onValueChange = { confirm = it },
                        label = { Text("Ulangi password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                }
                extra?.invoke()
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 14.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    requireConfirm && password.length < 8 ->
                        error = "Password minimal 8 karakter."
                    requireConfirm && password != confirm ->
                        error = "Password tidak sama."
                    password.isBlank() -> error = "Isi password dulu."
                    else -> onConfirm(password)
                }
            }) { Text(confirmText) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal") }
        }
    )
}

private fun displayName(from: String): String {
    val clean = from.trim().trim('"')
    val before = clean.substringBefore("<").trim().trim('"')
    return before.ifBlank { clean.substringBefore("@") }
}

private fun extractEmail(from: String): String {
    val match = Regex("<([^>]+)>").find(from)
    return match?.groupValues?.get(1) ?: from.trim()
}

private fun replySubject(subject: String): String =
    if (subject.startsWith("Re:", ignoreCase = true)) subject else "Re: $subject"

private fun forwardSubject(subject: String): String =
    if (subject.startsWith("Fwd:", ignoreCase = true)) subject else "Fwd: $subject"

private fun formatDate(millis: Long): String {
    if (millis <= 0L) return ""
    val date = Date(millis)
    val now = Calendar.getInstance()
    val cal = Calendar.getInstance().apply { time = date }
    val pattern = when {
        cal.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
            cal.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR) -> "HH:mm"
        cal.get(Calendar.YEAR) == now.get(Calendar.YEAR) -> "dd MMM"
        else -> "dd MMM yyyy"
    }
    return SimpleDateFormat(pattern, Locale("id", "ID")).format(date)
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
}
