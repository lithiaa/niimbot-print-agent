package com.niimbot.printagent.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import com.niimbot.printagent.util.AppLanguage
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** One serial connection to a printer. [close] may be called from any thread to abort the others. */
interface PrinterLink : Closeable {
    /** Blocks until the printer answers; throws [IOException] when it is off, away or in use. */
    fun connect()
    val input: InputStream
    val output: OutputStream
}

/** Creates the (not yet connected) link to a printer address. */
fun interface PrinterLinkFactory {
    fun create(macAddress: String): PrinterLink
}

/** Trying again cannot help: the phone has to be paired with the printer first. */
class PrinterNotPairedException(message: String) : IOException(message)

/** Bluetooth Classic serial port (SPP). */
class BluetoothPrinterLinkFactory(private val adapter: BluetoothAdapter?) : PrinterLinkFactory {
    @SuppressLint("MissingPermission")
    override fun create(macAddress: String): PrinterLink {
        if (adapter?.isEnabled != true) {
            throw IOException(AppLanguage.text("Bluetooth tidak tersedia", "Bluetooth is not available"))
        }
        val device = adapter.getRemoteDevice(macAddress)
        // Connecting to an unpaired printer would pop up Android's pairing dialog on every attempt.
        if (device.bondState != BluetoothDevice.BOND_BONDED) {
            throw PrinterNotPairedException(
                AppLanguage.text("Printer belum dipasangkan di HP ini", "The printer is not paired with this phone")
            )
        }
        return BluetoothPrinterLink(device.createRfcommSocketToServiceRecord(SPP_UUID))
    }

    private class BluetoothPrinterLink(private val socket: BluetoothSocket) : PrinterLink {
        @SuppressLint("MissingPermission")
        override fun connect() = socket.connect()
        override val input: InputStream get() = socket.inputStream
        override val output: OutputStream get() = socket.outputStream
        override fun close() = socket.close()
    }

    private companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
