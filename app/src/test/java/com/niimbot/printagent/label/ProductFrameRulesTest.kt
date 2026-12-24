package com.niimbot.printagent.label

import com.niimbot.printagent.pos.PosProductPhoto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductFrameRulesTest {
    /** Monospace stand-in for Paint.measureText: every character is 0.6 × text size wide. */
    private val measure: (String, Float) -> Float = { text, size -> text.length * size * 0.6f }

    @Test
    fun `footer text box sits inside the grey footer of the 1254px artwork`() {
        val box = ProductFrameRules.footerTextBox(1254, 1254)

        assertTrue(box.top >= 1110f)
        assertTrue(box.bottom <= 1254f)
        assertTrue(box.left > 0f && box.right < 1254f)
        assertEquals(1254f / 2f, (box.left + box.right) / 2f, 0.01f)
    }

    @Test
    fun `photo area reaches under the rounded footer corners`() {
        val photoBox = ProductFrameRules.photoBox(1254, 1254)

        assertEquals(0f, photoBox.top, 0f)
        assertTrue(photoBox.bottom > 1110f)
        assertTrue(photoBox.bottom < 1254f)
    }

    @Test
    fun `center crop trims the longer side evenly`() {
        assertEquals(
            ProductFrameRules.CropRect(500, 0, 2500, 2000),
            ProductFrameRules.centerCrop(3000, 2000, 1000, 1000)
        )
        assertEquals(
            ProductFrameRules.CropRect(0, 500, 2000, 2500),
            ProductFrameRules.centerCrop(2000, 3000, 1000, 1000)
        )
        assertNull(ProductFrameRules.centerCrop(0, 100, 10, 10))
    }

    @Test
    fun `footer text is trimmed, single-spaced and capped`() {
        assertEquals("Oli Mesin 1L", ProductFrameRules.normalizeFooterText("  Oli \n Mesin   1L "))
        assertEquals(
            ProductFrameRules.FOOTER_TEXT_MAX_LENGTH,
            ProductFrameRules.normalizeFooterText("x".repeat(200)).length
        )
    }

    @Test
    fun `short text uses the largest size on one line`() {
        val fitted = ProductFrameRules.fitFooterText("Busi Iridium", 1000f, 100f, 58f, 28f, measure)!!

        assertEquals(listOf("Busi Iridium"), fitted.lines)
        assertEquals(58f, fitted.textSize, 0f)
    }

    @Test
    fun `long text shrinks and wraps but always fits the box`() {
        val text = "Kampas Rem Depan Original Honda Vario 125 dan Beat FI"
        val fitted = ProductFrameRules.fitFooterText(text, 1100f, 108f, 58f, 28f, measure)!!

        assertTrue(fitted.lines.size <= 2)
        assertTrue(fitted.textSize < 58f)
        assertTrue(fitted.lines.all { measure(it, fitted.textSize) <= 1100f })
        assertTrue(fitted.lines.size * fitted.lineHeight <= 108f)
        assertEquals(text, fitted.lines.joinToString(" "))
    }

    @Test
    fun `text that cannot fit at minimum size is ellipsized`() {
        val fitted = ProductFrameRules.fitFooterText("W".repeat(60), 300f, 40f, 58f, 28f, measure)!!

        assertEquals(28f, fitted.textSize, 0f)
        assertTrue(fitted.lines.all { measure(it, 28f) <= 300f })
        assertTrue(fitted.lines.last().endsWith("…"))
    }

    @Test
    fun `blank footer text draws nothing`() {
        assertNull(ProductFrameRules.fitFooterText("   ", 1000f, 100f, 58f, 28f, measure))
    }

    @Test
    fun `new photo id is the highest id that did not exist before upload`() {
        val after = listOf(
            PosProductPhoto(id = 3),
            PosProductPhoto(id = 7),
            PosProductPhoto(id = 12),
            PosProductPhoto(id = null)
        )

        assertEquals(12L, ProductFrameRules.newPhotoId(setOf(3L, 7L), after))
        assertNull(ProductFrameRules.newPhotoId(setOf(3L, 7L, 12L), after))
    }
}
