package com.niimbot.printagent.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XPrinterMonochromeTest {
    private fun flat(width: Int, height: Int, shade: Int) = IntArray(width * height) { shade }

    @Test
    fun `plain threshold drops light gray, as before`() {
        val ink = XPrinterMonochrome.inkMask(flat(8, 8, 204), 8, 8, halftone = false)
        assertTrue(ink.none { it })
        assertTrue(XPrinterMonochrome.inkMask(flat(4, 4, 127), 4, 4, halftone = false).all { it })
    }

    @Test
    fun `halftone prints a light watermark as dots that match its shade`() {
        // The "COD" watermark is black at 20% opacity, which renders as shade 204.
        val watermark = XPrinterMonochrome.inkMask(flat(16, 16, 204), 16, 16, halftone = true)
        assertEquals(96, watermark.count { it }) // 6 of every 16 dots, about 37%
        val mid = XPrinterMonochrome.inkMask(flat(16, 16, 160), 16, 16, halftone = true)
        assertEquals(160, mid.count { it }) // 10 of every 16, about 62%
        // Paper and near-white tints stay blank; dark gray stays solid.
        assertTrue(XPrinterMonochrome.inkMask(flat(8, 8, 240), 8, 8, halftone = true).none { it })
        assertTrue(XPrinterMonochrome.inkMask(flat(8, 8, 100), 8, 8, halftone = true).all { it })
    }

    @Test
    fun `text edges keep a white outline instead of halftone dots`() {
        val width = 12
        val gray = flat(width, 12, 204)
        // A black vertical stroke at x = 6 through a light gray area.
        for (y in 0 until 12) gray[y * width + 6] = 0
        val ink = XPrinterMonochrome.inkMask(gray, width, 12, halftone = true)
        for (y in 0 until 12) {
            assertTrue(ink[y * width + 6])
            for (x in 4..8) if (x != 6) assertFalse("x=$x y=$y", ink[y * width + x])
        }
        // Farther away the watermark pattern is still printed.
        assertTrue((0 until 12).any { y -> (0..3).any { x -> ink[y * width + x] } })
    }

    @Test
    fun `luminance blends transparency over paper only when asked`() {
        val transparent = 0x00000000
        assertEquals(255, XPrinterMonochrome.luminance(transparent, overPaper = true))
        assertEquals(0, XPrinterMonochrome.luminance(transparent, overPaper = false))
        val twentyPercentBlack = 0x33000000
        assertEquals(204, XPrinterMonochrome.luminance(twentyPercentBlack, overPaper = true))
        assertEquals(255, XPrinterMonochrome.luminance(0xFFFFFFFF.toInt(), overPaper = false))
    }

    @Test
    fun `watermark dots form clusters rather than scattered single dots`() {
        val ink = XPrinterMonochrome.inkMask(flat(4, 4, 204), 4, 4, halftone = true)
        // The six inked dots of one cell touch each other around its centre.
        val inked = (0 until 16).filter { ink[it] }.map { it % 4 to it / 4 }
        assertEquals(6, inked.size)
        assertTrue(listOf(1 to 1, 2 to 1, 1 to 2, 2 to 2).all { it in inked })
        assertEquals(0.36, XPrinterMonochrome.inkCoverage(204), 0.005)
        assertEquals(0.0, XPrinterMonochrome.inkCoverage(255), 0.0)
        assertEquals(1.0, XPrinterMonochrome.inkCoverage(0), 0.0)
    }
}
