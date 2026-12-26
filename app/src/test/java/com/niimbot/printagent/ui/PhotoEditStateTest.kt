package com.niimbot.printagent.ui

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoEditStateTest {
    @Test
    fun `four quarter turns and two mirrors return to the start`() {
        val start = PhotoEditState(offsetX = 0.1f, offsetY = -0.2f, straighten = 7f)
        var turned = start
        repeat(4) { turned = turned.rotatedRight() }
        assertEquals(start, turned)
        assertEquals(start, start.rotatedRight().rotatedLeft())
        assertEquals(start, start.mirroredHorizontally().mirroredHorizontally())
    }

    @Test
    fun `untouched state is not a change`() {
        assertFalse(PhotoEditState().isChanged)
        assertFalse(PhotoEditState().rotatedRight().rotatedLeft().isChanged)
        assertFalse(PhotoEditState().mirroredHorizontally().mirroredHorizontally().isChanged)
        assertFalse(PhotoEditGeometry.clamp(4000, 3000, PhotoEditState()).isChanged)
        assertTrue(PhotoEditState().mirroredHorizontally().isChanged)
        assertTrue(PhotoEditState(brightness = 1).isChanged)
    }

    @Test
    fun `rotating right after mirroring still turns the visible photo clockwise`() {
        // The photo's top edge points right after a clockwise quarter turn, mirrored or not.
        for (state in listOf(PhotoEditState(), PhotoEditState().mirroredHorizontally())) {
            val top = place(state.rotatedRight(), 100, 100, 50f, 0f)
            assertEquals(0.5f, top.first, 1e-4f)
            assertEquals(0f, top.second, 1e-4f)
        }
    }

    @Test
    fun `mirroring flips what is visible, also when rotated`() {
        val state = PhotoEditState(quarterTurns = 1, straighten = 12f, zoom = 2f, offsetX = 0.2f, offsetY = 0.1f)
        val before = place(state, 300, 200, 40f, 60f)
        val after = place(state.mirroredHorizontally(), 300, 200, 40f, 60f)
        assertEquals(-before.first, after.first, 1e-4f)
        assertEquals(before.second, after.second, 1e-4f)
    }

    @Test
    fun `frame stays covered at every angle, zoom and position`() {
        for ((width, height) in listOf(2048 to 2048, 4000 to 3000, 900 to 1600)) {
            for (turns in 0..3) for (straighten in listOf(-45f, -20f, 0f, 3f, 45f)) {
                for (zoom in listOf(0.2f, 1f, 2.5f, 9f)) for (offset in listOf(-9f, 0f, 0.3f, 9f)) {
                    val state = PhotoEditGeometry.clamp(
                        width, height,
                        PhotoEditState(turns, turns % 2 == 0, straighten, zoom, offset, -offset)
                    )
                    for (x in listOf(-0.5f, 0.5f)) for (y in listOf(-0.5f, 0.5f)) {
                        val (px, py) = photoPoint(state, width, height, x, y)
                        assertTrue("$state $px $py", abs(px) <= width / 2f + 0.5f && abs(py) <= height / 2f + 0.5f)
                    }
                }
            }
        }
    }

    @Test
    fun `zoom keeps the point under the fingers in place`() {
        val state = PhotoEditState(zoom = 1.5f, offsetX = 0.1f)
        val zoomed = PhotoEditGeometry.zoomBy(state, 2f, 0.25f, -0.1f)
        val before = photoPoint(state, 1000, 1000, 0.25f, -0.1f)
        val after = photoPoint(zoomed, 1000, 1000, 0.25f, -0.1f)
        assertEquals(before.first, after.first, 0.01f)
        assertEquals(before.second, after.second, 0.01f)
    }

    @Test
    fun `saved side follows the cropped pixels within the limits`() {
        fun side(width: Int, height: Int, state: PhotoEditState) =
            PhotoEditGeometry.outputSide(width, height, state, 640, 2048)
        assertEquals(2048, side(2048, 2048, PhotoEditState(quarterTurns = 1)))
        assertEquals(2048, side(4000, 3000, PhotoEditState()))
        assertEquals(1024, side(2048, 2048, PhotoEditState(zoom = 2f)))
        assertEquals(640, side(800, 800, PhotoEditState(zoom = 4f)))
    }

    /** Where photo pixel ([x], [y]) lands, relative to the frame centre in frame sides. */
    private fun place(state: PhotoEditState, width: Int, height: Int, x: Float, y: Float): Pair<Float, Float> {
        val scale = PhotoEditGeometry.scale(width, height, state)
        val px = (x - width / 2f) * if (state.mirrored) -1 else 1
        val py = y - height / 2f
        val radians = Math.toRadians(state.angleDegrees.toDouble())
        return Pair(
            ((px * cos(radians) - py * sin(radians)) * scale).toFloat() + state.offsetX,
            ((px * sin(radians) + py * cos(radians)) * scale).toFloat() + state.offsetY
        )
    }

    /** The inverse of [place], relative to the photo centre and ignoring the mirror. */
    private fun photoPoint(state: PhotoEditState, width: Int, height: Int, x: Float, y: Float): Pair<Float, Float> {
        val scale = PhotoEditGeometry.scale(width, height, state)
        val dx = (x - state.offsetX) / scale
        val dy = (y - state.offsetY) / scale
        val radians = Math.toRadians(state.angleDegrees.toDouble())
        return Pair(
            (dx * cos(radians) + dy * sin(radians)).toFloat(),
            (dy * cos(radians) - dx * sin(radians)).toFloat()
        )
    }
}
