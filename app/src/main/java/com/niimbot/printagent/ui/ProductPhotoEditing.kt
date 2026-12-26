package com.niimbot.printagent.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import com.niimbot.printagent.pos.PosPhotoRules
import com.niimbot.printagent.pos.PosPhotoUpload
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/** Decoding, drawing and saving for the photo editor. */
object ProductPhotoEditing {
    /** Below this a zoomed-in crop is enlarged a little, so it does not look like a thumbnail. */
    private const val MIN_OUTPUT_SIDE_PX = 640
    private const val MAX_DECODED_PIXELS = 12_600_000L
    private const val DIRECTORY = "photo-edits"
    private val JPEG_QUALITIES = intArrayOf(92, 85, 75)

    /**
     * Decodes the whole photo upright (not only its centre square, so the crop can be moved),
     * halving the resolution until it fits in memory.
     */
    fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (pixels(bounds, sampleSize) > MAX_DECODED_PIXELS) sampleSize *= 2
        repeat(3) {
            val decoded = try {
                val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    ?.let { ProductFramePhotos.applyOrientation(it, ProductPhotoFiles.exifOrientation(bytes)) }
            } catch (_: OutOfMemoryError) {
                sampleSize *= 2
                return@repeat
            }
            return decoded
        }
        return null
    }

    private fun pixels(bounds: BitmapFactory.Options, sampleSize: Int): Long =
        (bounds.outWidth / sampleSize).toLong() * (bounds.outHeight / sampleSize)

    /** Places a [width] × [height] photo in a square frame of [side] whose top-left is ([left], [top]). */
    fun matrix(
        width: Int,
        height: Int,
        state: PhotoEditState,
        side: Float,
        left: Float = 0f,
        top: Float = 0f
    ): Matrix = Matrix().apply {
        val scale = PhotoEditGeometry.scale(width, height, state) * side
        setTranslate(-width / 2f, -height / 2f)
        if (state.mirrored) postScale(-1f, 1f)
        postRotate(state.angleDegrees)
        postScale(scale, scale)
        postTranslate(left + side * (0.5f + state.offsetX), top + side * (0.5f + state.offsetY))
    }

    /** Null when brightness, contrast and color are untouched, so those photos keep exact colors. */
    fun colorFilter(state: PhotoEditState): ColorMatrixColorFilter? {
        if (state.brightness == 0 && state.contrast == 0 && state.saturation == 0) return null
        val contrast = 1f + state.contrast / 125f
        val shift = 128f * (1f - contrast) + state.brightness
        val matrix = ColorMatrix().apply { setSaturation(1f + state.saturation / 100f) }
        matrix.postConcat(
            ColorMatrix(
                floatArrayOf(
                    contrast, 0f, 0f, 0f, shift,
                    0f, contrast, 0f, 0f, shift,
                    0f, 0f, contrast, 0f, shift,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
        return ColorMatrixColorFilter(matrix)
    }

    /** Draws the edited photo as the square that will be saved; transparent areas become white. */
    fun render(source: Bitmap, state: PhotoEditState): Bitmap {
        val side = PhotoEditGeometry.outputSide(
            source.width, source.height, state, MIN_OUTPUT_SIDE_PX, PosPhotoRules.OUTPUT_SIDE_PX
        )
        val output = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { colorFilter = colorFilter(state) }
        Canvas(output).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, matrix(source.width, source.height, state, side.toFloat()), paint)
        }
        return output
    }

    /** Encodes the edited photo as a JPEG within the upload limit, or null when that is impossible. */
    fun export(source: Bitmap, state: PhotoEditState): PosPhotoUpload? {
        val rendered = try {
            render(source, state)
        } catch (_: OutOfMemoryError) {
            return null
        }
        try {
            for (quality in JPEG_QUALITIES) {
                val bytes = ByteArrayOutputStream().use { output ->
                    if (!rendered.compress(Bitmap.CompressFormat.JPEG, quality, output)) return null
                    output.toByteArray()
                }
                if (PosPhotoRules.isWithinSizeLimit(bytes)) {
                    return PosPhotoUpload(bytes, "image/jpeg", PosPhotoRules.normalizedFileName("foto-barang-edit", "image/jpeg"))
                }
            }
            return null
        } finally {
            rendered.recycle()
        }
    }

    /** Photos travel between the form and the editor as files, because they are too big for a Bundle. */
    fun writeTemp(context: Context, bytes: ByteArray): File =
        File(directory(context), "${UUID.randomUUID()}.img").apply { writeBytes(bytes) }

    /** Reads a photo written by [writeTemp]; any other path is refused. */
    fun readTemp(context: Context, path: String): ByteArray? =
        tempFile(context, path)?.takeIf { it.isFile }?.let { runCatching { it.readBytes() }.getOrNull() }

    fun deleteTemp(context: Context, path: String?) {
        path?.let { tempFile(context, it) }?.delete()
    }

    private fun tempFile(context: Context, path: String): File? =
        File(path).takeIf { it.canonicalFile.parentFile == directory(context).canonicalFile }

    private fun directory(context: Context): File =
        File(context.applicationContext.cacheDir, DIRECTORY).apply { mkdirs() }
}
