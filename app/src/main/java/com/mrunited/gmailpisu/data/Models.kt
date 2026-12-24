package com.mrunited.gmailpisu.data

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/**
 * Akun Gmail versi IMAP. Yang disimpan hanya email + App Password
 * (kunci khusus 16 digit dari Google), bukan password utama.
 * App Password tidak pernah ditampilkan di UI/log setelah tersimpan.
 */
data class Account(
    val id: String,
    val email: String,
    val name: String = "",
    val appPassword: String,
    val sortOrder: Int = 0,
    val color: String = "#7FB6E8",
    val signature: String = ""
) {
    val displayName: String get() = name.ifBlank { email }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("email", email); put("name", name)
        put("app_password", appPassword)
        put("sort_order", sortOrder); put("color", color); put("signature", signature)
    }

    companion object {
        fun fromJson(o: JSONObject): Account = Account(
            id = o.optString("id").ifBlank { stableId(o.optString("email")) },
            email = o.optString("email").trim().lowercase(),
            name = o.optString("name"),
            appPassword = o.optString("app_password").replace(" ", ""),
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
    val unifiedInbox: Boolean = true,
    val blockRemoteImages: Boolean = true
)

data class AppState(
    val accounts: List<Account> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val activeAccountId: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("accounts", JSONArray().apply { accounts.forEach { put(it.toJson()) } })
        put("settings", JSONObject().apply {
            put("unified_inbox", settings.unifiedInbox)
            put("block_remote_images", settings.blockRemoteImages)
        })
        put("active_account_id", activeAccountId)
    }

    companion object {
        fun fromJson(o: JSONObject): AppState {
            val arr = o.optJSONArray("accounts") ?: JSONArray()
            val accounts = buildList {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(Account.fromJson(it)) }
            }.filter { it.email.isNotBlank() && it.appPassword.isNotBlank() }
                .sortedBy { it.sortOrder }
            val s = o.optJSONObject("settings") ?: JSONObject()
            return AppState(
                accounts = accounts,
                settings = AppSettings(
                    unifiedInbox = s.optBoolean("unified_inbox", true),
                    blockRemoteImages = s.optBoolean("block_remote_images", true)
                ),
                activeAccountId = o.optString("active_account_id")
            )
        }
    }
}

data class MailMessage(
    val accountId: String,
    val accountEmail: String,
    val uid: Long,
    val from: String,
    val to: String = "",
    val cc: String = "",
    val subject: String,
    val snippet: String = "",
    val dateMillis: Long = 0L,
    val unread: Boolean = false,
    val textBody: String = "",
    val htmlBody: String = "",
    val messageIdHeader: String = "",
    val references: String = "",
    val otpCode: String? = null
)

data class BackupPayload(
    val accounts: List<Account>,
    val settings: AppSettings,
    val exportedAt: String
)

data class MergeResult(val added: Int, val keptLocal: Int, val replaced: Int)
