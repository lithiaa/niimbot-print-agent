package com.niimbot.printagent.ble

import org.junit.Assert.assertEquals
import org.junit.Test

class PrinterSharingRulesTest {
    @Test
    fun printerIsReleasedTenSecondsAfterPrinting() {
        assertEquals(10_000L, PrinterSharingRules.IDLE_RELEASE_MS)
    }

    @Test
    fun printDurationGrowsWithHeightAndCopies() {
        assertEquals(640L, PrinterSharingRules.printDurationMs(heightMm = 30, copies = 1))
        assertEquals(32_000L, PrinterSharingRules.printDurationMs(heightMm = 30, copies = 50))
        assertEquals(3_040L, PrinterSharingRules.printDurationMs(heightMm = 150, copies = 0))
    }
}
