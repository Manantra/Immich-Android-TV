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

/**
 * Separate instrumentation APK only. Synthetic data, private target cache,
 * no exported component, listener, network access or real account store.
 */
@RunWith(AndroidJUnit4::class)
class DynamicHpkeInstrumentedTest {
    @Test fun independentBrowserRoundTrips() {
        assertTrue(BuildConfig.DEBUG && BuildConfig.AMAZON_BUILD)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(context.cacheDir, "immich-hpke-qa-20261213")
        assertTrue("Fresh test exchange directory required", dir.mkdir())
        fun publish(name: String, data: String) {
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(data, Charsets.US_ASCII)
            check(tmp.renameTo(File(dir, name)))
        }
        fun exchange(index: Int, s: OfflineHpkeWireSession): List<String> {
            publish("offer-$index", checkNotNull(s.offer()))
            val deadline = SystemClock.elapsedRealtime() + 55_000L
            val file = File(dir, "answer-$index")
            while (!file.isFile && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50)
            assertTrue("Browser response missing", file.isFile)
            assertTrue("Bounded fixture response", file.length() in 1..9000)
            val lines = file.readLines(Charsets.US_ASCII)
            assertTrue(file.delete())
            assertTrue(File(dir, "offer-$index").delete())
            assertEquals(5, lines.size)
            assertTrue(lines[1].matches(Regex("[0-9]{6}")))
            return lines
        }
        fun flip(s: String) = s.dropLast(1) + if (s.last() == '0') "1" else "0"
        try {
            val first = OfflineHpkeWireSession.create(SystemClock::elapsedRealtime)
            try {
                val (wire, code, other, cancel, _) = exchange(1, first)
                assertNull(first.receive(flip(wire)))
                assertEquals(code, first.receive(wire))
                assertNull(first.offer())
                assertNull(first.receive(wire))
                assertNull(first.receive(other))
                assertNull(first.cancelRemote(flip(cancel)))
                assertEquals(State.PENDING, first.state())
                assertEquals(State.COMMITTED, first.confirmLocal(code))
                assertNull(first.cancelRemote(cancel))
                assertNull(first.receive(wire))
                publish("result-1", "PASS")
            } finally { first.cancelLocal() }
            val second = OfflineHpkeWireSession.create(SystemClock::elapsedRealtime)
            try {
                val (wire, code, _, cancel, ack) = exchange(2, second)
                assertEquals(code, second.receive(wire))
                assertEquals(ack, second.cancelRemote(cancel))
                assertEquals(State.CANCELLED, second.confirmLocal(code))
                assertNull(second.cancelRemote(cancel))
                publish("result-2", "PASS")
            } finally { second.cancelLocal() }
            val third = OfflineHpkeWireSession.create(SystemClock::elapsedRealtime)
            try {
                val (wire, code, _, cancel, ack) = exchange(3, third)
                assertEquals(ack, third.cancelRemote(cancel))
                assertNull(third.receive(wire))
                assertEquals(State.CANCELLED, third.confirmLocal(code))
                publish("result-3", "PASS")
            } finally { third.cancelLocal() }
            // Give the host a bounded opportunity to observe the results before cleanup.
            val done = File(dir, "host-done")
            val deadline = SystemClock.elapsedRealtime() + 10_000L
            while (!done.isFile && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(50)
            assertTrue("Host confirmation missing", done.isFile)
        } finally {
            // Only our own freshly created test directory.
            check(dir.deleteRecursively())
        }
    }
}
