package com.niimbot.printagent.ble

/**
 * Several phones share one printer by taking turns: the printer accepts a single connection, so
 * each phone connects only to print and lets go shortly after.
 */
object PrinterSharingRules {
    /** Pause after the last label before the printer is released for other phones. */
    const val IDLE_RELEASE_MS = 10_000L

    /** How long a print waits for a printer that is off or still held by another phone. */
    const val CONNECT_WAIT_MS = 3 * 60_000L

    /** Pause between two connection attempts while waiting. */
    const val CONNECT_RETRY_DELAY_MS = 3_000L

    private const val LABEL_GAP_MM = 2

    /** Slowest usual print speed (2 inch per second), so a long run is never cut short. */
    private const val SLOWEST_MM_PER_SECOND = 50

    /**
     * The printer keeps feeding labels after it received the data. This is how long that takes at
     * most, so the idle pause starts when the paper stops instead of when the data was sent.
     */
    fun printDurationMs(heightMm: Int, copies: Int): Long =
        (heightMm + LABEL_GAP_MM).toLong() * copies.coerceAtLeast(1) * 1000 / SLOWEST_MM_PER_SECOND
}
