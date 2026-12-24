package com.niimbot.printagent.pos

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PosVideoRulesTest {
    @Test
    fun `duration allows thirty seconds plus recorder slack`() {
        assertEquals(PosVideoRules.Check.OK, PosVideoRules.checkDuration(30_000))
        assertEquals(PosVideoRules.Check.OK, PosVideoRules.checkDuration(30_400))
        assertEquals(PosVideoRules.Check.TOO_LONG, PosVideoRules.checkDuration(30_600))
        assertEquals(PosVideoRules.Check.EMPTY, PosVideoRules.checkDuration(0))
    }

    @Test
    fun `size limit is fifty MiB`() {
        assertEquals(PosVideoRules.Check.OK, PosVideoRules.checkSize(50L * 1024 * 1024))
        assertEquals(PosVideoRules.Check.TOO_LARGE, PosVideoRules.checkSize(50L * 1024 * 1024 + 1))
        assertEquals(PosVideoRules.Check.EMPTY, PosVideoRules.checkSize(0))
    }

    @Test
    fun `remaining slots never go below zero`() {
        assertEquals(3, PosVideoRules.remainingSlots(0))
        assertEquals(1, PosVideoRules.remainingSlots(2))
        assertEquals(0, PosVideoRules.remainingSlots(5))
    }

    @Test
    fun `detects video containers from their first bytes`() {
        assertEquals("video/mp4", PosVideoRules.detectMediaType(ftyp("isom")))
        assertEquals("video/mp4", PosVideoRules.detectMediaType(ftyp("mp42")))
        assertEquals("video/3gpp", PosVideoRules.detectMediaType(ftyp("3gp4")))
        assertEquals("video/quicktime", PosVideoRules.detectMediaType(ftyp("qt  ")))
        assertEquals(
            "video/webm",
            PosVideoRules.detectMediaType(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte(), 0, 0, 0, 0))
        )
        assertNull(PosVideoRules.detectMediaType(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
    }

    @Test
    fun `only small H264 MP4 files skip compression`() {
        val small = 5L * 1024 * 1024
        assertTrue(PosVideoRules.canUploadAsIs("video/mp4", "video/avc", 720, 1280, small))
        assertFalse(PosVideoRules.canUploadAsIs("video/mp4", "video/avc", 1080, 1920, small))
        assertFalse(PosVideoRules.canUploadAsIs("video/mp4", "video/hevc", 720, 1280, small))
        assertFalse(PosVideoRules.canUploadAsIs("video/quicktime", "video/avc", 720, 1280, small))
        assertFalse(PosVideoRules.canUploadAsIs("video/mp4", "video/avc", 720, 1280, 60L * 1024 * 1024))
    }

    @Test
    fun `scaled size keeps aspect ratio with a 720 pixel short side`() {
        assertEquals(1280 to 720, PosVideoRules.scaledSize(1920, 1080))
        assertEquals(720 to 1280, PosVideoRules.scaledSize(1080, 1920))
        assertEquals(640 to 480, PosVideoRules.scaledSize(640, 480))
        assertEquals(720 to 720, PosVideoRules.scaledSize(1440, 1440))
        // Odd results are rounded down to even numbers for the encoder.
        assertEquals(720 to 1314, PosVideoRules.scaledSize(1000, 1825))
    }

    @Test
    fun `durations are shown as minutes and seconds`() {
        assertEquals("0:30", PosVideoRules.formatDuration(29_600))
        assertEquals("0:05", PosVideoRules.formatDuration(5_000))
        assertEquals("1:02", PosVideoRules.formatDuration(62_000))
    }

    @Test
    fun `product decodes videos and treats a missing list as empty`() {
        val json = Json { ignoreUnknownKeys = true }
        val withVideos = json.decodeFromString<PosProduct>(
            """{"id":1,"sku":"A","nama":"Barang","harga_beli":1,"harga_jual":2,"videos":[{"id":5,"filename":"v.mp4",""" +
                """"video_url":"/storage/video-barang/v.mp4","thumbnail_url":"/storage/video-barang/v.jpg",""" +
                """"durasi_detik":12.5,"ukuran_bytes":1048576,"mime_type":"video/mp4"}]}"""
        )
        val video = withVideos.videos.single()
        assertEquals(5L, video.id)
        assertEquals("/storage/video-barang/v.mp4", video.playReference)
        assertEquals(12_500L, video.durationMs)

        val withoutVideos = json.decodeFromString<PosProduct>("""{"id":2,"sku":"B","nama":"Barang","harga_beli":1,"harga_jual":2}""")
        assertTrue(withoutVideos.videos.isEmpty())
    }

    private fun ftyp(brand: String): ByteArray =
        byteArrayOf(0, 0, 0, 0x18) + "ftyp".toByteArray() + brand.toByteArray()
}
