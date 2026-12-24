package com.niimbot.printagent.label

import com.niimbot.printagent.util.AppLanguage
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import com.niimbot.printagent.R
import java.io.ByteArrayOutputStream

/** Draws an uploaded photo inside the Lithia Autoparts frame and writes the footer text. */
object ProductFrameComposer {
    private const val FOOTER_TEXT_COLOR = 0xFF231F20.toInt()
    const val JPEG_QUALITY = 92

    /** Loads the transparent frame artwork at its native size (no density scaling). */
    fun loadFrame(resources: Resources): Bitmap {
        val options = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return requireNotNull(
            BitmapFactory.decodeResource(resources, R.drawable.frame_lithia_autoparts, options)
        ) { AppLanguage.text("Bingkai tidak dapat dimuat", "The frame could not be loaded") }
    }

    fun compose(photo: Bitmap, frame: Bitmap, footerText: String): Bitmap {
        val width = frame.width
        val height = frame.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        canvas.drawColor(Color.WHITE)

        val photoBox = ProductFrameRules.photoBox(width, height)
        val target = RectF(photoBox.left, photoBox.top, photoBox.right, photoBox.bottom)
        ProductFrameRules.centerCrop(photo.width, photo.height, target.width().toInt(), target.height().toInt())
            ?.let { crop ->
                canvas.drawBitmap(
                    photo,
                    Rect(crop.left, crop.top, crop.right, crop.bottom),
                    target,
                    Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                )
            }

        canvas.drawBitmap(frame, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        drawFooterText(canvas, width, height, footerText)
        return output
    }

    fun encodeJpeg(bitmap: Bitmap, quality: Int = JPEG_QUALITY): ByteArray =
        ByteArrayOutputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) { AppLanguage.text("Gambar gagal dikompresi", "The image could not be compressed") }
            output.toByteArray()
        }

    private fun drawFooterText(canvas: Canvas, width: Int, height: Int, text: String) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            color = FOOTER_TEXT_COLOR
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val box = ProductFrameRules.footerTextBox(width, height)
        val fitted = ProductFrameRules.fitFooterText(
            text = text,
            boxWidth = box.width,
            boxHeight = box.height,
            maxSize = ProductFrameRules.maxTextSize(height),
            minSize = ProductFrameRules.minTextSize(height)
        ) { value, size ->
            paint.textSize = size
            paint.measureText(value)
        } ?: return

        paint.textSize = fitted.textSize
        val metrics = paint.fontMetrics
        val lineHeight = fitted.lineHeight
        val blockTop = box.top + (box.height - fitted.lines.size * lineHeight) / 2f
        val centerX = (box.left + box.right) / 2f
        fitted.lines.forEachIndexed { index, line ->
            val lineCenter = blockTop + index * lineHeight + lineHeight / 2f
            val baseline = lineCenter - (metrics.ascent + metrics.descent) / 2f
            canvas.drawText(line, centerX, baseline, paint)
        }
    }
}
