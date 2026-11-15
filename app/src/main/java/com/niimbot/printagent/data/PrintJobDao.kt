package com.niimbot.printagent.data

import androidx.lifecycle.LiveData
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import java.util.Date

@Dao
interface PrintJobDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(job: PrintJob): Long

    @Update
    suspend fun update(job: PrintJob): Int

    // ─── LiveData queries (for UI observation) ────────────────────────────

    @Query("SELECT * FROM print_jobs WHERE id = :id")
    fun getById(id: Long): LiveData<PrintJob?>

    @Query("SELECT * FROM print_jobs WHERE status = :status ORDER BY priority DESC, createdAt ASC")
    fun getByStatus(status: PrintStatus): LiveData<List<PrintJob>>

    @Query("SELECT * FROM print_jobs WHERE status IN (:statuses) ORDER BY createdAt DESC, id DESC")
    fun getByStatuses(statuses: List<PrintStatus>): LiveData<List<PrintJob>>

    @Query("SELECT * FROM print_jobs WHERE status IN (:statuses) ORDER BY createdAt DESC, id DESC LIMIT :limit")
    fun getRecentByStatuses(statuses: List<PrintStatus>, limit: Int): LiveData<List<PrintJob>>

    @Query("SELECT * FROM print_jobs ORDER BY createdAt DESC LIMIT :limit OFFSET :offset")
    fun getAllPaged(limit: Int, offset: Int): LiveData<List<PrintJob>>

    @Query("SELECT * FROM print_jobs WHERE status = :status ORDER BY createdAt ASC LIMIT 1")
    fun getNextPending(status: PrintStatus = PrintStatus.PENDING): LiveData<PrintJob?>

    // ─── Suspend queries (for server/service, not UI) ─────────────────────

    @Query("SELECT * FROM print_jobs WHERE id = :id")
    suspend fun getByIdSync(id: Long): PrintJob?

    @Query("SELECT * FROM print_jobs WHERE status = :status ORDER BY priority DESC, createdAt ASC")
    suspend fun getByStatusSync(status: PrintStatus): List<PrintJob>

    @Query("SELECT * FROM print_jobs WHERE status = :status ORDER BY priority DESC, createdAt ASC LIMIT 1")
    suspend fun getNextPendingSync(status: PrintStatus = PrintStatus.PENDING): PrintJob?

    @Query("SELECT * FROM print_jobs ORDER BY createdAt DESC LIMIT :limit OFFSET :offset")
    suspend fun getAllPagedSync(limit: Int, offset: Int): List<PrintJob>

    // ─── Mutations ────────────────────────────────────────────────────────

    @Query("DELETE FROM print_jobs WHERE status = :status")
    suspend fun deleteByStatus(status: PrintStatus): Int

    @Query("SELECT COUNT(*) FROM print_jobs WHERE status = :status")
    suspend fun countByStatus(status: PrintStatus): Int

    @Query("UPDATE print_jobs SET status = :status, errorMessage = :error, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateStatus(
        id: Long,
        status: PrintStatus,
        error: String?,
        updatedAt: Date = Date()
    ): Int

    @Query(
        """UPDATE print_jobs
            SET status = :newStatus, errorMessage = :error, updatedAt = :updatedAt
            WHERE id = :id AND status = :expectedStatus"""
    )
    suspend fun updateStatusIfCurrent(
        id: Long,
        expectedStatus: PrintStatus,
        newStatus: PrintStatus,
        error: String?,
        updatedAt: Date
    ): Int

    @Query("UPDATE print_jobs SET retryCount = retryCount + 1, updatedAt = :updatedAt WHERE id = :id")
    suspend fun incrementRetry(id: Long, updatedAt: Date = Date()): Int

    /**
     * Keeps only the [keep] most recent jobs. Jobs that are still waiting or printing are never
     * removed, so a long queue is not lost; they still count toward the [keep] newest rows.
     */
    @Query(
        """DELETE FROM print_jobs
            WHERE status NOT IN (:activeStatuses)
            AND id NOT IN (SELECT id FROM print_jobs ORDER BY id DESC LIMIT :keep)"""
    )
    suspend fun deleteFinishedBeyondLatest(
        keep: Int = PrintQueueRules.MAX_STORED_JOBS,
        activeStatuses: List<PrintStatus> = PrintQueueRules.ACTIVE_STATUSES
    ): Int

    @Query("DELETE FROM print_logs WHERE printJobId NOT IN (SELECT id FROM print_jobs)")
    suspend fun deleteOrphanLogs(): Int
}

/** Trims the job history to the latest [PrintQueueRules.MAX_STORED_JOBS] rows and their logs. */
suspend fun PrintJobDao.pruneHistory() {
    deleteFinishedBeyondLatest()
    deleteOrphanLogs()
}
