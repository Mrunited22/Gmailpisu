package com.mrunited.gmailpisu.data

import jakarta.mail.AuthenticationFailedException
import jakarta.mail.FetchProfile
import jakarta.mail.Flags
import jakarta.mail.Folder
import jakarta.mail.Message
import jakarta.mail.MessagingException
import jakarta.mail.Multipart
import jakarta.mail.Part
import jakarta.mail.Session
import jakarta.mail.Store
import jakarta.mail.Transport
import jakarta.mail.UIDFolder
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Properties

/**
 * Klien IMAP/SMTP Gmail memakai Angus Mail (implementasi Jakarta Mail,
 * lisensi EPL-2.0, jalan di Android). Login memakai App Password,
 * bukan password utama dan bukan OAuth.
 *
 * Kecepatan (v1.1.0):
 * - Koneksi IMAP dipakai ulang antar operasi berurutan per akun
 *   (pool kecil, maksimal 4 akun), jadi handshake TLS + login tidak
 *   diulang tiap refresh/buka email. Koneksi idle > 90 detik atau
 *   saat aplikasi ke background ditutup; koneksi yang error dibuang
 *   dan operasi berikutnya menyambung baru.
 * - Satu Session dipakai bersama, bukan dibuat baru tiap koneksi.
 * - Header ditarik batch (ENVELOPE/FLAGS/UID saja), isi teks hanya
 *   untuk email calon OTP dan dibatasi ukurannya; bagian HTML dan
 *   lampiran tidak ikut ditarik saat menampilkan daftar.
 * - Auto-refresh bisa cek sidik jari inbox (jumlah + UID terakhir)
 *   dulu; kalau tidak berubah, tidak ada tarikan email sama sekali.
 *
 * App Password tidak pernah ditulis ke log.
 */
object ImapClient {
    private const val IMAP_HOST = "imap.gmail.com"
    private const val SMTP_HOST = "smtp.gmail.com"

    /**
     * Pilihan jumlah email terakhir yang diambil per akun.
     * User memilih sendiri di aplikasi; tidak dipatok.
     */
    val FETCH_OPTIONS = listOf(1, 2, 3, 5, 10, 20, 50)

    /** Default awal kecil supaya pertama buka langsung ringan. */
    const val DEFAULT_FETCH_COUNT = 5

    /** Batas "Muat lebih banyak" per akun. */
    const val MAX_MESSAGES = 100

    /** Isi teks (cuplikan + deteksi OTP) maksimal untuk 10 email per tarikan. */
    const val BODY_FOR_OTP = 10

    /** Koneksi idle lebih lama dari ini ditutup dan disambung ulang. */
    private const val IDLE_CLOSE_MS = 90_000L

    /** Pool koneksi maksimal sekian akun; yang paling lama idle dibuang. */
    private const val MAX_POOLED = 4

    /** Isi teks untuk daftar dibatasi segini; cukup untuk cuplikan + OTP. */
    private const val LIST_TEXT_MAX_CHARS = 8_000

    class MailException(message: String) : Exception(message)

    // Session dibuat sekali (malas, saat pertama dipakai) dan dipakai
    // bersama semua koneksi IMAP.
    private val imapSession: Session by lazy {
        val props = Properties().apply {
            put("mail.store.protocol", "imaps")
            put("mail.imaps.host", IMAP_HOST)
            put("mail.imaps.port", "993")
            put("mail.imaps.ssl.enable", "true")
            put("mail.imaps.connectiontimeout", "10000")
            put("mail.imaps.timeout", "30000")
            // Tarik isi email per potongan, jangan unduh utuh sekaligus;
            // email besar tidak menahan daftar.
            put("mail.imaps.partialfetch", "true")
            put("mail.imaps.fetchsize", "16384")
            // Membaca isi tidak menandai email sebagai sudah dibaca.
            put("mail.imaps.peek", "true")
        }
        Session.getInstance(props)
    }

    private class Pooled(val store: Store, var lastUsedMs: Long)

    private val poolLock = Any()
    private val pool = HashMap<String, Pooled>()
    private val accountLocks = HashMap<String, Mutex>()

    private fun poolKey(account: Account): String =
        account.id + "|" + account.email + "|" + account.appPassword.hashCode()

    private fun lockFor(key: String): Mutex = synchronized(poolLock) {
        accountLocks.getOrPut(key) { Mutex() }
    }

    private fun connectNew(account: Account): Store {
        val store = imapSession.getStore("imaps")
        try {
            store.connect(IMAP_HOST, 993, account.email, account.appPassword)
        } catch (e: AuthenticationFailedException) {
            runCatching { store.close() }
            throw MailException(
                "Google menolak login untuk ${account.email}. Periksa: " +
                    "App Password benar (16 digit), Verifikasi 2 Langkah aktif, " +
                    "dan IMAP aktif di pengaturan Gmail."
            )
        } catch (e: MessagingException) {
            runCatching { store.close() }
            throw MailException("Tidak bisa terhubung ke Gmail: ${e.message ?: "jaringan bermasalah"}")
        }
        return store
    }

    private fun evict(key: String) {
        val pooled = synchronized(poolLock) { pool.remove(key) }
        if (pooled != null) runCatching { pooled.store.close() }
    }

    /**
     * Jalankan [block] memakai koneksi akun yang masih hidup bila ada,
     * atau sambung baru. Satu akun hanya satu operasi bersamaan
     * (Store Angus tidak aman dipakai dua thread sekaligus); akun
     * berbeda tetap jalan paralel. Koneksi yang kena error jaringan
     * dibuang dari pool supaya tidak dipakai lagi dalam keadaan rusak.
     */
    private suspend fun <T> withStore(
        account: Account,
        block: suspend (Store) -> T
    ): T {
        val key = poolKey(account)
        return lockFor(key).withLock {
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                var pooled = synchronized(poolLock) { pool[key] }
                if (pooled != null &&
                    (!pooled.store.isConnected || now - pooled.lastUsedMs > IDLE_CLOSE_MS)
                ) {
                    evict(key)
                    pooled = null
                }
                if (pooled == null) {
                    // Jaga pool tetap kecil di HP lemah.
                    synchronized(poolLock) {
                        while (pool.size >= MAX_POOLED) {
                            val oldest = pool.entries.minByOrNull { it.value.lastUsedMs }
                                ?: break
                            pool.remove(oldest.key)
                            runCatching { oldest.value.store.close() }
                        }
                    }
                    pooled = Pooled(connectNew(account), now)
                    synchronized(poolLock) { pool[key] = pooled }
                }
                try {
                    val result = block(pooled.store)
                    pooled.lastUsedMs = System.currentTimeMillis()
                    result
                } catch (e: MessagingException) {
                    evict(key)
                    throw e
                }
            }
        }
    }

    /**
     * Tutup semua koneksi pool. Dipanggil saat aplikasi ke background
     * supaya tidak menahan koneksi/baterai. Jalan di thread terpisah
     * karena menutup koneksi bisa menyentuh jaringan.
     */
    fun closeIdleConnections() {
        val pooled = synchronized(poolLock) {
            val all = pool.values.toList()
            pool.clear()
            all
        }
        if (pooled.isEmpty()) return
        Thread {
            pooled.forEach { runCatching { it.store.close() } }
        }.start()
    }

    /** Uji koneksi + login. Dipakai saat menambah akun. */
    suspend fun testConnection(account: Account): Unit = withStore(account) { store ->
        val inbox = store.getFolder("INBOX")
        if (!inbox.exists()) throw MailException("Folder INBOX tidak ditemukan di akun ini.")
        // Koneksi hasil tes tetap di pool: inbox pertama langsung
        // memakai koneksi yang sama, tanpa login ulang.
    }

    /** Satu halaman inbox + info masih ada email lebih lama atau tidak. */
    data class InboxPage(
        val messages: List<MailMessage>,
        val hasMore: Boolean,
        val totalCount: Int,
        /** Sidik jari inbox "jumlah:UIDterakhir" untuk cek perubahan murah. */
        val fingerprint: String = "",
        /** True bila [knownFingerprint] sama: tidak ada email baru, daftar lama tetap. */
        val unchanged: Boolean = false
    )

    /**
     * Tarik satu halaman email, terbaru dulu.
     *
     * [offset] = berapa email terbaru yang dilewati (0 = halaman pertama,
     * sejumlah pilihan user = halaman "Muat lebih banyak" berikutnya).
     * [onHeaders] dipanggil begitu header (pengirim, subjek, tanggal)
     * selesai ditarik batch, SEBELUM isi teks diambil, supaya daftar
     * langsung tampil dan cuplikan/OTP menyusul.
     * Isi teks hanya ditarik untuk maksimal [bodyLimit] email yang
     * belum dibaca atau termasuk 3 terbaru (calon OTP), bukan semuanya.
     * Bila [knownFingerprint] terisi dan inbox tidak berubah sejak
     * sidik jari itu, hasilnya [InboxPage.unchanged] tanpa menarik
     * email apa pun (untuk auto-refresh yang hemat).
     */
    suspend fun fetchInboxPage(
        account: Account,
        offset: Int = 0,
        pageSize: Int = DEFAULT_FETCH_COUNT,
        bodyLimit: Int = BODY_FOR_OTP,
        knownFingerprint: String = "",
        onHeaders: (suspend (List<MailMessage>) -> Unit)? = null
    ): InboxPage = try {
        withStore(account) { store ->
            val folder = store.getFolder("INBOX")
            folder.open(Folder.READ_ONLY)
            try {
                val count = folder.messageCount
                val uidFolder = folder as UIDFolder
                val maxUid = if (count > 0) {
                    runCatching { uidFolder.getUID(folder.getMessage(count)) }
                        .getOrDefault(0L)
                } else {
                    0L
                }
                val fingerprint = "$count:$maxUid"
                if (offset == 0 && knownFingerprint.isNotBlank() &&
                    knownFingerprint == fingerprint
                ) {
                    return@withStore InboxPage(
                        messages = emptyList(),
                        hasMore = false,
                        totalCount = count,
                        fingerprint = fingerprint,
                        unchanged = true
                    )
                }
                if (count == 0 || offset >= count) {
                    return@withStore InboxPage(
                        emptyList(), hasMore = false, totalCount = count,
                        fingerprint = fingerprint
                    )
                }
                val end = count - offset
                val start = maxOf(1, end - pageSize + 1)
                val messages = folder.getMessages(start, end)
                val profile = FetchProfile().apply {
                    add(FetchProfile.Item.ENVELOPE)
                    add(FetchProfile.Item.FLAGS)
                    add(UIDFolder.FetchProfileItem.UID)
                }
                folder.fetch(messages, profile)
                val ordered = messages.reversed()
                fun headerOf(msg: Message): MailMessage {
                    val subject = msg.subject ?: "(tanpa subjek)"
                    return MailMessage(
                        accountId = account.id,
                        accountEmail = account.email,
                        uid = runCatching { uidFolder.getUID(msg) }.getOrDefault(0L),
                        from = msg.from?.joinToString(", ") { it.toString() } ?: "",
                        subject = subject,
                        dateMillis = msg.sentDate?.time ?: msg.receivedDate?.time ?: 0L,
                        unread = !msg.isSet(Flags.Flag.SEEN),
                        otpCode = Otp.detect(subject, "")
                    )
                }
                val headers = ordered.map { headerOf(it) }
                // Tampilkan daftar dulu; isi teks menyusul di bawah.
                onHeaders?.invoke(headers)
                var bodiesTaken = 0
                val full = ordered.mapIndexed { index, msg ->
                    val header = headers[index]
                    val wantBody = bodyLimit > 0 && bodiesTaken < bodyLimit &&
                        (header.unread || index < 3)
                    if (!wantBody) {
                        header
                    } else {
                        bodiesTaken++
                        // Untuk daftar cukup teks polos terbatas;
                        // HTML dan lampiran tidak ikut ditarik.
                        val text = runCatching {
                            extractBody(msg, needHtml = false, maxChars = LIST_TEXT_MAX_CHARS).first
                        }.getOrDefault("")
                        header.copy(
                            snippet = Mime.snippetOf(text),
                            textBody = text,
                            otpCode = Otp.detect(header.subject, text)
                        )
                    }
                }
                InboxPage(
                    messages = full,
                    hasMore = start > 1 && offset + full.size < MAX_MESSAGES,
                    totalCount = count,
                    fingerprint = fingerprint
                )
            } finally {
                runCatching { folder.close(false) }
            }
        }
    } catch (e: MailException) {
        throw e
    } catch (e: MessagingException) {
        throw MailException("Gagal mengambil email: ${e.message ?: "kesalahan jaringan"}")
    }

    /** Ambil isi lengkap satu email dan tandai sudah dibaca. */
    suspend fun fetchDetail(account: Account, summary: MailMessage): MailMessage = try {
        withStore(account) { store ->
            val folder = store.getFolder("INBOX")
            folder.open(Folder.READ_WRITE)
            try {
                val uidFolder = folder as UIDFolder
                val msg = uidFolder.getMessageByUID(summary.uid)
                    ?: throw MailException("Email tidak ditemukan lagi di server.")
                val (text, html) = extractBody(msg, needHtml = true)
                runCatching { msg.setFlag(Flags.Flag.SEEN, true) }
                summary.copy(
                    to = msg.getRecipients(Message.RecipientType.TO)
                        ?.joinToString(", ") { it.toString() } ?: summary.to,
                    cc = msg.getRecipients(Message.RecipientType.CC)
                        ?.joinToString(", ") { it.toString() } ?: "",
                    textBody = text,
                    htmlBody = html,
                    snippet = Mime.snippetOf(text),
                    unread = false,
                    messageIdHeader = msg.getHeader("Message-ID")?.firstOrNull() ?: "",
                    references = msg.getHeader("References")?.firstOrNull() ?: "",
                    otpCode = Otp.detect(summary.subject, text.ifBlank {
                        Mime.htmlToPlainText(html)
                    })
                )
            } finally {
                runCatching { folder.close(false) }
            }
        }
    } catch (e: MailException) {
        throw e
    } catch (e: MessagingException) {
        throw MailException("Gagal membuka email: ${e.message ?: "kesalahan jaringan"}")
    }

    /** Kirim email lewat SMTP Gmail dengan App Password yang sama. */
    suspend fun send(
        account: Account,
        to: String,
        cc: String,
        subject: String,
        body: String,
        inReplyTo: String = "",
        references: String = ""
    ): Unit = withContext(Dispatchers.IO) {
        val props = Properties().apply {
            put("mail.smtp.host", SMTP_HOST)
            put("mail.smtp.port", "465")
            put("mail.smtp.auth", "true")
            put("mail.smtp.ssl.enable", "true")
            put("mail.smtp.connectiontimeout", "10000")
            put("mail.smtp.timeout", "30000")
        }
        val session = Session.getInstance(props, object : jakarta.mail.Authenticator() {
            override fun getPasswordAuthentication() =
                jakarta.mail.PasswordAuthentication(account.email, account.appPassword)
        })
        try {
            val msg = MimeMessage(session).apply {
                setFrom(InternetAddress(account.email, account.name.ifBlank { null }, "UTF-8"))
                setRecipients(Message.RecipientType.TO, InternetAddress.parse(to))
                if (cc.isNotBlank()) {
                    setRecipients(Message.RecipientType.CC, InternetAddress.parse(cc))
                }
                setSubject(subject, "UTF-8")
                val fullBody = if (account.signature.isBlank()) body
                else body + "\n\n" + account.signature
                setText(fullBody, "UTF-8")
                if (inReplyTo.isNotBlank()) setHeader("In-Reply-To", inReplyTo)
                val refs = listOf(references, inReplyTo).filter { it.isNotBlank() }
                    .joinToString(" ")
                if (refs.isNotBlank()) setHeader("References", refs)
            }
            Transport.send(msg)
        } catch (e: AuthenticationFailedException) {
            throw MailException(
                "Google menolak kirim email dari ${account.email}. " +
                    "Periksa App Password dan Verifikasi 2 Langkah."
            )
        } catch (e: MessagingException) {
            throw MailException("Gagal mengirim email: ${e.message ?: "kesalahan jaringan"}")
        }
    }

    /**
     * Ambil (teks, html) dari sebuah Part/Multipart secara rekursif.
     * Lampiran dilewati. Bila [needHtml] false, bagian HTML tidak
     * ditarik sama sekali (cukup teks untuk cuplikan/OTP di daftar).
     * Teks dipotong di [maxChars] supaya email raksasa tidak berat.
     */
    private fun extractBody(
        part: Part,
        needHtml: Boolean,
        maxChars: Int = Int.MAX_VALUE
    ): Pair<String, String> {
        var text = ""
        var html = ""
        fun walk(p: Part) {
            if (text.isNotEmpty() && (!needHtml || html.isNotEmpty())) return
            if (Part.ATTACHMENT.equals(p.disposition, ignoreCase = true)) return
            val type = p.contentType.lowercase()
            when {
                type.startsWith("text/plain") -> {
                    if (text.isEmpty()) {
                        text = runCatching { p.content as? String ?: "" }
                            .getOrDefault("")
                            .take(maxChars)
                    }
                }
                type.startsWith("text/html") -> {
                    if (needHtml && html.isEmpty()) {
                        html = runCatching { p.content as? String ?: "" }
                            .getOrDefault("")
                    }
                }
                type.startsWith("multipart/") -> {
                    val mp = runCatching { p.content as? Multipart }.getOrNull() ?: return
                    for (i in 0 until mp.count) walk(mp.getBodyPart(i))
                }
            }
        }
        walk(part)
        return text to html
    }
}
