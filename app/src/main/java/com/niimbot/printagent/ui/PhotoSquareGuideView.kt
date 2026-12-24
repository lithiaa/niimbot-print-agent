package com.niimbot.printagent.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/**
 * Darkens everything outside the centred square that becomes the product photo, with
 * rule-of-thirds lines inside it. [frameAspect] is the visible camera frame's width / height
 * (3:4 when the phone is upright), shown fitted and centred like `PreviewView` "fitCenter".
 */
class PhotoSquareGuideView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    var frameAspect: Float = 3f / 4f
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val shade = Paint().apply { color = Color.argb(140, 0, 0, 0) }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
        color = Color.WHITE
    }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = Color.argb(110, 255, 255, 255)
    }

    /** The square, in view coordinates, that is kept when the photo is cropped. */
    fun squareRect(): RectF {
        val viewWidth = width.toFloat()
        val viewHeight = height.toFloat()
        val frameWidth: Float
        val frameHeight: Float
        if (viewWidth / viewHeight > frameAspect) {
            frameHeight = viewHeight
            frameWidth = viewHeight * frameAspect
        } else {
            frameWidth = viewWidth
            frameHeight = viewWidth / frameAspect
        }
        val side = min(frameWidth, frameHeight)
        val left = (viewWidth - side) / 2
        val top = (viewHeight - side) / 2
        return RectF(left, top, left + side, top + side)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val square = squareRect()
        canvas.drawRect(0f, 0f, width.toFloat(), square.top, shade)
        canvas.drawRect(0f, square.bottom, width.toFloat(), height.toFloat(), shade)
        canvas.drawRect(0f, square.top, square.left, square.bottom, shade)
        canvas.drawRect(square.right, square.top, width.toFloat(), square.bottom, shade)
        val third = square.width() / 3
        for (i in 1..2) {
            canvas.drawLine(square.left + third * i, square.top, square.left + third * i, square.bottom, grid)
            canvas.drawLine(square.left, square.top + third * i, square.right, square.top + third * i, grid)
        }
        canvas.drawRect(square, border)
    }
}
