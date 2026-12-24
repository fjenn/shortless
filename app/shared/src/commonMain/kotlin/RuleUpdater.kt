package tech.opena.sanscroll

import kotlin.io.encoding.Base64

/**
 * Fetches newer rules so a site redesign can be fixed without an app release. Rules are data,
 * never code, and only count when signed with the project's key. A download applies the next time
 * the app starts.
 */
class RuleUpdater(private val os: Os, private val publicKey: String = PUBLIC_KEY) {
    /** The newest rules on this phone: the shipped ones, or a signed update downloaded earlier. */
    fun newest(shipped: RuleBook): RuleBook {
        // The last start with downloaded rules never got as far as a working app.
        if (os.prefs.getBoolean(STARTING, false)) {
            startedWell()
            os.writeFile(RULES, ByteArray(0))
            return shipped
        }
        val data = os.readFile(RULES) ?: return shipped
        val signature = os.readFile(SIGNATURE) ?: return shipped
        val newer = verified(data, signature, shipped) ?: return shipped
        os.prefs.putBoolean(STARTING, true)
        return newer
    }

    fun startedWell() = os.prefs.putBoolean(STARTING, false)

    /** Null unless the signature holds, the rules parse, they are newer, and every app we ship is still there. */
    fun verified(data: ByteArray, signature: ByteArray, current: RuleBook): RuleBook? = runCatching {
        if (data.size > MAX_BYTES || !os.isSigned(data, signature, Base64.decode(publicKey))) return null
        RuleBook.parse(data.decodeToString(throwOnInvalidSequence = true)).takeIf { book ->
            book.version > current.version && book.platforms.map { it.id }.containsAll(current.platforms.map { it.id }) &&
                book.platforms.all(::works)
        }
    }.getOrNull()

    /** Every redirect only uses groups its pattern has, and the site still has somewhere to start. */
    private fun works(platform: Platform): Boolean {
        val sound = (platform.redirects + platform.features.flatMap { it.redirects }).all { rule ->
            val groups = Regex(rule.from + "|").find("")!!.groupValues.size - 1
            GROUP.findAll(rule.to).all { it.groupValues[1].toInt() <= groups }
        }
        return sound && SiteUrl(platform.startURL).run { scheme == "https" && host.isNotEmpty() }
    }

    suspend fun check(current: RuleBook) {
        val source = os.debugOption("rulesUrl") ?: SOURCE
        val data = os.fetch(source + RULES, MAX_BYTES) ?: return
        val signature = os.fetch(source + SIGNATURE, MAX_BYTES) ?: return
        if (verified(data, signature, current) == null) return
        // A pair that is only half replaced fails its signature and is ignored.
        runCatching {
            os.writeFile(RULES, data)
            os.writeFile(SIGNATURE, signature)
        }
    }

    private companion object {
        const val PUBLIC_KEY = "lOJ5eVWNGJs9+OK+Bh6+aW3xFBDmP1ZzFDWmU5UP5as="
        const val SOURCE = "https://raw.githubusercontent.com/fjenn/shortless/main/core/assets/"
        const val STARTING = "rules.starting"
        val GROUP = Regex("""\$\{?(\d+)""")
        const val RULES = "Rules.json"
        const val SIGNATURE = "Rules.json.sig"
        const val MAX_BYTES = 1_000_000
    }
}
