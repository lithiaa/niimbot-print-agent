package com.niimbot.printagent.ui

import com.niimbot.printagent.util.AppLanguage
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Reading the photo chosen for the frame, and saving the finished image. */
object ProductFramePhotos {
    const val GALLERY_FOLDER = "Lithia"

    /** Upper bound for the longer decoded side, to keep very long images within memory. */
    private const val MAX_DECODED_SIDE = 4096

    /**
     * Decodes [uri] so its shorter side is still at least [minSide] px (when the source allows),
     * then applies the EXIF orientation so camera photos are upright.
     */
    suspend fun decode(context: Context, uri: Uri, minSide: Int): Bitmap? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            var sampleSize = 1
            while (
                minOf(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >= minSide ||
                maxOf(bounds.outWidth, bounds.outHeight) / sampleSize > MAX_DECODED_SIDE
            ) sampleSize *= 2
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                ?: return@runCatching null
            // Formats without EXIF (PNG, some WebP) must still decode, so read orientation separately.
            val orientation = runCatching {
                resolver.openInputStream(uri)?.use { input ->
                    ExifInterface(input).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL
                    )
                }
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            applyOrientation(decoded, orientation)
        }.getOrNull()
    }

    /** Saves a JPEG into Pictures/[GALLERY_FOLDER] through MediaStore (Android 10+). */
    @RequiresApi(Build.VERSION_CODES.Q)
    suspend fun saveToGallery(context: Context, jpeg: ByteArray, displayName: String): Uri? =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/$GALLERY_FOLDER"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values) ?: return@withContext null
            val written = runCatching {
                resolver.openOutputStream(uri)?.use { it.write(jpeg) } ?: error(AppLanguage.text("Output tidak tersedia", "Output is not available"))
                resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                    null,
                    null
                )
            }.isSuccess
            if (written) uri else {
                runCatching { resolver.delete(uri, null, null) }
                null
            }
        }

    /** Writes [jpeg] to a document the user picked with the system file picker. */
    suspend fun writeToDocument(context: Context, uri: Uri, jpeg: ByteArray): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openOutputStream(uri, "w")?.use { it.write(jpeg) }
                    ?: error(AppLanguage.text("Output tidak tersedia", "Output is not available"))
            }.isSuccess
        }

    /** Turns [bitmap] upright according to an EXIF orientation; may recycle [bitmap]. */
    internal fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }
}
