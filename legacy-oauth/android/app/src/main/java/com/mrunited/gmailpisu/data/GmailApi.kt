package com.mrunited.gmailpisu.data

import org.json.JSONArray
import org.json.JSONObject

class GmailApi(private val backend: Backend) {
    private data class Cached(val token: String, val expiresAt: Long)
    private val cache = HashMap<String, Cached>()

    fun invalidate(accountId: String) { cache.remove(accountId) }

    private fun accessToken(account: Account, force: Boolean = false): String {
        val cached = cache[account.id]
        if (!force && cached != null && cached.expiresAt > System.currentTimeMillis() + 60_000L) {
            return cached.token
        }
        val (token, expiry) = backend.refresh(account.refreshToken)
        cache[account.id] = Cached(token, expiry)
        return token
    }

    fun checkToken(account: Account) {
        accessToken(account, force = true)
    }

    private fun call(
        account: Account,
        method: String,
        path: String,
        body: JSONObject? = null
    ): JSONObject {
        val url = "https://gmail.googleapis.com/gmail/v1/users/me$path"
        return try {
            Http.request(method, url, body, accessToken(account))
        } catch (e: ApiException) {
            if (e.status == 401) {
                invalidate(account.id)
                Http.request(method, url, body, accessToken(account, force = true))
            } else throw e
        }
    }

    fun listLabels(account: Account): List<MailLabel> {
        val o = call(account, "GET", "/labels")
        val arr = o.optJSONArray("labels") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val l = arr.optJSONObject(i) ?: continue
                if (l.optString("type") == "user") {
                    add(MailLabel(l.optString("id"), l.optString("name")))
                }
            }
        }.sortedBy { it.name.lowercase() }
    }

    fun listMessages(
        account: Account,
        labelId: String?,
        query: String,
        maxResults: Int = 30
    ): List<MailMessage> {
        val params = mutableListOf("maxResults=$maxResults")
        if (query.isNotBlank()) params += "q=${Http.encode(query.trim())}"
        if (labelId != null) params += "labelIds=${Http.encode(labelId)}"
        if (labelId == null || labelId == "TRASH" || labelId == "SPAM") {
            params += "includeSpamTrash=true"
        }
        val o = call(account, "GET", "/messages?${params.joinToString("&")}")
        val arr = o.optJSONArray("messages") ?: JSONArray()
        val ids = buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }?.let { add(it) }
            }
        }
        return ids.map { id -> getMessage(account, id, full = false) }
    }

    fun getMessage(account: Account, id: String, full: Boolean): MailMessage {
        val path = if (full) {
            "/messages/${Http.encode(id)}?format=full"
        } else {
            "/messages/${Http.encode(id)}?format=metadata" +
                "&metadataHeaders=From&metadataHeaders=To&metadataHeaders=Cc" +
                "&metadataHeaders=Subject&metadataHeaders=Date" +
                "&metadataHeaders=Message-ID&metadataHeaders=References"
        }
        return Mime.parse(account, call(account, "GET", path), full)
    }

    fun modify(account: Account, id: String, add: List<String>, remove: List<String>) {
        val body = JSONObject()
            .put("addLabelIds", JSONArray(add))
            .put("removeLabelIds", JSONArray(remove))
        call(account, "POST", "/messages/${Http.encode(id)}/modify", body)
    }

    fun trash(account: Account, id: String) {
        call(account, "POST", "/messages/${Http.encode(id)}/trash")
    }

    fun send(account: Account, draft: DraftData) {
        val body = JSONObject().put("raw", Mime.buildRaw(account.email, draft, account.signature))
        draft.threadId?.let { body.put("threadId", it) }
        call(account, "POST", "/messages/send", body)
    }

    fun createDraft(account: Account, draft: DraftData) {
        val message = JSONObject().put("raw", Mime.buildRaw(account.email, draft, account.signature))
        draft.threadId?.let { message.put("threadId", it) }
        call(account, "POST", "/drafts", JSONObject().put("message", message))
    }

    fun downloadAttachment(account: Account, messageId: String, attachmentId: String): ByteArray {
        val o = call(
            account, "GET",
            "/messages/${Http.encode(messageId)}/attachments/${Http.encode(attachmentId)}"
        )
        return Mime.decodeBase64Url(o.optString("data"))
    }
}
