package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.util.encoders.Hex
import org.junit.Assert.*
import org.junit.Test
import java.util.Properties
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class OfflineHpkeWireSessionTest {
    private var time = 0L
    private val vectors = Properties().apply {
        checkNotNull(OfflineHpkeWireSessionTest::class.java.getResourceAsStream("/phone-hpke-wire-v1.properties")).use { load(it) }
    }
    private fun v(runtime: String, name: String) = checkNotNull(vectors.getProperty("$runtime.$name"))
    private fun receiver(runtime: String = "node"): OfflineHpkeWireSession {
        val fields = v(runtime, "offer").split('.')
        val suite = HPKE(HPKE.mode_psk, HPKE.kem_P256_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_AES_GCM128)
        val pair = suite.deriveKeyPair(Hex.decode("d42ef874c1913d9568c9405407c805baddaffd0898a00f1e84e154fa787b2429"))
        val s = OfflineHpkeWireSession(fields[1], Hex.decode(fields[3]), pair, { time })
        assertEquals(v(runtime, "offer"), s.offer())
        return s
    }
    private fun flip(s: String): String = s.dropLast(1) + if (s.last() == '0') "1" else "0"
    @Test fun independentRoleKeysMatchBrowserAndPython() {
        val fields = v("node", "offer").split('.')
        val root = Hex.decode(fields[3])
        val keys = listOf("hpke-psk", "cancel-request", "cancel-ack").map {
            deriveWireKey(root, fields[1], fields[2], it)
        }
        try {
            val encoded = keys.map { Hex.toHexString(it) }
            assertEquals(3, encoded.toSet().size)
            assertFalse(encoded.contains(fields[3]))
            assertEquals(v("node", "derived"), encoded.joinToString("."))
            assertEquals(v("chrome", "derived"), encoded.joinToString("."))
            assertFalse(keys[0].contentEquals(deriveWireKey(root, "1" + fields[1].drop(1), fields[2], "hpke-psk")))
        } finally { keys.forEach { it.fill(0) }; root.fill(0) }
    }
    @Test fun oldVersionCancellationRejected() {
        val s = receiver()
        assertNull(s.cancelRemote(v("node", "cancel").replaceFirst("IMTV2C", "IMTV1C")))
        assertEquals(State.WAITING, s.state())
        assertEquals(v("node", "ack"), s.cancelRemote(v("node", "cancel")))
    }
    @Test fun nodeToApp() {
        val s = receiver()
        assertEquals(v("node", "code"), s.receive(v("node", "envelope")))
        assertNull(s.offer())
        assertEquals(State.PENDING, s.state())
        assertEquals(State.COMMITTED, s.confirmLocal(v("node", "code")))
    }
    @Test fun chromeToApp() {
        val s = receiver("chrome")
        assertEquals(v("chrome", "code"), s.receive(v("chrome", "envelope")))
        assertEquals(State.COMMITTED, s.confirmLocal(v("chrome", "code")))
    }
    @Test fun independentEncapsulationsAndSessionReplay() {
        val s = receiver()
        assertNotEquals(v("node", "envelope"), v("chrome", "envelope"))
        assertEquals(v("node", "code"), s.receive(v("node", "envelope")))
        assertNull(s.receive(v("node", "envelope")))
        assertNull(s.receive(v("chrome", "envelope")))
        assertEquals(State.COMMITTED, s.confirmLocal(v("node", "code")))
        assertNull(s.receive(v("node", "envelope")))
    }
    @Test fun wrongSecretOrCiphertext() {
        val s = receiver()
        assertNull(s.receive(v("node", "wrongPsk")))
        assertNull(s.receive(flip(v("node", "envelope"))))
        assertEquals(v("node", "code"), s.receive(v("node", "envelope")))
    }
    @Test fun authenticatedNonFixtureAndMalformedPayloadsRejected() {
        val s = receiver()
        for (k in listOf("wrongFixture", "extraLine", "longHost")) assertNull(s.receive(v("node", k)))
        assertEquals(State.CANCELLED, s.state())
        assertNull(s.receive(v("node", "envelope")))
    }
    @Test fun boundedCanonicalEnvelope() {
        val s = receiver()
        val good = v("node", "envelope")
        assertNull(s.receive(good.replaceFirst("IMTV2", "IMTV1")))
        assertNull(s.receive(good + "." + "a".repeat(4400)))
        assertNull(s.receive(good.uppercase()))
        assertEquals(State.CANCELLED, s.state())
    }
    @Test fun cancelBeforeReceive() {
        val s = receiver()
        assertEquals(v("node", "ack"), s.cancelRemote(v("node", "cancel")))
        assertNull(s.receive(v("node", "envelope")))
        assertNull(s.cancelRemote(v("node", "cancel")))
        assertEquals(State.CANCELLED, s.state())
    }
    @Test fun cancelPendingWithChromeCapability() {
        val s = receiver("chrome")
        assertNotNull(s.receive(v("chrome", "envelope")))
        assertEquals(v("chrome", "ack"), s.cancelRemote(v("chrome", "cancel")))
        assertEquals(State.CANCELLED, s.confirmLocal(v("chrome", "code")))
    }
    @Test fun forgedCancelAndWrongIdDoNotClose() {
        val s = receiver()
        assertNotNull(s.receive(v("node", "envelope")))
        assertNull(s.cancelRemote(flip(v("node", "cancel"))))
        assertNull(s.cancelRemote(v("node", "cancel").replace("00112233445566778899aabbccddeeff", "0".repeat(32))))
        assertEquals(State.PENDING, s.state())
        assertEquals(State.COMMITTED, s.confirmLocal(v("node", "code")))
        assertNull(s.cancelRemote(v("node", "cancel")))
    }
    @Test fun expiryRejectsEnvelopeAndCancel() {
        val s = receiver(); time = 120_000L
        assertNull(s.receive(v("node", "envelope")))
        assertNull(s.cancelRemote(v("node", "cancel")))
        assertEquals(State.EXPIRED, s.state())
        assertNull(s.offer())
    }
    @Test fun prematureAndWrongConfirmation() {
        val s = receiver()
        assertEquals(State.WAITING, s.confirmLocal("000000"))
        assertNotNull(s.receive(v("node", "envelope")))
        val wrong = if (v("node", "code") == "000000") "111111" else "000000"
        assertEquals(State.REJECTED, s.confirmLocal(wrong))
        assertNull(s.cancelRemote(v("node", "cancel")))
    }
    @Test fun freshOffersUniqueAndLocalClose() {
        val a = OfflineHpkeWireSession.create { time }
        val b = OfflineHpkeWireSession.create { time }
        assertNotEquals(a.offer(), b.offer())
        assertTrue(a.cancelLocal()); assertNull(a.offer())
        assertTrue(b.cancelLocal())
    }
    @Test fun concurrentEnvelopesOnlyOneAccepted() {
        val s = receiver(); val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val futures = listOf("node", "chrome").map { runtime ->
                pool.submit<String?> { check(start.await(5, TimeUnit.SECONDS)); s.receive(v(runtime, "envelope")) }
            }
            start.countDown()
            assertEquals(1, futures.count { it.get(5, TimeUnit.SECONDS) != null })
            assertEquals(State.PENDING, s.state())
            assertTrue(s.cancelLocal())
        } finally { start.countDown(); pool.shutdownNow() }
    }
}
