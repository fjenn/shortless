package tech.opena.sanscroll

/**
 * The parts of a URL the rules need, split the way `location` splits them in the page, so the
 * native side and Blocker.js always match the same text. java.net.URI rejects characters sites
 * really use and android.net.Uri isn't available in unit tests.
 */
class SiteUrl(val raw: String) {
    private val match = PARTS.find(raw)

    val scheme: String = match?.groupValues?.get(1).orEmpty().lowercase()
    private val authority: String = match?.groupValues?.get(2).orEmpty()
    val host: String = authority.substringAfterLast('@').replace(PORT, "").lowercase()
    val path: String = match?.groupValues?.get(3).orEmpty().ifEmpty { "/" }
    val query: String? = match?.groups?.get(4)?.value

    /** Path plus query, which is what every rule is matched against. */
    val target: String get() = if (query.isNullOrEmpty()) path else "$path?$query"

    val isWeb: Boolean get() = scheme == "http" || scheme == "https"

    /** The decoded value of a query parameter. */
    fun param(name: String): String? =
        query?.split('&')?.firstOrNull { it.substringBefore('=') == name && '=' in it }?.substringAfter('=')?.let(::decode)

    /** This site's URL for another path, or [pathOrUrl] itself when it is already a full URL. */
    fun resolve(pathOrUrl: String): String =
        if (pathOrUrl.startsWith("/") && !pathOrUrl.startsWith("//")) "$scheme://$authority$pathOrUrl" else pathOrUrl

    private companion object {
        fun decode(text: String): String? = runCatching {
            val bytes = text.encodeToByteArray()
            val out = ArrayList<Byte>(bytes.size)
            var at = 0
            while (at < bytes.size) {
                when (bytes[at].toInt().toChar()) {
                    '%' -> { out += bytes.decodeToString(at + 1, at + 3).toInt(16).toByte(); at += 3 }
                    '+' -> { out += ' '.code.toByte(); at++ }
                    else -> { out += bytes[at]; at++ }
                }
            }
            out.toByteArray().decodeToString(throwOnInvalidSequence = true)
        }.getOrNull()

        val PARTS = Regex("""^([a-zA-Z][a-zA-Z0-9+.-]*):(?://([^/\\?#]*))?([^?#]*)(?:\?([^#]*))?""")
        val PORT = Regex(""":\d*$""")
    }
}
