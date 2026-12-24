package tech.opena.sanscroll

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The phone's own camera, for a site whose web camera falls short (Snapchat's is built for
 * computers: one fixed lens, no zoom, mirrored, low resolution). What it takes is handed to the
 * site, which then shows, edits and sends it as if its own camera had taken it.
 */
interface Camera {
    val state: CameraState
    fun start(front: Boolean)
    fun flip()

    /** As the camera app says it: 0.5 is the ultra wide, 1 the main lens. */
    fun zoomTo(zoom: Float)
    fun takePhoto(done: (Shot?) -> Unit)

    /** False if it couldn't start. */
    fun startVideo(withSound: Boolean): Boolean
    fun stopVideo(done: (Shot?) -> Unit)
    fun stop()
}

/** What the camera shows, for the controls around it. */
class CameraState {
    var front by mutableStateOf(false)
    var zoom by mutableFloatStateOf(1f)
    var minZoom by mutableFloatStateOf(1f)
    var maxZoom by mutableFloatStateOf(1f)

    /** Zoom levels with a lens of their own, or worth a button: 0.5, 1, 2, 5. */
    var stops by mutableStateOf(listOf(1f))
    var hasFlash by mutableStateOf(false)
    var flash by mutableStateOf(false)
    var recording by mutableStateOf(false)

    /** The camera is up and showing a picture. */
    var ready by mutableStateOf(false)
    var failed by mutableStateOf(false)
}

/**
 * A photo (JPEG) or video (MP4: H.264 and AAC). [mirror]: a front camera photo that still has
 * to be flipped to look as it did on screen. [whole]: from the library, so all of it is shown,
 * with black around it if it isn't the screen's shape; otherwise it's cut to what was on screen.
 */
class Shot(val bytes: ByteArray, val video: Boolean, val mirror: Boolean, val durationMs: Long = 0, val sound: Boolean = false, val whole: Boolean = false)

/** A voice note: AAC in an .m4a, the format the phone apps play everywhere. */
interface VoiceRecorder {
    /** False if it couldn't start, for instance without the microphone. */
    fun start(): Boolean
    fun stop(done: (bytes: ByteArray?, durationMs: Long) -> Unit)
    fun cancel()
}
