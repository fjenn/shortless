package tech.opena.sanscroll

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Why the page couldn't be shown; the screen turns it into words. */
enum class LoadError {
    OFFLINE, FAILED,

    /** The start page is behind a filter and the login page didn't help. */
    BLOCKED,
}

/** A short note over the page. */
sealed interface Note {
    /** [filter] is the one that did it, or null for a rule of your own. */
    data class Blocked(val filter: String?) : Note
    data class Failed(val error: LoadError) : Note
}

/**
 * One long-lived site per platform, kept while the app runs so each keeps its place. Decides
 * where the page may go, when it is ready to be seen, and what happens when it fails.
 */
class WebSession(
    private val os: Os,
    val rules: ActiveRules,
    script: String,
    startUrl: String,
    testPage: String?,
    /** It keeps crashing: wait for "Try again". */
    broken: Boolean = false,
    private val onGone: (WebSession) -> Unit,
) {
    val platform: Platform = rules.platform

    var progress by mutableFloatStateOf(0f)
        private set
    var isLoading by mutableStateOf(false)
        private set
    /** There is a page before this one, not counting the redirects that led to the first. */
    val canGoBack: Boolean get() = depth > firstDepth
    private var depth by mutableIntStateOf(0)
    private var firstDepth by mutableIntStateOf(0)
    private var touched = false

    /** False until the first page has drawn, so there is a loading screen, not a blank page. */
    var hasLoaded by mutableStateOf(false)
        private set
    var loadError by mutableStateOf(if (broken) LoadError.FAILED else null)
        private set
    var note by mutableStateOf<Note?>(null)
        private set
    var popup by mutableStateOf<Popup?>(null)
        private set

    /** The page's own colours at its top and bottom edges, for painting behind the system bars. */
    var topColor by mutableStateOf<Color?>(null)
        private set
    var bottomColor by mutableStateOf<Color?>(null)
        private set

    /** Where the page is, as the site says, on sites with a mini player (in-page moves included). */
    var address by mutableStateOf<String?>(null)
        private set

    /** Swiped down on a video: shrink it into the mini player. */
    var onMinimize: (() -> Unit)? = null

    /** While browsing under the mini player: a video was picked. */
    var onWatch: ((String) -> Unit)? = null

    /** On a page whose video can shrink into the mini player. */
    val isWatching: Boolean get() = address?.let(::watching) == true

    private fun watching(url: String) =
        platform.miniPlayer?.let { ActiveRules.regex(it.watchPath)?.containsMatchIn(SiteUrl(url).target) } == true

    /** The page you were on before the video, to browse from while it plays small. */
    var cameFrom: String? = null
        private set

    /** Shown under the mini player: videos picked here play up there. */
    var underPlayer = false
        set(value) {
            field = value
            browseUnderPlayer(value)
        }

    /** This page as the mini player: just the video, filling the small window. */
    fun showAsMini(mini: Boolean) = page.run("window.__shortlessMini && __shortlessMini.set($mini)") {}

    private fun browseUnderPlayer(on: Boolean) = page.run("window.__shortlessMini && __shortlessMini.browse($on)") {}

    fun playOrPause() = page.run("window.__shortlessMini && __shortlessMini.toggle()") {}
    fun pauseVideo() = page.run("window.__shortlessMini && __shortlessMini.pause()") {}

    /** Whether the video plays, and its name. */
    fun readPlayer(done: (playing: Boolean, title: String) -> Unit) =
        page.run("window.__shortlessMini ? __shortlessMini.state() : ''") { result ->
            val text = result?.let { raw -> runCatching { Json.parseToJsonElement(raw).jsonPrimitive.content }.getOrDefault(raw) }.orEmpty()
            done(text.startsWith("playing"), text.substringAfter('|', ""))
        }

    /** Opens a page here, as if picked on the site: in the page itself if it can, else loading it. */
    fun show(url: String) {
        if (!Events().allows(url, mainFrame = true)) return
        page.run("window.__shortlessMini ? __shortlessMini.open(${Json.encodeToString(url)}) : 'no'") { result ->
            if (result?.contains("ok") != true) page.load(url)
        }
    }

    /** The site opened its camera; the phone's own camera stands in for it, over the page. */
    var cameraOpen by mutableStateOf(false)
        private set

    /** What the camera took is on its way to the site. */
    var cameraBusy by mutableStateOf(false)
        private set
    var cameraProblem by mutableStateOf<String?>(null)
        private set

    /** Hands a photo or video to the site, which shows it for editing and sending. */
    fun handShot(shot: Shot, aspect: Float) {
        cameraBusy = true
        cameraProblem = null
        val meta = """{"kind":"shot","video":${shot.video},"mirror":${shot.mirror},"sound":${shot.sound},"whole":${shot.whole},"aspect":$aspect}"""
        sendBytes(shot.bytes, if (shot.video) "video/mp4" else "image/jpeg", meta)
        // A page that never answers mustn't leave the camera waiting.
        shotWait?.cancel()
        shotWait = scope.launch {
            delay(45_000)
            if (cameraBusy) {
                cameraBusy = false
                cameraProblem = "not handed"
            }
        }
    }

    private var shotWait: Job? = null

    /** Closed from the camera: the site's camera closes too. */
    fun closeCamera() {
        cameraOpen = false
        page.run("window.__shortlessMedia && __shortlessMedia.closeCamera()") {}
    }

    private var recorder: VoiceRecorder? = null

    private fun voice(action: String) {
        when (action) {
            "start" -> os.askForMicrophone { allowed ->
                val started = allowed && (recorder ?: os.newVoiceRecorder().also { recorder = it }).start()
                page.run("window.__shortlessMedia && __shortlessMedia.recording($started)") {}
            }
            "stop" -> recorder?.stop { bytes, ms ->
                if (bytes == null || ms < 600) page.run("window.__shortlessMedia && __shortlessMedia.recording(false)") {}
                else sendBytes(bytes, "audio/mp4", """{"kind":"voice","ms":$ms}""")
            }
            "cancel" -> recorder?.cancel()
        }
    }

    private var transfers = 0

    /** In pieces, so a minute of video doesn't have to pass through in one go. */
    private fun sendBytes(bytes: ByteArray, mime: String, meta: String) {
        val id = ++transfers
        scope.launch {
            page.run("__shortlessMedia.begin($id, ${Json.encodeToString(mime)}, $meta)") {}
            val piece = 384 * 1024
            var at = 0
            while (at < bytes.size) {
                val end = minOf(at + piece, bytes.size)
                val text = kotlin.io.encoding.Base64.encode(bytes, at, end)
                page.run("__shortlessMedia.part($id, '$text')") {}
                at = end
                delay(1)
            }
            page.run("__shortlessMedia.end($id)") {}
        }
    }

    /** On a sign-in page, where a form fills the screen and the eye button has to make room. */
    var isSignIn by mutableStateOf(false)
        private set

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var noteJob: Job? = null
    private var triedLogin = false
    private var onScreen by mutableStateOf(false)
    private var reconnecting: Job? = null

    /** The address that didn't load, for "Try again". */
    private var failedUrl: String? = null

    /** The page you are on, to come back to after a crash or a filter change. */
    var lastUrl: String? = null
        private set
    private var closed = false

    val page: Page = os.newPage(PageSpec(if (broken) "about:blank" else startUrl, debugScript() + script, rules.ownHost, rules.desktopSite, testPage, soundWithoutTap = platform.miniPlayer != null || platform.camera?.native != null), Events())

    init {
        page.setReadable(false)
        if (os.debug) probe()
    }

    // Screen

    fun shown() {
        onScreen = true
        page.resume()
        // A site that failed to load in the background gets a fresh try when it is opened.
        if (loadError != null) retry()
        reconnect()
    }

    fun hidden() {
        onScreen = false
        reconnecting?.cancel()
        if (!closed) page.pause()
    }

    /** You went elsewhere in the app. A sign-in window survives a trip to another app for a code, but not this. */
    fun left() {
        if (!os.isRecreating) popup?.close()
    }

    fun goHome() = open(rules.homeUrl)

    private fun open(url: String) {
        triedLogin = false
        loadError = null
        hasLoaded = false
        failedUrl = null
        touched = false
        page.load(url)
    }

    fun goBack() {
        loadError = null
        page.goBack()
    }

    /** Closes an open panel, else goes back, else leaves; on the site's home page it leaves. A page too busy to answer doesn't hold you. */
    fun backOrClose(leave: () -> Unit) {
        var answered = false
        fun answer(result: String?) {
            if (answered) return
            answered = true
            when {
                result?.contains("closed") == true -> Unit
                result?.contains("home") != true && canGoBack -> goBack()
                else -> leave()
            }
        }
        if (loadError != null) return answer(null)
        page.run(closePanel(platform.closeOnBack, rules.homeUrl)) { answer(it) }
        scope.launch {
            delay(400)
            answer(null)
        }
    }

    /** "Try again" on the error screen. */
    fun retry() = open(failedUrl ?: rules.homeUrl)

    /** Offline: look for the connection every few seconds and carry on by itself. */
    private fun reconnect() {
        reconnecting?.cancel()
        if (loadError != LoadError.OFFLINE || !onScreen) return
        reconnecting = scope.launch {
            do delay(3000) while (os.fetch(SiteUrl(rules.homeUrl).resolve("/robots.txt"), 1 shl 20) == null)
            retry()
        }
    }

    /** Screen readers reach the page only while nothing covers it. */
    private fun updateReadable() {
        if (!closed) page.setReadable(hasLoaded && popup == null)
    }

    fun close() {
        if (closed) return
        closed = true
        scope.cancel()
        popup?.close()
        page.close()
    }

    /**
     * Follows the page's edge colours: quickly while something may be changing (a menu dimming the
     * page), and hardly at all while you read or watch, since each look costs a picture of the page.
     */
    suspend fun followEdges() {
        var state: String? = null
        var quiet = 0
        while (true) {
            if (!onScreen) {
                snapshotFlow { onScreen }.first { it }
                quiet = 0
            }
            page.run(PAGE_STATE) { now ->
                isSignIn = now?.contains(" :sign-in") == true
                if (now != state) quiet = 0
                state = now
            }
            val before = topColor to bottomColor
            if (quiet < 6 || quiet % 10 == 0) readEdges()
            delay(if (quiet < 2) 150 else 450)
            quiet = if (before == topColor to bottomColor) quiet + 1 else 0
        }
    }

    private fun readEdges(then: () -> Unit = {}) {
        if (closed) return
        page.readEdges { top, bottom ->
            if (closed) return@readEdges
            page.run(BACKGROUND) { result ->
                val background = parseRgb(result)
                if (top >= 0) topColor = edgeColor(top, background)
                if (bottom >= 0) bottomColor = edgeColor(bottom, background)
                then()
            }
        }
    }

    /** See-through bars are tinted by whatever scrolls behind them; close to the page's background means that background. */
    private fun edgeColor(sampled: Int, background: Int): Color {
        val rgb = if (background >= 0 && isNear(sampled, background)) background else sampled
        return Color(0xFF000000 or rgb.toLong())
    }

    /** Swaps the loading screen for the page, once it has really been drawn. */
    private fun reveal() {
        if (hasLoaded || closed || loadError != null) return
        page.whenDrawn {
            if (hasLoaded || closed || loadError != null) return@whenDrawn
            readEdges()
            hasLoaded = true
            updateReadable()
        }
    }

    /**
     * The first page redirected somewhere blocked (a signed-out inbox sends you to the feed). Try
     * the login page once, then give up with a message instead of a spinner.
     */
    private fun recoverFromBlockedStart() {
        val login = rules.loginUrl
        if (!triedLogin && login != null) {
            triedLogin = true
            page.load(login)
        } else {
            loadError = LoadError.BLOCKED
        }
    }

    private fun showBlocked(target: String) {
        if (!onScreen) return
        os.hapticWarning()
        show(Note.Blocked(rules.blockedBy(target)?.title))
    }

    private fun show(new: Note) {
        note = new
        noteJob?.cancel()
        noteJob = scope.launch {
            delay(4000)
            note = null
        }
    }

    private fun openOutside(url: SiteUrl) {
        if (!onScreen) return
        when (url.scheme) {
            "http", "https" -> os.openWebsite(url.raw)
            "mailto", "tel", "sms" -> os.openLink(url.raw)
            // intent://, instagram:// and friends would bounce you into the real app, which
            // defeats the point. Drop them.
        }
    }

    /** A wrapped link that had to load to say where it goes leaves a blank page behind: go back to the one it was on. */
    private fun leaveWrapper() {
        scope.launch {
            delay(150) // until the page has its own address again if it never loaded
            if (page.url?.let { platform.isLinkWrapper(SiteUrl(it)) } != true) return@launch
            if (canGoBack) page.goBack() else goHome()
        }
    }

    private inner class Events : PageEvents {
        override fun allows(url: String, mainFrame: Boolean): Boolean {
            val to = SiteUrl(url)
            if (to.scheme in INLINE_SCHEMES) return true
            // Leave iframes (players, login widgets, ads) alone, except for app links.
            if (!mainFrame) return to.isWeb
            platform.unwrap(to)?.let {
                openHere(it)
                return false
            }
            if (!to.isWeb || !platform.keepsInApp(to)) {
                openOutside(to)
                leaveWrapper()
                return false
            }
            val from = page.url?.let(::SiteUrl)
            rules.redirect(to)?.let {
                page.load(it)
                return false
            }
            if (rules.isBlocked(to, from)) {
                log("blocked $url")
                showBlocked(to.target)
                if (!hasLoaded) recoverFromBlockedStart()
                return false
            }
            // Tell Blocker.js, which would otherwise block the page it wakes up on.
            if (rules.isException(to, from)) {
                page.run("sessionStorage.setItem('sanscroll-allowed', ${Json.encodeToString(to.target)})") {}
            }
            // Both systems refuse plain http; every site here has https.
            if (to.scheme == "http") {
                page.load("https" + url.drop(4))
                return false
            }
            return true
        }

        override fun openHere(url: String) {
            if (SiteUrl(url).scheme !in INLINE_SCHEMES && allows(url, mainFrame = true)) page.load(url)
        }

        override fun onPopup(popup: Popup?) {
            this@WebSession.popup = popup
            updateReadable()
        }

        override fun onProgress(progress: Float) {
            this@WebSession.progress = progress
        }

        override fun onLoading(loading: Boolean) {
            isLoading = loading
        }

        override fun onDepth(pagesBehind: Int) {
            depth = pagesBehind
            if (!touched) firstDepth = depth
            if (hasLoaded && loadError == null) page.url?.let { lastUrl = it }
            // Later: the first report comes while the page is still being made.
            scope.launch { if (!closed) page.allowSwipeBack(canGoBack) }
        }

        override fun onFinished() {
            log("finished ${page.url}")
            if (loadError == null) lastUrl = page.url
            if (hasLoaded || loadError != null) return
            // Usually Blocker.js reports content before this. If it doesn't (a sparse login page),
            // sites that draw with JavaScript get a moment before the page is revealed.
            scope.launch {
                delay(700)
                reveal()
            }
        }

        override fun onFailed(url: String?, offline: Boolean, lost: Boolean) {
            val error = if (offline) LoadError.OFFLINE else LoadError.FAILED
            if (hasLoaded && !lost) return show(Note.Failed(error))
            failedUrl = url
            loadError = error
            hasLoaded = false
            updateReadable()
            reconnect()
        }

        override fun onMessage(json: String) {
            val body = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return
            when ((body["type"] as? JsonPrimitive)?.contentOrNull) {
                "blocked" -> showBlocked((body["target"] as? JsonPrimitive)?.contentOrNull.orEmpty())
                "painted" -> reveal()
                "touched" -> touched = true
                "page" -> {
                    val before = address
                    address = (body["href"] as? JsonPrimitive)?.contentOrNull
                    if (before != null && !watching(before) && isWatching) cameFrom = before
                    if (underPlayer) browseUnderPlayer(true)
                    page.allowRefresh(!isWatching)
                }
                "minimize" -> onMinimize?.invoke()
                "camera" -> {
                    cameraOpen = (body["open"] as? JsonPrimitive)?.contentOrNull == "true"
                    if (!cameraOpen) cameraBusy = false else cameraProblem = null
                }
                "shot" -> {
                    shotWait?.cancel()
                    cameraBusy = false
                    if ((body["ok"] as? JsonPrimitive)?.contentOrNull != "true") cameraProblem = "not handed"
                }
                "voice" -> (body["action"] as? JsonPrimitive)?.contentOrNull?.let(::voice)
                "watch" -> (body["href"] as? JsonPrimitive)?.contentOrNull?.let { onWatch?.invoke(it) }
                "route", "timing" -> log(json)
            }
        }

        override fun onGone() = onGone(this@WebSession)
    }

    private fun log(message: String) {
        if (os.debug) println("SANSCROLL ${platform.id}: ${message.replace(TICKET, "#…")}")
    }

    /** Debug builds: the `early64` option is JavaScript to run before everything else on each page. */
    private fun debugScript(): String = if (!os.debug) "" else
        os.debugOption("early64")?.let { kotlin.io.encoding.Base64.decode(it).decodeToString() + "\n" }.orEmpty()

    /** Debug builds: the `probe64` option is JavaScript to run every 3 s, its result printed when it changes. */
    private fun probe() {
        val script = os.debugOption("probe64")?.let { kotlin.io.encoding.Base64.decode(it).decodeToString() } ?: return
        scope.launch {
            var last: String? = null
            while (true) {
                delay(3000)
                page.run(script) { result ->
                    val line = "probe ${page.url} => $result"
                    if (line != last) log(line)
                    last = line
                }
            }
        }
    }

    private companion object {
        /** Sites pass one-time logins after the # of an address. */
        val TICKET = Regex("""#[^\s"]{12,}""")
        val INLINE_SCHEMES = setOf("about", "blob", "data", "javascript")
    }
}

private const val BACKGROUND =
    "[document.body,document.documentElement].map(e=>e?getComputedStyle(e).backgroundColor:'').find(c=>/^rgb\\(/.test(c))||''"

/**
 * Where the page is, when it was last touched or scrolled, and whether it is a sign-in page: by
 * address, or by a password box on screen (TikTok keeps some below the screen).
 */
private const val PAGE_STATE =
    "(()=>{const w=window;if(!w.__shortlessMoves){w.__shortlessMoves=1;for(const t of ['touchstart','touchend','scroll'])addEventListener(t,()=>{w.__shortlessMoves++},{capture:true,passive:true})}" +
        "const signIn=/(^|\\/)(log-?in|sign-?in|checkpoint)(\\/|$)|[?&]mode=login/i.test(location.pathname+location.search.replace('?','/?'))||" +
        "[...document.querySelectorAll('input[type=password]')].some(e=>{if(e===document.activeElement)return true;const r=e.getBoundingClientRect();return r.width&&r.bottom>0&&r.top<innerHeight});" +
        "return location.pathname+' '+w.__shortlessMoves+(signIn?' :sign-in':' :page')})()"

/** 0xRRGGBB from "rgb(1, 2, 3)", or -1. */
internal fun parseRgb(css: String?): Int {
    val parts = Regex("""rgb\((\d+), (\d+), (\d+)\)""").find(css ?: "")?.groupValues ?: return -1
    return (parts[1].toInt() shl 16) or (parts[2].toInt() shl 8) or parts[3].toInt()
}

internal fun isNear(a: Int, b: Int): Boolean =
    listOf(16, 8, 0).all { kotlin.math.abs((a shr it and 0xFF) - (b shr it and 0xFF)) <= 30 }

private fun closePanel(selectors: List<String>, homeUrl: String) = """(()=>{for(const s of ${Json.encodeToString(selectors)}){
for(const e of document.querySelectorAll(s))if(e.getClientRects().length&&getComputedStyle(e).visibility==="visible"){e.click();return "closed"}}
const p=u=>u.pathname.replace(/\/+$/,"");return p(location)===p(new URL(${Json.encodeToString(homeUrl)}))?"home":""})()"""
