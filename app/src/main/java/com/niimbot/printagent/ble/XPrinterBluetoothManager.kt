package com.niimbot.printagent.ble

import com.niimbot.printagent.util.AppLanguage
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Bluetooth Classic SPP transport for XPrinter label printers using TSPL.
 *
 * The connection state follows the real link: a background read on the socket ends as soon as the
 * printer is switched off or walks out of range, and the system's ACL-disconnect and Bluetooth-off
 * broadcasts are watched too. So the status turns "disconnected" right away instead of only when
 * the next print fails.
 *
 * The printer is only held while it is needed, so several phones can take turns with it: a print
 * connects through [ensureConnected], and every connection is closed again once the printer has
 * been idle for [idleReleaseMs]. See [PrinterSharingRules].
 */
class XPrinterBluetoothManager(
    context: Context,
    linkFactory: PrinterLinkFactory? = null,
    private val idleReleaseMs: Long = PrinterSharingRules.IDLE_RELEASE_MS,
    private val retryDelayMs: Long = PrinterSharingRules.CONNECT_RETRY_DELAY_MS
) {
    companion object {
        const val STATE_DISCONNECTED = 0
        const val STATE_CONNECTING = 1
        const val STATE_CONNECTED = 2
        private const val TAG = "XPrinterBluetooth"
        /** A disconnect broadcast this soon after connecting belongs to the previous connection. */
        private const val STALE_DISCONNECT_MS = 1_500L
    }

    private val appContext = context.applicationContext

    private val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val links: PrinterLinkFactory = linkFactory ?: BluetoothPrinterLinkFactory(adapter)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Held while connecting, printing or releasing, so those never overlap. */
    private val mutex = Mutex()
    private val mutableConnectionState = MutableLiveData(STATE_DISCONNECTED)
    val connectionStateLive: LiveData<Int> = mutableConnectionState
    @Volatile private var link: PrinterLink? = null
    @Volatile private var pendingLink: PrinterLink? = null
    @Volatile private var connectedAt = 0L
    private var linkMonitor: Job? = null
    private var releaseJob: Job? = null
    private var printingUntil = 0L
    @Volatile var connectedMac: String? = null
        private set

    /** The real link state right now; [connectionStateLive] follows a moment later. */
    val isConnected: Boolean get() = link != null

    private val linkReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val device = intent.bluetoothDevice()
                    val stale = SystemClock.elapsedRealtime() - connectedAt < STALE_DISCONNECT_MS
                    if (device != null && !stale && device.address.equals(connectedMac, ignoreCase = true)) {
                        link?.let(::onLinkLost)
                    }
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (state == BluetoothAdapter.STATE_TURNING_OFF || state == BluetoothAdapter.STATE_OFF) {
                        link?.let(::onLinkLost)
                    }
                }
            }
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        // Both are protected system broadcasts, so no other app can send them.
        runCatching {
            ContextCompat.registerReceiver(appContext, linkReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        }.onFailure { Log.w(TAG, "Bluetooth link receiver not registered", it) }
    }

    @SuppressLint("MissingPermission")
    fun pairedDevices(): List<BluetoothDevice> = runCatching {
        adapter?.bondedDevices.orEmpty().sortedWith(
            compareBy<BluetoothDevice> { it.name?.lowercase().orEmpty() }.thenBy { it.address }
        )
    }.getOrDefault(emptyList())

    /** One connection attempt, asked for by the user. [callback] runs on a background thread. */
    fun connect(macAddress: String, callback: (Boolean, String?) -> Unit) {
        scope.launch {
            mutex.withLock {
                val error = connectLocked(macAddress).exceptionOrNull()
                if (error != null) mutableConnectionState.postValue(STATE_DISCONNECTED)
                callback(error == null, error?.message)
            }
        }
    }

    /**
     * Connects for a print and keeps trying for [waitMs], because another phone may be using the
     * printer. [targetMac] is asked before every attempt: it returns the printer to use, or null to
     * stop waiting (job cancelled, printer forgotten). True when the printer is ready.
     */
    suspend fun ensureConnected(waitMs: Long, targetMac: suspend () -> String?): Boolean =
        withContext(Dispatchers.IO) {
            val deadline = SystemClock.elapsedRealtime() + waitMs
            var connected = false
            while (true) {
                val keepTrying = mutex.withLock {
                    val mac = targetMac() ?: return@withLock false
                    val error = connectLocked(mac).exceptionOrNull()
                    connected = error == null
                    if (error != null) Log.i(TAG, "Printer not available yet: ${error.message}")
                    error != null && error !is PrinterNotPairedException
                }
                if (!keepTrying || SystemClock.elapsedRealtime() + retryDelayMs > deadline) break
                delay(retryDelayMs)
            }
            if (!connected && !isConnected) mutableConnectionState.postValue(STATE_DISCONNECTED)
            connected
        }

    /** Closes the connection at once, also aborting a connection attempt or a stuck print. */
    fun disconnect() {
        runCatching { pendingLink?.close() }
        runCatching { link?.close() }
        scope.launch {
            mutex.withLock {
                disconnectInternal()
                mutableConnectionState.postValue(STATE_DISCONNECTED)
            }
        }
    }

    /** Must be called with [mutex] held. A failure leaves the shown state at "connecting". */
    private fun connectLocked(macAddress: String): Result<Unit> {
        if (link != null && connectedMac.equals(macAddress, ignoreCase = true)) {
            scheduleRelease()
            return Result.success(Unit)
        }
        mutableConnectionState.postValue(STATE_CONNECTING)
        return runCatching {
            disconnectInternal()
            val newLink = links.create(macAddress)
            pendingLink = newLink
            try {
                newLink.connect()
            } catch (error: Throwable) {
                runCatching { newLink.close() }
                throw error
            } finally {
                pendingLink = null
            }
            connectedAt = SystemClock.elapsedRealtime()
            connectedMac = macAddress
            link = newLink
            mutableConnectionState.postValue(STATE_CONNECTED)
            watchLink(newLink)
            scheduleRelease()
        }
    }

    /** Lets go of the printer after the idle pause, unless it is used again before that. */
    private fun scheduleRelease() {
        releaseJob?.cancel()
        val stillPrintingMs = (printingUntil - SystemClock.elapsedRealtime()).coerceAtLeast(0)
        releaseJob = scope.launch {
            delay(stillPrintingMs + idleReleaseMs)
            mutex.withLock {
                if (link == null) return@withLock
                Log.i(TAG, "Printer idle, released for other phones")
                disconnectInternal()
                mutableConnectionState.postValue(STATE_DISCONNECTED)
            }
        }
    }

    fun printBitmap(
        bitmap: Bitmap,
        widthMm: Int,
        heightMm: Int,
        dpi: Int,
        copies: Int,
        halftone: Boolean = false,
        callback: (Boolean, String?) -> Unit
    ) {
        scope.launch {
            mutex.withLock {
                releaseJob?.cancel()
                val result = runCatching {
                    val activeLink = link
                        ?: throw IOException(AppLanguage.text("XPrinter belum terhubung", "XPrinter is not connected"))
                    val targetWidth = mmToPx(widthMm, dpi)
                    val targetHeight = mmToPx(heightMm, dpi)
                    val scaled = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
                    try {
                        val bytesPerRow = (scaled.width + 7) / 8
                        val raster = toMonochrome(scaled, bytesPerRow, halftone)
                        val output = activeLink.output
                        val header = buildString {
                            append("SIZE $widthMm mm,$heightMm mm\r\n")
                            append("GAP 2 mm,0 mm\r\n")
                            append("DIRECTION 1\r\n")
                            append("CLS\r\n")
                            append("BITMAP 0,0,$bytesPerRow,${scaled.height},0,")
                        }.toByteArray(Charsets.US_ASCII)
                        output.write(header)
                        output.write(raster)
                        output.write("\r\nPRINT 1,${copies.coerceAtLeast(1)}\r\n".toByteArray(Charsets.US_ASCII))
                        output.flush()
                    } finally {
                        if (scaled !== bitmap) scaled.recycle()
                    }
                }
                if (result.isSuccess) {
                    printingUntil = maxOf(printingUntil, SystemClock.elapsedRealtime()) +
                        PrinterSharingRules.printDurationMs(heightMm, copies)
                    scheduleRelease()
                } else {
                    disconnectInternal()
                    mutableConnectionState.postValue(STATE_DISCONNECTED)
                }
                callback(result.isSuccess, result.exceptionOrNull()?.message)
            }
        }
    }

    private fun disconnectInternal() {
        val closing = link
        // Clear first so the link monitor sees a deliberate close, not a lost link.
        link = null
        connectedMac = null
        printingUntil = 0
        runCatching { closing?.close() }
    }

    /**
     * Blocks on the socket's input until the link ends. The printer rarely sends anything, so the
     * read only returns when the connection drops (or the socket is closed on purpose).
     */
    private fun watchLink(activeLink: PrinterLink) {
        linkMonitor?.cancel()
        linkMonitor = scope.launch {
            val input = runCatching { activeLink.input }.getOrNull()
            val buffer = ByteArray(64)
            while (input != null) {
                val read = runCatching { input.read(buffer) }.getOrDefault(-1)
                if (read < 0) break
            }
            onLinkLost(activeLink)
        }
    }

    /** Marks the printer disconnected if [lost] is still the active link. */
    private fun onLinkLost(lost: PrinterLink) {
        scope.launch {
            // Waits for a print in progress so its own error handling runs first.
            mutex.withLock {
                if (link !== lost) return@withLock
                Log.i(TAG, "Printer link lost")
                disconnectInternal()
                mutableConnectionState.postValue(STATE_DISCONNECTED)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun Intent.bluetoothDevice(): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }

    private fun mmToPx(mm: Int, dpi: Int): Int = (mm * dpi / 25.4f).toInt().coerceAtLeast(1)

    /** [halftone] prints light gray areas as a dot pattern instead of dropping them; see [XPrinterMonochrome]. */
    private fun toMonochrome(bitmap: Bitmap, bytesPerRow: Int, halftone: Boolean): ByteArray {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val gray = IntArray(pixels.size) { XPrinterMonochrome.luminance(pixels[it], overPaper = halftone) }
        val ink = XPrinterMonochrome.inkMask(gray, width, height, halftone)
        return encodeXPrinterRaster(width, height, bytesPerRow) { x, y -> ink[y * width + x] }
    }
}

/** XP-420B TSPL raster uses a cleared bit for a heated (black) dot. */
internal fun encodeXPrinterRaster(
    width: Int,
    height: Int,
    bytesPerRow: Int,
    isBlack: (x: Int, y: Int) -> Boolean
): ByteArray {
    require(bytesPerRow >= (width + 7) / 8)
    val data = ByteArray(bytesPerRow * height) { 0xFF.toByte() }
    for (y in 0 until height) {
        for (x in 0 until width) {
            if (isBlack(x, y)) {
                val index = y * bytesPerRow + x / 8
                val mask = 0x80 shr (x % 8)
                data[index] = (data[index].toInt() and mask.inv()).toByte()
            }
        }
    }
    return data
}
