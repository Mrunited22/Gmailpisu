package com.mrunited.gmailpisu.data

import org.json.JSONObject

class Backend(private val baseUrl: String) {
    private val base = Http.normalizeBackend(baseUrl)

    fun health(): JSONObject {
        require(base.isNotBlank()) { "URL backend belum diisi" }
        return Http.request("GET", "$base/health")
    }

    fun oauthStartUrl(claimChallenge: String): String {
        require(base.isNotBlank()) { "URL backend belum diisi" }
        return "$base/oauth/start?platform=android" +
            "&return_uri=${Http.encode("gmailpisu://oauth")}" +
            "&claim_challenge=${Http.encode(claimChallenge)}"
    }

    fun claim(claimCode: String, claimSecret: String): ClaimResult {
        val o = Http.request(
            "POST", "$base/oauth/claim",
            JSONObject().put("claim_code", claimCode).put("claim_secret", claimSecret)
        )
        val refresh = o.optString("refresh_token")
        val email = o.optString("email")
        if (refresh.isBlank() || email.isBlank()) {
            throw IllegalStateException(
                "Google tidak memberikan refresh token. Hubungkan ulang dan setujui izin sampai selesai."
            )
        }
        return ClaimResult(
            email = email,
            name = o.optString("name"),
            picture = o.optString("picture"),
            refreshToken = refresh,
            scope = o.optString("scope"),
            connectedAt = o.optString("connected_at")
        )
    }

    /** Returns access token to expiry epoch millis. */
    fun refresh(refreshToken: String): Pair<String, Long> {
        val o = Http.request(
            "POST", "$base/oauth/refresh",
            JSONObject().put("refresh_token", refreshToken)
        )
        val token = o.optString("access_token")
        if (token.isBlank()) throw IllegalStateException("Backend tidak mengembalikan access token")
        val expiresIn = o.optLong("expires_in", 3600L).coerceAtLeast(60L)
        return token to (System.currentTimeMillis() + expiresIn * 1000L)
    }

    fun revoke(refreshToken: String) {
        Http.request("POST", "$base/oauth/revoke", JSONObject().put("refresh_token", refreshToken))
    }
}
