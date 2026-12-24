package tech.opena.sanscroll.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.opena.sanscroll.Camera
import tech.opena.sanscroll.Os
import tech.opena.sanscroll.Shot
import tech.opena.sanscroll.res.*
import kotlin.math.pow
import kotlin.math.roundToInt

/** The longest video, as on Snapchat. */
private const val MAX_VIDEO_MS = 60_000L

/** How long a press lasts before it records instead of taking a photo. */
private const val HOLD_MS = 280L

/**
 * The phone's own camera over the whole screen, as in the camera apps: tap the shutter for a
 * photo, hold it for a video. Pinch to zoom, double tap to switch cameras.
 *
 * [onShot] gets what was taken, with the width:height of the picture on screen so the photo can
 * be cut to what was seen. [busy]: it is being handed over. [problem]: a word for the person.
 */
@Composable
fun CameraScreen(
    os: Os,
    camera: Camera,
    busy: Boolean,
    problem: String?,
    onShot: (Shot, aspect: Float) -> Unit,
    onClose: () -> Unit,
) {
    val state = camera.state
    var denied by remember { mutableStateOf(false) }
    var sound by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(Size(9f, 16f)) }
    // Read when used: the shutter keeps the functions it was first given.
    fun aspect() = if (size.height > 0f) size.width / size.height else 9f / 16f
    val shot by rememberUpdatedState(onShot)
    // Something from the library is being read, before it is handed over.
    var reading by remember { mutableStateOf(false) }
    var unread by remember { mutableStateOf(false) }
    val isBusy by rememberUpdatedState(busy || reading)

    DisposableEffect(camera) {
        os.askForCamera(microphone = true) { cameraAllowed, micAllowed ->
            sound = micAllowed
            if (cameraAllowed) camera.start(front = false) else denied = true
        }
        onDispose { camera.stop() }
    }

    // A bright screen is the front camera's flash.
    var screenFlash by remember { mutableStateOf(false) }
    var zoomShown by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var zoomHide by remember { mutableStateOf<Job?>(null) }
    fun showZoom() {
        zoomShown = true
        zoomHide?.cancel()
        zoomHide = scope.launch { delay(900); zoomShown = false }
    }

    fun pick() {
        if (isBusy || state.recording) return
        unread = false
        os.pickMedia(chosen = { reading = true }) {
            reading = false
            if (it != null) shot(it, aspect()) else unread = true
        }
    }

    fun photo() {
        if (isBusy || !state.ready) return
        os.hapticTap()
        val take = { camera.takePhoto { it?.let { s -> shot(s, aspect()) }; screenFlash = false } }
        if (state.flash && state.front) {
            screenFlash = true
            scope.launch { delay(250); take() }
        } else take()
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onSizeChanged { size = Size(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(camera) {
                detectTransformGestures { _, _, zoom, _ ->
                    if (zoom != 1f && state.ready) {
                        camera.zoomTo((state.zoom * zoom).coerceIn(state.minZoom, state.maxZoom))
                        showZoom()
                    }
                }
            }
            .pointerInput(camera) { detectTapGestures(onDoubleTap = { if (!state.recording) camera.flip() }) },
    ) {
        if (!denied) os.CameraView(camera, Modifier.fillMaxSize())

        AnimatedVisibility(screenFlash, enter = fadeIn(tween(80)), exit = fadeOut(tween(200))) {
            Box(Modifier.fillMaxSize().background(Color(0xFFFFF8E7)))
        }

        val message = when {
            unread -> stringResource(Res.string.camera_not_read)
            denied -> stringResource(Res.string.camera_denied)
            state.failed -> stringResource(Res.string.camera_failed)
            else -> problem
        }
        if (message != null) {
            Text(
                message,
                Modifier.align(Alignment.Center).padding(32.dp).background(Color(0x99000000), RoundedCornerShape(14.dp)).padding(16.dp),
                color = Color.White, fontSize = 16.sp, textAlign = TextAlign.Center,
            )
        }

        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            // Top: close on the left, then flip and flash down the right.
            RoundButton(Res.drawable.ic_close, stringResource(Res.string.camera_close), Modifier.align(Alignment.TopStart).padding(16.dp)) {
                if (!state.recording) onClose()
            }
            Column(Modifier.align(Alignment.TopEnd).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                RoundButton(Res.drawable.ic_flip, stringResource(Res.string.camera_flip)) { if (!state.recording) camera.flip() }
                if (state.hasFlash || state.front) {
                    RoundButton(
                        if (state.flash) Res.drawable.ic_flash_on else Res.drawable.ic_flash_off,
                        stringResource(if (state.flash) Res.string.camera_flash_on else Res.string.camera_flash_off),
                        tint = if (state.flash) Color(0xFFFFE14D) else Color.White,
                    ) { state.flash = !state.flash }
                }
            }

            AnimatedVisibility(zoomShown, Modifier.align(Alignment.Center), enter = fadeIn(), exit = fadeOut()) {
                Text(
                    zoomLabel(state.zoom) + "×",
                    Modifier.background(Color(0x66000000), RoundedCornerShape(20.dp)).padding(horizontal = 16.dp, vertical = 8.dp),
                    color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                )
            }

            Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (state.stops.size > 1 && !state.recording) {
                    ZoomStops(state.stops, state.zoom) { camera.zoomTo(it); showZoom() }
                }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (!state.recording) {
                        RoundButton(
                            Res.drawable.ic_library, stringResource(Res.string.camera_library),
                            Modifier.align(Alignment.CenterStart).padding(start = 40.dp), size = 52.dp,
                        ) { pick() }
                    }
                    Shutter(
                    recording = state.recording,
                    enabled = state.ready && !isBusy,
                    onPhoto = ::photo,
                    onStartVideo = {
                        if (state.ready && !isBusy && camera.startVideo(sound)) os.hapticTap()
                    },
                    onStopVideo = { camera.stopVideo { it?.let { s -> shot(s, aspect()) } } },
                    zoom = { state.zoom },
                    onZoom = {
                        camera.zoomTo(it.coerceIn(state.minZoom, state.maxZoom))
                        showZoom()
                    },
                    )
                }
            }
        }

        if (isBusy) {
            Box(Modifier.fillMaxSize().background(Color(0x66000000)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White)
                    Text(stringResource(Res.string.camera_preparing), Modifier.padding(top = 12.dp), color = Color.White)
                }
            }
        }
    }
}

private fun zoomLabel(zoom: Float): String {
    val tenths = (zoom * 10).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}".removePrefix("0")
}

/** One button per lens, as in the camera app: .5, 1×, 2, 5. The one in use shows the exact zoom. */
@Composable
private fun ZoomStops(stops: List<Float>, zoom: Float, pick: (Float) -> Unit) {
    val current = stops.lastOrNull { zoom >= it - 0.05f } ?: stops.first()
    Row(
        Modifier.padding(bottom = 18.dp).background(Color(0x40000000), CircleShape).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (stop in stops) {
            val on = stop == current
            Box(
                Modifier.size(if (on) 40.dp else 34.dp).clip(CircleShape)
                    .background(if (on) Color(0x99000000) else Color(0x33000000))
                    .clickable(role = Role.Button) { pick(stop) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (on) zoomLabel(zoom) + "×" else zoomLabel(stop),
                    color = if (on) Color(0xFFFFE14D) else Color.White,
                    fontSize = if (on) 13.sp else 12.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/** How far a finger slides for twice the zoom. */
private val DOUBLE_ZOOM = 110.dp

/**
 * Zoom from a finger sliding while it films: up is closer, down is wider, from where the zoom
 * was. Up to [slop] pixels are just a finger resting.
 */
internal class ZoomSwipe(private val double: Float, private val slop: Float) {
    private var from = Float.NaN
    private var zoom = 1f
    private var moving = false

    /** The zoom for a finger at height [y] (down is more), or null while it rests. */
    fun move(y: Float, now: Float): Float? {
        if (from.isNaN()) from = y
        if (!moving) {
            if (kotlin.math.abs(y - from) < slop) return null
            moving = true
            from = y
            zoom = now
        }
        return zoom * 2f.pow((from - y) / double)
    }
}

/** Tap: a photo. Hold: a video for as long as it's held, up to a minute, with the time running round the ring; slide up or down to zoom. */
@Composable
private fun Shutter(recording: Boolean, enabled: Boolean, onPhoto: () -> Unit, onStartVideo: () -> Unit, onStopVideo: () -> Unit, zoom: () -> Float, onZoom: (Float) -> Unit) {
    var elapsed by remember { mutableFloatStateOf(0f) }
    val photo by rememberUpdatedState(onPhoto)
    val start by rememberUpdatedState(onStartVideo)
    val stop by rememberUpdatedState(onStopVideo)
    val isRecording by rememberUpdatedState(recording)
    val zoomNow by rememberUpdatedState(zoom)
    val zoomTo by rememberUpdatedState(onZoom)
    LaunchedEffect(recording) {
        elapsed = 0f
        if (!recording) return@LaunchedEffect
        val began = kotlin.time.TimeSource.Monotonic.markNow()
        while (true) {
            val ms = began.elapsedNow().inWholeMilliseconds
            elapsed = ms / MAX_VIDEO_MS.toFloat()
            if (ms >= MAX_VIDEO_MS) { stop(); break }
            delay(50)
        }
    }
    val scale by animateFloatAsState(if (recording) 1.25f else 1f)
    val label = stringResource(Res.string.camera_shutter)
    val scope = rememberCoroutineScope()
    Box(
        Modifier.size(84.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                role = Role.Button
                onClick { photo(); true }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val finger = awaitFirstDown().id
                    var held = false
                    val hold = scope.launch { delay(HOLD_MS); held = true; start() }
                    // Followed wherever it goes, so sliding off the button doesn't end the video.
                    val swipe = ZoomSwipe(DOUBLE_ZOOM.toPx(), viewConfiguration.touchSlop)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == finger } ?: break
                        if (!change.pressed) break
                        if (held && isRecording) swipe.move(change.position.y, zoomNow())?.let(zoomTo)
                    }
                    hold.cancel()
                    if (!held) photo() else if (isRecording) stop()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val ring = 5.dp.toPx()
            val r = size.minDimension / 2 * scale - ring / 2
            drawCircle(Color.White.copy(alpha = if (enabled) 1f else 0.5f), radius = r, style = Stroke(ring))
            if (recording) {
                drawArc(
                    Color(0xFFFF3B30), -90f, 360f * elapsed, false,
                    topLeft = Offset(center.x - r, center.y - r), size = Size(r * 2, r * 2),
                    style = Stroke(ring, cap = StrokeCap.Round),
                )
                drawCircle(Color(0xFFFF3B30), radius = r * 0.42f)
            }
        }
    }
}

@Composable
private fun RoundButton(
    icon: org.jetbrains.compose.resources.DrawableResource,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    size: androidx.compose.ui.unit.Dp = 44.dp,
    onClick: () -> Unit,
) {
    Box(
        modifier.size(size).clip(CircleShape).background(Color(0x59000000)).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = tint)
    }
}
