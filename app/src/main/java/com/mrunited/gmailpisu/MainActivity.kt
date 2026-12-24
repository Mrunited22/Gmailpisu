package com.mrunited.gmailpisu

import android.net.Uri
import android.os.Bundle
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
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
import com.mrunited.gmailpisu.ui.BadgePink
import com.mrunited.gmailpisu.ui.BlueGradient
import com.mrunited.gmailpisu.ui.CardWhite
import com.mrunited.gmailpisu.ui.GmailpisuTheme
import com.mrunited.gmailpisu.ui.Ink
import com.mrunited.gmailpisu.ui.InkSoft
import com.mrunited.gmailpisu.ui.OtpChipBg
import com.mrunited.gmailpisu.ui.OtpInk
import com.mrunited.gmailpisu.ui.PastelBackground
import com.mrunited.gmailpisu.ui.accountBrush
import com.mrunited.gmailpisu.ui.accountColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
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

    override fun onStop() {
        super.onStop()
        // Aplikasi ke background: tutup koneksi IMAP pool supaya
        // tidak menahan koneksi dan baterai.
        ImapClient.closeIdleConnections()
    }
}

private fun formatDate(millis: Long): String {
    if (millis <= 0) return ""
    val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.forLanguageTag("id-ID"))
    return fmt.format(Date(millis))
}

/** Waktu relatif ringkas: "5 mnt", "1 jam", "Kemarin", lalu tanggal. */
private fun relativeTime(millis: Long): String {
    if (millis <= 0) return ""
    val diff = System.currentTimeMillis() - millis
    val minutes = diff / 60_000
    return when {
        minutes < 1 -> "baru saja"
        minutes < 60 -> "$minutes mnt"
        minutes < 60 * 24 -> "${minutes / 60} jam"
        else -> {
            val cal = Calendar.getInstance()
            val today = cal.get(Calendar.DAY_OF_YEAR) to cal.get(Calendar.YEAR)
            cal.timeInMillis = millis
            val thatDay = cal.get(Calendar.DAY_OF_YEAR) to cal.get(Calendar.YEAR)
            val yesterday = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, -1)
            }
            val yDay = yesterday.get(Calendar.DAY_OF_YEAR) to yesterday.get(Calendar.YEAR)
            when (thatDay) {
                today -> SimpleDateFormat("HH:mm", Locale.forLanguageTag("id-ID"))
                    .format(Date(millis))
                yDay -> "Kemarin"
                else -> SimpleDateFormat("dd MMM", Locale.forLanguageTag("id-ID"))
                    .format(Date(millis))
            }
        }
    }
}

/** Nama pengirim bersih dari header "Nama <email@...>" . */
private fun senderName(from: String): String {
    val clean = from.substringBefore("<").trim().trim('"').trim()
    return clean.ifBlank {
        from.substringAfter("<").substringBefore(">").trim()
            .ifBlank { "(pengirim tidak dikenal)" }
    }
}

@Composable
private fun Avatar(label: String, colorKey: String, sizeDp: Int = 48) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(accountBrush(colorKey)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label.trim().take(1).uppercase().ifBlank { "?" },
            color = Color.White,
            fontSize = (sizeDp / 2.2).sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun UnreadBadge(count: Int) {
    if (count <= 0) return
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(BadgePink)
            .padding(horizontal = 10.dp, vertical = 3.dp)
    ) {
        Text(
            if (count > 99) "99+" else "$count",
            color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun OtpRow(code: String, onCopyOtp: (String) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(OtpChipBg)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = OtpInk, fontSize = 13.sp, fontWeight = FontWeight.Bold)) {
                        append("Kode OTP  ")
                    }
                    withStyle(SpanStyle(color = Ink, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)) {
                        append(code)
                    }
                }
            )
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = { onCopyOtp(code) },
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
            modifier = Modifier.height(44.dp)
        ) { Text("Salin OTP", fontWeight = FontWeight.Bold) }
    }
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
    var fingerprintByAccount by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var fetchCount by remember { mutableStateOf(store.loadFetchCount()) }
    var loading by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    var refreshingAll by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<Account?>(null) }
    var pendingExportText by remember { mutableStateOf("") }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    var cacheSaveJob by remember { mutableStateOf<Job?>(null) }

    fun save(newState: AppState) {
        state = newState
        // Enkripsi + tulis file di thread latar, jangan menahan UI.
        scope.launch(Dispatchers.IO) { store.save(newState) }
    }

    // Simpan cache sekali sesudah jeda singkat, di thread latar.
    // Refresh banyak akun tidak lagi menulis file berkali-kali.
    fun scheduleCacheSave() {
        cacheSaveJob?.cancel()
        val snapshot = messagesByAccount
        cacheSaveJob = scope.launch(Dispatchers.IO) {
            delay(800)
            store.saveCache(snapshot)
        }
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
     * Bila [force] false (auto-refresh) dan inbox tidak berubah,
     * tidak ada email yang ditarik sama sekali.
     */
    suspend fun refreshAccount(
        account: Account,
        unified: Boolean = false,
        force: Boolean = true
    ): String? {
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
                knownFingerprint = if (force) {
                    ""
                } else {
                    fingerprintByAccount[account.id] ?: ""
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
            lastRefreshByAccount =
                lastRefreshByAccount + (account.id to System.currentTimeMillis())
            if (page.unchanged) return null
            fingerprintByAccount =
                fingerprintByAccount + (account.id to page.fingerprint)
            val merged = mergeMessages(
                messagesByAccount[account.id] ?: emptyList(), page.messages
            )
            messagesByAccount = messagesByAccount + (account.id to merged)
            if (!unified) {
                hasMoreByAccount = hasMoreByAccount + (account.id to page.hasMore)
            }
            scheduleCacheSave()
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
            scheduleCacheSave()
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

    suspend fun refreshAll(force: Boolean = true) {
        if (state.accounts.isEmpty() || refreshingAll) return
        refreshingAll = true
        loading = true
        // Akun ditarik paralel (maksimal 3 koneksi bersamaan); hasil
        // akun yang selesai duluan langsung tampil, tidak menunggu
        // akun paling lambat.
        val gate = Semaphore(3)
        val errors = coroutineScope {
            state.accounts.map { account ->
                async {
                    gate.withPermit {
                        refreshAccount(account, unified = true, force = force)
                    }
                }
            }.awaitAll().filterNotNull()
        }
        loading = false
        refreshingAll = false
        error = errors.joinToString("\n")
        if (errors.isEmpty() && force) {
            status = "Inbox diperbarui ${formatDate(System.currentTimeMillis())}"
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null && pendingExportText.isNotEmpty()) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(pendingExportText.toByteArray(Charsets.UTF_8))
                        } ?: throw IllegalStateException("File tidak bisa ditulis")
                    }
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
    // Tarikan pertama dipaksa; berikutnya cek perubahan dulu dan
    // tidak menarik apa pun bila inbox tidak berubah. Refresh tidak
    // pernah tumpang tindih (refreshingAll).
    LaunchedEffect(screen) {
        if (screen == Screen.Unified) {
            var first = true
            while (true) {
                refreshAll(force = first)
                first = false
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

    val totalUnread = messagesByAccount.values.sumOf { list ->
        list.count { it.unread }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 16.dp)
                .padding(top = 14.dp)
        ) {
            AppHeader(totalUnread = totalUnread)
            if (loading) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(4.dp)
                        .clip(RoundedCornerShape(50)),
                    color = AccentBlue,
                    trackColor = Color.White.copy(alpha = 0.55f)
                )
            }
            if (error.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFFFFE3E3)),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Text(
                        error,
                        modifier = Modifier.padding(14.dp),
                        color = Color(0xFF7A1F1F), fontSize = 14.sp
                    )
                }
            }
            if (status.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(status, color = InkSoft, fontSize = 13.sp)
            }
            Spacer(Modifier.height(12.dp))

            // Transisi masuk layar yang halus dan ringan.
            key(screen) {
                val enter = remember { Animatable(0f) }
                LaunchedEffect(Unit) {
                    enter.animateTo(1f, tween(durationMillis = 220))
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = enter.value
                            translationY = (1f - enter.value) * 24f
                        }
                ) {
                    when (val s = screen) {
                        Screen.Accounts -> AccountsScreen(
                            state = state,
                            messagesByAccount = messagesByAccount,
                            totalUnread = totalUnread,
                            fetchCount = fetchCount,
                            onFetchCountChange = { changeFetchCount(it) },
                            onOpenUnified = { screen = Screen.Unified },
                            onAddAccount = { screen = Screen.AddAccount() },
                            onBackup = { screen = Screen.Backup },
                            onOpenInbox = { screen = Screen.Inbox(it.id) },
                            onCompose = { screen = Screen.Compose(it.id) },
                            onEditPassword = { screen = Screen.AddAccount(it.id) },
                            onDelete = { deleteTarget = it },
                            onOpenPreview = {
                                screen = Screen.Detail(it, fromUnified = true)
                            },
                            onCopyOtp = { code ->
                                clipboard.setText(AnnotatedString(code))
                                status = "Kode OTP $code tersalin."
                            }
                        )

                        Screen.Unified -> {
                            val all = state.accounts
                                .flatMap { messagesByAccount[it.id] ?: emptyList() }
                                .sortedByDescending { it.dateMillis }
                            MessageListScreen(
                                title = "Semua Inbox",
                                subtitle = "$fetchCount email terbaru dari tiap akun, " +
                                    "digabung urut tanggal. Refresh otomatis tiap 15 detik.",
                                messages = all,
                                accounts = state.accounts,
                                showAccountLabel = true,
                                loading = loading,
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
                                EmptyCard(
                                    title = "Akun tidak ditemukan",
                                    body = "Akun ini sudah dihapus dari aplikasi.",
                                    buttonText = "Kembali",
                                    onButton = { screen = Screen.Accounts }
                                )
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
                                    accounts = state.accounts,
                                    showAccountLabel = false,
                                    loading = loading,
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
                                    onOpen = {
                                        screen = Screen.Detail(it, fromUnified = false)
                                    },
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
                                        OutlinedButton(
                                            onClick = { screen = Screen.Compose(account.id) },
                                            shape = RoundedCornerShape(50)
                                        ) {
                                            Icon(
                                                Icons.Filled.Edit, contentDescription = null,
                                                modifier = Modifier.size(17.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text("Tulis")
                                        }
                                    }
                                )
                            }
                        }

                        is Screen.Detail -> {
                            val account =
                                state.accounts.firstOrNull { it.id == s.message.accountId }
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
                                            subject = if (detail.subject.startsWith(
                                                    "Re:", ignoreCase = true
                                                )
                                            ) {
                                                detail.subject
                                            } else "Re: ${detail.subject}",
                                            body = "\n\n--- Email sebelumnya ---\n" +
                                                detail.textBody.ifBlank {
                                                    Mime.htmlToPlainText(detail.htmlBody)
                                                },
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
                                    state.accounts.map {
                                        if (it.id == account.id) account else it
                                    }
                                }
                                save(state.copy(accounts = accounts, activeAccountId = account.id))
                                status = "Akun ${account.email} tersimpan dan terhubung."
                                error = ""
                                messagesByAccount = messagesByAccount - account.id
                                fingerprintByAccount = fingerprintByAccount - account.id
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
                                importLauncher.launch(
                                    arrayOf("application/json", "text/plain", "*/*")
                                )
                            },
                            onImported = { newState, message ->
                                save(newState)
                                messagesByAccount = emptyMap()
                                hasMoreByAccount = emptyMap()
                                lastRefreshByAccount = emptyMap()
                                fingerprintByAccount = emptyMap()
                                scope.launch(Dispatchers.IO) { store.clearCache() }
                                importUri = null
                                status = message
                                error = ""
                                screen = Screen.Accounts
                            },
                            onError = { error = it }
                        )
                    }
                }
            }
        }

        // Navigasi bawah sederhana: tiga tujuan utama saja, supaya
        // tidak dobel membingungkan dengan tombol di Beranda.
        if (screen == Screen.Accounts || screen == Screen.Unified ||
            screen == Screen.Backup
        ) {
            NavigationBar(containerColor = Color.White.copy(alpha = 0.92f)) {
                NavigationBarItem(
                    selected = screen == Screen.Accounts,
                    onClick = { screen = Screen.Accounts },
                    icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                    label = { Text("Beranda") }
                )
                NavigationBarItem(
                    selected = screen == Screen.Unified,
                    onClick = {
                        if (state.accounts.isNotEmpty()) screen = Screen.Unified
                    },
                    icon = {
                        Box {
                            Icon(Icons.Filled.Email, contentDescription = null)
                            if (totalUnread > 0) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(BadgePink)
                                )
                            }
                        }
                    },
                    label = { Text("Semua Inbox") }
                )
                NavigationBarItem(
                    selected = screen == Screen.Backup,
                    onClick = { screen = Screen.Backup },
                    icon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                    label = { Text("Backup") }
                )
            }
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
                    fingerprintByAccount = fingerprintByAccount - account.id
                    scheduleCacheSave()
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
private fun AppHeader(totalUnread: Int) {
    val appName = stringResource(R.string.app_name)
    Row(verticalAlignment = Alignment.CenterVertically) {
        // Ikon amplop kita sendiri di kotak putih membulat.
        Box(
            modifier = Modifier
                .size(54.dp)
                .shadow(6.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Filled.Email, contentDescription = null,
                tint = AccentBlue, modifier = Modifier.size(32.dp)
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                buildAnnotatedString {
                    // "Gmail" tinta gelap, "pisu" biru; flavor 2 tetap terbaca.
                    val suffix = if (appName.endsWith(" 2")) " 2" else ""
                    append("Gmail")
                    withStyle(
                        SpanStyle(color = AccentBlue, fontWeight = FontWeight.ExtraBold)
                    ) { append("pisu") }
                    append(suffix)
                },
                fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = Ink,
                maxLines = 1
            )
            Text(
                "Semua Gmail kamu, satu aplikasi",
                fontSize = 13.5.sp, color = InkSoft, maxLines = 1
            )
        }
        if (totalUnread > 0) UnreadBadge(totalUnread)
    }
}

@Composable
private fun EmptyCard(
    title: String,
    body: String,
    buttonText: String? = null,
    onButton: () -> Unit = {}
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardWhite),
        shape = RoundedCornerShape(24.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(BlueGradient),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Email, contentDescription = null,
                    tint = Color.White, modifier = Modifier.size(36.dp)
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(title, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink)
            Spacer(Modifier.height(6.dp))
            Text(body, color = InkSoft, fontSize = 14.sp)
            if (buttonText != null) {
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = onButton,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) { Text(buttonText, fontSize = 16.sp, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun AccountsScreen(
    state: AppState,
    messagesByAccount: Map<String, List<MailMessage>>,
    totalUnread: Int,
    fetchCount: Int,
    onFetchCountChange: (Int) -> Unit,
    onOpenUnified: () -> Unit,
    onAddAccount: () -> Unit,
    onBackup: () -> Unit,
    onOpenInbox: (Account) -> Unit,
    onCompose: (Account) -> Unit,
    onEditPassword: (Account) -> Unit,
    onDelete: (Account) -> Unit,
    onOpenPreview: (MailMessage) -> Unit,
    onCopyOtp: (String) -> Unit
) {
    val preview = state.accounts
        .flatMap { messagesByAccount[it.id] ?: emptyList() }
        .sortedByDescending { it.dateMillis }
        .take(4)
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            // Tombol besar Semua Inbox: gradien biru, badge belum dibaca.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp)
                    .shadow(8.dp, RoundedCornerShape(24.dp))
                    .clip(RoundedCornerShape(24.dp))
                    .background(BlueGradient)
                    .clickable(enabled = state.accounts.isNotEmpty()) { onOpenUnified() }
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.22f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Filled.Email, contentDescription = null,
                            tint = Color.White, modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "Semua Inbox", color = Color.White,
                        fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.weight(1f)
                    )
                    if (totalUnread > 0) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(Color.White)
                                .padding(horizontal = 11.dp, vertical = 3.dp)
                        ) {
                            Text(
                                if (totalUnread > 99) "99+" else "$totalUnread",
                                color = AccentBlue, fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    Icon(
                        Icons.Filled.KeyboardArrowRight, contentDescription = null,
                        tint = Color.White, modifier = Modifier.size(28.dp)
                    )
                }
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                WhiteActionButton(
                    icon = Icons.Filled.Add, text = "Tambah Akun",
                    modifier = Modifier.weight(1f), onClick = onAddAccount
                )
                WhiteActionButton(
                    icon = Icons.Filled.Lock, text = "Backup",
                    modifier = Modifier.weight(1f), onClick = onBackup
                )
            }
        }
        item {
            FetchCountSelector(
                fetchCount = fetchCount,
                onFetchCountChange = onFetchCountChange
            )
        }
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp)
            ) {
                Text(
                    "Akun Terhubung", fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold, color = Ink,
                    modifier = Modifier.weight(1f)
                )
                if (state.accounts.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.75f))
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    ) {
                        Text(
                            "${state.accounts.size} akun",
                            fontSize = 12.5.sp, color = AccentBlue,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        if (state.accounts.isEmpty()) {
            item {
                EmptyCard(
                    title = "Belum ada akun",
                    body = "Tap Tambah Akun, isi alamat Gmail dan App Password " +
                        "16 digit dari pengaturan Google. Tidak ada login " +
                        "Google di aplikasi ini, dan password utama tidak " +
                        "pernah diminta.\n\nSudah punya file backup dari " +
                        "HP/desktop lain? Tap Backup lalu Import, semua " +
                        "akun langsung masuk.",
                    buttonText = "+ Tambah Akun",
                    onButton = onAddAccount
                )
            }
        }
        items(state.accounts, key = { it.id }) { account ->
            val unread = messagesByAccount[account.id]?.count { it.unread } ?: 0
            Card(
                colors = CardDefaults.cardColors(containerColor = CardWhite),
                shape = RoundedCornerShape(22.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenInbox(account) }
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Avatar(
                            label = account.displayName,
                            colorKey = account.email, sizeDp = 50
                        )
                        Spacer(Modifier.width(13.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                account.displayName, fontWeight = FontWeight.Bold,
                                fontSize = 16.5.sp, color = Ink, maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                account.email, fontSize = 13.sp, color = InkSoft,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                        }
                        UnreadBadge(unread)
                        Icon(
                            Icons.Filled.KeyboardArrowRight, contentDescription = null,
                            tint = InkSoft, modifier = Modifier.size(24.dp)
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.padding(horizontal = 8.dp)
                    ) {
                        TextButton(onClick = { onCompose(account) }) {
                            Icon(
                                Icons.Filled.Edit, contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text("Tulis", fontSize = 13.5.sp)
                        }
                        TextButton(onClick = { onEditPassword(account) }) {
                            Icon(
                                Icons.Filled.Lock, contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text("Ganti App Password", fontSize = 13.5.sp)
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { onDelete(account) }) {
                            Icon(
                                Icons.Filled.Delete, contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = Color(0xFFD6455B)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                "Hapus", fontSize = 13.5.sp,
                                color = Color(0xFFD6455B)
                            )
                        }
                    }
                }
            }
        }
        if (preview.isNotEmpty()) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                ) {
                    Text(
                        "Pratinjau Email Terbaru", fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold, color = Ink,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onOpenUnified) {
                        Text("Lihat semua", fontWeight = FontWeight.Bold)
                        Icon(
                            Icons.Filled.KeyboardArrowRight, contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            items(preview, key = { "prev-" + it.accountId + "-" + it.uid }) { msg ->
                MessageCard(
                    msg = msg,
                    accounts = state.accounts,
                    showAccountLabel = true,
                    onOpen = { onOpenPreview(msg) },
                    onCopyOtp = onCopyOtp
                )
            }
        }
        item { Spacer(Modifier.height(10.dp)) }
    }
}

@Composable
private fun WhiteActionButton(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(58.dp)
            .shadow(3.dp, RoundedCornerShape(20.dp))
            .clip(RoundedCornerShape(20.dp))
            .background(CardWhite)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFE3F0FF)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    icon, contentDescription = null,
                    tint = AccentBlue, modifier = Modifier.size(19.dp)
                )
            }
            Spacer(Modifier.width(9.dp))
            Text(text, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ink)
        }
    }
}

/**
 * Pilihan jumlah email terakhir yang diambil per akun.
 * User bebas memilih 1, 2, 3, 5, 10, 20, atau 50; tidak dipatok.
 * Tampilannya SATU tombol ringkas berisi pilihan saat ini;
 * angka-angka pilihan baru muncul saat tombol itu diklik.
 */
@Composable
private fun FetchCountSelector(
    fetchCount: Int,
    onFetchCountChange: (Int) -> Unit
) {
    var showOptions by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .shadow(2.dp, RoundedCornerShape(20.dp))
            .clip(RoundedCornerShape(20.dp))
            .background(CardWhite)
            .clickable { showOptions = true }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                "Ambil email terakhir per akun",
                fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = Ink,
                modifier = Modifier.weight(1f)
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(BlueGradient)
                    .padding(horizontal = 16.dp, vertical = 7.dp)
            ) {
                Text(
                    "$fetchCount  \u25BE",
                    fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold,
                    color = Color.White
                )
            }
        }
    }
    if (showOptions) {
        AlertDialog(
            onDismissRequest = { showOptions = false },
            title = { Text("Ambil email terakhir per akun") },
            text = {
                Column {
                    Text(
                        "Pilih berapa email terakhir yang diambil dari " +
                            "tiap akun. Angka kecil lebih cepat, angka " +
                            "besar menampilkan email yang lebih lama.",
                        color = InkSoft, fontSize = 13.5.sp
                    )
                    Spacer(Modifier.height(16.dp))
                    // Pilihan angka 1 / 2 / 3 / 5 / 10 / 20 / 50.
                    val rows = ImapClient.FETCH_OPTIONS.chunked(4)
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        for (row in rows) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                for (option in row) {
                                    val selected = option == fetchCount
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(52.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(
                                                if (selected) BlueGradient
                                                else androidx.compose.ui.graphics.Brush
                                                    .linearGradient(
                                                        listOf(
                                                            Color(0xFFEAF3FC),
                                                            Color(0xFFEAF3FC)
                                                        )
                                                    )
                                            )
                                            .clickable {
                                                showOptions = false
                                                onFetchCountChange(option)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "$option", fontSize = 17.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (selected) Color.White
                                            else Ink
                                        )
                                    }
                                }
                                // Jaga lebar chip baris terakhir tetap sama.
                                repeat(4 - row.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showOptions = false }) { Text("Tutup") }
            }
        )
    }
}

@Composable
private fun MessageCard(
    msg: MailMessage,
    accounts: List<Account>,
    showAccountLabel: Boolean,
    onOpen: () -> Unit,
    onCopyOtp: (String) -> Unit
) {
    val name = senderName(msg.from)
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (msg.unread) CardWhite
            else Color.White.copy(alpha = 0.78f)
        ),
        shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(
            defaultElevation = if (msg.unread) 2.dp else 0.dp
        ),
        modifier = Modifier.fillMaxWidth().clickable { onOpen() }
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 13.dp)) {
            // Titik biru belum dibaca, sejajar nama pengirim.
            Box(
                modifier = Modifier
                    .padding(top = 7.dp)
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(
                        if (msg.unread) AccentBlue else Color.Transparent
                    )
            )
            Spacer(Modifier.width(10.dp))
            Avatar(label = name, colorKey = name + msg.accountEmail, sizeDp = 42)
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        name,
                        fontWeight = if (msg.unread) FontWeight.ExtraBold
                        else FontWeight.SemiBold,
                        fontSize = 15.5.sp, color = Ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        relativeTime(msg.dateMillis),
                        fontSize = 12.5.sp, color = InkSoft
                    )
                }
                Text(
                    msg.subject,
                    fontWeight = if (msg.unread) FontWeight.Bold
                    else FontWeight.Normal,
                    fontSize = 14.5.sp, color = Ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (msg.snippet.isNotBlank()) {
                    Text(
                        msg.snippet, fontSize = 13.sp, color = InkSoft,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                if (showAccountLabel) {
                    Spacer(Modifier.height(6.dp))
                    val labelColor = accountColor(msg.accountEmail)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(labelColor.copy(alpha = 0.14f))
                            .padding(horizontal = 9.dp, vertical = 2.dp)
                    ) {
                        Text(
                            msg.accountEmail, fontSize = 11.5.sp,
                            color = labelColor, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                msg.otpCode?.let { code ->
                    Spacer(Modifier.height(9.dp))
                    OtpRow(code = code, onCopyOtp = onCopyOtp)
                }
            }
        }
    }
}

@Composable
private fun SkeletonCards() {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.45f, targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 700),
            repeatMode = RepeatMode.Reverse
        ),
        label = "skeletonAlpha"
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(3) {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardWhite),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth().alpha(alpha)
            ) {
                Row(
                    Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFDCE9F5))
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.55f)
                                .height(14.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFFDCE9F5))
                        )
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.85f)
                                .height(12.dp)
                                .clip(RoundedCornerShape(50))
                                .background(Color(0xFFE8F0F8))
                        )
                    }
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
    accounts: List<Account>,
    showAccountLabel: Boolean,
    loading: Boolean,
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
    val filtered = remember(messages, query) {
        if (query.isBlank()) messages else messages.filter {
            it.from.contains(query, true) || it.subject.contains(query, true) ||
                it.snippet.contains(query, true) ||
                it.accountEmail.contains(query, true)
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircleIconButton(icon = Icons.Filled.ArrowBack, onClick = onBack)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold,
                    color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    subtitle, fontSize = 12.5.sp, color = InkSoft,
                    maxLines = 2
                )
            }
            extraActions()
            Spacer(Modifier.width(8.dp))
            CircleIconButton(icon = Icons.Filled.Refresh, onClick = onRefresh)
        }
        Spacer(Modifier.height(12.dp))
        FetchCountSelector(
            fetchCount = fetchCount,
            onFetchCountChange = onFetchCountChange
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("Cari di email yang sudah ditarik") },
            leadingIcon = {
                Icon(Icons.Filled.Search, contentDescription = null, tint = InkSoft)
            },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        when {
            filtered.isEmpty() && loading -> SkeletonCards()
            filtered.isEmpty() -> EmptyCard(
                title = "Belum ada email tampil",
                body = if (query.isBlank()) {
                    "Tap Refresh untuk menarik $fetchCount email terakhir."
                } else {
                    "Tidak ada email yang cocok dengan pencarianmu."
                },
                buttonText = if (query.isBlank()) "Refresh" else null,
                onButton = onRefresh
            )
            else -> LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(
                    filtered,
                    key = { it.accountId + "-" + it.uid }
                ) { msg ->
                    MessageCard(
                        msg = msg,
                        accounts = accounts,
                        showAccountLabel = showAccountLabel,
                        onOpen = { onOpen(msg) },
                        onCopyOtp = onCopyOtp
                    )
                }
                if (hasMore && query.isBlank()) {
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                "Menampilkan ${messages.size} email terbaru",
                                fontSize = 13.sp, color = InkSoft
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = onLoadMore,
                                enabled = !loadingMore,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.fillMaxWidth().height(52.dp)
                            ) {
                                Text(
                                    if (loadingMore) {
                                        "Mengambil email lebih lama..."
                                    } else {
                                        "Muat lebih banyak"
                                    },
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                        }
                    }
                } else {
                    item { Spacer(Modifier.height(10.dp)) }
                }
            }
        }
    }
}

@Composable
private fun CircleIconButton(icon: ImageVector, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .shadow(2.dp, CircleShape)
            .clip(CircleShape)
            .background(CardWhite)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = Ink, modifier = Modifier.size(21.dp))
    }
}

@Composable
private fun ScreenTitleBar(
    title: String,
    onBack: () -> Unit,
    trailing: @Composable () -> Unit = {}
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircleIconButton(icon = Icons.Filled.ArrowBack, onClick = onBack)
        Spacer(Modifier.width(12.dp))
        Text(
            title, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold,
            color = Ink, modifier = Modifier.weight(1f)
        )
        trailing()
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
        ScreenTitleBar(title = "Email", onBack = onBack) {
            OutlinedButton(
                onClick = { onReply(detail) },
                shape = RoundedCornerShape(50)
            ) {
                Icon(
                    Icons.Filled.Send, contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Balas", fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(12.dp))
        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(24.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(18.dp)) {
                Text(
                    detail.subject, fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold, color = Ink
                )
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(
                        label = senderName(detail.from),
                        colorKey = senderName(detail.from) + detail.accountEmail,
                        sizeDp = 44
                    )
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            senderName(detail.from), fontWeight = FontWeight.Bold,
                            fontSize = 15.sp, color = Ink, maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            detail.from, fontSize = 12.5.sp, color = InkSoft,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        relativeTime(detail.dateMillis),
                        fontSize = 12.5.sp, color = InkSoft
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text("Ke: ${detail.to}", fontSize = 13.sp, color = InkSoft)
                if (detail.cc.isNotBlank()) {
                    Text("Cc: ${detail.cc}", fontSize = 13.sp, color = InkSoft)
                }
                Text(
                    "Akun: ${detail.accountEmail}  •  ${formatDate(detail.dateMillis)}",
                    fontSize = 13.sp, color = InkSoft
                )
                detail.otpCode?.let { code ->
                    Spacer(Modifier.height(14.dp))
                    OtpRow(code = code, onCopyOtp = onCopyOtp)
                }
                Spacer(Modifier.height(16.dp))
                if (loadingDetail) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp))
                        Text("  Membuka email...", color = InkSoft)
                    }
                } else if (detail.textBody.isNotBlank()) {
                    SelectionContainer {
                        Text(detail.textBody, fontSize = 15.sp, color = Ink)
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
                    Text("(isi email kosong)", color = InkSoft)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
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
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenTitleBar(title = "Tulis Email", onBack = onBack)
        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(24.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (state.accounts.size > 1) {
                    Text("Kirim dari akun:", color = Ink, fontWeight = FontWeight.Bold)
                    state.accounts.forEach { acc ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { accountId = acc.id }
                                .padding(vertical = 4.dp)
                        ) {
                            Checkbox(
                                checked = account?.id == acc.id,
                                onCheckedChange = { accountId = acc.id }
                            )
                            Avatar(label = acc.displayName, colorKey = acc.email, sizeDp = 34)
                            Spacer(Modifier.width(10.dp))
                            Text(acc.email, color = Ink)
                        }
                    }
                } else if (account != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(label = account.displayName, colorKey = account.email, sizeDp = 36)
                        Spacer(Modifier.width(10.dp))
                        Text("Kirim dari: ${account.email}", color = Ink)
                    }
                }
                OutlinedTextField(
                    value = to, onValueChange = { to = it },
                    label = { Text("Kepada") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = cc, onValueChange = { cc = it },
                    label = { Text("Cc (boleh kosong)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = subject, onValueChange = { subject = it },
                    label = { Text("Subjek") }, singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = body, onValueChange = { body = it },
                    label = { Text("Isi email") },
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().height(220.dp)
                )
            }
        }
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
            shape = RoundedCornerShape(50),
            modifier = Modifier.fillMaxWidth().height(56.dp)
        ) {
            Icon(Icons.Filled.Send, contentDescription = null, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (sending) "Mengirim..." else "Kirim",
                fontSize = 17.sp, fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(10.dp))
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
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenTitleBar(
            title = if (existing == null) "Tambah Akun" else "Ganti App Password",
            onBack = onBack
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(22.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(16.dp)) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(BlueGradient),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Lock, contentDescription = null,
                        tint = Color.White, modifier = Modifier.size(21.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    "Isi alamat Gmail dan App Password 16 digit dari " +
                        "pengaturan Google (Verifikasi 2 Langkah harus aktif " +
                        "dulu). App Password langsung ditempel di sini saja, " +
                        "jangan dikirim lewat chat ke siapa pun. Di aplikasi " +
                        "ini dia tersimpan terenkripsi.",
                    color = Ink, fontSize = 14.sp,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(24.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Nama tampilan (boleh kosong)") }, singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = email, onValueChange = { email = it },
                    label = { Text("Alamat Gmail") }, singleLine = true,
                    enabled = existing == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = appPassword, onValueChange = { appPassword = it },
                    label = { Text("App Password 16 digit") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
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
            shape = RoundedCornerShape(50),
            modifier = Modifier.fillMaxWidth().height(56.dp)
        ) {
            Text(
                if (testing) "Mengetes koneksi ke Gmail..." else "Tes & Simpan",
                fontSize = 17.sp, fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(10.dp))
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
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenTitleBar(title = "Backup", onBack = onBack)
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF3D6)),
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(Modifier.padding(16.dp)) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFFE1A8)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.Lock, contentDescription = null,
                        tint = OtpInk, modifier = Modifier.size(21.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    "File backup berisi kunci (App Password) semua akun " +
                        "emailmu, terenkripsi password buatanmu. Siapa pun " +
                        "yang dapat file dan passwordnya bisa membaca " +
                        "emailmu. Simpan file dan password di tempat " +
                        "berbeda. Lupa password = file tidak bisa dibuka." +
                        "\n\nFormat file sama persis di Gmailpisu, " +
                        "Gmailpisu 2, dan Gmailpisu Desktop: backup dari " +
                        "satu aplikasi bisa diimport ke aplikasi lainnya.",
                    color = Ink, fontSize = 14.sp,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(24.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "Export backup (${state.accounts.size} akun)",
                    fontWeight = FontWeight.ExtraBold, color = Ink, fontSize = 16.sp
                )
                OutlinedTextField(
                    value = exportPassword, onValueChange = { exportPassword = it },
                    label = { Text("Password backup (min. 8 karakter)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = exportConfirm, onValueChange = { exportConfirm = it },
                    label = { Text("Ulangi password backup") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        if (state.accounts.isEmpty()) {
                            onError("Belum ada akun untuk dibackup.")
                            return@Button
                        }
                        if (exportPassword.length < Crypto.MIN_PASSWORD_LENGTH) {
                            onError(
                                "Password backup minimal " +
                                    "${Crypto.MIN_PASSWORD_LENGTH} karakter."
                            )
                            return@Button
                        }
                        if (exportPassword != exportConfirm) {
                            onError("Password backup dan ulangannya tidak sama.")
                            return@Button
                        }
                        working = true
                        scope.launch {
                            try {
                                val text = withContext(Dispatchers.IO) {
                                    Crypto.exportBackup(state, exportPassword)
                                }
                                onExportReady(text)
                            } catch (e: Exception) {
                                onError(e.message ?: "Export gagal")
                            }
                            working = false
                        }
                    },
                    enabled = !working,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                ) {
                    Text("Export Backup", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = CardWhite),
            shape = RoundedCornerShape(24.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "Import backup",
                    fontWeight = FontWeight.ExtraBold, color = Ink, fontSize = 16.sp
                )
                OutlinedButton(
                    onClick = onPickImport,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                ) {
                    Text(
                        if (importUri == null) "Pilih File Backup"
                        else "File dipilih, tap untuk ganti",
                        fontWeight = FontWeight.Bold
                    )
                }
                OutlinedTextField(
                    value = importPassword, onValueChange = { importPassword = it },
                    label = { Text("Password backup") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = replacePasswords,
                        onCheckedChange = { replacePasswords = it }
                    )
                    Text(
                        "Ganti App Password akun yang sama dengan yang dari " +
                            "file (kalau tidak dicentang, yang di HP ini " +
                            "dipertahankan)",
                        color = Ink, fontSize = 13.5.sp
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
                                val (merged, result) = withContext(Dispatchers.IO) {
                                    val text = context.contentResolver
                                        .openInputStream(uri)?.use { input ->
                                            input.readBytes().toString(Charsets.UTF_8)
                                        } ?: throw IllegalStateException(
                                            "File tidak bisa dibaca"
                                        )
                                    val payload =
                                        Crypto.importBackup(text, importPassword)
                                    Crypto.merge(state, payload, replacePasswords)
                                }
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
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth().height(54.dp)
                ) {
                    Text("Import Backup", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}
