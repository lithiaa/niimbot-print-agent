package com.niimbot.printagent.ui

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.niimbot.printagent.pos.PosPhotoRules
import com.niimbot.printagent.pos.PosVideoRules
import com.niimbot.printagent.pos.PosVideoUpload
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

sealed interface ProductVideoPrepareResult {
    data class Success(val upload: PosVideoUpload, val thumbnail: Bitmap?) : ProductVideoPrepareResult
    data class TooLong(val durationMs: Long) : ProductVideoPrepareResult
    data class TooLarge(val bytes: Long) : ProductVideoPrepareResult
    data object Unsupported : ProductVideoPrepareResult
    data object Unreadable : ProductVideoPrepareResult
}

/**
 * Turns a picked or recorded video into a file the POS accepts: at most 30 seconds, at most 50 MB,
 * H.264 MP4 no larger than 720p. Small compatible videos are copied as they are; everything else is
 * re-encoded with Media3 Transformer. The result lives in the app cache until it is uploaded.
 */
object ProductVideoFiles {
    private const val WORK_DIRECTORY = "product-video-upload"
    private const val THUMBNAIL_SIZE_PX = 360
    private const val THUMBNAIL_JPEG_QUALITY = 82
    private const val STALE_FILE_AGE_MS = 24L * 60 * 60 * 1000
    private const val PROGRESS_POLL_MS = 400L

    private data class VideoInfo(
        val durationMs: Long,
        val displayWidth: Int,
        val displayHeight: Int,
        val thumbnail: Bitmap?
    )

    /**
     * Prepares [uri] for upload. [onProgress] receives 0–100 while the video is being compressed
     * (it is not called when the video can be sent unchanged).
     */
    suspend fun prepare(
        context: Context,
        uri: Uri,
        onProgress: (Int) -> Unit = {}
    ): ProductVideoPrepareResult {
        val appContext = context.applicationContext
        val info = withContext(Dispatchers.IO) { readInfo(appContext, uri) }
            ?: return ProductVideoPrepareResult.Unreadable
        when (PosVideoRules.checkDuration(info.durationMs)) {
            PosVideoRules.Check.TOO_LONG -> return ProductVideoPrepareResult.TooLong(info.durationMs)
            PosVideoRules.Check.EMPTY -> return ProductVideoPrepareResult.Unreadable
            else -> Unit
        }
        val output = withContext(Dispatchers.IO) {
            removeStaleFiles(appContext)
            File(workDirectory(appContext), "video-${UUID.randomUUID()}.mp4")
        }
        val sourceSize = withContext(Dispatchers.IO) { sizeOf(appContext, uri) }
        val mediaType = withContext(Dispatchers.IO) { containerType(appContext, uri) }
        val codec = withContext(Dispatchers.IO) { videoCodec(appContext, uri) }
            ?: return ProductVideoPrepareResult.Unsupported

        val copied = if (PosVideoRules.canUploadAsIs(mediaType, codec, info.displayWidth, info.displayHeight, sourceSize)) {
            withContext(Dispatchers.IO) { copy(appContext, uri, output) }
        } else {
            transcode(appContext, uri, output, info, onProgress)
        }
        if (!copied) {
            output.delete()
            return ProductVideoPrepareResult.Unsupported
        }
        val outputSize = output.length()
        if (PosVideoRules.checkSize(outputSize) != PosVideoRules.Check.OK) {
            output.delete()
            return ProductVideoPrepareResult.TooLarge(outputSize)
        }
        val thumbnailJpeg = info.thumbnail?.let { bitmap ->
            withContext(Dispatchers.Default) {
                ByteArrayOutputStream().use { stream ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, THUMBNAIL_JPEG_QUALITY, stream)
                    stream.toByteArray()
                }
            }
        }
        val upload = PosVideoUpload(
            file = output,
            mediaType = "video/mp4",
            fileName = output.name,
            durationMs = info.durationMs,
            thumbnailJpeg = thumbnailJpeg
        )
        return ProductVideoPrepareResult.Success(upload, info.thumbnail)
    }

    /** Removes a prepared file that will not be uploaded (or was uploaded already). */
    fun discard(upload: PosVideoUpload?) {
        upload?.file?.delete()
    }

    private fun readInfo(context: Context, uri: Uri): VideoInfo? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            if (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") return null
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: return null
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            val sideways = rotation == 90 || rotation == 270
            // A frame one second in usually shows the item better than the very first frame.
            val frameTimeUs = minOf(1_000_000L, durationMs * 500L)
            val frame = runCatching {
                retriever.getFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }.getOrNull()
            VideoInfo(
                durationMs = durationMs,
                displayWidth = if (sideways) height else width,
                displayHeight = if (sideways) width else height,
                thumbnail = frame?.let(::squareThumbnail)
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun squareThumbnail(frame: Bitmap): Bitmap? {
        val crop = PosPhotoRules.centeredSquareCrop(frame.width, frame.height) ?: return null
        val square = Bitmap.createBitmap(frame, crop.left, crop.top, crop.size, crop.size)
        return if (square.width > THUMBNAIL_SIZE_PX) {
            Bitmap.createScaledBitmap(square, THUMBNAIL_SIZE_PX, THUMBNAIL_SIZE_PX, true)
        } else {
            square
        }
    }

    private fun sizeOf(context: Context, uri: Uri): Long {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
            }
        }.getOrNull()
        if (queried != null && queried > 0) return queried
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        }.getOrNull() ?: -1L
    }

    private fun containerType(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val header = ByteArray(12)
            var read = 0
            while (read < header.size) {
                val count = input.read(header, read, header.size - read)
                if (count < 0) break
                read += count
            }
            PosVideoRules.detectMediaType(header.copyOf(read))
        }
    }.getOrNull()

    private fun videoCodec(context: Context, uri: Uri): String? {
        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(context, uri, null)
            (0 until extractor.trackCount)
                .map { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }
                .firstOrNull { it?.startsWith("video/") == true }
        } catch (_: Exception) {
            null
        } finally {
            extractor.release()
        }
    }

    private fun copy(context: Context, uri: Uri, output: File): Boolean = runCatching {
        val input = context.contentResolver.openInputStream(uri) ?: return false
        input.use { source ->
            output.outputStream().use { target ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > PosVideoRules.MAX_BYTES) return false
                    target.write(buffer, 0, count)
                }
            }
        }
        true
    }.getOrDefault(false)

    /** Re-encodes to H.264/AAC MP4 with the shorter side at most 720 px. Transformer needs a Looper thread. */
    @OptIn(UnstableApi::class)
    private suspend fun transcode(
        context: Context,
        uri: Uri,
        output: File,
        info: VideoInfo,
        onProgress: (Int) -> Unit
    ): Boolean = withContext(Dispatchers.Main) {
        val (targetWidth, targetHeight) = PosVideoRules.scaledSize(info.displayWidth, info.displayHeight)
        val videoEffects = if (targetWidth > 0 && targetHeight > 0) {
            listOf(Presentation.createForWidthAndHeight(targetWidth, targetHeight, Presentation.LAYOUT_SCALE_TO_FIT))
        } else {
            emptyList()
        }
        val item = EditedMediaItem.Builder(MediaItem.fromUri(uri))
            .setEffects(Effects(emptyList(), videoEffects))
            .build()
        val encoderFactory = DefaultEncoderFactory.Builder(context)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder().setBitrate(PosVideoRules.TARGET_VIDEO_BITRATE).build()
            )
            .build()
        val handler = Handler(Looper.getMainLooper())
        suspendCancellableCoroutine { continuation ->
            val progress = ProgressHolder()
            lateinit var poll: Runnable
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoderFactory)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        handler.removeCallbacks(poll)
                        onProgress(100)
                        if (continuation.isActive) continuation.resume(true)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        handler.removeCallbacks(poll)
                        if (continuation.isActive) continuation.resume(false)
                    }
                })
                .build()
            poll = Runnable {
                if (transformer.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(progress.progress)
                }
                handler.postDelayed(poll, PROGRESS_POLL_MS)
            }
            continuation.invokeOnCancellation {
                handler.post {
                    handler.removeCallbacks(poll)
                    transformer.cancel()
                    output.delete()
                }
            }
            runCatching { transformer.start(item, output.path) }
                .onSuccess { handler.post(poll) }
                .onFailure { if (continuation.isActive) continuation.resume(false) }
        }
    }

    private fun workDirectory(context: Context): File =
        File(context.cacheDir, WORK_DIRECTORY).apply { mkdirs() }

    /** Prepared videos that were never uploaded (for example the app was closed) are cleared after a day. */
    private fun removeStaleFiles(context: Context) {
        val cutoff = System.currentTimeMillis() - STALE_FILE_AGE_MS
        workDirectory(context).listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }
}
