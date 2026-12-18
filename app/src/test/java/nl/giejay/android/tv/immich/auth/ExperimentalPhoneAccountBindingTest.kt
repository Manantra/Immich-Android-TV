package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.api.LoginVerification
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ExperimentalPhoneAccountBindingTest {
    private val epoch = AmazonAccountEpoch()
    private val writes = mutableListOf<String>()
    private val save: (String, String) -> Boolean = { _, key -> writes += key; true }
    private val accepted: (String, String) -> LoginVerification = { _, _ -> LoginVerification.ACCEPTED }
    private fun phone(id: String = "phone", verifier: (String, String) -> LoginVerification = accepted) =
        bindExperimentalPhoneAccount(id, { 100L }, epoch, verifier, save)
    private fun receive(s: ExperimentalPhoneSession, id: String = "phone") =
        s.receiveAuthenticated(id, "https://fixture.invalid", "synthetic-phone", "123456")
    private fun manual(verifier: (String, String) -> LoginVerification = accepted) =
        AmazonAccountTransition(verifier, save, { writes += "cleared"; true }, epoch)

    @Test fun phoneUsesVerifierThenPairedSave() {
        val s = phone(verifier = { host, key ->
            assertEquals("https://fixture.invalid", host)
            assertEquals("synthetic-phone", key)
            assertTrue(writes.isEmpty())
            LoginVerification.ACCEPTED
        })
        assertTrue(receive(s))
        assertEquals(State.COMMITTED, s.confirmLocally("123456"))
        assertEquals(listOf("synthetic-phone"), writes)
    }

    @Test fun manualLoginSupersedesWaitingPhone() {
        val s = phone(verifier = { _, _ -> error("stale verifier called") })
        assertTrue(receive(s))
        assertEquals(AccountTransitionResult.Changed, manual().signIn("https://fixture.invalid", "manual"))
        assertEquals(State.REJECTED, s.confirmLocally("123456"))
        assertEquals(listOf("manual"), writes)
    }

    @Test fun newPhoneSupersedesOldPhone() {
        val a = phone(); assertTrue(receive(a))
        val b = phone("new"); assertTrue(receive(b, "new"))
        assertEquals(State.REJECTED, a.confirmLocally("123456"))
        assertEquals(State.COMMITTED, b.confirmLocally("123456"))
        assertEquals(listOf("synthetic-phone"), writes)
    }

    @Test fun logoutInvalidatesPendingPhoneEvenIfClearFails() {
        val s = phone(); assertTrue(receive(s))
        val flow = AmazonAccountTransition(accepted, save, { false }, epoch)
        assertEquals(AccountTransitionResult.StorageFailed, flow.signOut())
        assertEquals(State.REJECTED, s.confirmLocally("123456"))
        assertTrue(writes.isEmpty())
    }

    @Test fun logoutDuringPhoneVerificationPreventsLateSave() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val s = phone(verifier = { _, _ ->
            entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); LoginVerification.ACCEPTED
        })
        assertTrue(receive(s))
        val pool = Executors.newSingleThreadExecutor()
        try {
            val result = pool.submit<State> { s.confirmLocally("123456") }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertEquals(AccountTransitionResult.Changed, manual().signOut())
            release.countDown()
            assertEquals(State.STORAGE_FAILED, result.get(5, TimeUnit.SECONDS))
            assertEquals(listOf("cleared"), writes)
        } finally { release.countDown(); pool.shutdownNow() }
    }

    @Test fun manualLoginDuringPhoneVerificationPreventsLateSave() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val s = phone(verifier = { _, _ ->
            entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); LoginVerification.ACCEPTED
        })
        assertTrue(receive(s))
        val pool = Executors.newSingleThreadExecutor()
        try {
            val result = pool.submit<State> { s.confirmLocally("123456") }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertEquals(AccountTransitionResult.Changed, manual().signIn("https://fixture.invalid", "manual"))
            release.countDown()
            assertEquals(State.STORAGE_FAILED, result.get(5, TimeUnit.SECONDS))
            assertEquals(listOf("manual"), writes)
        } finally { release.countDown(); pool.shutdownNow() }
    }

    @Test fun newPhoneInvalidatesManualVerificationInFlight() {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val flow = manual { _, _ ->
            entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); LoginVerification.ACCEPTED
        }
        val pool = Executors.newSingleThreadExecutor()
        try {
            val result = pool.submit<AccountTransitionResult> { flow.signIn("https://fixture.invalid", "manual") }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val s = phone(); assertTrue(receive(s))
            release.countDown()
            assertEquals(AccountTransitionResult.StorageFailed, result.get(5, TimeUnit.SECONDS))
            assertEquals(State.COMMITTED, s.confirmLocally("123456"))
            assertEquals(listOf("synthetic-phone"), writes)
        } finally { release.countDown(); pool.shutdownNow() }
    }

    @Test fun clearAndCommitAreSerialized() {
        val ticket = epoch.reserve()
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val commit = pool.submit<Boolean> {
                epoch.commit(ticket) {
                    entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); writes += "save"; true
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val clear = pool.submit<Boolean> { epoch.invalidateAndClear { writes += "clear"; true } }
            release.countDown()
            assertTrue(commit.get(5, TimeUnit.SECONDS)); assertTrue(clear.get(5, TimeUnit.SECONDS))
            assertEquals(listOf("save", "clear"), writes)
            assertFalse(epoch.commit(ticket) { error("ticket reused") })
        } finally { release.countDown(); pool.shutdownNow() }
    }

    @Test fun newerFailedLoginStillInvalidatesOldIntent() {
        val s = phone(); assertTrue(receive(s))
        assertEquals(AccountTransitionResult.Rejected(LoginVerification.UNAUTHORIZED),
            manual { _, _ -> LoginVerification.UNAUTHORIZED }.signIn("https://fixture.invalid", "manual"))
        assertEquals(State.REJECTED, s.confirmLocally("123456"))
        assertTrue(writes.isEmpty())
    }

    @Test fun staleTicketCannotWriteAndFailedCommitIsNotReusable() {
        val first = epoch.reserve(); val second = epoch.reserve()
        assertFalse(epoch.commit(first) { error("stale ticket") })
        assertFalse(epoch.commit(second) { false })
        assertFalse(epoch.commit(second) { error("ticket reused") })
    }
}
