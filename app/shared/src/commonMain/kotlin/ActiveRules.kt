package tech.opena.sanscroll

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The rules of one platform's active features (plus your custom rules), for both the native side
 * (full page loads) and the injected script (in-page navigation and element hiding).
 */
class ActiveRules(val platform: Platform, settings: AppSettings, debug: Boolean = false) {
    private val active = platform.features.filter { settings.isActive(it, platform) }
    private val start = SiteUrl(platform.startURL)

    private val homePath: String = active.mapNotNull { it.homePath }.lastOrNull() ?: platform.homePath
    val homeUrl: String = start.resolve(homePath)
    val loginUrl: String? = platform.loginPath?.let(start::resolve)
    val desktopSite: Boolean = platform.desktopSite == true || active.any { it.desktopSite == true }

    /** The site itself, without its subdomain. Sign-in hosts and the like stay in the app too, but no filter runs there. */
    val ownHost: String = start.host.split('.').takeLast(2).joinToString(".")
    private fun isOwn(url: SiteUrl) = url.host == ownHost || url.host.endsWith(".$ownHost")

    val config = PageConfig(
        host = ownHost,
        blockPaths = active.flatMap { it.blockPaths } +
            settings.customLines(CustomKind.BLOCK, platform).filter { regex(it) != null },
        hideSelectors = active.flatMap { it.hideSelectors } + settings.customLines(CustomKind.HIDE, platform),
        hideIfText = active.flatMap { it.hideIfText },
        redirects = platform.redirects + active.flatMap { it.redirects },
        exceptions = active.flatMap { it.exceptions },
        cleanupCSS = (listOf(platform.cleanupCSS) + active.mapNotNull { it.css }).joinToString("\n"),
        flags = platform.flags.orEmpty(),
        homePath = homePath,
        press = platform.press + active.flatMap { it.press },
        wideViewport = platform.wideViewport,
        ignoreMedia = platform.ignoreMedia,
        feedEnd = platform.feedEnd,
        pageCard = platform.pageCard,
        fillGaps = platform.fillGaps == true,
        camera = platform.camera,
        miniPlayer = platform.miniPlayer,
        voiceNotes = platform.voiceNotes,
        noAutofocus = platform.noAutofocus,
        debug = debug,
    )

    private val blocks = config.blockPaths.mapNotNull(::regex)
    private val redirects = config.redirects.mapNotNull { r -> regex(r.from)?.let { it to r.to } }
    private val exceptions = config.exceptions.mapNotNull { e ->
        val path = regex(e.path) ?: return@mapNotNull null
        val from = regex(e.from) ?: return@mapNotNull null
        path to from
    }

    /** Whether navigating from [current] to [url] should be stopped. */
    fun isBlocked(url: SiteUrl, current: SiteUrl?): Boolean {
        val target = url.target
        if (!isOwn(url) || blocks.none { it.containsMatchIn(target) }) return false
        return !isException(url, current)
    }

    /** The filter that stops [target] (path and query), or null if one of your own rules does. */
    fun blockedBy(target: String): Feature? =
        active.firstOrNull { feature -> feature.blockPaths.any { regex(it)?.containsMatchIn(target) == true } }

    /** Whether [url] is blocked in general but fine coming from [current], like a reel from a chat. */
    fun isException(url: SiteUrl, current: SiteUrl?): Boolean = current != null && isOwn(current) &&
        blocks.any { it.containsMatchIn(url.target) } &&
        exceptions.any { (path, from) -> path.containsMatchIn(url.target) && from.containsMatchIn(current.target) }

    /** Where [url] should go instead, if a redirect rule matches. */
    fun redirect(url: SiteUrl): String? {
        if (!isOwn(url)) return null
        val (regex, template) = redirects.firstOrNull { it.first.containsMatchIn(url.target) } ?: return null
        val to = runCatching { url.resolve(regex.replaceFirst(url.target, template)) }.getOrNull() ?: return null
        // A rule that matches its own result would never stop.
        return to.takeUnless { SiteUrl(it).let { next -> isOwn(next) && regex.containsMatchIn(next.target) } }
    }

    val configJson: String by lazy { JSON.encodeToString(PageConfig.serializer(), config) }

    /** Defines the config object and then runs [blocker] (Blocker.js). */
    fun pageScript(blocker: String): String = "window.__SANSCROLL_CONFIG__ = $configJson;\n$blocker"

    /** Two rule sets with the same key behave the same, so a session can be kept. */
    val key: String get() = "$homeUrl $desktopSite $configJson"

    companion object {
        private val JSON = Json { encodeDefaults = true }

        fun regex(pattern: String): Regex? = runCatching { Regex(pattern) }.getOrNull()
    }
}

/** What Blocker.js reads from `window.__SANSCROLL_CONFIG__`. */
@Serializable
data class PageConfig(
    /** The filters run on this host and its subdomains only. */
    val host: String,
    val blockPaths: List<String>,
    val hideSelectors: List<String>,
    val hideIfText: List<TextRule>,
    val redirects: List<Redirect>,
    val exceptions: List<RuleException>,
    val cleanupCSS: String,
    val flags: List<PageFlag>,
    val homePath: String,
    val press: List<Press>,
    val wideViewport: WideViewport?,
    val ignoreMedia: IgnoreMedia?,
    val feedEnd: FeedEnd?,
    val pageCard: PageCard?,
    val fillGaps: Boolean,
    val camera: CameraTools?,
    val miniPlayer: MiniPlayerRule?,
    val voiceNotes: VoiceNotes?,
    val noAutofocus: String?,
    val debug: Boolean,
)
