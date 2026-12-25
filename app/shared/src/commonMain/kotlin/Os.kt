package tech.opena.sanscroll

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/**
 * Everything that differs between iPhone and Android, and nothing else. The rest of the app,
 * screens included, is the same code on both.
 */
interface Os {
    val debug: Boolean

    /** A launch option of a debug build, used by tests. */
    fun debugOption(name: String): String?

    val prefs: Prefs

    /** "ios" or "android" */
    val name: String

    /** A file of core/assets. */
    fun asset(name: String): String
    fun readFile(name: String): ByteArray?

    /** Replaces the file in one step, so it is never half written. */
    fun writeFile(name: String, bytes: ByteArray)
    suspend fun fetch(url: String, maxBytes: Int): ByteArray?

    /** Sends JSON; whether the server took it. */
    suspend fun post(url: String, json: String): Boolean
    fun isSigned(data: ByteArray, signature: ByteArray, publicKey: ByteArray): Boolean

    fun newPage(spec: PageSpec, events: PageEvents): Page

    /** Wipes cookies and site storage of every site, then calls [done]. */
    fun clearSiteData(done: () -> Unit)

    /** The system is replacing the app's window, for instance for dark mode; everything open comes right back. */
    val isRecreating: Boolean get() = false

    /** The phone has a back button (or gesture) that people expect to close panels too. */
    val hasBackButton: Boolean get() = false

    /** Set when this phone's web engine is too old for the filters; calling it opens the update. */
    val updateWebEngine: (() -> Unit)?

    /** This app's version, as people read it: "1.0". */
    val version: String

    /** Another website, in a browser sheet over the app. */
    fun openWebsite(url: String)

    /** A mail, phone or message link. */
    fun openLink(url: String)
    fun hapticWarning()

    /** The apps offered when you hold the app's icon; [AppModel.asked] hears which one was picked. */
    fun setIconMenu(apps: List<Platform>)

    @Composable fun PageView(page: Page, modifier: Modifier)

    /** The phone's own camera, or null where there is none. */
    fun newCamera(): Camera?

    /** What [camera] sees, filling [modifier] and cut to fit. */
    @Composable fun CameraView(camera: Camera, modifier: Modifier)
    fun newVoiceRecorder(): VoiceRecorder

    /**
     * One photo or video from the library, ready for a site. [chosen] is called once something is
     * picked, as a video takes a moment to prepare; [done] with null means it couldn't be read.
     * Neither is called when the person picks nothing.
     */
    fun pickMedia(chosen: () -> Unit, done: (Shot?) -> Unit)

    /** Asks for the camera, and the microphone too when [microphone]; [done] says which are allowed. */
    fun askForCamera(microphone: Boolean, done: (camera: Boolean, microphone: Boolean) -> Unit)
    fun askForMicrophone(done: (Boolean) -> Unit)

    /** A light tap, as for a shutter. */
    fun hapticTap()

    /** Drawn over everything: a video the site plays full screen, where the web engine leaves that to the app. */
    @Composable fun FullscreenVideo(page: Page)
    @Composable fun PopupView(popup: Popup, modifier: Modifier)

    /** What the page has to stay clear of. */
    @Composable fun pageInsets(): WindowInsets

    /** Light or dark clock and battery. */
    @Composable fun BarIcons(darkOnTop: Boolean, darkOnBottom: Boolean)
}

/** Small settings that survive a restart. */
interface Prefs {
    fun getBoolean(key: String, default: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun getInt(key: String, default: Int): Int
    fun putInt(key: String, value: Int)
    fun getString(key: String): String?
    fun putString(key: String, value: String)
}

class PageSpec(
    val url: String,
    /** Runs at the start of every page of [host] and its subdomains, before the site's own scripts. */
    val script: String,
    val host: String,
    val desktopSite: Boolean,
    /** HTML shown at [url] instead of the real page, for tests. */
    val testPage: String?,
    /**
     * Videos may start with sound without a tap on this page. For the mini player: a video picked
     * on the page above it plays here, and would otherwise start muted.
     */
    val soundWithoutTap: Boolean = false,
)

/** One long-lived web view. */
interface Page {
    val url: String?
    fun load(url: String)
    fun reload()
    fun goBack()

    /** Whether the web engine's own swipe may go back, where it has one. */
    fun allowSwipeBack(allowed: Boolean)

    /** Whether pulling down at the top reloads the page. Not on a video, where a pull down shrinks it. */
    fun allowRefresh(allowed: Boolean)

    /** Off screen, or the app in the background: nothing may keep playing. */
    fun pause()
    fun resume()

    /** Whether screen readers may reach the page, false while the loading screen covers it. */
    fun setReadable(readable: Boolean)

    /** Calls [done] once the current content is really on the page. */
    fun whenDrawn(done: () -> Unit)

    /** Reads the colours (0xRRGGBB, or -1 if unknown) of the page's first and last row of pixels. Not called back mid-scroll. */
    fun readEdges(done: (top: Int, bottom: Int) -> Unit)
    fun run(script: String, done: (String?) -> Unit)
    fun close()
}

/** What a web view reports, and the one question it asks. */
interface PageEvents {
    /** Asked before each navigation. When false, whatever should happen instead has been started. */
    fun allows(url: String, mainFrame: Boolean): Boolean

    /** A link that wants a new tab opens in place. */
    fun openHere(url: String)

    /** The page opened a sign-in window, or it closed (null). */
    fun onPopup(popup: Popup?)
    fun onProgress(progress: Float)
    fun onLoading(loading: Boolean)
    /** How many pages back there are, after each move. */
    fun onDepth(pagesBehind: Int)
    fun onFinished()

    /** [url] didn't load. [lost]: the page that was there is gone too. */
    fun onFailed(url: String?, offline: Boolean, lost: Boolean)

    /** JSON from Blocker.js. */
    fun onMessage(json: String)

    /** The system killed the web view; it can't be used again. */
    fun onGone()
}

/**
 * A window a page opened, for "Continue with Google" and "Continue with Apple". The login is
 * passed back to the page that opened it, so it has to be a real second window.
 */
class Popup(val view: Any, private val onClose: () -> Unit) {
    /** Shown above the page, so you can see whose page is asking for a password. Empty while it has no address. */
    var host by mutableStateOf("")

    fun close() = onClose()

    companion object {
        fun isSignIn(url: String): Boolean =
            SiteUrl(url).host.let { it == "accounts.google.com" || googleCountrySignIn.matches(it) || it == "appleid.apple.com" }
    }
}
