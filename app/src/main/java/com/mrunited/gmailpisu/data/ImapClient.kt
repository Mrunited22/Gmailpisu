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
import kotlinx.coroutines.withContext
import java.util.Properties

/**
 * Klien IMAP/SMTP Gmail memakai Angus Mail (implementasi Jakarta Mail,
 * lisensi EPL-2.0, jalan di Android). Login memakai App Password,
 * bukan password utama dan bukan OAuth.
 *
 * Satu koneksi per operasi lalu ditutup, supaya ringan di HP lemah.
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

    class MailException(message: String) : Exception(message)

    private fun imapSession(): Session {
        val props = Properties().apply {
            put("mail.store.protocol", "imaps")
            put("mail.imaps.host", IMAP_HOST)
            put("mail.imaps.port", "993")
            put("mail.imaps.ssl.enable", "true")
            put("mail.imaps.connectiontimeout", "15000")
            put("mail.imaps.timeout", "30000")
            put("mail.imaps.partialfetch", "false")
        }
        return Session.getInstance(props)
    }

    private fun connect(account: Account): Store {
        val store = imapSession().getStore("imaps")
        try {
            store.connect(IMAP_HOST, 993, account.email, account.appPassword)
        } catch (e: AuthenticationFailedException) {
            throw MailException(
                "Google menolak login untuk ${account.email}. Periksa: " +
                    "App Password benar (16 digit), Verifikasi 2 Langkah aktif, " +
                    "dan IMAP aktif di pengaturan Gmail."
            )
        } catch (e: MessagingException) {
            throw MailException("Tidak bisa terhubung ke Gmail: ${e.message ?: "jaringan bermasalah"}")
        }
        return store
    }

    /** Uji koneksi + login. Dipakai saat menambah akun. */
    suspend fun testConnection(account: Account): Unit = withContext(Dispatchers.IO) {
        val store = connect(account)
        try {
            val inbox = store.getFolder("INBOX")
            if (!inbox.exists()) throw MailException("Folder INBOX tidak ditemukan di akun ini.")
        } finally {
            runCatching { store.close() }
        }
    }

    /** Satu halaman inbox + info masih ada email lebih lama atau tidak. */
    data class InboxPage(
        val messages: List<MailMessage>,
        val hasMore: Boolean,
        val totalCount: Int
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
     * Satu koneksi, satu kali buka folder, fetch header batch.
     */
    suspend fun fetchInboxPage(
        account: Account,
        offset: Int = 0,
        pageSize: Int = DEFAULT_FETCH_COUNT,
        bodyLimit: Int = BODY_FOR_OTP,
        onHeaders: (suspend (List<MailMessage>) -> Unit)? = null
    ): InboxPage = withContext(Dispatchers.IO) {
        val store = connect(account)
        try {
            val folder = store.getFolder("INBOX")
            folder.open(Folder.READ_ONLY)
            try {
                val count = folder.messageCount
                if (count == 0 || offset >= count) {
                    return@withContext InboxPage(emptyList(), hasMore = false, totalCount = count)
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
                val uidFolder = folder as UIDFolder
                val ordered = messages.reversed()
                fun headerOf(msg: Message): MailMessage {
                    val subject = msg.subject ?: "(tanpa subjek)"
                    return MailMessage(
                        accountId = account.id,
                        accountEmail = account.email,
                        uid = runCatching { uidFolder.getUID(msg) }.getOrDefault(0L),
                        from = msg.from?.joinToString(", ") { it.toString() } ?: "",
                        to = msg.getRecipients(Message.RecipientType.TO)
                            ?.joinToString(", ") { it.toString() } ?: "",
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
                        val text = runCatching { extractBody(msg).first }.getOrDefault("")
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
                    totalCount = count
                )
            } finally {
                runCatching { folder.close(false) }
            }
        } catch (e: MailException) {
            throw e
        } catch (e: MessagingException) {
            throw MailException("Gagal mengambil email: ${e.message ?: "kesalahan jaringan"}")
        } finally {
            runCatching { store.close() }
        }
    }

    /** Ambil isi lengkap satu email dan tandai sudah dibaca. */
    suspend fun fetchDetail(account: Account, summary: MailMessage): MailMessage =
        withContext(Dispatchers.IO) {
            val store = connect(account)
            try {
                val folder = store.getFolder("INBOX")
                folder.open(Folder.READ_WRITE)
                try {
                    val uidFolder = folder as UIDFolder
                    val msg = uidFolder.getMessageByUID(summary.uid)
                        ?: throw MailException("Email tidak ditemukan lagi di server.")
                    val (text, html) = extractBody(msg)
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
            } catch (e: MailException) {
                throw e
            } catch (e: MessagingException) {
                throw MailException("Gagal membuka email: ${e.message ?: "kesalahan jaringan"}")
            } finally {
                runCatching { store.close() }
            }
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
            put("mail.smtp.connectiontimeout", "15000")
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

    /** Ambil (teks, html) dari sebuah Part/Multipart secara rekursif. */
    private fun extractBody(part: Part): Pair<String, String> {
        var text = ""
        var html = ""
        fun walk(p: Part) {
            val type = p.contentType.lowercase()
            when {
                type.startsWith("text/plain") -> {
                    if (text.isEmpty()) text = runCatching { p.content as? String ?: "" }
                        .getOrDefault("")
                }
                type.startsWith("text/html") -> {
                    if (html.isEmpty()) html = runCatching { p.content as? String ?: "" }
                        .getOrDefault("")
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
