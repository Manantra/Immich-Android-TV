package nl.giejay.android.tv.immich.auth

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Private-cache test bridge only. The target app has no network permission. */
@RunWith(AndroidJUnit4::class)
class RelayHpkeInstrumentedTest {
    @Test fun relayBrowserRoundTrips() {
        assertTrue(BuildConfig.DEBUG && BuildConfig.AMAZON_BUILD)
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "immich-hpke-relay-qa-20261213")
        assertTrue(dir.mkdir())
        fun publish(name: String, data: String) {
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(data, Charsets.US_ASCII)
            check(tmp.renameTo(File(dir, name)))
        }
        fun read(name: String, max: Long = 9000L): List<String> {
            val f = File(dir, name)
            val deadline = SystemClock.elapsedRealtime() + 55_000L
            while (!f.isFile && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50)
            assertTrue("Fixture message missing", f.isFile)
            assertTrue(f.length() in 1..max)
            return f.readLines(Charsets.US_ASCII).also { assertTrue(f.delete()) }
        }
        fun start(i: Int): OfflineHpkeWireSession =
            OfflineHpkeWireSession.create(SystemClock::elapsedRealtime).also {
                publish("offer-$i", checkNotNull(it.offer()))
            }
        fun delivery(i: Int): List<String> = read("delivery-$i").also {
            assertTrue(File(dir, "offer-$i").delete())
        }
        try {
            val a = start(1)
            try {
                val (wire, code) = delivery(1).also { assertEquals(2, it.size) }
                assertEquals(code, a.receive(wire))
                assertNull(a.receive(wire))
                assertEquals(State.COMMITTED, a.confirmLocal(code))
                assertNull(a.receive(wire))
                publish("result-1", "PASS")
            } finally { a.cancelLocal() }
            val b = start(2)
            try {
                val (wire, code) = delivery(2).also { assertEquals(2, it.size) }
                assertEquals(code, b.receive(wire))
                assertEquals(State.PENDING, b.state())
                publish("pending-2", "PASS")
                val cancel = read("cancel-2").single()
                val ack = checkNotNull(b.cancelRemote(cancel))
                assertEquals(State.CANCELLED, b.confirmLocal(code))
                assertNull(b.cancelRemote(cancel))
                publish("ack-2", ack)
                publish("result-2", "PASS")
            } finally { b.cancelLocal() }
            val c = start(3)
            try {
                val cancel = delivery(3).single()
                val ack = checkNotNull(c.cancelRemote(cancel))
                assertEquals(State.CANCELLED, c.state())
                assertNull(c.offer())
                publish("ack-3", ack)
                publish("result-3", "PASS")
            } finally { c.cancelLocal() }
            assertEquals("done", read("host-done").single())
        } finally { check(dir.deleteRecursively()) }
    }
}
