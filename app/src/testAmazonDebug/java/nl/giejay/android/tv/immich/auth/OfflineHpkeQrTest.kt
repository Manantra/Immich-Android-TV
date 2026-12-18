package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import org.junit.Assert.*
import org.junit.Test

class OfflineHpkeQrTest {
    private var time = 0L
    private fun model() = OfflinePhonePreviewModel("fixture-id", { time }).also {
        assertTrue(it.provisionPhoneToken(requireNotNull(it.registrationId()), "a".repeat(64)))
    }
    @Test fun noQrBeforeRegistrationAndWrongIdRejected() {
        val m=OfflinePhonePreviewModel("fixture-id",{time})
        assertNull(m.qrPayload)
        assertFalse(m.provisionPhoneToken("0".repeat(32),"a".repeat(64)))
        assertFalse(m.provisionPhoneToken(requireNotNull(m.registrationId()),"bad"))
        assertNull(m.qrPayload)
        assertTrue(m.provisionPhoneToken(requireNotNull(m.registrationId()),"a".repeat(64)))
        assertTrue(requireNotNull(m.qrPayload).endsWith("&phone="+"a".repeat(64)))
        assertFalse(m.provisionPhoneToken(requireNotNull(m.registrationId()),"b".repeat(64)))
        m.cancel();assertNull(m.qrPayload)
    }
    @Test fun lateRegistrationRejected() {
        val m=OfflinePhonePreviewModel("fixture-id",{time})
        val sid=requireNotNull(m.registrationId())
        time=120000
        assertFalse(m.provisionPhoneToken(sid,"a".repeat(64)))
        assertNull(m.qrPayload)
    }
    @Test fun uniqueDynamicOffers() {
        val a = model(); val b = model()
        val x = requireNotNull(a.qrPayload); val y = requireNotNull(b.qrPayload)
        assertEquals(x, a.qrPayload)
        assertNotEquals(x,y)
        val f = x.substringAfter("#pairing=").substringBefore("&phone=").split('.')
        val g = y.substringAfter("#pairing=").substringBefore("&phone=").split('.')
        assertEquals(4,f.size)
        assertNotEquals(f[1],g[1]);assertNotEquals(f[2],g[2]);assertNotEquals(f[3],g[3])
        a.cancel();b.cancel()
    }
    @Test fun offerRemovedAfterReceive() {
        val m=model()
        assertNotNull(m.qrPayload);assertTrue(m.simulate())
        assertNull(m.qrPayload);assertEquals(State.PENDING,m.state())
        m.cancel()
    }
    @Test fun offerRemovedAfterCancel() {
        val m=model();assertTrue(m.cancel());assertNull(m.qrPayload)
    }
    @Test fun offerRemovedAtDeadline() {
        val m=model();time=120000;assertNull(m.qrPayload);assertEquals(State.EXPIRED,m.state())
    }
    @Test fun decodedOfferCanConstructIndependentLocalFixture() {
        val m=model()
        val payload=requireNotNull(m.qrPayload)
        val (wire,code)=simulateWireSender(payload.substringAfter("#pairing=").substringBefore("&phone="))
        assertTrue(wire.startsWith("IMTV2."+payload.substringAfter("IMTV2.").substringBefore(".")+"."))
        assertTrue(code.matches(Regex("[0-9]{6}")))
        assertFalse(wire.contains(payload.substringBefore("&phone=").substringAfterLast(".")))
        m.cancel()
    }
}
