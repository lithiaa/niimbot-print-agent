package com.niimbot.printagent.ui

import com.niimbot.printagent.util.AppLanguage

/**
 * Print-job error texts. They are stored with the job, so a job that failed before the language was
 * switched is translated again when it is shown.
 */
object PrintMessages {
    private class Phrase(val indonesian: String, val english: String) {
        fun text(): String = AppLanguage.text(indonesian, english)
    }

    private val NOT_CONNECTED = Phrase("Printer tidak terhubung", "Printer not connected")
    private val WAITING = Phrase(
        "Menunggu printer (mungkin sedang dipakai HP lain)",
        "Waiting for the printer (another phone may be using it)"
    )
    private val DISCONNECTED = Phrase("Printer terputus", "Printer disconnected")
    private val NO_RESPONSE = Phrase("Printer tidak merespons", "Printer not responding")
    private val MAX_RETRIES = Phrase("Batas percobaan ulang terlampaui", "Max retries exceeded")
    private val INTERRUPTED = Phrase(
        "Pencetakan terputus; hasil akhirnya tidak diketahui sehingga percobaan ulang otomatis dihentikan",
        "Printing was interrupted and the result is unknown, so automatic retries were stopped"
    )
    private val RFID = Phrase("Penulisan RFID gagal", "RFID write failed")
    private val BLE_TIMEOUT = Phrase("Waktu tunggu cetak BLE habis", "BLE print timeout")

    // Longest first, so "Printer terputus" does not eat the start of the interrupted message.
    private val PHRASES = listOf(INTERRUPTED, WAITING, MAX_RETRIES, NOT_CONNECTED, NO_RESPONSE, DISCONNECTED, RFID, BLE_TIMEOUT)

    private val RETRY = Regex("(?:Percobaan ulang|Retry)\\s+(\\d+)/3", RegexOption.IGNORE_CASE)
    private val PARTIAL = Regex(
        "(?:Tercetak|Printed) (\\d+)/(\\d+) (?:salinan; percobaan ulang otomatis dihentikan untuk menghindari duplikasi" +
            "|copies; automatic retries stopped to avoid duplicates)"
    )

    fun notConnected(): String = NOT_CONNECTED.text()
    fun waitingForPrinter(): String = WAITING.text()
    fun disconnected(): String = DISCONNECTED.text()
    fun noResponse(): String = NO_RESPONSE.text()
    fun maxRetries(): String = MAX_RETRIES.text()
    fun interrupted(): String = INTERRUPTED.text()
    fun retry(attempt: Int): String = AppLanguage.text("Percobaan ulang $attempt/3", "Retry $attempt/3")
    fun retryLabel(): String = AppLanguage.text("Percobaan ulang", "Retries")
    fun partialCopies(printed: Int, requested: Int): String = AppLanguage.text(
        "Tercetak $printed/$requested salinan; percobaan ulang otomatis dihentikan untuk menghindari duplikasi",
        "Printed $printed/$requested copies; automatic retries stopped to avoid duplicates"
    )

    /** Rewrites a stored message, in either language, into the language chosen now. */
    fun localize(message: String): String {
        var result = message
        PHRASES.forEach { phrase ->
            val other = if (AppLanguage.isEnglish) phrase.indonesian else phrase.english
            result = result.replace(other, phrase.text(), ignoreCase = true)
        }
        result = RETRY.replace(result) { retry(it.groupValues[1].toInt()) }
        result = PARTIAL.replace(result) {
            partialCopies(it.groupValues[1].toInt(), it.groupValues[2].toInt())
        }
        return result
    }
}

internal fun localizeLegacyPrintMessage(message: String): String = PrintMessages.localize(message)
