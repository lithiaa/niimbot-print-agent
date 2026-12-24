package com.niimbot.printagent.ble

import com.niimbot.printagent.util.AppLanguage
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Bluetooth Classic SPP transport for XPrinter label printers using TSPL.
 *
 * The connection state follows the real link: a background read on the socket ends as soon as the
 * printer is switched off or walks out of range, and the system's ACL-disconnect and Bluetooth-off
 * broadcasts are watched too. So the status turns "disconnected" right away instead of only when
 * the next print fails.
 */
class XPrinterBluetoothManager(context: Context) {
    companion object {
        const val STATE_DISCONNECTED = 0
        const val STATE_CONNECTING = 1
        const val STATE_CONNECTED = 2
        private const val TAG = "XPrinterBluetooth"
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }

    private val appContext = context.applicationContext

    private val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val mutableConnectionState = MutableLiveData(STATE_DISCONNECTED)
    val connectionStateLive: LiveData<Int> = mutableConnectionState
    @Volatile private var socket: BluetoothSocket? = null
    private var linkMonitor: Job? = null
    @Volatile var connectedMac: String? = null
        private set

    private val linkReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val device = intent.bluetoothDevice()
                    if (device != null && device.address.equals(connectedMac, ignoreCase = true)) {
                        socket?.let(::onLinkLost)
                    }
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (state == BluetoothAdapter.STATE_TURNING_OFF || state == BluetoothAdapter.STATE_OFF) {
                        socket?.let(::onLinkLost)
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

    @SuppressLint("MissingPermission")
    fun connect(macAddress: String, callback: (Boolean, String?) -> Unit) {
        if (mutableConnectionState.value == STATE_CONNECTED && connectedMac == macAddress) {
            callback(true, null)
            return
        }
        mutableConnectionState.postValue(STATE_CONNECTING)
        scope.launch {
            val result = runCatching {
                disconnectInternal()
                val device = adapter?.getRemoteDevice(macAddress)
                    ?: throw IOException(AppLanguage.text("Bluetooth tidak tersedia", "Bluetooth is not available"))
                val newSocket = device.createRfcommSocketToServiceRecord(SPP_UUID)
                newSocket.connect()
                socket = newSocket
                connectedMac = macAddress
                newSocket
            }
            if (result.isSuccess) {
                mutableConnectionState.postValue(STATE_CONNECTED)
                watchLink(result.getOrThrow())
                callback(true, null)
            } else {
                disconnectInternal()
                mutableConnectionState.postValue(STATE_DISCONNECTED)
                callback(false, result.exceptionOrNull()?.message)
            }
        }
    }

    fun disconnect() {
        scope.launch {
            disconnectInternal()
            mutableConnectionState.postValue(STATE_DISCONNECTED)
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
                val result = runCatching {
                    val activeSocket = socket?.takeIf { it.isConnected }
                        ?: throw IOException(AppLanguage.text("XPrinter belum terhubung", "XPrinter is not connected"))
                    val targetWidth = mmToPx(widthMm, dpi)
                    val targetHeight = mmToPx(heightMm, dpi)
                    val scaled = Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
                    try {
                        val bytesPerRow = (scaled.width + 7) / 8
                        val raster = toMonochrome(scaled, bytesPerRow, halftone)
                        val output = activeSocket.outputStream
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
                if (result.isFailure) {
                    disconnectInternal()
                    mutableConnectionState.postValue(STATE_DISCONNECTED)
                }
                callback(result.isSuccess, result.exceptionOrNull()?.message)
            }
        }
    }

    fun cleanup() {
        runCatching { appContext.unregisterReceiver(linkReceiver) }
        runCatching { socket?.close() }
        socket = null
        connectedMac = null
        mutableConnectionState.postValue(STATE_DISCONNECTED)
        scope.cancel()
    }

    private fun disconnectInternal() {
        val closing = socket
        // Clear first so the link monitor sees a deliberate close, not a lost link.
        socket = null
        connectedMac = null
        runCatching { closing?.close() }
    }

    /**
     * Blocks on the socket's input until the link ends. The printer rarely sends anything, so the
     * read only returns when the connection drops (or the socket is closed on purpose).
     */
    private fun watchLink(activeSocket: BluetoothSocket) {
        linkMonitor?.cancel()
        linkMonitor = scope.launch {
            val input = runCatching { activeSocket.inputStream }.getOrNull()
            val buffer = ByteArray(64)
            while (input != null) {
                val read = runCatching { input.read(buffer) }.getOrDefault(-1)
                if (read < 0) break
            }
            onLinkLost(activeSocket)
        }
    }

    /** Marks the printer disconnected if [lost] is still the active socket. */
    private fun onLinkLost(lost: BluetoothSocket) {
        scope.launch {
            // Waits for a print in progress so its own error handling runs first.
            mutex.withLock {
                if (socket !== lost) return@withLock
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
