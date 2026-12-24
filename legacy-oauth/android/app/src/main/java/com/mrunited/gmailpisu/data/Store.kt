package com.mrunited.gmailpisu.data

import android.content.Context
import org.json.JSONObject
import java.io.File

class Store(context: Context) {
    private val file = File(context.filesDir, "gmailpisu-state.bin")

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
        val tmp = File(file.parentFile, "gmailpisu-state.tmp")
        tmp.writeBytes(Crypto.encryptLocal(plain))
        if (!tmp.renameTo(file)) {
            file.writeBytes(tmp.readBytes())
            tmp.delete()
        }
    }
}
