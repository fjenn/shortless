package tech.opena.sanscroll

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.MirrorMode
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.File

/** The phone's camera through CameraX: preview, photos and videos with sound. */
internal class AndroidCamera(private val app: Context, private val owner: () -> LifecycleOwner?) : Camera {
    override val state = CameraState()
    val view: PreviewView = PreviewView(app).apply {
        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        scaleType = PreviewView.ScaleType.FILL_CENTER
    }

    private var provider: ProcessCameraProvider? = null
    private var camera: androidx.camera.core.Camera? = null
    private var photos: ImageCapture? = null
    private var videos: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var recorded: File? = null
    private var stopped: ((Shot?) -> Unit)? = null
    private var began = 0L
    private var sound = false
    private val main = ContextCompat.getMainExecutor(app)
    private val folder = File(app.cacheDir, "camera").apply { mkdirs() }

    override fun start(front: Boolean) {
        state.front = front
        ProcessCameraProvider.getInstance(app).addListener({
            provider = runCatching { ProcessCameraProvider.getInstance(app).get() }.getOrNull()
            bind()
        }, main)
    }

    private fun bind() {
        val provider = provider ?: return fail()
        val owner = owner() ?: return fail()
        state.ready = false
        val selector = if (state.front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val tall = ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY).build()
        val preview = Preview.Builder().setResolutionSelector(tall).build().also { it.surfaceProvider = view.surfaceProvider }
        val photos = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setResolutionSelector(tall)
            .build()
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.fromOrderedList(listOf(Quality.FHD, Quality.HD, Quality.SD), FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
            .setTargetVideoEncodingBitRate(4_000_000)
            .build()
        val videos = VideoCapture.Builder(recorder).setMirrorMode(MirrorMode.MIRROR_MODE_ON_FRONT_ONLY).build()
        provider.unbindAll()
        // Some phones can't run all three at once; then videos go.
        camera = runCatching { provider.bindToLifecycle(owner, selector, preview, photos, videos) }
            .onSuccess { this.videos = videos }
            .recoverCatching { this.videos = null; provider.bindToLifecycle(owner, selector, preview, photos) }
            .onFailure { Log.w("Shortless", "camera", it) }
            .getOrNull() ?: return fail()
        this.photos = photos
        val camera = camera ?: return
        state.hasFlash = camera.cameraInfo.hasFlashUnit()
        view.previewStreamState.removeObservers(owner)
        camera.cameraInfo.zoomState.observe(owner) { zoom ->
            state.minZoom = zoom.minZoomRatio
            state.maxZoom = minOf(zoom.maxZoomRatio, 10f)
            state.zoom = zoom.zoomRatio
            state.stops = listOfNotNull(
                zoom.minZoomRatio.takeIf { it < 0.95f }?.let { 0.5f.coerceAtLeast(it) },
                1f,
                2f.takeIf { zoom.maxZoomRatio >= 2f && !state.front },
            )
        }
        view.previewStreamState.observe(owner) { state.ready = it == PreviewView.StreamState.STREAMING }
        state.failed = false
    }

    private fun fail() {
        state.failed = true
        state.ready = false
    }

    override fun flip() {
        if (recording != null) return
        state.front = !state.front
        bind()
    }

    override fun zoomTo(zoom: Float) {
        camera?.cameraControl?.setZoomRatio(zoom.coerceIn(state.minZoom, state.maxZoom))
    }

    override fun takePhoto(done: (Shot?) -> Unit) {
        val photos = photos ?: return done(null)
        photos.flashMode = if (state.flash && !state.front) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
        val file = File(folder, "photo.jpg")
        val front = state.front
        photos.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), main, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                done(runCatching { file.readBytes() }.getOrNull()?.let { Shot(it, video = false, mirror = front) })
                file.delete()
            }

            override fun onError(exception: ImageCaptureException) {
                Log.w("Shortless", "photo", exception)
                done(null)
            }
        })
    }

    @SuppressLint("MissingPermission") // asked for before the camera opens
    override fun startVideo(withSound: Boolean): Boolean {
        val videos = videos ?: return false
        if (recording != null) return false
        val file = File(folder, "video.mp4").also { it.delete() }
        recorded = file
        sound = withSound
        if (state.flash && !state.front) camera?.cameraControl?.enableTorch(true)
        val options = FileOutputOptions.Builder(file).setDurationLimitMillis(60_500).build()
        recording = videos.output.prepareRecording(app, options)
            .apply { if (withSound) withAudioEnabled() }
            .start(main) { event ->
                if (event is VideoRecordEvent.Start) began = System.currentTimeMillis()
                if (event is VideoRecordEvent.Finalize) finished(event)
            }
        state.recording = true
        return true
    }

    private fun finished(event: VideoRecordEvent.Finalize) {
        val ms = event.recordingStats.recordedDurationNanos / 1_000_000
        val ok = !event.hasError() || event.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED
        val bytes = recorded?.takeIf { ok }?.let { runCatching { it.readBytes() }.getOrNull() }
        recorded?.delete()
        recording = null
        state.recording = false
        camera?.cameraControl?.enableTorch(false)
        val done = stopped
        stopped = null
        done?.invoke(bytes?.takeIf { ms > 300 }?.let { Shot(it, video = true, mirror = false, durationMs = ms, sound = sound) })
    }

    override fun stopVideo(done: (Shot?) -> Unit) {
        val recording = recording ?: return done(null)
        stopped = done
        recording.stop()
    }

    override fun stop() {
        recording?.close()
        recording = null
        state.recording = false
        provider?.unbindAll()
        state.ready = false
    }
}

/** Voice notes as AAC in an .m4a. */
internal class AndroidVoiceRecorder(private val app: Context) : VoiceRecorder {
    private var recorder: MediaRecorder? = null
    private val file = File(app.cacheDir, "voice.m4a")
    private var began = 0L

    override fun start(): Boolean {
        cancel()
        val recorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(app) else @Suppress("DEPRECATION") MediaRecorder()
        return runCatching {
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioChannels(1)
            recorder.setAudioSamplingRate(44_100)
            recorder.setAudioEncodingBitRate(64_000)
            recorder.setMaxDuration(5 * 60_000)
            recorder.setOutputFile(file.path)
            recorder.prepare()
            recorder.start()
            this.recorder = recorder
            began = System.currentTimeMillis()
        }.onFailure { recorder.release() }.isSuccess
    }

    override fun stop(done: (ByteArray?, Long) -> Unit) {
        val recorder = recorder ?: return done(null, 0)
        this.recorder = null
        val ms = System.currentTimeMillis() - began
        val ok = runCatching { recorder.stop() }.isSuccess
        recorder.release()
        done(if (ok) runCatching { file.readBytes() }.getOrNull() else null, ms)
        file.delete()
    }

    override fun cancel() {
        recorder?.let { runCatching { it.stop() }; it.release() }
        recorder = null
        file.delete()
    }
}
