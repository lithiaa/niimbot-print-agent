package com.niimbot.printagent.ui

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Everything the user changed in the photo editor. The photo is first mirrored, then rotated by
 * [angleDegrees], then scaled and moved inside the square frame that becomes the saved photo.
 *
 * Offsets are the distance between the photo's centre and the frame's centre, as a fraction of the
 * frame side, with y pointing down. [brightness], [contrast] and [saturation] run from -100 to 100.
 */
data class PhotoEditState(
    val quarterTurns: Int = 0,
    val mirrored: Boolean = false,
    val straighten: Float = 0f,
    val zoom: Float = MIN_ZOOM,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0
) {
    val angleDegrees: Float get() = quarterTurns * 90f + straighten

    val isChanged: Boolean get() = this != PhotoEditState()

    fun rotatedRight() = copy(
        quarterTurns = (quarterTurns + 1) % 4,
        offsetX = 0f - offsetY,
        offsetY = offsetX
    )

    fun rotatedLeft() = copy(
        quarterTurns = (quarterTurns + 3) % 4,
        offsetX = offsetY,
        offsetY = 0f - offsetX
    )

    /** Mirrors what is currently visible, so rotation and position are mirrored with it. */
    fun mirroredHorizontally() = copy(
        mirrored = !mirrored,
        quarterTurns = (4 - quarterTurns) % 4,
        straighten = 0f - straighten,
        offsetX = 0f - offsetX
    )

    companion object {
        const val MIN_ZOOM = 1f
        const val MAX_ZOOM = 5f
        const val MAX_STRAIGHTEN = 45f
        const val MAX_TONE = 100
    }
}

/** Placement math shared by the on-screen preview and the saved photo, so both always match. */
object PhotoEditGeometry {
    /**
     * Frame sides per photo pixel. At zoom 1 this is the smallest scale at which the photo still
     * covers the whole frame at the current angle, so the saved photo never has empty corners.
     */
    fun scale(width: Int, height: Int, state: PhotoEditState): Float =
        state.zoom * coveredExtent(state.angleDegrees) / min(width, height)

    /** Limits zoom and moves the photo back until the frame is completely filled. */
    fun clamp(width: Int, height: Int, state: PhotoEditState): PhotoEditState {
        val limited = state.copy(
            zoom = state.zoom.coerceIn(PhotoEditState.MIN_ZOOM, PhotoEditState.MAX_ZOOM),
            straighten = state.straighten.coerceIn(-PhotoEditState.MAX_STRAIGHTEN, PhotoEditState.MAX_STRAIGHTEN)
        )
        val scale = scale(width, height, limited)
        val extent = coveredExtent(limited.angleDegrees)
        val maxX = max(0f, (width * scale - extent) / 2)
        val maxY = max(0f, (height * scale - extent) / 2)
        val radians = Math.toRadians(limited.angleDegrees.toDouble())
        val cos = cos(radians).toFloat()
        val sin = sin(radians).toFloat()
        // Compare along the photo's own axes, where its edges are straight.
        val alongX = (limited.offsetX * cos + limited.offsetY * sin).coerceIn(-maxX, maxX)
        val alongY = (limited.offsetY * cos - limited.offsetX * sin).coerceIn(-maxY, maxY)
        return limited.copy(
            offsetX = tidy(alongX * cos - alongY * sin),
            offsetY = tidy(alongX * sin + alongY * cos)
        )
    }

    /** Zooms by [factor] while the point ([focusX], [focusY]), relative to the frame centre, stays put. */
    fun zoomBy(state: PhotoEditState, factor: Float, focusX: Float, focusY: Float): PhotoEditState {
        val zoom = (state.zoom * factor).coerceIn(PhotoEditState.MIN_ZOOM, PhotoEditState.MAX_ZOOM)
        val applied = zoom / state.zoom
        return state.copy(
            zoom = zoom,
            offsetX = focusX - (focusX - state.offsetX) * applied,
            offsetY = focusY - (focusY - state.offsetY) * applied
        )
    }

    /** Side of the saved square: the photo pixels inside the frame, never enlarged past [maxSide]. */
    fun outputSide(width: Int, height: Int, state: PhotoEditState, minSide: Int, maxSide: Int): Int =
        (1f / scale(width, height, state)).roundToInt().coerceIn(minSide, maxSide)

    /** Width of a unit square measured along axes turned by [degrees]: 1 when upright, √2 at 45°. */
    private fun coveredExtent(degrees: Float): Float {
        val radians = Math.toRadians(degrees.toDouble())
        return (abs(cos(radians)) + abs(sin(radians))).toFloat()
    }

    /** Removes rounding noise so an untouched photo still equals the initial state. */
    private fun tidy(value: Float): Float = if (abs(value) < 1e-5f) 0f else value
}
