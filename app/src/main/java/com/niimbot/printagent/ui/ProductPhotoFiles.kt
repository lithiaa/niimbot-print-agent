package com.niimbot.printagent.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.net.Uri
import android.provider.OpenableColumns
import com.niimbot.printagent.pos.PosPhotoRules
import com.niimbot.printagent.pos.PosPhotoUpload
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface ProductPhotoReadResult {
    data class Success(val upload: PosPhotoUpload, val preview: Bitmap) : ProductPhotoReadResult
    data object TooLarge : ProductPhotoReadResult
    data object Unsupported : ProductPhotoReadResult
    data object Unreadable : ProductPhotoReadResult
}

object ProductPhotoFiles {
    suspend fun read(context: Context, uri: Uri): ProductPhotoReadResult = withContext(Dispatchers.IO) {
        val bytes = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > PosPhotoRules.MAX_INPUT_BYTES) return@withContext ProductPhotoReadResult.TooLarge
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        }.getOrNull() ?: return@withContext ProductPhotoReadResult.Unreadable
        if (bytes.isEmpty()) return@withContext ProductPhotoReadResult.Unreadable
        val mediaType = PosPhotoRules.detectMediaType(bytes)
            ?: return@withContext ProductPhotoReadResult.Unsupported
        val originalName = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
        }.getOrNull()
        val square = decodePreview(bytes) ?: return@withContext ProductPhotoReadResult.Unsupported
        var uploadType = mediaType
        var convertedBytes = encodeSquare(square, uploadType)
            ?: return@withContext ProductPhotoReadResult.Unsupported
        if (!PosPhotoRules.isWithinSizeLimit(convertedBytes) && uploadType != "image/jpeg") {
            // A detailed 2048 px PNG/WebP can outgrow the limit; as JPEG it always fits.
            uploadType = "image/jpeg"
            convertedBytes = encodeSquare(square, uploadType)
                ?: return@withContext ProductPhotoReadResult.Unsupported
        }
        if (!PosPhotoRules.isWithinSizeLimit(convertedBytes)) {
            return@withContext ProductPhotoReadResult.TooLarge
        }
        // Keep only a small thumbnail in memory; the full-size bitmap is no longer needed.
        val preview = if (square.width > PosPhotoRules.PREVIEW_SIDE_PX) {
            Bitmap.createScaledBitmap(square, PosPhotoRules.PREVIEW_SIDE_PX, PosPhotoRules.PREVIEW_SIDE_PX, true)
                .also { if (it !== square) square.recycle() }
        } else {
            square
        }
        ProductPhotoReadResult.Success(
            PosPhotoUpload(
                convertedBytes,
                uploadType,
                PosPhotoRules.normalizedFileName(originalName, uploadType)
            ),
            preview
        )
    }

    /**
     * Decodes the centered square of a photo, upright, at most [targetSize] pixels wide. Only the
     * square is decoded where possible, so a 12-50 MP camera photo does not need a full-size bitmap.
     */
    fun decodePreview(bytes: ByteArray, targetSize: Int = PosPhotoRules.OUTPUT_SIDE_PX): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        decodeCenterSquare(bytes, bounds.outWidth, bounds.outHeight, targetSize)?.let { return it }
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > targetSize * 2 || bounds.outHeight / sampleSize > targetSize * 2) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?.let { ProductFramePhotos.applyOrientation(it, exifOrientation(bytes)) }
            ?: return null
        val crop = PosPhotoRules.centeredSquareCrop(decoded.width, decoded.height) ?: return null
        val square = Bitmap.createBitmap(decoded, crop.left, crop.top, crop.size, crop.size)
        return if (square.width > targetSize) {
            Bitmap.createScaledBitmap(square, targetSize, targetSize, true)
        } else {
            square
        }
    }

    /**
     * The centered square is the same region whichever way the photo is rotated or mirrored, so it
     * can be cut from the stored pixels first and turned upright afterwards.
     */
    @Suppress("DEPRECATION")
    private fun decodeCenterSquare(bytes: ByteArray, width: Int, height: Int, targetSize: Int): Bitmap? {
        val crop = PosPhotoRules.centeredSquareCrop(width, height) ?: return null
        var sampleSize = 1
        while (crop.size / (sampleSize * 2) >= targetSize) sampleSize *= 2
        val region = runCatching {
            val decoder = BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false) ?: return null
            try {
                decoder.decodeRegion(
                    Rect(crop.left, crop.top, crop.left + crop.size, crop.top + crop.size),
                    BitmapFactory.Options().apply { inSampleSize = sampleSize }
                )
            } finally {
                decoder.recycle()
            }
        }.getOrNull() ?: return null
        val upright = ProductFramePhotos.applyOrientation(region, exifOrientation(bytes))
        val side = minOf(upright.width, upright.height)
        val square = if (upright.width != upright.height) {
            Bitmap.createBitmap(upright, (upright.width - side) / 2, (upright.height - side) / 2, side, side)
        } else {
            upright
        }
        return if (square.width > targetSize) {
            Bitmap.createScaledBitmap(square, targetSize, targetSize, true)
        } else {
            square
        }
    }

    /** Camera JPEGs are often stored sideways with an EXIF rotation; formats without EXIF are upright. */
    internal fun exifOrientation(bytes: ByteArray): Int = runCatching {
        ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    @Suppress("DEPRECATION")
    private fun encodeSquare(bitmap: Bitmap, mediaType: String): ByteArray? {
        val format = when (mediaType) {
            "image/jpeg" -> Bitmap.CompressFormat.JPEG
            "image/png" -> Bitmap.CompressFormat.PNG
            "image/webp" -> Bitmap.CompressFormat.WEBP
            else -> return null
        }
        val quality = if (mediaType == "image/png") 100 else 90
        return ByteArrayOutputStream().use { output ->
            if (!bitmap.compress(format, quality, output)) return null
            output.toByteArray()
        }
    }
}
