package com.niimbot.printagent.ble

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Two phones taking turns with one printer, on shortened pauses. */
@RunWith(AndroidJUnit4::class)
class PrinterSharingTest {
    private val printer = FakeSharedPrinter()

    private fun phone(idleMs: Long = IDLE_MS) = XPrinterBluetoothManager(
        InstrumentationRegistry.getInstrumentation().targetContext, printer.phone(), idleMs, RETRY_MS
    )

    private suspend fun XPrinterBluetoothManager.print(heightMm: Int = 1, copies: Int = 1): Boolean {
        val done = CompletableDeferred<Boolean>()
        printBitmap(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888), 10, heightMm, 203, copies) { ok, _ ->
            done.complete(ok)
        }
        return done.await()
    }

    private suspend fun waitUntil(limitMs: Long, condition: () -> Boolean): Long {
        val start = SystemClock.elapsedRealtime()
        while (!condition() && SystemClock.elapsedRealtime() - start < limitMs) delay(10)
        assertTrue("not reached within $limitMs ms", condition())
        return SystemClock.elapsedRealtime() - start
    }

    @Test
    fun printerIsReleasedAfterTheIdlePause() = runBlocking {
        val phone = phone()
        assertTrue(phone.ensureConnected(1_000) { MAC })
        assertTrue(phone.print())
        assertTrue("held during the pause", phone.isConnected)
        assertTrue(waitUntil(3_000) { !phone.isConnected } >= IDLE_MS - 50)
        assertFalse(printer.inUse)
        assertEquals(1, printer.labels)
    }

    @Test
    fun secondPhoneWaitsAndThenPrints() = runBlocking {
        val first = phone()
        val second = phone()
        assertTrue(first.ensureConnected(1_000) { MAC })
        assertTrue(first.print())
        val waiting = async { second.ensureConnected(5_000) { MAC } }
        assertTrue(waiting.await())
        assertFalse(first.isConnected)
        assertTrue("had to try more than once", printer.attempts > 2)
        assertTrue(second.print())
        // And back again.
        assertTrue(first.ensureConnected(5_000) { MAC })
        assertTrue(first.print())
        assertEquals(3, printer.labels)
    }

    @Test
    fun anotherPrintRestartsTheIdlePause() = runBlocking {
        val phone = phone()
        phone.ensureConnected(1_000) { MAC }
        repeat(4) {
            assertTrue(phone.print())
            delay(IDLE_MS * 6 / 10)
        }
        assertTrue("one connection for the whole series", phone.isConnected)
        assertEquals(1, printer.attempts)
    }

    @Test
    fun longRunIsNotCutOffWhileThePaperMoves() = runBlocking {
        val phone = phone()
        phone.ensureConnected(1_000) { MAC }
        // 8 mm + 2 mm gap x 5 copies takes up to 1 second to come out.
        assertTrue(phone.print(heightMm = 8, copies = 5))
        assertTrue(waitUntil(5_000) { !phone.isConnected } >= 1_000 + IDLE_MS - 50)
    }

    @Test
    fun manualConnectionIsReleasedToo() = runBlocking {
        val phone = phone()
        val result = CompletableDeferred<Boolean>()
        phone.connect(MAC) { ok, _ -> result.complete(ok) }
        assertTrue(result.await())
        waitUntil(3_000) { !printer.inUse }
        Unit
    }

    @Test
    fun givesUpWhenThePrinterStaysOff() = runBlocking {
        printer.poweredOn = false
        val phone = phone()
        assertFalse(phone.ensureConnected(500) { MAC })
        assertTrue(printer.attempts > 1)
        printer.poweredOn = true
        assertTrue("works again later", phone.ensureConnected(500) { MAC })
    }

    @Test
    fun cancelledJobStopsWaiting() = runBlocking {
        printer.poweredOn = false
        val phone = phone()
        var asked = 0
        assertFalse(phone.ensureConnected(60_000) { if (++asked <= 2) MAC else null })
        assertEquals(2, printer.attempts)
    }

    @Test
    fun forgettingThePrinterFreesItAtOnce() = runBlocking {
        val phone = phone(idleMs = 60_000)
        phone.ensureConnected(1_000) { MAC }
        phone.disconnect()
        waitUntil(1_000) { !printer.inUse && !phone.isConnected }
        Unit
    }

    private companion object {
        const val MAC = "00:11:22:33:44:55"
        const val IDLE_MS = 400L
        const val RETRY_MS = 100L
    }
}
