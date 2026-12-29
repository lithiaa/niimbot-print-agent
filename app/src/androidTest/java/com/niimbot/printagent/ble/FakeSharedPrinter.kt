package com.niimbot.printagent.ble

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch

/** A printer that, like the real one, accepts a single connection at a time. */
class FakeSharedPrinter {
    private var holder: FakeLink? = null
    private val received = ByteArrayOutputStream()
    @Volatile var poweredOn = true
    @Volatile var attempts = 0
        private set

    @get:Synchronized val inUse: Boolean get() = holder != null
    val labels: Int
        @Synchronized get() = Regex("\r\nPRINT 1,\\d+\r\n").findAll(received.toString("ISO-8859-1")).count()

    fun phone() = PrinterLinkFactory { FakeLink() }

    private inner class FakeLink : PrinterLink {
        private val closed = CountDownLatch(1)

        override fun connect() = synchronized(this@FakeSharedPrinter) {
            attempts++
            if (!poweredOn || holder != null) throw IOException("read failed, socket might closed or timeout")
            holder = this
        }

        override val input = object : InputStream() {
            override fun read(): Int {
                closed.await()
                return -1
            }
        }

        override val output = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) = synchronized(this@FakeSharedPrinter) {
                if (holder !== this@FakeLink) throw IOException("socket closed")
                received.write(b, off, len)
            }
        }

        override fun close() {
            synchronized(this@FakeSharedPrinter) { if (holder === this) holder = null }
            closed.countDown()
        }
    }
}
