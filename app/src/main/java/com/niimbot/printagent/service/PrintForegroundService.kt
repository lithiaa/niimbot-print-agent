package com.niimbot.printagent.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.niimbot.printagent.R
import com.niimbot.printagent.ble.PrinterSharingRules
import com.niimbot.printagent.ble.XPrinterBluetoothManager
import com.niimbot.printagent.data.AppDatabase
import com.niimbot.printagent.data.LogAction
import com.niimbot.printagent.data.PrintJob
import com.niimbot.printagent.data.PrintLog
import com.niimbot.printagent.data.PrintStatus
import com.niimbot.printagent.data.pruneHistory
import com.niimbot.printagent.label.BuyerNoticeLabelGenerator
import com.niimbot.printagent.label.LabelGenerator
import com.niimbot.printagent.label.LabelDesign
import com.niimbot.printagent.label.LabelSize
import com.niimbot.printagent.label.PaperSize
import com.niimbot.printagent.label.ShippingLabelPdf
import com.niimbot.printagent.label.ShippingLabelPdfDocument
import com.niimbot.printagent.server.PrintServer
import com.niimbot.printagent.ui.AppAppearance
import com.niimbot.printagent.ui.MainActivity
import com.niimbot.printagent.ui.PrintMessages
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Date
import java.io.FileNotFoundException
import java.io.IOException
import javax.inject.Inject

@AndroidEntryPoint
class PrintForegroundService : Service() {

    companion object {
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "lithia_label_print_channel"
        const val ACTION_START = "com.niimbot.printagent.START"
        const val ACTION_STOP = "com.niimbot.printagent.STOP"
        const val ACTION_TEST_PRINT = "com.niimbot.printagent.TEST_PRINT"
        const val ACTION_PRINT_BUYER_NOTICE = "com.niimbot.printagent.PRINT_BUYER_NOTICE"
        const val ACTION_PRINT_PDF = "com.niimbot.printagent.PRINT_PDF"
        const val ACTION_ENQUEUE = "com.niimbot.printagent.ENQUEUE"
        const val EXTRA_TEST_DATA = "test_data"
        const val EXTRA_JOB_ID = "job_id"
        const val EXTRA_PDF_NAME = "pdf_name"
        const val EXTRA_PDF_COPIES = "pdf_copies"
        const val EXTRA_PDF_PAGES = "pdf_pages"
        const val EXTRA_PDF_PAPER = "pdf_paper"
        private const val PDF_PAGE_TIMEOUT_MS = 90_000L
        private const val PDF_EXTRA_COPY_TIMEOUT_MS = 15_000L

        private const val TAG = "PrintService"
        private const val TYPE_XPRINTER = "XPRINTER"
    }

    @Inject
    lateinit var database: AppDatabase

    @Inject
    lateinit var xPrinterManager: XPrinterBluetoothManager

    @Inject
    lateinit var printServer: PrintServer

    private lateinit var prefs: SharedPreferences
    private lateinit var notificationManager: NotificationManager
    private var wakeLock: PowerManager.WakeLock? = null

    private val serviceScope = CoroutineScope(Dispatchers.IO)
    private val queueSignal = Channel<Unit>(Channel.CONFLATED)
    private var queueJob: Job? = null

    private val xPrinterConnectionObserver = androidx.lifecycle.Observer<Int> { state ->
        updateNotification()
        when (state) {
            XPrinterBluetoothManager.STATE_CONNECTED -> {
                renewWakeLock()
                prefs.edit().putLong("last_connected", System.currentTimeMillis()).apply()
                // Pending jobs wait for a connection; resume the queue as soon as one exists.
                queueSignal.trySend(Unit)
            }
            // A dropped or released link is only opened again for the next print.
            else -> Unit
        }
    }

    override fun onCreate() {
        super.onCreate()

        prefs = getSharedPreferences("niimbot_prefs", Context.MODE_PRIVATE)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
        acquireWakeLock()

        // Start the local HTTP server on its fixed port (8080).
        printServer.start()

        // Discard a saved configuration that belongs to the removed transport.
        if (prefs.getString("printer_type", TYPE_XPRINTER) != TYPE_XPRINTER) {
            prefs.edit()
                .remove("printer_mac")
                .remove("printer_name")
                .putString("printer_type", TYPE_XPRINTER)
                .putInt("printer_dpi", 203)
                .apply()
            serviceScope.launch {
                if (database.printerConfigDao().getConfigSync()?.printerType != TYPE_XPRINTER) {
                    database.printerConfigDao().clear()
                }
            }
        }

        // The saved printer is not connected here: holding it would lock out the other phones that
        // share it. The queue connects when there is something to print.

        // Start queue processor
        queueJob = serviceScope.launch { processQueue() }
        queueSignal.trySend(Unit)

        observePrinterState()

        Log.i(TAG, "Service created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START

        if (action != ACTION_STOP) {
            startForeground(NOTIFICATION_ID, buildNotification())
        }

        when (action) {
            ACTION_START -> {
                Log.i(TAG, "Foreground service started")
            }
            ACTION_STOP -> {
                Log.i(TAG, "Stop requested")
                stopSelf()
            }
            ACTION_TEST_PRINT -> {
                val testData = intent?.getStringExtra(EXTRA_TEST_DATA) ?: "LABEL UJI"
                sendTestPrint(testData)
            }
            ACTION_PRINT_BUYER_NOTICE -> sendBuyerNoticePrint()
            ACTION_PRINT_PDF -> {
                val uri = intent?.data
                val displayName = intent?.getStringExtra(EXTRA_PDF_NAME) ?: "resi.pdf"
                val copies = ShippingLabelPdf.clampCopies(intent?.getIntExtra(EXTRA_PDF_COPIES, 1))
                val pages = intent?.getIntExtra(EXTRA_PDF_PAGES, 0) ?: 0
                val paper = ShippingLabelPdf.parsePaperSize(intent?.getStringExtra(EXTRA_PDF_PAPER))
                if (uri != null) enqueuePdf(uri, displayName, copies, pages, paper)
            }
            ACTION_ENQUEUE -> {
                queueSignal.trySend(Unit)
            }
        }

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        queueJob?.cancel()
        queueSignal.close()
        serviceScope.cancel()
        printServer.stop()
        xPrinterManager.disconnect()
        releaseWakeLock()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        // Remove LiveData observers
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            xPrinterManager.connectionStateLive.removeObserver(xPrinterConnectionObserver)
        }
        super.onDestroy()
        Log.i(TAG, "Service destroyed")
    }

    /** Strings in the language chosen in Settings, which may change while the service runs. */
    private fun str(id: Int, vararg args: Any): String =
        AppAppearance.localized(this).getString(id, *args)

    // ─── Notification ──────────────────────────────────────────────────────

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                str(R.string.print_service_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = str(R.string.print_service_channel_description)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentOverride: String? = null): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val statusText = contentOverride ?: str(
            when (xPrinterManager.connectionStateLive.value) {
                XPrinterBluetoothManager.STATE_CONNECTED -> R.string.print_service_connected
                XPrinterBluetoothManager.STATE_CONNECTING -> R.string.print_service_connecting
                else -> if (savedPrinterMac() != null) {
                    R.string.print_service_standby
                } else {
                    R.string.print_service_disconnected
                }
            }
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(str(R.string.app_name))
            .setContentText(statusText)
            .setSmallIcon(R.drawable.ic_printer)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification(contentOverride: String? = null) {
        notificationManager.notify(NOTIFICATION_ID, buildNotification(contentOverride))
    }

    // ─── Wake Lock ─────────────────────────────────────────────────────────

    private fun acquireWakeLock() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "LithiaLabelPrinter::WakeLock"
        ).apply { setReferenceCounted(false) }
        renewWakeLock()
    }

    /**
     * Held for at most 1 hour after the last print or connection. Without it a sleeping phone would
     * not release the printer in time for the others.
     */
    private fun renewWakeLock() {
        wakeLock?.acquire(60 * 60 * 1000L)
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) it.release()
            wakeLock = null
        }
    }

    // ─── BLE State Observer ────────────────────────────────────────────────

    private fun observePrinterState() {
        // LiveData must be observed from main thread
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            xPrinterManager.connectionStateLive.observeForever(xPrinterConnectionObserver)
        }
    }

    // ─── Print Queue ───────────────────────────────────────────────────────

    private suspend fun processQueue() {
        recoverInterruptedJobs()
        for (ignored in queueSignal) {
            while (true) {
                val job = database.printJobDao().getNextPendingSync() ?: break

                // Connect before claiming the Room job, so it can still be cancelled while waiting.
                renewWakeLock()
                if (!connectForJob(job.id)) {
                    val stillPending = database.printJobDao().updateStatusIfCurrent(
                        id = job.id,
                        expectedStatus = PrintStatus.PENDING,
                        newStatus = PrintStatus.PENDING,
                        error = PrintMessages.notConnected(),
                        updatedAt = Date()
                    ) == 1
                    if (!stillPending) continue
                    // The next print or a manual reconnect signals the queue again.
                    break
                }

                val claimed = database.printJobDao().updateStatusIfCurrent(
                    id = job.id,
                    expectedStatus = PrintStatus.PENDING,
                    newStatus = PrintStatus.PRINTING,
                    error = null,
                    updatedAt = Date()
                )
                if (claimed == 0) continue
                database.printLogDao().insert(
                    PrintLog(printJobId = job.id, action = LogAction.PRINTING_STARTED)
                )

                if (job.labelLayout == ShippingLabelPdf.JOB_LAYOUT) {
                    printPdfJob(job)
                    database.printJobDao().pruneHistory()
                    delay(500)
                    continue
                }

                val bitmap = if (job.labelLayout == BuyerNoticeLabelGenerator.LAYOUT_NAME) {
                    BuyerNoticeLabelGenerator.generate(
                        BitmapFactory.decodeResource(resources, R.drawable.lithia_project_logo)
                    )
                } else {
                    LabelGenerator.generateLabel(
                        nama = job.nama,
                        hargaJual = job.hargaJual,
                        hargaBeli = job.hargaBeli,
                        sku = job.sku,
                        satuan = job.satuan,
                        barcodeData = job.barcode,
                        labelSize = LabelSize.fromName(job.labelSize),
                        kodeHargaBeli = job.kodeHargaBeli,
                        itemQty = job.itemQty,
                        supplierCode = job.supplierCode,
                        tanggalMasuk = job.tanggalMasuk,
                        brandLogo = BitmapFactory.decodeResource(resources, R.drawable.lithia_project_logo),
                        labelDesign = LabelDesign.fromName(job.labelLayout)
                    )
                }

                val requestedCopies = job.qty.coerceAtLeast(1)
                val size = LabelSize.fromName(job.labelSize)
                val printedCopies = if (printViaXPrinterBlocking(bitmap, size, requestedCopies, job.id)) {
                    requestedCopies
                } else {
                    0
                }

                if (printedCopies == requestedCopies) {
                    database.printJobDao().updateStatus(job.id, PrintStatus.DONE, null)
                    database.printLogDao().insert(
                        PrintLog(printJobId = job.id, action = LogAction.PRINTING_COMPLETED)
                    )
                    Log.i(TAG, "Job #${job.id} printed successfully")
                } else if (printedCopies > 0) {
                    markPrintFailed(
                        job.id,
                        PrintMessages.partialCopies(printedCopies, requestedCopies)
                    )
                } else if (database.printJobDao().getByIdSync(job.id)?.status != PrintStatus.FAILED) {
                    handlePrintFailure(job)
                }

                database.printJobDao().pruneHistory()
                delay(500)
            }
        }
    }

    /**
     * Connects to the saved printer for [jobId], waiting while another phone is using it. Returns
     * false when it stays unreachable, no printer is saved, or the job was cancelled meanwhile.
     */
    private suspend fun connectForJob(jobId: Long): Boolean {
        var attempts = 0
        return xPrinterManager.ensureConnected(PrinterSharingRules.CONNECT_WAIT_MS) {
            val waiting = database.printJobDao().getByIdSync(jobId)?.status == PrintStatus.PENDING
            if (waiting && attempts++ == 1) {
                database.printJobDao().updateStatusIfCurrent(
                    id = jobId,
                    expectedStatus = PrintStatus.PENDING,
                    newStatus = PrintStatus.PENDING,
                    error = PrintMessages.waitingForPrinter(),
                    updatedAt = Date()
                )
            }
            if (waiting) savedPrinterMac() else null
        }
    }

    private fun savedPrinterMac(): String? = prefs.getString("printer_mac", null)

    private suspend fun recoverInterruptedJobs() {
        database.printJobDao().getByStatusSync(PrintStatus.PRINTING).forEach { job ->
            markPrintFailed(job.id, PrintMessages.interrupted())
        }
        database.printJobDao().pruneHistory()
    }

    private suspend fun printViaXPrinterBlocking(
        bitmap: android.graphics.Bitmap,
        size: LabelSize,
        copies: Int,
        jobId: Long
    ): Boolean {
        return printBitmapViaXPrinterBlocking(
            bitmap = bitmap,
            widthMm = size.widthMm,
            heightMm = size.heightMm,
            dpi = prefs.getInt("printer_dpi", 203),
            copies = copies,
            timeoutMs = 45_000L,
            logContext = "job #$jobId"
        )
    }

    private suspend fun printBitmapViaXPrinterBlocking(
        bitmap: android.graphics.Bitmap,
        widthMm: Int,
        heightMm: Int,
        dpi: Int,
        copies: Int,
        timeoutMs: Long,
        logContext: String,
        halftone: Boolean = false
    ): Boolean {
        val resultChannel = Channel<Boolean>(1)
        xPrinterManager.printBitmap(bitmap, widthMm, heightMm, dpi, copies, halftone) { success, error ->
            resultChannel.trySend(success)
            if (!success) Log.e(TAG, "XPrinter print error for $logContext: $error")
        }
        return withTimeoutOrNull(timeoutMs) { resultChannel.receive() } ?: run {
            // Never keep a printer that stopped answering: that would block the other phones too.
            xPrinterManager.disconnect()
            false
        }
    }

    private suspend fun handlePrintFailure(job: PrintJob) {
        if (job.retryCount < 3) {
            val nextRetry = job.retryCount + 1
            database.printJobDao().incrementRetry(job.id)
            database.printJobDao().updateStatus(job.id, PrintStatus.PENDING, PrintMessages.retry(nextRetry))
            delay(2000)
            queueSignal.trySend(Unit)
            Log.w(TAG, "Job #${job.id} failed — retry $nextRetry/3")
        } else {
            markPrintFailed(job.id, PrintMessages.maxRetries())
        }
    }

    private suspend fun markPrintFailed(jobId: Long, error: String) {
        database.printJobDao().updateStatus(jobId, PrintStatus.FAILED, error)
        database.printLogDao().insert(
            PrintLog(
                printJobId = jobId,
                action = LogAction.PRINTING_FAILED,
                errorDetail = error
            )
        )
        Log.e(TAG, "Job #$jobId failed: $error")
    }

    private fun sendTestPrint(text: String) {
        serviceScope.launch {
            val testJob = PrintJob(
                nama = text,
                hargaJual = 99999,
                hargaBeli = 75000,
                sku = "TEST001",
                satuan = "pcs",
                qty = 1
            )
            val jobId = database.printJobDao().insert(testJob)
            database.printLogDao().insert(PrintLog(printJobId = jobId, action = LogAction.QUEUED))
            queueSignal.trySend(Unit)
            Log.i(TAG, "Test print queued, job #$jobId")
        }
    }

    private fun sendBuyerNoticePrint() {
        serviceScope.launch {
            val noticeJob = PrintJob(
                nama = BuyerNoticeLabelGenerator.JOB_NAME,
                hargaJual = 0,
                hargaBeli = 0,
                sku = BuyerNoticeLabelGenerator.LAYOUT_NAME,
                qty = 1,
                labelSize = BuyerNoticeLabelGenerator.labelSize.name,
                labelLayout = BuyerNoticeLabelGenerator.LAYOUT_NAME
            )
            val jobId = database.printJobDao().insert(noticeJob)
            database.printLogDao().insert(PrintLog(printJobId = jobId, action = LogAction.QUEUED))
            queueSignal.trySend(Unit)
            Log.i(TAG, "Buyer notice queued, job #$jobId")
        }
    }

    /** Queues a PDF receipt; it shows up in the print history like any other job. */
    private fun enqueuePdf(uri: Uri, displayName: String, copies: Int, pageCount: Int, paper: PaperSize) {
        serviceScope.launch {
            val pdfJob = PrintJob(
                nama = displayName,
                hargaJual = 0,
                hargaBeli = 0,
                sku = ShippingLabelPdf.JOB_LAYOUT,
                qty = copies,
                // PDF jobs keep their paper size (for example "100x150") in labelSize.
                labelSize = paper.id,
                labelLayout = ShippingLabelPdf.JOB_LAYOUT,
                documentUri = uri.toString(),
                pageCount = pageCount
            )
            val jobId = database.printJobDao().insert(pdfJob)
            database.printLogDao().insert(PrintLog(printJobId = jobId, action = LogAction.QUEUED))
            queueSignal.trySend(Unit)
            Log.i(TAG, "PDF $displayName queued, job #$jobId")
        }
    }

    /**
     * Prints every page of a queued PDF; each page's copies come out together before the next page.
     * PDFs are never retried automatically, because pages that already came out would print twice;
     * the user can print the job again from the history.
     */
    private suspend fun printPdfJob(job: PrintJob) {
        val copies = ShippingLabelPdf.clampCopies(job.qty)
        val paper = ShippingLabelPdf.parsePaperSize(job.labelSize)
        var printedPages = 0
        var totalPages = job.pageCount
        updateNotification(str(R.string.pdf_receipt_notification_preparing))
        val result = runCatching {
            val uri = job.documentUri?.let(Uri::parse) ?: throw FileNotFoundException()
            val dpi = prefs.getInt("printer_dpi", 203)
            ShippingLabelPdfDocument.open(contentResolver, uri).use { document ->
                totalPages = document.pageCount
                for (pageIndex in 0 until document.pageCount) {
                    if (!xPrinterManager.isConnected) throw IOException(PrintMessages.disconnected())
                    updateNotification(
                        str(R.string.pdf_receipt_notification_progress, pageIndex + 1, document.pageCount)
                    )
                    val bitmap = document.renderPage(pageIndex, dpi, paper)
                    try {
                        val printed = printBitmapViaXPrinterBlocking(
                            bitmap = bitmap,
                            widthMm = paper.widthMm,
                            heightMm = paper.heightMm,
                            dpi = dpi,
                            copies = copies,
                            timeoutMs = PDF_PAGE_TIMEOUT_MS + (copies - 1) * PDF_EXTRA_COPY_TIMEOUT_MS,
                            logContext = "PDF ${job.nama} halaman ${pageIndex + 1}/${document.pageCount}",
                            // Receipts carry light gray marks such as the "COD" watermark.
                            halftone = true
                        )
                        if (!printed) throw IOException(PrintMessages.noResponse())
                    } finally {
                        bitmap.recycle()
                    }
                    printedPages++
                }
            }
        }
        result.onSuccess {
            database.printJobDao().updateStatus(job.id, PrintStatus.DONE, null)
            database.printLogDao().insert(PrintLog(printJobId = job.id, action = LogAction.PRINTING_COMPLETED))
            Log.i(TAG, "PDF ${job.nama} printed ($totalPages pages x $copies copies)")
            updateNotification(
                str(R.string.pdf_receipt_notification_complete, ShippingLabelPdf.totalLabels(totalPages, copies))
            )
        }.onFailure { error ->
            val reason = when (error) {
                is FileNotFoundException, is SecurityException -> str(R.string.pdf_receipt_file_unavailable)
                else -> error.message ?: str(R.string.unknown_error)
            }
            val message = if (printedPages > 0) {
                str(R.string.pdf_receipt_partial_failure, printedPages, totalPages, reason)
            } else {
                reason
            }
            Log.e(TAG, "PDF ${job.nama} print failed: $message", error)
            markPrintFailed(job.id, message)
            updateNotification(str(R.string.pdf_receipt_notification_failed, message))
        }
        serviceScope.launch {
            delay(4_000)
            updateNotification()
        }
    }

}
