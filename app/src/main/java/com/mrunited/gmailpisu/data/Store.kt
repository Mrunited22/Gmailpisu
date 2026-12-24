package com.mrunited.gmailpisu.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class Store(context: Context) {
    private val prefs = context.getSharedPreferences("gmailpisu-prefs", Context.MODE_PRIVATE)
    private val file = File(context.filesDir, "gmailpisu-state.bin")
    private val cacheFile = File(context.filesDir, "gmailpisu-cache.bin")

    fun load(): AppState {
        if (!file.exists()) return AppState()
        return try {
            val plain = Crypto.decryptLocal(file.readBytes())
            AppState.fromJson(JSONObject(String(plain, Charsets.UTF_8)))
        } catch (e: Exception) {
            AppState()
        }
    }

    fun save(state: AppState) {
        val plain = state.toJson().toString().toByteArray(Charsets.UTF_8)
        writeAtomic(file, Crypto.encryptLocal(plain))
    }

    /**
     * Cache tampilan inbox terakhir per akun (header + cuplikan + OTP),
     * supaya membuka aplikasi/inbox lagi langsung tampil sambil refresh
     * jalan di belakang. TIDAK menyimpan App Password, dan file-nya
     * terenkripsi kunci lokal yang sama seperti state.
     * Maksimal 50 email per akun supaya file tetap kecil.
     */
    fun loadCache(): Map<String, List<MailMessage>> {
        if (!cacheFile.exists()) return emptyMap()
        return try {
            val plain = Crypto.decryptLocal(cacheFile.readBytes())
            val root = JSONObject(String(plain, Charsets.UTF_8))
            val result = mutableMapOf<String, List<MailMessage>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val accountId = keys.next()
                val arr = root.optJSONArray(accountId) ?: continue
                val messages = buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        add(
                            MailMessage(
                                accountId = accountId,
                                accountEmail = o.optString("account_email"),
                                uid = o.optLong("uid"),
                                from = o.optString("from"),
                                to = o.optString("to"),
                                subject = o.optString("subject"),
                                snippet = o.optString("snippet"),
                                dateMillis = o.optLong("date_millis"),
                                unread = o.optBoolean("unread"),
                                otpCode = o.optString("otp").ifBlank { null }
                            )
                        )
                    }
                }
                if (messages.isNotEmpty()) result[accountId] = messages
            }
            result
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun saveCache(messagesByAccount: Map<String, List<MailMessage>>) {
        try {
            val root = JSONObject()
            for ((accountId, messages) in messagesByAccount) {
                val arr = JSONArray()
                for (msg in messages.take(50)) {
                    arr.put(
                        JSONObject().apply {
                            put("account_email", msg.accountEmail)
                            put("uid", msg.uid)
                            put("from", msg.from)
                            put("to", msg.to)
                            put("subject", msg.subject)
                            put("snippet", msg.snippet.take(140))
                            put("date_millis", msg.dateMillis)
                            put("unread", msg.unread)
                            put("otp", msg.otpCode ?: "")
                        }
                    )
                }
                if (arr.length() > 0) root.put(accountId, arr)
            }
            val plain = root.toString().toByteArray(Charsets.UTF_8)
            writeAtomic(cacheFile, Crypto.encryptLocal(plain))
        } catch (e: Exception) {
            // Cache gagal disimpan tidak boleh mengganggu aplikasi.
        }
    }

    /**
     * Pilihan jumlah email terakhir yang diambil per akun (1/2/3/5/10/20/50).
     * Disimpan di perangkat saja, tidak masuk file backup, jadi format
     * backup tidak berubah. Default 5 supaya pertama buka ringan.
     */
    fun loadFetchCount(): Int {
        val saved = prefs.getInt("fetch_count", ImapClient.DEFAULT_FETCH_COUNT)
        return if (saved in ImapClient.FETCH_OPTIONS) {
            saved
        } else {
            ImapClient.DEFAULT_FETCH_COUNT
        }
    }

    fun saveFetchCount(count: Int) {
        if (count in ImapClient.FETCH_OPTIONS) {
            prefs.edit().putInt("fetch_count", count).apply()
        }
    }

    fun clearCache() {
        runCatching { cacheFile.delete() }
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(tmp.readBytes())
            tmp.delete()
        }
    }
}
