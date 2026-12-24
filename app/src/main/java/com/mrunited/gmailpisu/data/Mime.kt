package com.mrunited.gmailpisu.data

/** Utilitas teks email: sanitasi HTML dan konversi HTML ke teks. */
object Mime {
    private val dangerousBlock = Regex(
        "(?is)<(script|style|iframe|object|embed|form|svg|math)\\b[^>]*>.*?</\\1\\s*>"
    )
    private val dangerousTag = Regex(
        "(?is)<(script|style|iframe|object|embed|form|input|button|link|meta|base)\\b[^>]*/?>"
    )
    private val eventAttr = Regex("(?is)\\son\\w+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)")
    private val jsHref = Regex("(?is)(href|src)\\s*=\\s*(\"javascript:[^\"]*\"|'javascript:[^']*')")
    private val remoteImg = Regex("(?is)<img\\b[^>]*>")

    /**
     * Bersihkan HTML email sebelum dirender di WebView tanpa JavaScript:
     * buang script/iframe/form, atribut on*, dan href javascript:.
     * Gambar jarak jauh dibuang secara default (anti pelacak).
     */
    fun sanitizeHtml(html: String, blockRemoteImages: Boolean = true): String {
        var out = dangerousBlock.replace(html, "")
        out = dangerousTag.replace(out, "")
        out = eventAttr.replace(out, "")
        out = jsHref.replace(out, "$1=\"#\"")
        if (blockRemoteImages) out = remoteImg.replace(out, "")
        return out
    }

    fun htmlToPlainText(html: String): String {
        var out = dangerousBlock.replace(html, "")
        out = Regex("(?is)<br\\s*/?>").replace(out, "\n")
        out = Regex("(?is)</(p|div|tr|li|h[1-6])\\s*>").replace(out, "\n")
        out = Regex("(?is)<[^>]+>").replace(out, "")
        out = out
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        return out.lines().map { it.trim() }
            .fold(mutableListOf<String>()) { acc, line ->
                if (line.isNotEmpty() || (acc.isNotEmpty() && acc.last().isNotEmpty())) acc.add(line)
                acc
            }
            .joinToString("\n").trim()
    }

    /** Ambil alamat email murni dari header From seperti "Nama <a@b.com>". */
    fun extractAddress(fromHeader: String): String {
        val m = Regex("<([^>]+)>").find(fromHeader)
        return (m?.groupValues?.get(1) ?: fromHeader).trim()
    }

    fun snippetOf(text: String, max: Int = 140): String =
        text.replace(Regex("\\s+"), " ").trim().take(max)
}
