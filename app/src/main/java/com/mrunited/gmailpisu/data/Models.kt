package com.mrunited.gmailpisu.data

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

data class Account(
    val id: String,
    val email: String,
    val name: String = "",
    val picture: String = "",
    val refreshToken: String,
    val scope: String = "",
    val connectedAt: String = "",
    val sortOrder: Int = 0,
    val color: String = "#7FB6E8",
    val signature: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("email", email); put("name", name); put("picture", picture)
        put("refresh_token", refreshToken); put("scope", scope); put("connected_at", connectedAt)
        put("sort_order", sortOrder); put("color", color); put("signature", signature)
    }
    companion object {
        fun fromJson(o: JSONObject): Account = Account(
            id = o.optString("id").ifBlank { stableId(o.optString("email")) },
            email = o.optString("email"),
            name = o.optString("name"),
            picture = o.optString("picture"),
            refreshToken = o.optString("refresh_token"),
            scope = o.optString("scope"),
            connectedAt = o.optString("connected_at"),
            sortOrder = o.optInt("sort_order", 0),
            color = o.optString("color", "#7FB6E8"),
            signature = o.optString("signature")
        )
        fun stableId(email: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(email.trim().lowercase().toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }.take(32)
        }
        fun newId(): String = UUID.randomUUID().toString()
    }
}

data class AppSettings(
    val unifiedInbox: Boolean = false,
    val blockRemoteImages: Boolean = true
)

data class AppState(
    val backendUrl: String = "",
    val accounts: List<Account> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val pendingClaimSecret: String = "",
    val pendingClaimAt: Long = 0L,
    val activeAccountId: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("backend_url", backendUrl)
        put("accounts", JSONArray().apply { accounts.forEach { put(it.toJson()) } })
        put("settings", JSONObject().apply {
            put("unified_inbox", settings.unifiedInbox)
            put("block_remote_images", settings.blockRemoteImages)
        })
        put("pending_claim_secret", pendingClaimSecret)
        put("pending_claim_at", pendingClaimAt)
        put("active_account_id", activeAccountId)
    }
    companion object {
        fun fromJson(o: JSONObject): AppState {
            val arr = o.optJSONArray("accounts") ?: JSONArray()
            val accounts = buildList {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(Account.fromJson(it)) }
            }.filter { it.email.isNotBlank() && it.refreshToken.isNotBlank() }
                .sortedBy { it.sortOrder }
            val s = o.optJSONObject("settings") ?: JSONObject()
            return AppState(
                backendUrl = o.optString("backend_url"),
                accounts = accounts,
                settings = AppSettings(
                    unifiedInbox = s.optBoolean("unified_inbox", false),
                    blockRemoteImages = s.optBoolean("block_remote_images", true)
                ),
                pendingClaimSecret = o.optString("pending_claim_secret"),
                pendingClaimAt = o.optLong("pending_claim_at", 0L),
                activeAccountId = o.optString("active_account_id")
            )
        }
    }
}

data class AttachmentMeta(
    val filename: String,
    val mimeType: String,
    val attachmentId: String,
    val size: Long = 0L
)

data class MailMessage(
    val accountId: String,
    val accountEmail: String,
    val id: String,
    val threadId: String,
    val labelIds: List<String>,
    val snippet: String,
    val from: String,
    val to: String,
    val cc: String,
    val subject: String,
    val dateHeader: String,
    val internalDate: Long,
    val messageIdHeader: String = "",
    val references: String = "",
    val textBody: String = "",
    val htmlBody: String = "",
    val attachments: List<AttachmentMeta> = emptyList()
) {
    val unread: Boolean get() = "UNREAD" in labelIds
    val starred: Boolean get() = "STARRED" in labelIds
    val hasAttachment: Boolean get() = attachments.isNotEmpty()
}

data class MailLabel(val id: String, val name: String)

data class OutgoingAttachment(val filename: String, val mimeType: String, val bytes: ByteArray)

data class DraftData(
    val to: String = "",
    val cc: String = "",
    val subject: String = "",
    val body: String = "",
    val threadId: String? = null,
    val inReplyTo: String = "",
    val references: String = "",
    val attachments: List<OutgoingAttachment> = emptyList()
)

data class ClaimResult(
    val email: String,
    val name: String,
    val picture: String,
    val refreshToken: String,
    val scope: String,
    val connectedAt: String
)

data class BackupPayload(
    val backendUrl: String,
    val accounts: List<Account>,
    val settings: AppSettings,
    val exportedAt: String
)
