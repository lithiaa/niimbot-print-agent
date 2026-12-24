package com.niimbot.printagent.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.util.LruCache
import com.niimbot.printagent.pos.PosApiClient
import com.niimbot.printagent.pos.PosApiResult
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Small product photo previews kept in memory and on disk, so a photo is downloaded from the POS
 * once and every later scroll or visit reads a few-kilobyte file instead of the full original.
 *
 * Entries are keyed by the photo reference and preview size. The POS names every uploaded photo
 * with a fresh UUID, so a reference never points at different content and entries need no expiry;
 * the disk cache only drops its least recently used files once it grows past [DISK_LIMIT_BYTES].
 */
object ProductPhotoCache {
    private const val DIRECTORY = "product-photo-previews"
    private const val DISK_LIMIT_BYTES = 40L * 1024 * 1024
    private const val JPEG_QUALITY = 82
    private const val MAX_PARALLEL_DOWNLOADS = 4
    private const val TRIM_EVERY_WRITES = 20

    private val memory = object : LruCache<String, Bitmap>(memoryLimitKb()) {
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    /** Limits simultaneous originals so the photos on screen are not queued behind ones scrolled past. */
    private val downloads = Semaphore(MAX_PARALLEL_DOWNLOADS)
    private val diskLock = Any()
    private var writesSinceTrim = 0

    /** The preview already in memory, or null; cheap enough to call while binding a list row. */
    fun cached(reference: String, sizePx: Int): Bitmap? = memory.get(key(reference, sizePx))

    /**
     * Returns a square preview of at most [sizePx] pixels for [reference]: from memory, else from
     * the disk cache, else by calling [download] for the original and storing the shrunken result.
     */
    suspend fun load(
        context: Context,
        reference: String,
        sizePx: Int,
        download: suspend () -> ByteArray?
    ): Bitmap? {
        val key = key(reference, sizePx)
        memory.get(key)?.let { return it }
        val file = File(directory(context), "${sha1(key)}.jpg")
        readFromDisk(file)?.let { bitmap ->
            memory.put(key, bitmap)
            return bitmap
        }
        val original = downloads.withPermit { download() } ?: return null
        val preview = withContext(Dispatchers.Default) {
            ProductPhotoFiles.decodePreview(original, sizePx)
        } ?: return null
        memory.put(key, preview)
        writeToDisk(context, file, preview)
        return preview
    }

    /** [load] for a photo stored on the POS, downloading the original only when no preview is cached. */
    suspend fun loadFromPos(
        context: Context,
        posApiClient: PosApiClient,
        baseUrl: String,
        reference: String,
        sizePx: Int
    ): Bitmap? = load(context, reference, sizePx) {
        (posApiClient.downloadProductPhoto(baseUrl, reference) as? PosApiResult.Success)?.value
    }

    private suspend fun readFromDisk(file: File): Bitmap? = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext null
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        val bitmap = runCatching { BitmapFactory.decodeFile(file.path, options) }.getOrNull()
        if (bitmap == null) {
            file.delete()
        } else {
            // Marks the file as recently used so trimming removes older previews first.
            file.setLastModified(System.currentTimeMillis())
        }
        bitmap
    }

    private suspend fun writeToDisk(context: Context, file: File, preview: Bitmap) = withContext(Dispatchers.IO) {
        runCatching {
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.outputStream().use { output ->
                if (!opaque(preview).compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, output)) {
                    error("JPEG encoding failed")
                }
            }
            if (!temp.renameTo(file)) temp.delete()
        }
        val trimNow = synchronized(diskLock) {
            writesSinceTrim += 1
            if (writesSinceTrim >= TRIM_EVERY_WRITES) {
                writesSinceTrim = 0
                true
            } else {
                false
            }
        }
        if (trimNow) trimDisk(directory(context))
    }

    private fun trimDisk(directory: File) {
        val files = directory.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (file in files) {
            if (total <= DISK_LIMIT_BYTES) break
            val size = file.length()
            if (file.delete()) total -= size
        }
    }

    /** JPEG has no transparency; flatten transparent photos onto white instead of black. */
    private fun opaque(bitmap: Bitmap): Bitmap {
        if (!bitmap.hasAlpha()) return bitmap
        val flattened = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(flattened).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        return flattened
    }

    private fun directory(context: Context): File =
        File(context.applicationContext.cacheDir, DIRECTORY).apply { mkdirs() }

    private fun key(reference: String, sizePx: Int) = "$sizePx|${reference.trim()}"

    private fun sha1(value: String): String =
        MessageDigest.getInstance("SHA-1").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun memoryLimitKb(): Int =
        (Runtime.getRuntime().maxMemory() / 1024 / 8).coerceAtMost(32L * 1024).toInt()
}
