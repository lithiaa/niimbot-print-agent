package com.niimbot.printagent.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.min

/**
 * Shows the photo behind a square frame. Drag to move it, pinch to zoom, double-tap to undo the
 * zoom. What is inside the frame is what gets saved.
 */
class PhotoEditView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    var photo: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    /** The edits being shown. Setting it always keeps the frame filled. */
    var state: PhotoEditState = PhotoEditState()
        set(value) {
            val next = photo?.let { PhotoEditGeometry.clamp(it.width, it.height, value) } ?: value
            if (next == field) return
            field = next
            photoPaint.colorFilter = ProductPhotoEditing.colorFilter(next)
            invalidate()
        }

    /** Called after a gesture changed [state]. */
    var onGesture: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val photoPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint().apply { color = Color.argb(165, 0, 0, 0) }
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

    private val frameSide: Float get() = (min(width, height) - 2 * FRAME_MARGIN_DP * density).coerceAtLeast(1f)
    private val frameLeft: Float get() = (width - frameSide) / 2
    private val frameTop: Float get() = (height - frameSide) / 2

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                state = PhotoEditGeometry.zoomBy(
                    state,
                    detector.scaleFactor,
                    (detector.focusX - width / 2f) / frameSide,
                    (detector.focusY - height / 2f) / frameSide
                )
                onGesture?.invoke()
                return true
            }
        }
    ).apply { isQuickScaleEnabled = false }

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent): Boolean = true

            override fun onScroll(first: MotionEvent?, current: MotionEvent, dx: Float, dy: Float): Boolean {
                state = state.copy(
                    offsetX = state.offsetX - dx / frameSide,
                    offsetY = state.offsetY - dy / frameSide
                )
                onGesture?.invoke()
                return true
            }

            override fun onDoubleTap(event: MotionEvent): Boolean {
                state = state.copy(zoom = PhotoEditState.MIN_ZOOM, offsetX = 0f, offsetY = 0f)
                onGesture?.invoke()
                return true
            }
        }
    )

    @SuppressLint("ClickableViewAccessibility") // Moving and zooming have no click equivalent.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || photo == null) return false
        parent?.requestDisallowInterceptTouchEvent(true)
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bitmap = photo ?: return
        if (width == 0 || height == 0) return
        val side = frameSide
        val left = frameLeft
        val top = frameTop
        val right = left + side
        val bottom = top + side
        canvas.drawBitmap(
            bitmap,
            ProductPhotoEditing.matrix(bitmap.width, bitmap.height, state, side, left, top),
            photoPaint
        )
        canvas.drawRect(0f, 0f, width.toFloat(), top, shade)
        canvas.drawRect(0f, bottom, width.toFloat(), height.toFloat(), shade)
        canvas.drawRect(0f, top, left, bottom, shade)
        canvas.drawRect(right, top, width.toFloat(), bottom, shade)
        val third = side / 3
        for (i in 1..2) {
            canvas.drawLine(left + third * i, top, left + third * i, bottom, grid)
            canvas.drawLine(left, top + third * i, right, top + third * i, grid)
        }
        canvas.drawRect(left, top, right, bottom, border)
    }

    private companion object {
        const val FRAME_MARGIN_DP = 16
    }
}
