package com.mrunited.gmailpisu.data

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class ApiException(val status: Int, message: String) : Exception(message)

object Http {
    fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    fun normalizeBackend(url: String): String {
        var u = url.trim().trimEnd('/')
        if (u.isNotBlank() && !u.startsWith("https://") && !u.startsWith("http://")) u = "https://$u"
        return u
    }

    fun request(
        method: String,
        url: String,
        jsonBody: JSONObject? = null,
        bearer: String? = null
    ): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20000
            readTimeout = 30000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Cache-Control", "no-store")
            if (bearer != null) setRequestProperty("Authorization", "Bearer $bearer")
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (jsonBody != null) {
                conn.outputStream.use { it.write(jsonBody.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { r -> r.readText() }
            } ?: ""
            if (status !in 200..299) {
                throw ApiException(status, friendlyError(status, text))
            }
            if (text.isBlank()) return JSONObject()
            return try {
                JSONObject(text)
            } catch (e: Exception) {
                throw ApiException(status, "Respons server tidak dikenal")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun friendlyError(status: Int, body: String): String {
        val parsed = try {
            val o = JSONObject(body)
            val err = o.optJSONObject("error")
            when {
                err != null -> err.optString("message").ifBlank { err.optString("status") }
                o.optString("error").isNotBlank() -> o.optString("error")
                o.optString("message").isNotBlank() -> o.optString("message")
                else -> ""
            }
        } catch (e: Exception) {
            ""
        }
        val detail = parsed.take(220)
        return when {
            status == 401 || status == 403 ->
                "Izin/token ditolak ($status)${if (detail.isNotBlank()) ": $detail" else ""}. Hubungkan ulang akun bila perlu."
            status == 404 -> "Endpoint tidak ditemukan (404). Periksa URL backend."
            status >= 500 -> "Server bermasalah ($status)${if (detail.isNotBlank()) ": $detail" else ""}"
            detail.isNotBlank() -> "Gagal ($status): $detail"
            else -> "Gagal ($status)"
        }
    }
}
