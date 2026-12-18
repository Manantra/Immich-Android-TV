package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import org.junit.Assert.*
import org.junit.Test

class OfflinePhonePreviewModelTest {
    private var time = 0L
    private fun model() = OfflinePhonePreviewModel("fixture-id", { time })
    @Test fun initialStateAndNonRoutableQr() {
        val m = model()
        assertEquals(State.WAITING, m.state())
        assertEquals(120L, m.secondsRemaining())
        assertEquals("https://example.invalid/#offline-preview=fixture-id", m.qrPayload)
        assertFalse(m.qrPayload.contains("synthetic-only"))
    }
    @Test fun confirmationRequiresTransfer() {
        val m = model()
        assertEquals(State.WAITING, m.confirm())
        assertTrue(m.simulate())
        assertEquals(State.PENDING, m.state())
        assertEquals(State.COMMITTED, m.confirm())
        assertFalse(m.simulate())
    }
    @Test fun cancellationBeforeTransfer() {
        val m = model()
        assertTrue(m.cancel())
        assertFalse(m.simulate())
        assertEquals(State.CANCELLED, m.confirm())
    }
    @Test fun cancellationAfterTransfer() {
        val m = model()
        assertTrue(m.simulate()); assertTrue(m.cancel())
        assertEquals(State.CANCELLED, m.confirm())
    }
    @Test fun countdownAndExpiry() {
        val m = model()
        time = 119_001L
        assertEquals(1L, m.secondsRemaining())
        assertTrue(m.simulate())
        time = 120_000L
        assertEquals(0L, m.secondsRemaining())
        assertEquals(State.EXPIRED, m.confirm())
    }
}
