package tech.opena.sanscroll

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Photos and videos from the library, the way sites take them: upright in their pixels, a JPEG or
 * a 720x1280 H.264 MP4 of at most a minute, with black around a video of another shape.
 */
internal class AndroidMedia(private val app: Context) {
    private val scope: CoroutineScope = MainScope()

    fun read(uri: Uri, done: (Shot?) -> Unit) {
        if (app.contentResolver.getType(uri)?.startsWith("video/") == true) return video(uri, done)
        scope.launch {
            val jpeg = withContext(Dispatchers.IO) {
                runCatching { photo(uri) }.onFailure { Log.w("Shortless", "library photo", it) }.getOrNull()
            }
            done(jpeg?.let { Shot(it, video = false, mirror = false, whole = true) })
        }
    }

    private fun photo(uri: Uri): ByteArray {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val long = maxOf(info.size.width, info.size.height)
            if (long > 3200) decoder.setTargetSize(maxOf(1, info.size.width * 3200 / long), maxOf(1, info.size.height * 3200 / long))
        }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
    }

    @OptIn(UnstableApi::class)
    private fun video(uri: Uri, done: (Shot?) -> Unit) {
        val out = File(app.cacheDir, "camera").apply { mkdirs() }.resolve("picked.mp4").also { it.delete() }
        scope.launch {
            val sound = withContext(Dispatchers.IO) {
                runCatching {
                    MediaMetadataRetriever().run {
                        setDataSource(app, uri)
                        extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO).also { release() } != null
                    }
                }.getOrDefault(false)
            }
            fun finish(ok: Boolean, ms: Long) = scope.launch {
                val bytes = if (!ok) null else withContext(Dispatchers.IO) { runCatching { out.readBytes() }.getOrNull() }
                out.delete()
                done(bytes?.let { Shot(it, video = true, mirror = false, durationMs = ms, sound = sound, whole = true) })
            }
            val minute = MediaItem.ClippingConfiguration.Builder().setEndPositionMs(60_000).build()
            val item = EditedMediaItem.Builder(MediaItem.Builder().setUri(uri).setClippingConfiguration(minute).build())
                .setEffects(Effects(emptyList(), listOf(Presentation.createForWidthAndHeight(720, 1280, Presentation.LAYOUT_SCALE_TO_FIT))))
                .build()
            val composition = Composition.Builder(EditedMediaItemSequence.Builder(item).build())
                // HDR becomes ordinary colour, which every phone shows.
                .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                .build()
            runCatching {
                Transformer.Builder(app)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    // Otherwise a tall video may be written lying down, with a note to turn it.
                    .setPortraitEncodingEnabled(true)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, result: ExportResult) { finish(true, result.durationMs) }
                        override fun onError(composition: Composition, result: ExportResult, exception: ExportException) {
                            Log.w("Shortless", "library video", exception)
                            finish(false, 0)
                        }
                    })
                    .build()
                    .start(composition, out.path)
            }.onFailure { Log.w("Shortless", "library video", it); finish(false, 0) }
        }
    }
}
