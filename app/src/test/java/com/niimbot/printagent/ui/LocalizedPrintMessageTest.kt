package com.niimbot.printagent.ui

import com.niimbot.printagent.util.AppLanguage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalizedPrintMessageTest {
    @Test
    fun `translates legacy English queue errors`() {
        assertEquals(
            "Percobaan ulang 2/3 - Printer tidak terhubung",
            localizeLegacyPrintMessage("Retry 2/3 - Printer not connected")
        )
        assertEquals(
            "Penulisan RFID gagal",
            localizeLegacyPrintMessage("RFID write failed")
        )
    }

    @Test
    fun `keeps Indonesian messages unchanged`() {
        assertEquals(
            "Printer tidak terhubung",
            localizeLegacyPrintMessage("Printer tidak terhubung")
        )
    }

    @After
    fun resetLanguage() {
        AppLanguage.code = AppLanguage.INDONESIAN
    }

    @Test
    fun `stored Indonesian errors are shown in English when English is chosen`() {
        AppLanguage.code = AppLanguage.ENGLISH
        assertEquals(
            "Retry 2/3 - Printer not connected",
            localizeLegacyPrintMessage("Percobaan ulang 2/3 - Printer tidak terhubung")
        )
        assertEquals(
            "Printing was interrupted and the result is unknown, so automatic retries were stopped",
            localizeLegacyPrintMessage(
                "Pencetakan terputus; hasil akhirnya tidak diketahui sehingga percobaan ulang otomatis dihentikan"
            )
        )
        assertEquals(
            "Printed 1/3 copies; automatic retries stopped to avoid duplicates",
            localizeLegacyPrintMessage(
                "Tercetak 1/3 salinan; percobaan ulang otomatis dihentikan untuk menghindari duplikasi"
            )
        )
    }

    @Test
    fun `new messages follow the chosen language`() {
        assertEquals("Printer tidak terhubung", PrintMessages.notConnected())
        AppLanguage.code = AppLanguage.ENGLISH
        assertEquals("Printer not connected", PrintMessages.notConnected())
        assertEquals("Retry 3/3", PrintMessages.retry(3))
    }
}
