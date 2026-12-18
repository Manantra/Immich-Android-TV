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
        assertNull(m.qrPayload)
        assertTrue(m.provisionPhoneToken(checkNotNull(m.registrationId()), "a".repeat(64)))
        val payload = checkNotNull(m.qrPayload)
        assertTrue(payload.matches(Regex("https://example\\.invalid/#pairing=IMTV2\\.[0-9a-f]{32}\\.04[0-9a-f]{128}\\.[0-9a-f]{64}&phone=[0-9a-f]{64}")))
        assertFalse(payload.contains("synthetic-only"))
    }
    @Test fun confirmationRequiresTransfer() {
        val m = model()
        assertEquals(State.WAITING, m.confirm())
        assertTrue(m.simulate())
        assertEquals(State.PENDING, m.state())
        assertEquals(State.COMMITTED, m.confirm())
        assertFalse(m.simulate())
    }
    @Test fun explicitPromptClaimAndExactTarget() {
        val m = model()
        assertNull(m.confirmationWork(null,"",""))
        assertTrue(m.simulate())
        val p = checkNotNull(m.targetPrompt())
        assertEquals("https://fixture.invalid",p.server)
        assertSame(p,m.targetPrompt())
        assertFalse(p.toString().contains(p.code))
        val other = model()
        assertTrue(other.simulate())
        assertNull(m.confirmationWork(other.targetPrompt(),p.server,p.code))
        assertEquals(State.PENDING,m.state())
        val work = checkNotNull(m.confirmationWork(p,p.server,p.code))
        assertNull(m.confirmationWork(p,p.server,p.code))
        assertNull(m.targetPrompt())
        assertEquals(State.COMMITTED,work())
        assertEquals(State.COMMITTED,work())
    }
    @Test fun wrongRenderedTargetCancels() {
        val m = model()
        assertTrue(m.simulate())
        val p = checkNotNull(m.targetPrompt())
        assertNull(m.confirmationWork(p,p.server+"/",p.code))
        assertEquals(State.CANCELLED,m.state())
    }
    @Test fun cancellationAfterClaimBeforeWorker() {
        val m = model()
        assertTrue(m.simulate())
        val p = checkNotNull(m.targetPrompt())
        val work = checkNotNull(m.confirmationWork(p,p.server,p.code))
        assertTrue(m.cancel())
        assertEquals(State.CANCELLED,work())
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
