package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import org.junit.Assert.*
import org.junit.Test

class OfflineHpkeFixtureTest {
    @Test fun matchingExporterAndSingleEnvelope() {
        val s = OfflineHpkeFixture("test")
        val sent = requireNotNull(s.simulateSender())
        assertEquals(65, sent.envelope.enc.size)
        assertEquals(30, sent.envelope.ciphertext.size)
        assertTrue(sent.comparisonCode.matches(Regex("[0-9]{6}")))
        assertEquals(sent.comparisonCode, s.openFixture(sent.envelope))
        assertNull(s.openFixture(sent.envelope))
        assertNull(s.simulateSender())
    }
    @Test fun tamperedCiphertextRejected() {
        val s = OfflineHpkeFixture("test")
        val sent = requireNotNull(s.simulateSender())
        val bad = sent.envelope.ciphertext.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertNull(s.openFixture(OfflineHpkeFixture.Envelope("test", sent.envelope.enc, bad)))
        assertEquals(sent.comparisonCode, s.openFixture(sent.envelope))
    }
    @Test fun wrongSessionAndKeyRejected() {
        val a = OfflineHpkeFixture("old")
        val b = OfflineHpkeFixture("new")
        val sent = requireNotNull(a.simulateSender())
        assertNull(b.openFixture(sent.envelope))
        assertNull(b.openFixture(OfflineHpkeFixture.Envelope("new", sent.envelope.enc, sent.envelope.ciphertext)))
        val own = requireNotNull(b.simulateSender())
        assertEquals(own.comparisonCode, b.openFixture(own.envelope))
        a.close()
    }
    @Test fun malformedEncapsulationAndRetryBound() {
        val s = OfflineHpkeFixture("test")
        val sent = requireNotNull(s.simulateSender())
        repeat(3) { assertNull(s.openFixture(OfflineHpkeFixture.Envelope("test", ByteArray(65), sent.envelope.ciphertext))) }
        assertNull(s.openFixture(sent.envelope))
        assertNull(s.simulateSender())
    }
    @Test fun localCloseRejectsLateEnvelope() {
        val s = OfflineHpkeFixture("test")
        val sent = requireNotNull(s.simulateSender())
        s.close(); s.close()
        assertNull(s.openFixture(sent.envelope))
        assertNull(s.simulateSender())
    }
    @Test fun modelGeneratesAndClearsCode() {
        val m = OfflinePhonePreviewModel("fixture-id", { 0L })
        assertEquals("", m.comparisonCode)
        assertTrue(m.simulate())
        assertTrue(m.comparisonCode.matches(Regex("[0-9]{6}")))
        assertEquals(State.PENDING, m.state())
        assertEquals(State.COMMITTED, m.confirm())
        assertEquals("", m.comparisonCode)
    }
    @Test fun modelExpiryClearsPendingCode() {
        var time = 0L
        val m = OfflinePhonePreviewModel("fixture-id", { time })
        assertTrue(m.simulate())
        time = 120_000L
        assertEquals(State.EXPIRED, m.state())
        assertEquals("", m.comparisonCode)
        assertFalse(m.simulate())
    }
}
