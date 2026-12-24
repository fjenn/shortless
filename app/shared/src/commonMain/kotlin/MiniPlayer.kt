package tech.opena.sanscroll

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * A video shrunk into a small player at the bottom, as in YouTube's app, while a second page of
 * the site is browsed above it. The video's page itself shrinks, so it keeps playing as it was.
 */
class MiniPlayer(private val model: AppModel, val platform: Platform) {
    /** The page for browsing while the video plays small; null when there is no mini player. */
    var browser by mutableStateOf<WebSession?>(null)
        private set

    /** The video is in the small player (otherwise it fills the screen, the browser under it). */
    var small by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    var title by mutableStateOf("")
        private set

    fun minimize(video: WebSession) {
        if (!video.isWatching) return
        val page = browser ?: model.newBrowser(platform, video.cameFrom ?: video.rules.homeUrl).also {
            it.underPlayer = true
            browser = it
        }
        page.onWatch = { url ->
            video.show(url)
            expand(video)
        }
        video.showAsMini(true)
        small = true
        refresh(video)
    }

    fun expand(video: WebSession) {
        video.showAsMini(false)
        small = false
    }

    /** The video is closed; the page you were browsing becomes the site. */
    fun close(video: WebSession) {
        video.pauseVideo()
        release()?.let { model.keepBrowser(platform, it) }
    }

    /** Ends the mini player and gives back the page that was browsed under it. */
    fun release(): WebSession? {
        small = false
        return browser?.also {
            browser = null
            it.underPlayer = false
            it.onWatch = null
        }
    }

    /** The video's page went somewhere without a video: the browsing page is no longer needed. */
    fun drop() {
        release()?.close()
    }

    fun playOrPause(video: WebSession) {
        video.playOrPause()
        playing = !playing
    }

    fun refresh(video: WebSession) = video.readPlayer { now, name ->
        playing = now
        if (name.isNotBlank()) title = name
    }
}
