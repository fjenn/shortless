package tech.opena.sanscroll

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Everything the app keeps while it runs: rules, settings, time, and one web session per
 * platform, rebuilt when that platform's filters change.
 */
class AppModel(val os: Os) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val blocker = os.asset("Blocker.js")
    private val updater = RuleUpdater(os)
    val book: RuleBook = updater.newest(RuleBook.parse(os.asset("Rules.json")))
        .let { if (os.debugOption("unfinished") == null) it.released() else it }

    /** When a site's web engine last crashed, to stop a page that always does from reopening forever. */
    private val crashes = mutableMapOf<String, List<TimeSource.Monotonic.ValueTimeMark>>()
    private var lastUrls = mutableMapOf<String, String>()
    val settings = AppSettings(os.prefs)
    val usage = UsageStore(os.prefs)
    private val useCount = UseCount(os, settings)

    private val sessions = mutableStateMapOf<String, WebSession>()

    /** Bumped when a session had to be thrown away, so an open site picks up its replacement. */
    var generation by mutableIntStateOf(0)
        private set

    /** An app picked from the icon's menu, until it is open. */
    var asked by mutableStateOf<String?>(null)

    private var firstUrl = os.debugOption("url")

    init {
        scope.launch {
            delay(3000) // after the sites have loaded
            updater.startedWell()
            updater.check(book)
        }
    }

    /** The app is in front. */
    fun inFront() {
        usage.refresh()
        scope.launch { useCount.count() }
    }

    fun session(platform: Platform): WebSession {
        val rules = ActiveRules(platform, settings, os.debug)
        sessions[platform.id]?.let { existing ->
            if (existing.rules.key == rules.key) return existing
            // The filters changed: load again, but where you were.
            existing.lastUrl?.takeUnless { SiteUrl(it).path == SiteUrl(existing.rules.homeUrl).path }?.let { lastUrls[platform.id] = it }
            existing.close()
            players[platform.id]?.drop()
        }
        // The test page and start address go to the site the test opens, not to one loaded ahead.
        val forTest = os.debugOption("open") == platform.id
        val session = WebSession(
            os, rules, rules.pageScript(blocker),
            startUrl = firstUrl.takeIf { forTest }?.also { firstUrl = null }
                ?: lastUrls.remove(platform.id)?.takeUnless { rules.isBlocked(SiteUrl(it), null) } ?: rules.homeUrl,
            broken = recentCrashes(platform.id).size >= 3,
            testPage = if (forTest) os.debugOption("testPage") else null,
            onGone = ::gone,
        )
        sessions[platform.id] = session
        return session
    }

    private val players = mutableMapOf<String, MiniPlayer>()

    /** The mini player of a platform whose videos can play small while you browse. */
    fun miniPlayer(platform: Platform): MiniPlayer? =
        if (platform.miniPlayer == null) null else players.getOrPut(platform.id) { MiniPlayer(this, platform) }

    /** A second page of a platform, for browsing while a video plays in its mini player. */
    fun newBrowser(platform: Platform, url: String): WebSession {
        val rules = ActiveRules(platform, settings, os.debug)
        return WebSession(os, rules, rules.pageScript(blocker), startUrl = url, testPage = null, onGone = ::gone)
    }

    /** The video was closed: the page browsed under it becomes the platform's page. */
    fun keepBrowser(platform: Platform, page: WebSession) {
        sessions[platform.id]?.close()
        sessions[platform.id] = page
        generation++
    }

    /** The page of a platform that fills the screen, if it has one: the video's own, or the one browsed over a small video. */
    fun pageInFront(id: String): WebSession? = players[id]?.takeIf { it.small }?.browser ?: sessions[id]

    fun opened(platform: Platform) = os.prefs.putString(LAST_OPENED, platform.id)

    /**
     * Loads the sites you're most likely to open next ahead of a tap: the last one, then the one
     * you use most. Only two, one at a time: every loaded site takes memory and CPU from the one
     * you're using.
     */
    suspend fun prewarm() {
        if (os.updateWebEngine != null) return
        val last = os.prefs.getString(LAST_OPENED)
        val likely = settings.shownPlatforms(book.platforms)
            .sortedWith(compareByDescending<Platform> { it.id == last }.thenByDescending { usage.seconds(it) })
        for (platform in likely.take(2)) {
            val session = session(platform)
            var waited = 0
            while (!session.hasLoaded && session.loadError == null && waited++ < 100) delay(100)
        }
    }

    /** Signs out of everything by wiping cookies and site storage. */
    fun signOutEverywhere() {
        players.values.forEach { it.drop() }
        sessions.values.forEach { it.close() }
        sessions.clear()
        lastUrls.clear()
        // Sites loaded again before the wipe is done could keep their sign-in.
        os.clearSiteData { scope.launch { generation++ } }
    }

    private fun recentCrashes(id: String) = crashes[id].orEmpty().filter { it.elapsedNow() < 1.minutes }

    /** The web engine crashed or the system took its memory. The site comes back where it was, unless that page is the problem. */
    private fun gone(session: WebSession) {
        val id = session.platform.id
        val player = players[id]
        if (player?.browser === session) {
            // Only the page under the mini player: the video goes back to full size.
            sessions[id]?.let(player::expand)
            return player.drop()
        }
        if (sessions[id] !== session) return
        // Only the video: what you were browsing under it stays.
        player?.release()?.let { return keepBrowser(session.platform, it) }
        sessions.remove(id)
        val before = recentCrashes(id)
        crashes[id] = before + TimeSource.Monotonic.markNow()
        session.lastUrl?.takeIf { before.isEmpty() }?.let { lastUrls[id] = it }
        session.close()
        generation++
    }

    private companion object {
        const val LAST_OPENED = "lastOpened"
    }
}
