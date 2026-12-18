package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.api.LoginVerification
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.util.encoders.Hex
import org.junit.Assert.*
import org.junit.Test
import java.util.Properties
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class OfflineHpkeTerminalReceiptTest {
    private val time = AtomicLong(0)
    private val saved = AtomicInteger(0)
    private val vectors = Properties().apply {
        checkNotNull(OfflineHpkeTerminalReceiptTest::class.java.getResourceAsStream("/phone-hpke-wire-v1.properties")).use { load(it) }
    }
    private fun v(name: String, runtime: String = "node") = checkNotNull(vectors.getProperty("$runtime.$name"))
    private fun receiver(runtime: String = "node",
        verify: (String, String) -> LoginVerification = { _, _ -> LoginVerification.ACCEPTED },
        save: (String, String) -> Boolean = { _, _ -> saved.incrementAndGet(); true }
    ): OfflineHpkeWireSession {
        val f = v("offer", runtime).split('.')
        val suite = HPKE(HPKE.mode_psk, HPKE.kem_P256_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_AES_GCM128)
        val pair = suite.deriveKeyPair(Hex.decode("d42ef874c1913d9568c9405407c805baddaffd0898a00f1e84e154fa787b2429"))
        return OfflineHpkeWireSession(f[1], Hex.decode(f[3]), pair, time::get, verify, save)
    }
    private fun pending(s: OfflineHpkeWireSession, runtime: String = "node") {
        assertNull(s.receipt())
        assertEquals(v("code", runtime), s.receive(v("envelope", runtime)))
        assertNull(s.receipt())
    }
    @Test fun commitMatchesIndependentBrowserReceipt() {
        for (runtime in listOf("node", "chrome")) {
            val s = receiver(runtime)
            pending(s, runtime)
            assertEquals(State.COMMITTED, s.confirmLocal(v("code", runtime)))
            assertEquals(v("receiptCommitted", runtime), s.receipt())
            assertEquals(v("receiptCommitted", runtime), s.receipt())
        }
        assertEquals(2, saved.get())
    }
    @Test fun rejectedVerificationCannotProduceSuccess() {
        val s = receiver(verify = { _, _ -> LoginVerification.INVALID_INPUT })
        pending(s)
        assertEquals(State.REJECTED, s.confirmLocal(v("code")))
        assertEquals(v("receiptRejected"), s.receipt())
        assertEquals(0, saved.get())
    }
    @Test fun storageFailureReceiptDistinct() {
        val s = receiver(save = { _, _ -> false })
        pending(s)
        assertEquals(State.STORAGE_FAILED, s.confirmLocal(v("code")))
        assertEquals(v("receiptStorageFailed"), s.receipt())
    }
    @Test fun storageExceptionIsNotSuccess() {
        val s = receiver(save = { _, _ -> error("fixture storage failure") })
        pending(s)
        assertEquals(State.STORAGE_FAILED, s.confirmLocal(v("code")))
        assertEquals(v("receiptStorageFailed"), s.receipt())
    }
    @Test fun wrongCodeProducesRejectionOnly() {
        val s = receiver(); pending(s)
        val wrong = if (v("code") == "000000") "111111" else "000000"
        assertEquals(State.REJECTED, s.confirmLocal(wrong))
        assertEquals(v("receiptRejected"), s.receipt())
        assertEquals(0, saved.get())
    }
    @Test fun beforeDeliveryCancelHasNoEnvelopeReceipt() {
        val s = receiver()
        assertEquals(v("ack"), s.cancelRemote(v("cancel")))
        assertNull(s.receipt())
    }
    @Test fun localCancelAfterDelivery() {
        val s = receiver(); pending(s)
        assertTrue(s.cancelLocal())
        assertEquals(v("receiptCancelled"), s.receipt())
        assertEquals(0, saved.get())
    }
    @Test fun receiptExpiresAndCannotBeRecreated() {
        val s = receiver(); pending(s)
        assertEquals(State.COMMITTED, s.confirmLocal(v("code")))
        time.set(119999); assertEquals(v("receiptCommitted"), s.receipt())
        time.set(120000); assertNull(s.receipt())
        assertEquals(State.COMMITTED, s.state())
        assertNull(s.receipt())
    }
    @Test fun remoteCancelCompletesWhileVerifierBlocked() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val s = receiver(verify = { _, _ ->
            entered.countDown(); check(release.await(10, TimeUnit.SECONDS)); LoginVerification.ACCEPTED
        })
        pending(s)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val confirm = pool.submit<State> { s.confirmLocal(v("code")) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val cancel = pool.submit<String?> { s.cancelRemote(v("cancel")) }
            assertEquals(v("ack"), cancel.get(3, TimeUnit.SECONDS))
            assertEquals(v("receiptCancelled"), s.receipt())
            release.countDown()
            assertEquals(State.CANCELLED, confirm.get(5, TimeUnit.SECONDS))
            assertEquals(0, saved.get())
        } finally { release.countDown(); pool.shutdownNow() }
    }
    @Test fun commitClaimMakesCancelTooLateWithoutBlocking() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val s = receiver(save = { _, _ ->
            entered.countDown(); check(release.await(10, TimeUnit.SECONDS)); saved.incrementAndGet(); true
        })
        pending(s)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val confirm = pool.submit<State> { s.confirmLocal(v("code")) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val cancel = pool.submit<String?> { s.cancelRemote(v("cancel")) }
            assertNull(cancel.get(3, TimeUnit.SECONDS))
            assertEquals(State.COMMITTING, s.state())
            assertNull(s.receipt())
            release.countDown()
            assertEquals(State.COMMITTED, confirm.get(5, TimeUnit.SECONDS))
            assertEquals(v("receiptCommitted"), s.receipt())
            assertEquals(1, saved.get())
        } finally { release.countDown(); pool.shutdownNow() }
    }
    @Test fun expiryDuringVerifyPreventsSave() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val s = receiver(verify = { _, _ ->
            entered.countDown(); check(release.await(10, TimeUnit.SECONDS)); LoginVerification.ACCEPTED
        })
        pending(s)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val confirm = pool.submit<State> { s.confirmLocal(v("code")) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            time.set(120000)
            assertEquals(State.EXPIRED, s.state())
            assertNull(s.receipt())
            release.countDown()
            assertEquals(State.EXPIRED, confirm.get(5, TimeUnit.SECONDS))
            assertEquals(0, saved.get())
        } finally { release.countDown(); pool.shutdownNow() }
    }
    @Test fun commitCompletesAfterDeadlineButNoLateReceipt() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val s = receiver(save = { _, _ ->
            entered.countDown(); check(release.await(10, TimeUnit.SECONDS)); saved.incrementAndGet(); true
        })
        pending(s)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val confirm = pool.submit<State> { s.confirmLocal(v("code")) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            time.set(120000)
            assertNull(s.receipt())
            assertEquals(State.COMMITTING, s.state())
            release.countDown()
            assertEquals(State.COMMITTED, confirm.get(5, TimeUnit.SECONDS))
            assertNull(s.receipt())
            assertEquals(1, saved.get())
        } finally { release.countDown(); pool.shutdownNow() }
    }
}
