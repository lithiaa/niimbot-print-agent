package com.niimbot.printagent.label

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShippingLabelPdfTest {
    @Test
    fun `target pixels use 100 by 150 millimeters`() {
        assertEquals(PixelSize(799, 1199), ShippingLabelPdf.targetPixels(203))
        assertEquals(PixelSize(1181, 1772), ShippingLabelPdf.targetPixels(300))
    }

    @Test
    fun `fit keeps source aspect ratio inside shipping label`() {
        assertEquals(
            PixelSize(799, 1131),
            ShippingLabelPdf.fittedPixels(595, 842, 799, 1199)
        )
    }

    @Test
    fun `page count prevents accidental oversized batches`() {
        ShippingLabelPdf.validatePageCount(1)
        ShippingLabelPdf.validatePageCount(ShippingLabelPdf.MAX_PAGE_COUNT)
        assertThrows(IllegalArgumentException::class.java) {
            ShippingLabelPdf.validatePageCount(ShippingLabelPdf.MAX_PAGE_COUNT + 1)
        }
    }

    @Test
    fun `copies default to one and stay within the limit`() {
        assertEquals(1, ShippingLabelPdf.clampCopies(null))
        assertEquals(1, ShippingLabelPdf.clampCopies(0))
        assertEquals(1, ShippingLabelPdf.clampCopies(-3))
        assertEquals(5, ShippingLabelPdf.clampCopies(5))
        assertEquals(ShippingLabelPdf.MAX_COPIES, ShippingLabelPdf.clampCopies(99))
    }

    @Test
    fun `total labels multiply pages by copies`() {
        assertEquals(3, ShippingLabelPdf.totalLabels(pageCount = 3, copies = 1))
        assertEquals(12, ShippingLabelPdf.totalLabels(pageCount = 4, copies = 3))
        assertEquals(2 * ShippingLabelPdf.MAX_COPIES, ShippingLabelPdf.totalLabels(pageCount = 2, copies = 500))
    }

    @Test
    fun `common receipt sizes are offered with 100 x 150 first`() {
        assertEquals(
            listOf(PaperSize(100, 150), PaperSize(100, 100), PaperSize(100, 75)),
            ShippingLabelPdf.PRESET_SIZES
        )
        assertEquals(PaperSize(100, 150), ShippingLabelPdf.DEFAULT_SIZE)
        assertEquals("100x150", ShippingLabelPdf.DEFAULT_SIZE.id)
        assertEquals("100 × 150 mm", ShippingLabelPdf.DEFAULT_SIZE.label)
    }

    @Test
    fun `stored sizes are read back and unknown values fall back to 100 x 150`() {
        assertEquals(PaperSize(80, 120), ShippingLabelPdf.parsePaperSize("80x120"))
        assertEquals(PaperSize(100, 150), ShippingLabelPdf.parsePaperSize("MM_50_X_30"))
        assertEquals(PaperSize(100, 150), ShippingLabelPdf.parsePaperSize(null))
        // Wider than the print head is refused.
        assertEquals(PaperSize(100, 150), ShippingLabelPdf.parsePaperSize("120x150"))
    }

    @Test
    fun `custom sizes must fit the printer`() {
        assertEquals(PaperSize(108, 300), ShippingLabelPdf.paperSizeOrNull(108, 300))
        assertNull(ShippingLabelPdf.paperSizeOrNull(109, 150))
        assertNull(ShippingLabelPdf.paperSizeOrNull(100, 301))
        assertNull(ShippingLabelPdf.paperSizeOrNull(19, 100))
        assertNull(ShippingLabelPdf.paperSizeOrNull(null, 100))
    }

    @Test
    fun `pages turn only when their orientation differs from the paper`() {
        val portraitPage = 288 to 432
        val landscapePage = 432 to 288
        assertFalse(ShippingLabelPdf.shouldRotate(portraitPage.first, portraitPage.second, PaperSize(100, 150)))
        assertTrue(ShippingLabelPdf.shouldRotate(landscapePage.first, landscapePage.second, PaperSize(100, 150)))
        assertTrue(ShippingLabelPdf.shouldRotate(portraitPage.first, portraitPage.second, PaperSize(100, 75)))
        assertFalse(ShippingLabelPdf.shouldRotate(landscapePage.first, landscapePage.second, PaperSize(100, 75)))
        // A square label never turns the page.
        assertFalse(ShippingLabelPdf.shouldRotate(landscapePage.first, landscapePage.second, PaperSize(100, 100)))
    }

    @Test
    fun `printer pixels follow the chosen paper`() {
        assertEquals(PixelSize(799, 799), ShippingLabelPdf.targetPixels(203, PaperSize(100, 100)))
        assertEquals(PixelSize(799, 599), ShippingLabelPdf.targetPixels(203, PaperSize(100, 75)))
    }
}
