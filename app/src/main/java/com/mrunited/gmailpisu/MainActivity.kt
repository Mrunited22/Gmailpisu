package com.mrunited.gmailpisu

import android.net.Uri
import android.os.Bundle
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.mrunited.gmailpisu.data.Account
import com.mrunited.gmailpisu.data.AppState
import com.mrunited.gmailpisu.data.Crypto
import com.mrunited.gmailpisu.data.ImapClient
import com.mrunited.gmailpisu.data.MailMessage
import com.mrunited.gmailpisu.data.Mime
import com.mrunited.gmailpisu.data.Store
import com.mrunited.gmailpisu.ui.AccentBlue
import com.mrunited.gmailpisu.ui.GmailpisuTheme
import com.mrunited.gmailpisu.ui.Ink
import com.mrunited.gmailpisu.ui.PastelBackground
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface Screen {
    data object Accounts : Screen
    data object Unified : Screen
    data class Inbox(val accountId: String) : Screen
    data class Detail(val message: MailMessage, val fromUnified: Boolean) : Screen
    data class Compose(
        val accountId: String,
        val to: String = "",
        val subject: String = "",
        val body: String = "",
        val inReplyTo: String = "",
        val references: String = ""
    ) : Screen
    data class AddAccount(val editAccountId: String? = null) : Screen
    data object Backup : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(this)
        setContent {
            GmailpisuTheme {
                PastelBackground {
                    GmailpisuApp(store)
                }
            }
        }
    }
}

private fun formatDate(millis: Long): String {
    if (millis <= 0) return ""
    val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.forLanguageTag("id-ID"))
    return fmt.format(Date(millis))
}

@Composable
private fun GmailpisuApp(store: Store) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var state by remember { mutableStateOf(store.load()) }
    var screen by remember { mutableStateOf<Screen>(Screen.Accounts) }
    // Tampilan terakhir dari cache langsung tampil; refresh jalan di belakang.
    var messagesByAccount by remember {
        mutableStateOf(
            store.loadCache().filterKeys { id -> state.accounts.any { it.id == id } }
        )
    }
    var hasMoreByAccount by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var lastRefreshByAccount by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var fetchCount by remember { mutableStateOf(store.loadFetchCount()) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var refreshingAll by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<Account?>(null) }
    var pendingExportText by remember { mutableStateOf("") }
    var importUri by remember { mutableStateOf<Uri?>(null) }

    fun save(newState: AppState) {
        state = newState
        store.save(newState)
    }

    // Gabung daftar baru ke daftar lama: cuplikan/OTP lama tidak hilang
    // saat header baru tampil duluan.
    fun mergeMessages(
        old: List<MailMessage>,
        incoming: List<MailMessage>
    ): List<MailMessage> {
        val oldByUid = old.associateBy { it.uid }
        return incoming.map { msg ->
            val prev = oldByUid[msg.uid]
            if (prev == null) msg else msg.copy(
                snippet = msg.snippet.ifBlank { prev.snippet },
                textBody = msg.textBody.ifBlank { prev.textBody },
                otpCode = msg.otpCode ?: prev.otpCode
            )
        }
    }

    /**
     * Tarik halaman pertama satu akun, sejumlah pilihan user
     * (1/2/3/5/10/20/50 email terakhir per akun, berlaku juga
     * untuk Semua Inbox per akun).
     * Header tampil duluan lewat onHeaders, cuplikan/OTP menyusul.
     * Isi teks tidak pernah ditarik melebihi pilihan user.
     */
    suspend fun refreshAccount(account: Account, unified: Boolean = false): String? {
        return try {
            val page = ImapClient.fetchInboxPage(
                account = account,
                offset = 0,
                pageSize = fetchCount,
                bodyLimit = if (unified) {
                    minOf(5, fetchCount)
                } else {
                    minOf(ImapClient.BODY_FOR_OTP, fetchCount)
                },
                onHeaders = { headers ->
                    withContext(Dispatchers.Main) {
                        val merged = mergeMessages(
                            messagesByAccount[account.id] ?: emptyList(), headers
                        )
                        messagesByAccount = messagesByAccount + (account.id to merged)
                    }
                }
            )
            val merged = mergeMessages(
                messagesByAccount[account.id] ?: emptyList(), page.messages
            )
            messagesByAccount = messagesByAccount + (account.id to merged)
            if (!unified) {
                hasMoreByAccount = hasMoreByAccount + (account.id to page.hasMore)
            }
            lastRefreshByAccount =
                lastRefreshByAccount + (account.id to System.currentTimeMillis())
            store.saveCache(messagesByAccount)
            null
        } catch (e: Exception) {
            e.message ?: "Gagal mengambil email ${account.email}"
        }
    }

    /** "Muat lebih banyak": ambil email berikutnya yang lebih lama, sejumlah pilihan user. */
    suspend fun loadMore(account: Account): String? {
        if (loadingMore) return null
        val current = messagesByAccount[account.id] ?: emptyList()
        if (current.size >= ImapClient.MAX_MESSAGES) {
            hasMoreByAccount = hasMoreByAccount + (account.id to false)
            return null
        }
        loadingMore = true
        return try {
            val page = ImapClient.fetchInboxPage(
                account = account,
                offset = current.size,
                pageSize = fetchCount,
                bodyLimit = minOf(5, fetchCount)
            )
            val known = current.map { it.uid }.toSet()
            val appended = current + page.messages.filter { it.uid !in known }
            messagesByAccount = messagesByAccount + (account.id to appended)
            hasMoreByAccount = hasMoreByAccount + (account.id to page.hasMore)
            null
        } catch (e: Exception) {
            e.message ?: "Gagal mengambil email ${account.email}"
        } finally {
            loadingMore = false
        }
    }

    fun changeFetchCount(count: Int) {
        fetchCount = count
        store.saveFetchCount(count)
        status = "Ambil $count email terakhir per akun."
    }

    suspend fun refreshAll() {
        if (state.accounts.isEmpty() || refreshingAll) return
        refreshingAll = true
        loading = true
        // Akun ditarik paralel (maksimal 3 koneksi bersamaan) supaya
        // Semua Inbox tidak menunggu akun satu per satu.
        val gate = Semaphore(3)
        val errors = coroutineScope {
            state.accounts.map { account ->
                async {
                    gate.withPermit { refreshAccount(account, unified = true) }
                }
            }.awaitAll().filterNotNull()
        }
        loading = false
        refreshingAll = false
        error = errors.joinToString("\n")
        if (errors.isEmpty()) status = "Inbox diperbarui ${formatDate(System.currentTimeMillis())}"
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null && pendingExportText.isNotEmpty()) {
            scope.launch {
                try {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(pendingExportText.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("File tidak bisa ditulis")
                    status = "Backup tersimpan. Simpan file dan passwordnya di tempat berbeda."
                    error = ""
                } catch (e: Exception) {
                    error = "Gagal menyimpan backup: ${e.message}"
                }
                pendingExportText = ""
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) importUri = uri }

    // Auto-refresh hanya saat layar Semua Inbox terbuka (hemat baterai).
    LaunchedEffect(screen) {
        if (screen == Screen.Unified) {
            while (true) {
                refreshAll()
                delay(15000)
            }
        }
    }

    BackHandler(enabled = screen != Screen.Accounts) {
        screen = when (val s = screen) {
            is Screen.Detail ->
                if (s.fromUnified) Screen.Unified else Screen.Inbox(s.message.accountId)
            is Screen.Compose -> Screen.Accounts
            else -> Screen.Accounts
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(stringResource(R.string.app_name), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Ink)
        Text(
            "Semua Gmail kamu, satu aplikasi. Versi IMAP 1.0.1",
            fontSize = 14.sp, color = Ink
        )
        Spacer(Modifier.height(8.dp))
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator()
                Text(
                        if (messagesByAccount.isEmpty()) {
                            "  Mengambil email..."
                        } else {
                            "  Menampilkan yang terakhir, mengambil yang baru..."
                        },
                        color = Ink
                    )
            }
            Spacer(Modifier.height(8.dp))
        }
        if (error.isNotBlank()) {
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFE3E3))) {
                Text(error, modifier = Modifier.padding(12.dp), color = Color(0xFF7A1F1F))
            }
            Spacer(Modifier.height(8.dp))
        }
        if (status.isNotBlank()) {
            Text(status, color = Ink, fontSize = 13.sp)
            Spacer(Modifier.height(8.dp))
        }

        when (val s = screen) {
            Screen.Accounts -> AccountsScreen(
                state = state,
                messagesByAccount = messagesByAccount,
                fetchCount = fetchCount,
                onFetchCountChange = { changeFetchCount(it) },
                onOpenUnified = { screen = Screen.Unified },
                onAddAccount = { screen = Screen.AddAccount() },
                onBackup = { screen = Screen.Backup },
                onOpenInbox = { screen = Screen.Inbox(it.id) },
                onCompose = { screen = Screen.Compose(it.id) },
                onEditPassword = { screen = Screen.AddAccount(it.id) },
                onDelete = { deleteTarget = it }
            )

            Screen.Unified -> {
                val all = state.accounts
                    .flatMap { messagesByAccount[it.id] ?: emptyList() }
                    .sortedByDescending { it.dateMillis }
                MessageListScreen(
                    title = "Semua Inbox",
                    subtitle = "$fetchCount email terbaru dari tiap akun, digabung urut tanggal. Refresh otomatis tiap 15 detik.",
                    messages = all,
                    showAccountLabel = true,
                    onBack = { screen = Screen.Accounts },
                    onRefresh = { scope.launch { refreshAll() } },
                    onOpen = { screen = Screen.Detail(it, fromUnified = true) },
                    onCopyOtp = { code ->
                        clipboard.setText(AnnotatedString(code))
                        status = "Kode OTP $code tersalin."
                    },
                    fetchCount = fetchCount,
                    onFetchCountChange = { count ->
                        changeFetchCount(count)
                        scope.launch { refreshAll() }
                    }
                )
            }

            is Screen.Inbox -> {
                val account = state.accounts.firstOrNull { it.id == s.accountId }
                if (account == null) {
                    screen = Screen.Accounts
                } else {
                    LaunchedEffect(account.id) {
                        val last = lastRefreshByAccount[account.id] ?: 0L
                        if (messagesByAccount[account.id] == null ||
                            System.currentTimeMillis() - last > 60_000
                        ) {
                            loading = true
                            error = refreshAccount(account) ?: ""
                            loading = false
                        }
                    }
                    MessageListScreen(
                        title = account.displayName,
                        subtitle = "${account.email} • ambil $fetchCount email terakhir",
                        messages = messagesByAccount[account.id] ?: emptyList(),
                        showAccountLabel = false,
                        onBack = { screen = Screen.Accounts },
                        onRefresh = {
                            scope.launch {
                                loading = true
                                error = refreshAccount(account) ?: ""
                                loading = false
                                if (error.isBlank()) {
                                    status = "Inbox ${account.email} diperbarui."
                                }
                            }
                        },
                        onOpen = { screen = Screen.Detail(it, fromUnified = false) },
                        onCopyOtp = { code ->
                            clipboard.setText(AnnotatedString(code))
                            status = "Kode OTP $code tersalin."
                        },
                        fetchCount = fetchCount,
                        onFetchCountChange = { count ->
                            changeFetchCount(count)
                            scope.launch {
                                loading = true
                                error = refreshAccount(account) ?: ""
                                loading = false
                            }
                        },
                        hasMore = hasMoreByAccount[account.id] ?: false,
                        loadingMore = loadingMore,
                        onLoadMore = {
                            scope.launch { error = loadMore(account) ?: "" }
                        },
                        extraActions = {
                            OutlinedButton(onClick = { screen = Screen.Compose(account.id) }) {
                                Text("Tulis Email")
                            }
                        }
                    )
                }
            }

            is Screen.Detail -> {
                val account = state.accounts.firstOrNull { it.id == s.message.accountId }
                DetailScreen(
                    summary = s.message,
                    account = account,
                    blockRemoteImages = state.settings.blockRemoteImages,
                    onBack = {
                        screen = if (s.fromUnified) Screen.Unified
                        else Screen.Inbox(s.message.accountId)
                    },
                    onCopyOtp = { code ->
                        clipboard.setText(AnnotatedString(code))
                        status = "Kode OTP $code tersalin."
                    },
                    onReply = { detail ->
                        if (account != null) {
                            screen = Screen.Compose(
                                accountId = account.id,
                                to = Mime.extractAddress(detail.from),
                                subject = if (detail.subject.startsWith("Re:", ignoreCase = true)) {
                                    detail.subject
                                } else "Re: ${detail.subject}",
                                body = "\n\n--- Email sebelumnya ---\n" +
                                    detail.textBody.ifBlank { Mime.htmlToPlainText(detail.htmlBody) },
                                inReplyTo = detail.messageIdHeader,
                                references = detail.references
                            )
                        }
                    },
                    onError = { error = it }
                )
            }

            is Screen.Compose -> ComposeScreen(
                state = state,
                draft = s,
                onBack = { screen = Screen.Accounts },
                onSent = {
                    status = "Email terkirim."
                    error = ""
                    screen = Screen.Inbox(s.accountId)
                },
                onError = { error = it }
            )

            is Screen.AddAccount -> AddAccountScreen(
                existing = state.accounts.firstOrNull { it.id == s.editAccountId },
                onBack = { screen = Screen.Accounts },
                onSaved = { account, isNew ->
                    val accounts = if (isNew) {
                        state.accounts + account.copy(sortOrder = state.accounts.size)
                    } else {
                        state.accounts.map { if (it.id == account.id) account else it }
                    }
                    save(state.copy(accounts = accounts, activeAccountId = account.id))
                    status = "Akun ${account.email} tersimpan dan terhubung."
                    error = ""
                    messagesByAccount = messagesByAccount - account.id
                    screen = Screen.Inbox(account.id)
                },
                onError = { error = it }
            )

            Screen.Backup -> BackupScreen(
                state = state,
                importUri = importUri,
                onBack = { screen = Screen.Accounts },
                onExportReady = { text ->
                    pendingExportText = text
                    exportLauncher.launch("gmailpisu-backup.gmailpisu-backup.json")
                },
                onPickImport = {
                    importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                },
                onImported = { newState, message ->
                    save(newState)
                    messagesByAccount = emptyMap()
                    hasMoreByAccount = emptyMap()
                    lastRefreshByAccount = emptyMap()
                    store.clearCache()
                    importUri = null
                    status = message
                    error = ""
                    screen = Screen.Accounts
                },
                onError = { error = it }
            )
        }
    }

    deleteTarget?.let { account ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Hapus akun?") },
            text = {
                Text(
                    "Akun ${account.email} dihapus dari aplikasi ini saja. " +
                        "Email di Gmail tidak ikut terhapus. " +
                        "Untuk masuk lagi perlu App Password-nya."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    save(state.copy(accounts = state.accounts.filter { it.id != account.id }))
                    messagesByAccount = messagesByAccount - account.id
                    store.saveCache(messagesByAccount)
                    deleteTarget = null
                    status = "Akun ${account.email} dihapus dari aplikasi."
                }) { Text("Hapus") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Batal") }
            }
        )
    }
}

@Composable
private fun AccountsScreen(
    state: AppState,
    messagesByAccount: Map<String, List<MailMessage>>,
    fetchCount: Int,
    onFetchCountChange: (Int) -> Unit,
    onOpenUnified: () -> Unit,
    onAddAccount: () -> Unit,
    onBackup: () -> Unit,
    onOpenInbox: (Account) -> Unit,
    onCompose: (Account) -> Unit,
    onEditPassword: (Account) -> Unit,
    onDelete: (Account) -> Unit
) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Button(
                onClick = onOpenUnified,
                enabled = state.accounts.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) { Text("Semua Inbox", fontSize = 18.sp) }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onAddAccount,
                    modifier = Modifier.weight(1f).height(52.dp)
                ) { Text("+ Tambah Akun") }
                OutlinedButton(
                    onClick = onBackup,
                    modifier = Modifier.weight(1f).height(52.dp)
                ) { Text("Backup") }
            }
        }
        item {
            FetchCountSelector(
                fetchCount = fetchCount,
                onFetchCountChange = onFetchCountChange
            )
        }
        if (state.accounts.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Belum ada akun", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Tap Tambah Akun, isi alamat Gmail dan App Password " +
                                "16 digit dari pengaturan Google. Tidak ada login " +
                                "Google di aplikasi ini, dan password utama tidak " +
                                "pernah diminta.\n\n" +
                                "Sudah punya file backup dari HP/desktop lain? " +
                                "Tap Backup lalu Import, semua akun langsung masuk."
                        )
                    }
                }
            }
        }
        items(state.accounts, key = { it.id }) { account ->
            val unread = messagesByAccount[account.id]?.count { it.unread } ?: 0
            Card(
                colors = CardDefaults.cardColors(containerColor = Color.White),
                modifier = Modifier.fillMaxWidth().clickable { onOpenInbox(account) }
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            account.email.take(1).uppercase(),
                            fontSize = 22.sp, fontWeight = FontWeight.Bold, color = AccentBlue
                        )
                        Spacer(Modifier.padding(horizontal = 6.dp))
                        Column(Modifier.weight(1f)) {
                            Text(account.displayName, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            Text(account.email, fontSize = 13.sp, color = Color.DarkGray)
                        }
                        if (unread > 0) {
                            Text("$unread baru", color = AccentBlue, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onCompose(account) }) { Text("Tulis") }
                        TextButton(onClick = { onEditPassword(account) }) {
                            Text("Ganti App Password")
                        }
                        TextButton(onClick = { onDelete(account) }) { Text("Hapus") }
                    }
                }
            }
        }
    }
}


/**
 * Pilihan jumlah email terakhir yang diambil per akun.
 * User bebas memilih 1, 2, 3, 5, 10, 20, atau 50; tidak dipatok.
 */
@Composable
private fun FetchCountSelector(
    fetchCount: Int,
    onFetchCountChange: (Int) -> Unit
) {
    Column {
        Text(
            "Ambil email terakhir per akun:",
            fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink
        )
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            for (option in ImapClient.FETCH_OPTIONS) {
                if (option == fetchCount) {
                    Button(
                        onClick = { onFetchCountChange(option) },
                        modifier = Modifier.height(48.dp)
                    ) { Text("$option", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
                } else {
                    OutlinedButton(
                        onClick = { onFetchCountChange(option) },
                        modifier = Modifier.height(48.dp)
                    ) { Text("$option", fontSize = 16.sp) }
                }
            }
        }
    }
}

@Composable
private fun MessageListScreen(
    title: String,
    subtitle: String,
    messages: List<MailMessage>,
    showAccountLabel: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpen: (MailMessage) -> Unit,
    onCopyOtp: (String) -> Unit,
    fetchCount: Int = ImapClient.DEFAULT_FETCH_COUNT,
    onFetchCountChange: (Int) -> Unit = {},
    hasMore: Boolean = false,
    loadingMore: Boolean = false,
    onLoadMore: () -> Unit = {},
    extraActions: @Composable () -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    val filtered = if (query.isBlank()) messages else messages.filter {
        it.from.contains(query, true) || it.subject.contains(query, true) ||
            it.snippet.contains(query, true) || it.accountEmail.contains(query, true)
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("< Kembali") }
            Spacer(Modifier.weight(1f))
            extraActions()
            OutlinedButton(onClick = onRefresh) { Text("Refresh") }
        }
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink)
        Text(subtitle, fontSize = 13.sp, color = Ink)
        Spacer(Modifier.height(8.dp))
        FetchCountSelector(
            fetchCount = fetchCount,
            onFetchCountChange = onFetchCountChange
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Cari di email yang sudah ditarik") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        if (filtered.isEmpty()) {
            Text(
                "Belum ada email tampil. Tap Refresh untuk menarik $fetchCount email terakhir.",
                color = Ink
            )
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered, key = { it.accountId + "-" + it.uid }) { msg ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (msg.unread) Color.White else Color(0xFFF4F1EC)
                    ),
                    modifier = Modifier.fillMaxWidth().clickable { onOpen(msg) }
                ) {
                    Column(Modifier.padding(14.dp)) {
                        if (showAccountLabel) {
                            Text(
                                msg.accountEmail, fontSize = 12.sp,
                                color = AccentBlue, fontWeight = FontWeight.Bold
                            )
                        }
                        Row {
                            Text(
                                msg.from.ifBlank { "(pengirim tidak dikenal)" },
                                fontWeight = if (msg.unread) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.weight(1f),
                                maxLines = 1
                            )
                            Text(formatDate(msg.dateMillis), fontSize = 12.sp, color = Color.DarkGray)
                        }
                        Text(
                            msg.subject,
                            fontWeight = if (msg.unread) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 2
                        )
                        if (msg.snippet.isNotBlank()) {
                            Text(msg.snippet, fontSize = 13.sp, color = Color.DarkGray, maxLines = 2)
                        }
                        msg.otpCode?.let { code ->
                            Spacer(Modifier.height(6.dp))
                            Button(onClick = { onCopyOtp(code) }) {
                                Text("Salin OTP: $code")
                            }
                        }
                    }
                }
            }
            if (hasMore && query.isBlank()) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "Menampilkan ${messages.size} email terbaru",
                            fontSize = 13.sp, color = Ink
                        )
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = onLoadMore,
                            enabled = !loadingMore,
                            modifier = Modifier.fillMaxWidth().height(52.dp)
                        ) {
                            Text(
                                if (loadingMore) {
                                    "Mengambil email lebih lama..."
                                } else {
                                    "Muat lebih banyak"
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailScreen(
    summary: MailMessage,
    account: Account?,
    blockRemoteImages: Boolean,
    onBack: () -> Unit,
    onCopyOtp: (String) -> Unit,
    onReply: (MailMessage) -> Unit,
    onError: (String) -> Unit
) {
    var detail by remember(summary.accountId, summary.uid) { mutableStateOf(summary) }
    var loadingDetail by remember(summary.accountId, summary.uid) { mutableStateOf(true) }

    LaunchedEffect(summary.accountId, summary.uid) {
        if (account == null) {
            loadingDetail = false
            onError("Akun untuk email ini sudah tidak ada.")
            return@LaunchedEffect
        }
        try {
            detail = ImapClient.fetchDetail(account, summary)
        } catch (e: Exception) {
            onError(e.message ?: "Gagal membuka email")
        }
        loadingDetail = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("< Kembali") }
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = { onReply(detail) }) { Text("Balas") }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(16.dp)) {
                Text(detail.subject, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("Dari: ${detail.from}", fontSize = 13.sp)
                Text("Ke: ${detail.to}", fontSize = 13.sp)
                if (detail.cc.isNotBlank()) Text("Cc: ${detail.cc}", fontSize = 13.sp)
                Text(
                    "Akun: ${detail.accountEmail}  •  ${formatDate(detail.dateMillis)}",
                    fontSize = 13.sp, color = Color.DarkGray
                )
                detail.otpCode?.let { code ->
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { onCopyOtp(code) },
                        modifier = Modifier.fillMaxWidth().height(52.dp)
                    ) { Text("Salin OTP: $code", fontSize = 17.sp) }
                }
                Spacer(Modifier.height(12.dp))
                if (loadingDetail) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator()
                        Text("  Membuka email...", color = Ink)
                    }
                } else if (detail.textBody.isNotBlank()) {
                    SelectionContainer {
                        Text(detail.textBody, fontSize = 15.sp)
                    }
                } else if (detail.htmlBody.isNotBlank()) {
                    val safeHtml = remember(detail.htmlBody, blockRemoteImages) {
                        Mime.sanitizeHtml(detail.htmlBody, blockRemoteImages)
                    }
                    key(safeHtml) {
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = false
                                    settings.domStorageEnabled = false
                                    settings.blockNetworkImage = true
                                    settings.loadsImagesAutomatically = false
                                    loadDataWithBaseURL(
                                        null, safeHtml, "text/html", "UTF-8", null
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(520.dp)
                        )
                    }
                } else {
                    Text("(isi email kosong)", color = Color.DarkGray)
                }
            }
        }
    }
}

@Composable
private fun ComposeScreen(
    state: AppState,
    draft: Screen.Compose,
    onBack: () -> Unit,
    onSent: () -> Unit,
    onError: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var accountId by remember { mutableStateOf(draft.accountId) }
    var to by remember { mutableStateOf(draft.to) }
    var cc by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf(draft.subject) }
    var body by remember { mutableStateOf(draft.body) }
    var sending by remember { mutableStateOf(false) }
    val account = state.accounts.firstOrNull { it.id == accountId }
        ?: state.accounts.firstOrNull()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("< Kembali") }
            Text("Tulis Email", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink)
        }
        if (state.accounts.size > 1) {
            Text("Kirim dari akun:", color = Ink, fontWeight = FontWeight.Bold)
            state.accounts.forEach { acc ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { accountId = acc.id }
                ) {
                    Checkbox(checked = account?.id == acc.id, onCheckedChange = { accountId = acc.id })
                    Text(acc.email)
                }
            }
        } else if (account != null) {
            Text("Kirim dari: ${account.email}", color = Ink)
        }
        OutlinedTextField(
            value = to, onValueChange = { to = it },
            label = { Text("Kepada") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = cc, onValueChange = { cc = it },
            label = { Text("Cc (boleh kosong)") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = subject, onValueChange = { subject = it },
            label = { Text("Subjek") }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = body, onValueChange = { body = it },
            label = { Text("Isi email") },
            modifier = Modifier.fillMaxWidth().height(220.dp)
        )
        Button(
            onClick = {
                if (account == null) {
                    onError("Belum ada akun. Tambahkan akun dulu.")
                    return@Button
                }
                if (to.isBlank() || !to.contains("@")) {
                    onError("Alamat tujuan belum benar.")
                    return@Button
                }
                sending = true
                scope.launch {
                    try {
                        ImapClient.send(
                            account, to.trim(), cc.trim(), subject, body,
                            draft.inReplyTo, draft.references
                        )
                        onSent()
                    } catch (e: Exception) {
                        onError(e.message ?: "Gagal mengirim email")
                    }
                    sending = false
                }
            },
            enabled = !sending,
            modifier = Modifier.fillMaxWidth().height(56.dp)
        ) { Text(if (sending) "Mengirim..." else "Kirim", fontSize = 18.sp) }
    }
}

@Composable
private fun AddAccountScreen(
    existing: Account?,
    onBack: () -> Unit,
    onSaved: (Account, Boolean) -> Unit,
    onError: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var email by remember { mutableStateOf(existing?.email ?: "") }
    var appPassword by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("< Kembali") }
            Text(
                if (existing == null) "Tambah Akun" else "Ganti App Password",
                fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink
            )
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Text(
                "Isi alamat Gmail dan App Password 16 digit dari pengaturan " +
                    "Google (Verifikasi 2 Langkah harus aktif dulu). " +
                    "App Password langsung ditempel di sini saja, jangan " +
                    "dikirim lewat chat ke siapa pun. Di aplikasi ini dia " +
                    "tersimpan terenkripsi.",
                modifier = Modifier.padding(14.dp)
            )
        }
        OutlinedTextField(
            value = name, onValueChange = { name = it },
            label = { Text("Nama tampilan (boleh kosong)") }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = email, onValueChange = { email = it },
            label = { Text("Alamat Gmail") }, singleLine = true,
            enabled = existing == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = appPassword, onValueChange = { appPassword = it },
            label = { Text("App Password 16 digit") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                val cleanEmail = email.trim().lowercase()
                val cleanPassword = appPassword.replace(" ", "").replace("-", "")
                if (!cleanEmail.contains("@")) {
                    onError("Alamat Gmail belum benar.")
                    return@Button
                }
                if (cleanPassword.length != 16) {
                    onError(
                        "App Password harus 16 digit (spasi boleh). " +
                            "Yang kamu isi ${cleanPassword.length} karakter."
                    )
                    return@Button
                }
                val account = Account(
                    id = existing?.id ?: Account.stableId(cleanEmail),
                    email = cleanEmail,
                    name = name.trim(),
                    appPassword = cleanPassword,
                    sortOrder = existing?.sortOrder ?: 0,
                    color = existing?.color ?: "#7FB6E8",
                    signature = existing?.signature ?: ""
                )
                testing = true
                scope.launch {
                    try {
                        ImapClient.testConnection(account)
                        onSaved(account, existing == null)
                    } catch (e: Exception) {
                        onError(e.message ?: "Tes koneksi gagal")
                    }
                    testing = false
                }
            },
            enabled = !testing,
            modifier = Modifier.fillMaxWidth().height(56.dp)
        ) {
            Text(
                if (testing) "Mengetes koneksi ke Gmail..." else "Tes & Simpan",
                fontSize = 17.sp
            )
        }
    }
}

@Composable
private fun BackupScreen(
    state: AppState,
    importUri: Uri?,
    onBack: () -> Unit,
    onExportReady: (String) -> Unit,
    onPickImport: () -> Unit,
    onImported: (AppState, String) -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportPassword by remember { mutableStateOf("") }
    var exportConfirm by remember { mutableStateOf("") }
    var importPassword by remember { mutableStateOf("") }
    var replacePasswords by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("< Kembali") }
            Text("Backup", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink)
        }
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3D6))) {
            Text(
                "File backup berisi kunci (App Password) semua akun emailmu, " +
                    "terenkripsi password buatanmu. Siapa pun yang dapat file " +
                    "dan passwordnya bisa membaca emailmu. Simpan file dan " +
                    "password di tempat berbeda. Lupa password = file tidak " +
                    "bisa dibuka.\n\nFormat file sama persis di Gmailpisu, " +
                    "Gmailpisu 2, dan Gmailpisu Desktop: backup dari satu " +
                    "aplikasi bisa diimport ke aplikasi lainnya.",
                modifier = Modifier.padding(14.dp)
            )
        }

        Text("Export backup (${state.accounts.size} akun)", fontWeight = FontWeight.Bold, color = Ink)
        OutlinedTextField(
            value = exportPassword, onValueChange = { exportPassword = it },
            label = { Text("Password backup (min. 8 karakter)") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = exportConfirm, onValueChange = { exportConfirm = it },
            label = { Text("Ulangi password backup") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                if (state.accounts.isEmpty()) {
                    onError("Belum ada akun untuk dibackup.")
                    return@Button
                }
                if (exportPassword.length < Crypto.MIN_PASSWORD_LENGTH) {
                    onError("Password backup minimal ${Crypto.MIN_PASSWORD_LENGTH} karakter.")
                    return@Button
                }
                if (exportPassword != exportConfirm) {
                    onError("Password backup dan ulangannya tidak sama.")
                    return@Button
                }
                working = true
                scope.launch {
                    try {
                        val text = Crypto.exportBackup(state, exportPassword)
                        onExportReady(text)
                    } catch (e: Exception) {
                        onError(e.message ?: "Export gagal")
                    }
                    working = false
                }
            },
            enabled = !working,
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) { Text("Export Backup") }

        Spacer(Modifier.height(12.dp))
        Text("Import backup", fontWeight = FontWeight.Bold, color = Ink)
        OutlinedButton(
            onClick = onPickImport,
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) {
            Text(if (importUri == null) "Pilih File Backup" else "File dipilih, tap untuk ganti")
        }
        OutlinedTextField(
            value = importPassword, onValueChange = { importPassword = it },
            label = { Text("Password backup") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = replacePasswords,
                onCheckedChange = { replacePasswords = it }
            )
            Text(
                "Ganti App Password akun yang sama dengan yang dari file " +
                    "(kalau tidak dicentang, yang di HP ini dipertahankan)"
            )
        }
        Button(
            onClick = {
                val uri = importUri
                if (uri == null) {
                    onError("Pilih file backup dulu.")
                    return@Button
                }
                if (importPassword.isBlank()) {
                    onError("Isi password backup dulu.")
                    return@Button
                }
                working = true
                scope.launch {
                    try {
                        val text = context.contentResolver.openInputStream(uri)?.use { input ->
                            input.readBytes().toString(Charsets.UTF_8)
                        } ?: throw IllegalStateException("File tidak bisa dibaca")
                        val payload = Crypto.importBackup(text, importPassword)
                        val (merged, result) = Crypto.merge(state, payload, replacePasswords)
                        onImported(
                            merged,
                            "Import selesai: ${result.added} akun baru masuk, " +
                                "${result.keptLocal} dipertahankan, " +
                                "${result.replaced} diganti dari file. " +
                                "Semua akun langsung aktif tanpa login Google."
                        )
                    } catch (e: Exception) {
                        onError(e.message ?: "Import gagal")
                    }
                    working = false
                }
            },
            enabled = !working,
            modifier = Modifier.fillMaxWidth().height(52.dp)
        ) { Text("Import Backup") }
    }
}
