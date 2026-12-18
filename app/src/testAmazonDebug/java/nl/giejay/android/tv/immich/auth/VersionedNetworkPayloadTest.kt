package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.api.LoginVerification
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.util.encoders.Hex
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
import java.util.Properties

class VersionedNetworkPayloadTest {
    private val key = "syntheticFixtureKey123456789"
    private val vectors = Properties().apply {
        checkNotNull(VersionedNetworkPayloadTest::class.java.getResourceAsStream("/phone-versioned-network-v1.properties")).use { load(it) }
    }
    private var verifies = 0
    private var saves = 0
    private fun v(name: String) = checkNotNull(vectors.getProperty(name))
    private fun receiver(): OfflineHpkeWireSession {
        val fields = v("offer").split('.')
        val suite = HPKE(HPKE.mode_psk, HPKE.kem_P256_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_AES_GCM128)
        val pair = suite.deriveKeyPair(Hex.decode("d42ef874c1913d9568c9405407c805baddaffd0898a00f1e84e154fa787b2429"))
        val hash = Hex.toHexString(MessageDigest.getInstance("SHA-256").digest(key.toByteArray()))
        return OfflineHpkeWireSession(fields[1], Hex.decode(fields[3]), pair, { 0L },
            { host, value -> verifies++; assertEquals("https://fixture.invalid", host); assertEquals(key,value); LoginVerification.ACCEPTED },
            { host, value -> saves++; assertEquals("https://fixture.invalid", host); assertEquals(key,value); true },
            OfflineFixturePayload(setOf(hash)))
    }
    @Test fun independentNodeVersionedEnvelopeAndExplicitConfirm() {
        val s = receiver()
        assertEquals(v("valid.code"),s.receive(v("valid.envelope")))
        assertEquals("https://fixture.invalid",s.pendingTarget())
        assertEquals(State.PENDING,s.state())
        assertEquals(0,verifies); assertEquals(0,saves)
        assertNull(s.receive(v("valid.envelope")))
        assertEquals(State.COMMITTED,s.confirmLocal(v("valid.code")))
        assertNotNull(s.receipt()); assertEquals(1,verifies); assertEquals(1,saves)
        assertNull(s.pendingTarget())
    }
    @Test fun authenticatedLegacyAndUnknownVersionsRejected() {
        for (name in listOf("legacy","unknownVersion","crlf")) {
            val s=receiver()
            assertNull(s.receive(v("$name.envelope")))
            assertEquals(State.WAITING,s.state()); assertNull(s.pendingTarget())
        }
        assertEquals(0,verifies);assertEquals(0,saves)
    }
    @Test fun authenticatedForeignTargetAndUnlistedKeyRejected() {
        for(name in listOf("foreign","unlisted","trailingSlash","extraLine")) {
            val s=receiver()
            assertNull(s.receive(v("$name.envelope")))
            assertNull(s.pendingTarget())
            assertEquals(State.WAITING,s.state())
        }
        assertEquals(0,verifies);assertEquals(0,saves)
    }
    @Test fun threeRejectedPayloadsCloseSessionWithoutFallback() {
        val s=receiver()
        for(name in listOf("legacy","unknownVersion","foreign"))assertNull(s.receive(v("$name.envelope")))
        assertEquals(State.CANCELLED,s.state())
        assertNull(s.receive(v("valid.envelope")))
        assertEquals(0,verifies);assertEquals(0,saves)
    }
    @Test fun authenticatedVersionedPayloadCanBeCancelledBeforeVerification() {
        val s=receiver()
        assertEquals(v("valid.code"),s.receive(v("valid.envelope")))
        assertTrue(s.cancelLocal())
        assertEquals(State.CANCELLED,s.confirmLocal(v("valid.code")))
        assertEquals(0,verifies);assertEquals(0,saves)
    }
    @Test fun tamperedVersionedCiphertextRejected() {
        val s=receiver();val good=v("valid.envelope")
        val bad=good.dropLast(1)+if(good.last()=='0')"1" else "0"
        assertNull(s.receive(bad));assertNull(s.pendingTarget())
        assertEquals(0,verifies);assertEquals(0,saves)
    }
}
