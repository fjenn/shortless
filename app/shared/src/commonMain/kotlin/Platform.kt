package tech.opena.sanscroll

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The contents of `core/assets/Rules.json`.
 * Site-specific rules live in that file, not in code.
 */
@Serializable
data class RuleBook(
    /** Goes up with every change, so an update can never roll rules back. */
    val version: Int,
    val platforms: List<Platform>,
) {
    fun platform(id: String?): Platform? = platforms.firstOrNull { it.id == id }

    /** Only the finished apps. */
    fun released(): RuleBook = copy(platforms = platforms.filter { it.ready })

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): RuleBook = json.decodeFromString(serializer(), text)
    }
}

@Serializable
data class Platform(
    val id: String,
    /** False for an app that isn't finished: its rules are kept, but nobody sees it. */
    val ready: Boolean = true,
    val name: String,
    val tagline: String,
    val symbol: String,
    val accent: List<String>,
    val startURL: String,
    val homePath: String,
    /** Where to go if the start page is blocked before anything loads, usually because you're signed out. */
    val loginPath: String? = null,
    val blockedMessage: String,
    val inAppHosts: List<String>,
    /** Addresses the site puts around links to elsewhere, to count the taps. */
    val linkWrappers: List<LinkWrapper> = emptyList(),
    val cleanupCSS: String,
    /** Page states Blocker.js marks on `<html data-sanscroll-flags>`. */
    val flags: List<PageFlag>? = null,
    /** Pages laid out at desktop width and scaled to fit. */
    val wideViewport: WideViewport? = null,
    /** One of the site's own media queries, switched off on some pages. */
    val ignoreMedia: IgnoreMedia? = null,
    /** Closes a feed that is mostly hidden instead of loading it forever. */
    val feedEnd: FeedEnd? = null,
    /** A note with links for a page that would otherwise be blank. */
    val pageCard: PageCard? = null,
    /** Pages whose text fields only open the keyboard when you tap them, not by themselves when they appear. */
    val noAutofocus: String? = null,
    /** Whether the app is on the home screen before you choose. */
    val shownByDefault: Boolean? = null,
    /** The phone version of the site turns people away or lacks messages. */
    val desktopSite: Boolean? = null,
    /** The site needs browser features web views lack; Blocker.js stands in for them. */
    val fillGaps: Boolean? = null,
    /** A camera for photos: Blocker.js adds zoom, filters and a flip button. */
    val camera: CameraTools? = null,
    /** Videos that shrink into a small player while you browse. */
    val miniPlayer: MiniPlayerRule? = null,
    val voiceNotes: VoiceNotes? = null,
    /** Always on, whatever the filters. */
    val redirects: List<Redirect> = emptyList(),
    /** Pressed whatever the filters, e.g. to close a popup that asks for the site's app. */
    val press: List<Press> = emptyList(),
    /** What closes a panel the site doesn't count as a page. The back button presses the first one that shows. */
    val closeOnBack: List<String> = emptyList(),
    val sections: List<FeatureSection>,
) {
    val features: List<Feature> get() = sections.flatMap { it.features }

    fun isLinkWrapper(url: SiteUrl): Boolean = linkWrappers.any { it.matches(url) }

    /** Where a wrapped link really goes, or null if [url] isn't one or doesn't say. */
    fun unwrap(url: SiteUrl): String? =
        linkWrappers.firstOrNull { it.matches(url) }?.param?.let(url::param)?.takeIf { SiteUrl(it).run { isWeb && host.isNotEmpty() } }

    /** Whether a URL belongs to this platform (or its login flow) and stays inside the app. */
    fun keepsInApp(url: SiteUrl): Boolean {
        if (url.host.isEmpty()) return true
        if (inAppHosts.any { url.host == it || url.host.endsWith(".$it") }) return true
        // Google sign-in passes through your country's own site
        // (accounts.google.com.ar) to set cookies, so it has to stay here.
        return inAppHosts.any { it == "google.com" || it == "accounts.google.com" } &&
            googleCountrySignIn.matches(url.host)
    }
}

internal val googleCountrySignIn = Regex("""accounts\.google\.([a-z]{2}|com?\.[a-z]{2})""")

@Serializable
data class FeatureSection(val title: String, val symbol: String, val features: List<Feature>)

@Serializable
data class Feature(
    val id: String,
    val title: String,
    val detail: String,
    val symbol: String,
    val enabledByDefault: Boolean,
    /** A child option only applies while its parent is on. */
    val parent: String? = null,
    /** Regexes matched against the URL path plus query string. */
    val blockPaths: List<String> = emptyList(),
    val hideSelectors: List<String> = emptyList(),
    val hideIfText: List<TextRule> = emptyList(),
    val redirects: List<Redirect> = emptyList(),
    val exceptions: List<RuleException> = emptyList(),
    /** The site's own controls to press when it lands on the wrong view. */
    val press: List<Press> = emptyList(),
    /** Replaces the platform's start page while this feature is on. */
    val homePath: String? = null,
    /** Extra CSS while this feature is on. */
    val css: String? = null,
    /** Load the site's desktop version while this feature is on. */
    val desktopSite: Boolean? = null,
)

@Serializable
data class Press(val path: String, val `when`: String, val target: String, /** Not if your own tap brought it up. */ val unasked: Boolean = false)

@Serializable
data class CameraTools(
    /** The site's own button that lists the cameras; flipping picks the other one there. */
    val chooser: String,
    /** The photo shown after taking it, where drawing and stickers go. */
    val preview: String? = null,
    /** The site's photo preview, and the name of its setter for the picture to send. */
    val root: String? = null,
    val setter: String? = null,
    val slot: String? = null,
    /**
     * The phone's own camera stands in for the site's: what it takes goes to the site through
     * its own setters, found on the component above its camera ([baseImage], [baseVideo]).
     */
    val native: NativeCamera? = null,
    /** The site's camera picture, on screen while its camera is open. */
    val view: String? = null,
)

@Serializable
data class NativeCamera(
    val baseImage: String,
    val baseVideo: String,
    /** Tells the site its camera is in use, so it stays open. */
    val inUse: String? = null,
    /** The site's script module with its list of video formats, and the name of that list. */
    val codecModule: String? = null,
    val codecs: String? = null,
    /** The site's buttons that close its camera, tried in turn. */
    val close: List<String> = emptyList(),
)

/** Hold-to-talk voice notes in chats, sent through the site's own messaging. */
@Serializable
data class VoiceNotes(
    /** The chat's text field; the mic sits at its end, and the chat's id is on a component above it. */
    val input: String,
    /** The site's script module that holds its state, the name it's exported under, and the action. */
    val storeModule: String,
    val storeKey: String,
    val action: String,
    /** The webpack chunk list of the site's scripts. */
    val chunks: String,
)

@Serializable
data class MiniPlayerRule(
    /** Pages with a video (path and query). */
    val watchPath: String,
    /** The element that holds the video. */
    val player: String,
    /** Cut from the page title to leave the video's name. */
    val titleSuffix: String = "",
)

/** [param] holds the real address; without one, only loading the page tells. */
@Serializable
data class LinkWrapper(val host: String, val path: String = "/", val param: String? = null) {
    fun matches(url: SiteUrl) = (url.host == host || url.host.endsWith(".$host")) && url.path.startsWith(path)
}

@Serializable
data class Redirect(val from: String, val to: String)

@Serializable
data class TextRule(val selector: String, val within: String, val text: String)

/** Allow a blocked `path` when you navigate to it from a page matching `from`. */
@Serializable
data class RuleException(val path: String, val from: String)

@Serializable
data class PageFlag(val name: String, val selector: String, val text: String)

@Serializable
data class WideViewport(val path: String, val width: Int)

@Serializable
data class IgnoreMedia(val path: String, val query: String)

@Serializable
data class PageCard(
    val path: String,
    val ready: String,
    val unless: String,
    val title: String,
    val detail: String,
    val links: List<Link>,
) {
    @Serializable
    data class Link(val label: String, val href: String? = null, val press: String? = null)
}

@Serializable
data class FeedEnd(
    val path: String,
    val post: String,
    val key: String,
    val maxHiddenRun: Int,
    val title: String,
    val detail: String,
    val more: String,
)
