package com.mrunited.gmailpisu.data

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.Charset
import java.util.UUID

object Mime {
    fun decodeBase64Url(data: String): ByteArray {
        if (data.isBlank()) return ByteArray(0)
        var normalized = data.trim().replace('-', '+').replace('_', '/')
        val remainder = normalized.length % 4
        if (remainder != 0) normalized += "=".repeat(4 - remainder)
        return Base64.decode(normalized, Base64.NO_WRAP)
    }

    fun encodeBase64Url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun headers(payload: JSONObject?): Map<String, String> {
        val arr = payload?.optJSONArray("headers") ?: return emptyMap()
        val map = LinkedHashMap<String, String>()
        for (i in 0 until arr.length()) {
            val h = arr.optJSONObject(i) ?: continue
            map[h.optString("name").lowercase()] = h.optString("value")
        }
        return map
    }

    fun parse(account: Account, o: JSONObject, full: Boolean): MailMessage {
        val payload = o.optJSONObject("payload")
        val h = headers(payload)
        var text = ""
        var html = ""
        val attachments = mutableListOf<AttachmentMeta>()

        fun charsetOf(mimeType: String): Charset {
            val m = Regex("charset=([^;\\s\"]+)", RegexOption.IGNORE_CASE).find(mimeType)
            val name = m?.groupValues?.get(1)?.trim('"') ?: "UTF-8"
            return try { Charset.forName(name) } catch (e: Exception) { Charsets.UTF_8 }
        }

        fun walk(part: JSONObject?) {
            if (part == null) return
            val mime = part.optString("mimeType")
            val filename = part.optString("filename")
            val body = part.optJSONObject("body")
            val attachmentId = body?.optString("attachmentId") ?: ""
            val data = body?.optString("data") ?: ""
            if (filename.isNotBlank() && attachmentId.isNotBlank()) {
                attachments += AttachmentMeta(
                    filename = filename,
                    mimeType = mime.ifBlank { "application/octet-stream" },
                    attachmentId = attachmentId,
                    size = body?.optLong("size", 0L) ?: 0L
                )
            } else if (data.isNotBlank()) {
                val decoded = try {
                    String(decodeBase64Url(data), charsetOf(mime))
                } catch (e: Exception) { "" }
                when {
                    mime.startsWith("text/plain") && text.isBlank() -> text = decoded
                    mime.startsWith("text/html") && html.isBlank() -> html = decoded
                }
            }
            val parts = part.optJSONArray("parts")
            if (parts != null) for (i in 0 until parts.length()) walk(parts.optJSONObject(i))
        }
        if (full) walk(payload) else {
            // Metadata response still carries attachment filenames in parts sometimes.
            walk(payload)
            text = ""; html = ""
        }

        val labelArr = o.optJSONArray("labelIds") ?: JSONArray()
        val labels = buildList {
            for (i in 0 until labelArr.length()) add(labelArr.optString(i))
        }
        return MailMessage(
            accountId = account.id,
            accountEmail = account.email,
            id = o.optString("id"),
            threadId = o.optString("threadId"),
            labelIds = labels,
            snippet = decodeEntities(o.optString("snippet")),
            from = h["from"] ?: "",
            to = h["to"] ?: "",
            cc = h["cc"] ?: "",
            subject = h["subject"]?.ifBlank { "(tanpa subjek)" } ?: "(tanpa subjek)",
            dateHeader = h["date"] ?: "",
            internalDate = o.optString("internalDate").toLongOrNull() ?: 0L,
            messageIdHeader = h["message-id"] ?: "",
            references = h["references"] ?: "",
            textBody = text,
            htmlBody = html,
            attachments = attachments
        )
    }

    fun decodeEntities(s: String): String = s
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
        .replace("&amp;", "&")

    private fun headerValue(v: String): String = v.replace("\r", " ").replace("\n", " ").trim()

    private fun encodeHeader(v: String): String {
        val clean = headerValue(v)
        return if (clean.all { it.code in 32..126 }) clean
        else "=?UTF-8?B?${Base64.encodeToString(clean.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)}?="
    }

    fun buildRaw(fromEmail: String, draft: DraftData, signature: String): String {
        val bodyText = if (signature.isNotBlank() && !draft.body.contains(signature)) {
            draft.body.trimEnd() + "\n\n-- \n" + signature
        } else draft.body
        val sb = StringBuilder()
        sb.append("From: ${headerValue(fromEmail)}\r\n")
        sb.append("To: ${headerValue(draft.to)}\r\n")
        if (draft.cc.isNotBlank()) sb.append("Cc: ${headerValue(draft.cc)}\r\n")
        sb.append("Subject: ${encodeHeader(draft.subject)}\r\n")
        if (draft.inReplyTo.isNotBlank()) sb.append("In-Reply-To: ${headerValue(draft.inReplyTo)}\r\n")
        val refs = listOf(draft.references, draft.inReplyTo).filter { it.isNotBlank() }
            .joinToString(" ").trim()
        if (refs.isNotBlank()) sb.append("References: ${headerValue(refs)}\r\n")
        sb.append("MIME-Version: 1.0\r\n")

        if (draft.attachments.isEmpty()) {
            sb.append("Content-Type: text/plain; charset=UTF-8\r\n")
            sb.append("Content-Transfer-Encoding: base64\r\n\r\n")
            sb.append(Base64.encodeToString(bodyText.toByteArray(Charsets.UTF_8), Base64.DEFAULT))
        } else {
            val boundary = "gmailpisu_${UUID.randomUUID().toString().replace("-", "")}"
            sb.append("Content-Type: multipart/mixed; boundary=\"$boundary\"\r\n\r\n")
            sb.append("--$boundary\r\n")
            sb.append("Content-Type: text/plain; charset=UTF-8\r\n")
            sb.append("Content-Transfer-Encoding: base64\r\n\r\n")
            sb.append(Base64.encodeToString(bodyText.toByteArray(Charsets.UTF_8), Base64.DEFAULT))
            sb.append("\r\n")
            for (att in draft.attachments) {
                val safeName = att.filename.replace("\"", "_").replace("\r", "_").replace("\n", "_")
                sb.append("--$boundary\r\n")
                sb.append("Content-Type: ${att.mimeType}; name=\"${encodeHeader(safeName)}\"\r\n")
                sb.append("Content-Disposition: attachment; filename=\"${encodeHeader(safeName)}\"\r\n")
                sb.append("Content-Transfer-Encoding: base64\r\n\r\n")
                sb.append(Base64.encodeToString(att.bytes, Base64.DEFAULT))
                sb.append("\r\n")
            }
            sb.append("--$boundary--\r\n")
        }
        return encodeBase64Url(sb.toString().toByteArray(Charsets.UTF_8))
    }
}
