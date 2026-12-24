package com.niimbot.printagent.pos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PosPriceListRulesTest {
    private fun item(price: Long, previous: Long?) = PosPriceListItem(
        id = 1,
        sourceCode = "FUSO_2026",
        partNo = "ME515796",
        partName = "CLUTCH DISC 300",
        price = price,
        previousPrice = previous
    )

    @Test
    fun `change percent compares with the previous price`() {
        assertEquals(10.0, PosPriceListRules.changePercent(item(1_100, 1_000))!!, 0.0001)
        assertEquals(-20.0, PosPriceListRules.changePercent(item(800, 1_000))!!, 0.0001)
        assertNull(PosPriceListRules.changePercent(item(800, null)))
        assertNull(PosPriceListRules.changePercent(item(800, 0)))
    }

    @Test
    fun `trend follows the price direction`() {
        assertEquals(PosPriceListRules.Trend.UP, PosPriceListRules.trend(item(1_100, 1_000)))
        assertEquals(PosPriceListRules.Trend.DOWN, PosPriceListRules.trend(item(900, 1_000)))
        assertEquals(PosPriceListRules.Trend.SAME, PosPriceListRules.trend(item(1_000, 1_000)))
        assertEquals(PosPriceListRules.Trend.UNKNOWN, PosPriceListRules.trend(item(1_000, null)))
    }

    @Test
    fun `change and money use Indonesian formatting`() {
        assertEquals("+5,1%", PosPriceListRules.formatChange(5.0769))
        assertEquals("-2,0%", PosPriceListRules.formatChange(-2.0))
        assertEquals("0%", PosPriceListRules.formatChange(0.01))
        assertEquals("Rp 1.047.700.000", PosPriceListRules.formatRupiah(1_047_700_000))
    }

    @Test
    fun `dates are written out in Indonesian`() {
        assertEquals("1 Mei 2026", PosPriceListRules.formatDate("2026-05-01"))
        assertEquals("15 Januari 2026", PosPriceListRules.formatDate("2026-01-15T08:00:00"))
        assertEquals("April 2026", PosPriceListRules.formatDate("April 2026"))
        assertNull(PosPriceListRules.formatDate(" "))
    }

    @Test
    fun `query collapses spaces and more pages remain until the total is reached`() {
        assertEquals("ME 515796", PosPriceListRules.normalizeQuery("  ME   515796 "))
        assertTrue(PosPriceListRules.hasMore(total = 61, loaded = 30, lastPageSize = 30))
        assertFalse(PosPriceListRules.hasMore(total = 30, loaded = 30, lastPageSize = 30))
        assertFalse(PosPriceListRules.hasMore(total = 99, loaded = 30, lastPageSize = 0))
    }

    @Test
    fun `estimated cost removes the discount from the suggested price`() {
        assertEquals(11_583L, PosPriceListRules.estimatedCost(14_300, 19.0))
        assertEquals(2_486_700L, PosPriceListRules.estimatedCost(3_070_000, 19.0))
        assertEquals(805_000L, PosPriceListRules.estimatedCost(1_000_000, 19.5))
        assertEquals(14_300L, PosPriceListRules.estimatedCost(14_300, 0.0))
        // Out-of-range discounts are capped instead of producing a negative or zero cost.
        assertEquals(100_000L, PosPriceListRules.estimatedCost(1_000_000, 150.0))
        assertEquals(1_000_000L, PosPriceListRules.estimatedCost(1_000_000, -5.0))
    }

    @Test
    fun `discount input accepts commas, dots and a percent sign`() {
        assertEquals(19.0, PosPriceListRules.parseDiscount("19")!!, 0.0)
        assertEquals(19.5, PosPriceListRules.parseDiscount(" 19,5 ")!!, 0.0)
        assertEquals(19.5, PosPriceListRules.parseDiscount("19.5%")!!, 0.0)
        assertNull(PosPriceListRules.parseDiscount(""))
        assertNull(PosPriceListRules.parseDiscount("abc"))
        assertEquals(19.3, PosPriceListRules.clampDiscount(19.26), 0.0)
        assertEquals(90.0, PosPriceListRules.clampDiscount(99.0), 0.0)
        assertEquals(0.0, PosPriceListRules.clampDiscount(Double.NaN), 0.0)
        assertEquals(0.0, PosPriceListRules.clampDiscount(null), 0.0)
    }

    @Test
    fun `discounts are labelled without needless decimals`() {
        assertEquals("19%", PosPriceListRules.formatDiscount(19.0))
        assertEquals("19,5%", PosPriceListRules.formatDiscount(19.5))
        assertEquals("0%", PosPriceListRules.formatDiscount(0.0))
        assertEquals(19.0, PosPriceListRules.DEFAULT_COST_DISCOUNT_PERCENT, 0.0)
    }

    @Test
    fun `margin compares the estimated cost with the POS selling price`() {
        assertEquals(19.0, PosPriceListRules.marginPercent(81_000, 100_000)!!, 0.0001)
        assertEquals(-10.0, PosPriceListRules.marginPercent(110_000, 100_000)!!, 0.0001)
        assertNull(PosPriceListRules.marginPercent(81_000, null))
        assertNull(PosPriceListRules.marginPercent(81_000, 0))
    }
}
