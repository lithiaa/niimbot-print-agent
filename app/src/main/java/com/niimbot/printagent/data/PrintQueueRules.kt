package com.niimbot.printagent.data

object PrintQueueRules {
    /** Maximum number of print jobs kept in the local history. */
    const val MAX_STORED_JOBS = 50

    /** Jobs in these states are still queued work and are never pruned from history. */
    val ACTIVE_STATUSES: List<PrintStatus> = listOf(PrintStatus.PENDING, PrintStatus.PRINTING)

    fun canCancel(status: PrintStatus): Boolean = status == PrintStatus.PENDING

    /** Failed and cancelled jobs can be sent to the queue again from the history. */
    val RETRYABLE_STATUSES: List<PrintStatus> = listOf(PrintStatus.FAILED, PrintStatus.CANCELLED)

    fun canRetry(status: PrintStatus): Boolean = status in RETRYABLE_STATUSES
}
