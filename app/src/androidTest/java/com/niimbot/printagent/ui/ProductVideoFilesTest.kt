package com.niimbot.printagent.ui

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.niimbot.printagent.pos.PosVideoRules
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the real video preparation (metadata, thumbnail, Media3 compression) on bundled sample clips. */
@RunWith(AndroidJUnit4::class)
class ProductVideoFilesTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun portrait1080pIsCompressedTo720pAndKeepsPortraitOrientation() = runBlocking {
        val progress = mutableListOf<Int>()
        val result = ProductVideoFiles.prepare(context, sample("portrait_1080p_rotated.mp4")) { progress += it }

        assertTrue("expected Success but was $result", result is ProductVideoPrepareResult.Success)
        result as ProductVideoPrepareResult.Success
        val output = result.upload.file
        val (width, height) = displaySize(output)
        assertEquals("short side", PosVideoRules.TARGET_SHORT_SIDE_PX, minOf(width, height))
        assertTrue("still portrait: ${width}x$height", height > width)
        assertTrue(output.length() in 1..PosVideoRules.MAX_BYTES)
        assertEquals("video/mp4", result.upload.mediaType)
        assertNotNull(result.thumbnail)
        assertNotNull(result.upload.thumbnailJpeg)
        assertTrue("progress reported", progress.contains(100))
        ProductVideoFiles.discard(result.upload)
    }

    @Test
    fun small720pH264IsCopiedUnchanged() = runBlocking {
        val source = copyAsset("small_720p.mp4")
        val result = ProductVideoFiles.prepare(context, Uri.fromFile(source))

        assertTrue("expected Success but was $result", result is ProductVideoPrepareResult.Success)
        result as ProductVideoPrepareResult.Success
        assertEquals(source.length(), result.upload.file.length())
        assertTrue(result.upload.durationMs in 4_500..5_500)
        ProductVideoFiles.discard(result.upload)
    }

    @Test
    fun videoLongerThanThirtySecondsIsRejected() = runBlocking {
        val result = ProductVideoFiles.prepare(context, sample("too_long_35s.mp4"))

        assertTrue("expected TooLong but was $result", result is ProductVideoPrepareResult.TooLong)
    }

    private fun sample(name: String): Uri = Uri.fromFile(copyAsset(name))

    private fun copyAsset(name: String): File {
        val target = File(context.cacheDir, "video-test-$name")
        InstrumentationRegistry.getInstrumentation().context.assets.open("video/$name").use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        return target
    }

    private fun displaySize(file: File): Pair<Int, Int> {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.path)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toInt() ?: 0
            return if (rotation == 90 || rotation == 270) height to width else width to height
        } finally {
            retriever.release()
        }
    }
}
