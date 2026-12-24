package com.mrunited.gmailpisu.data

/**
 * Deteksi kode OTP di subjek + isi email. Logika yang sama persis
 * dengan Gmailpisu Desktop (lihat shared/SPEC.md).
 *
 * Prioritas:
 * 1. Kode berkelompok 3+3 digit ("123 456" / "123-456") dekat kata kunci.
 * 2. Angka 4-6 digit dekat kata kunci (kode/otp/verifikasi/verification/code/pin)
 *    dalam jarak <= 40 karakter sebelum/sesudah.
 * 3. Angka 6 digit berdiri sendiri.
 * Selain itu null, supaya tahun/nomor telepon tidak salah diambil.
 */
object Otp {
    private val keyword = Regex(
        "(?i)\\b(kode|otp|verifikasi|verification|code|pin)\\b"
    )
    private val grouped = Regex("(?<!\\d)(\\d{3})[\\s-](\\d{3})(?!\\d)")
    private val plain = Regex("(?<!\\d)(\\d{4,6})(?!\\d)")
    private val sixDigit = Regex("(?<!\\d)(\\d{6})(?!\\d)")

    fun detect(subject: String, body: String): String? {
        val text = (subject + "\n" + body).take(20000)
        if (text.isBlank()) return null
        val keywordRanges = keyword.findAll(text).map { it.range }.toList()

        fun nearKeyword(range: IntRange): Boolean = keywordRanges.any { k ->
            val gap = when {
                range.first > k.last -> range.first - k.last - 1
                k.first > range.last -> k.first - range.last - 1
                else -> 0
            }
            gap <= 40
        }

        if (keywordRanges.isNotEmpty()) {
            for (m in grouped.findAll(text)) {
                if (nearKeyword(m.range)) return m.groupValues[1] + m.groupValues[2]
            }
            for (m in plain.findAll(text)) {
                if (nearKeyword(m.range)) return m.groupValues[1]
            }
        }
        return sixDigit.find(text)?.groupValues?.get(1)
    }
}
