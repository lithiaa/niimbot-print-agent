package com.niimbot.printagent.data

object PrintQueueRules {
    /** Maximum number of print jobs kept in the local history. */
    const val MAX_STORED_JOBS = 50

    /** Jobs in these states are still queued work and are never pruned from history. */
    val ACTIVE_STATUSES: List<PrintStatus> = listOf(PrintStatus.PENDING, PrintStatus.PRINTING)

    fun canCancel(status: PrintStatus): Boolean = status == PrintStatus.PENDING
}
