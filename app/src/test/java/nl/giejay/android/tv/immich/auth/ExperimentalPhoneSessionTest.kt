package nl.giejay.android.tv.immich.auth

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import nl.giejay.android.tv.immich.api.LoginVerification
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class ExperimentalPhoneSessionTest {
    private val now = AtomicLong(100)
    private val saves = AtomicInteger()
    private fun session(
        verify: (String, String) -> LoginVerification = { _, _ -> LoginVerification.ACCEPTED },
        save: (String, String) -> Boolean = { _, _ -> saves.incrementAndGet(); true },
    ) = ExperimentalPhoneSession("fixture", now::get, verify, save, 1000)
    private fun receive(s: ExperimentalPhoneSession) =
        s.receiveAuthenticated("fixture", "https://fixture.invalid", "synthetic-only", "123456")
    private fun latch() = CountDownLatch(1)
    private fun await(l: CountDownLatch) = check(l.await(5, TimeUnit.SECONDS))

    @Test fun confirmExactlyOnce() {
        val s = session()
        assertTrue(receive(s))
        assertEquals(0, saves.get())
        assertEquals(State.COMMITTED, s.confirmLocally("123456"))
        assertEquals(State.COMMITTED, s.confirmLocally("123456"))
        assertFalse(s.cancelLocal())
        assertFalse(receive(s))
        assertEquals(1, saves.get())
    }

    @Test fun wrongSessionAndInvalidInputRejected() {
        val s = session()
        assertFalse(s.receiveAuthenticated("other", "https://fixture.invalid", "key", "123456"))
        assertFalse(s.receiveAuthenticated("fixture", "http://fixture.invalid", "key", "123456"))
        assertFalse(s.receiveAuthenticated("fixture", "https://fixture.invalid", " ", "123456"))
        assertFalse(s.receiveAuthenticated("fixture", "https://fixture.invalid", "key", "abcdef"))
        assertFalse(s.receiveAuthenticated("fixture", "https://fixture.invalid", "x".repeat(1025), "123456"))
        assertEquals(State.WAITING, s.snapshot())
        assertTrue(receive(s))
        assertFalse(receive(s))
        assertFalse(s.cancelAuthenticated("other"))
    }

    @Test fun wrongConfirmationIsTerminal() {
        val s = session()
        assertTrue(receive(s))
        assertEquals(State.REJECTED, s.confirmLocally("000000"))
        assertEquals(State.REJECTED, s.confirmLocally("123456"))
        assertEquals(0, saves.get())
    }

    @Test fun cancelBeforeReceive() {
        val s = session()
        assertTrue(s.cancelAuthenticated("fixture"))
        assertFalse(receive(s))
        assertEquals(State.CANCELLED, s.confirmLocally("123456"))
        assertFalse(s.cancelAuthenticated("fixture"))
    }

    @Test fun cancelPending() {
        val s = session()
        assertTrue(receive(s))
        assertTrue(s.cancelLocal())
        assertEquals(State.CANCELLED, s.confirmLocally("123456"))
        assertEquals(0, saves.get())
    }

    @Test fun expiryAtBoundary() {
        val s = session()
        assertTrue(receive(s))
        now.addAndGet(1000)
        assertEquals(State.EXPIRED, s.confirmLocally("123456"))
        assertFalse(s.cancelLocal())
        assertEquals(0, saves.get())
    }

    @Test fun verificationRejectedOrThrowsNeverSaves() {
        for (reason in LoginVerification.entries.filterNot { it == LoginVerification.ACCEPTED }) {
            val s = session(verify = { _, _ -> reason })
            assertTrue(receive(s))
            assertEquals(State.REJECTED, s.confirmLocally("123456"))
        }
        val s = session(verify = { _, _ -> error("fixture") })
        assertTrue(receive(s))
        assertEquals(State.REJECTED, s.confirmLocally("123456"))
        assertEquals(0, saves.get())
    }

    @Test fun storageFailureOrExceptionNeverReportsSuccess() {
        for (save in listOf<(String, String) -> Boolean>({ _, _ -> false }, { _, _ -> error("fixture") })) {
            val s = session(save = save)
            assertTrue(receive(s))
            assertEquals(State.STORAGE_FAILED, s.confirmLocally("123456"))
            assertFalse(s.cancelLocal())
        }
    }

    @Test fun cancelDuringVerificationPreventsCommit() {
        val entered = latch(); val release = latch()
        val s = session(verify = { _, _ -> entered.countDown(); await(release); LoginVerification.ACCEPTED })
        val pool = Executors.newSingleThreadExecutor()
        try {
            assertTrue(receive(s))
            val result = pool.submit<State> { s.confirmLocally("123456") }
            await(entered)
            assertEquals(State.VERIFYING, s.snapshot())
            assertTrue(s.cancelAuthenticated("fixture"))
            release.countDown()
            assertEquals(State.CANCELLED, result.get(5, TimeUnit.SECONDS))
            assertEquals(0, saves.get())
        } finally { release.countDown(); pool.shutdownNow() }
    }

    @Test fun expiryDuringVerificationPreventsCommit() {
        val entered = latch(); val release = latch()
        val s = session(verify = { _, _ -> entered.countDown(); await(release); LoginVerification.ACCEPTED })
        val pool = Executors.newSingleThreadExecutor()
        try {
            assertTrue(receive(s))
            val result = pool.submit<State> { s.confirmLocally("123456") }
            await(entered); now.addAndGet(1000); release.countDown()
            assertEquals(State.EXPIRED, result.get(5, TimeUnit.SECONDS))
            assertEquals(0, saves.get())
        } finally { release.countDown(); pool.shutdownNow() }
    }

    @Test fun concurrentConfirmationOnlyOneVerification() {
        val entered = latch(); val release = latch(); val verifies = AtomicInteger()
        val s = session(verify = { _, _ -> verifies.incrementAndGet(); entered.countDown(); await(release); LoginVerification.ACCEPTED })
        val pool = Executors.newSingleThreadExecutor()
        try {
            assertTrue(receive(s))
            val result = pool.submit<State> { s.confirmLocally("123456") }
            await(entered)
            assertEquals(State.VERIFYING, s.confirmLocally("123456"))
            release.countDown()
            assertEquals(State.COMMITTED, result.get(5, TimeUnit.SECONDS))
            assertEquals(1, verifies.get()); assertEquals(1, saves.get())
        } finally { release.countDown(); pool.shutdownNow() }
    }

    @Test fun cancelAfterCommitClaimNeverAcknowledgesCancellation() {
        val entered = latch(); val release = latch()
        val s = session(save = { _, _ -> entered.countDown(); await(release); saves.incrementAndGet(); true })
        val pool = Executors.newSingleThreadExecutor()
        try {
            assertTrue(receive(s))
            val result = pool.submit<State> { s.confirmLocally("123456") }
            await(entered)
            assertEquals(State.COMMITTING, s.snapshot())
            assertFalse(s.cancelAuthenticated("fixture"))
            assertEquals(State.COMMITTING, s.confirmLocally("123456"))
            release.countDown()
            assertEquals(State.COMMITTED, result.get(5, TimeUnit.SECONDS))
            assertEquals(1, saves.get())
        } finally { release.countDown(); pool.shutdownNow() }
    }

    @Test fun lifecycleStopAndDestroyCancelPendingSession() {
        for (event in listOf(Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY)) {
            val s = session()
            val owner = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry.createUnsafe(this)
            }
            owner.lifecycle.addObserver(s)
            owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            if (event == Lifecycle.Event.ON_STOP) {
                owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
            }
            assertTrue(receive(s))
            owner.lifecycle.handleLifecycleEvent(event)
            assertEquals(State.CANCELLED, s.confirmLocally("123456"))
            assertEquals(0, saves.get())
        }
    }

    @Test fun lifecycleStopDuringVerificationPreventsCommit() {
        val entered = latch(); val release = latch()
        val s = session(verify = { _, _ -> entered.countDown(); await(release); LoginVerification.ACCEPTED })
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        owner.lifecycle.addObserver(s)
        owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_START)
        val pool = Executors.newSingleThreadExecutor()
        try {
            assertTrue(receive(s))
            val result = pool.submit<State> { s.confirmLocally("123456") }
            await(entered)
            owner.lifecycle.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            release.countDown()
            assertEquals(State.CANCELLED, result.get(5, TimeUnit.SECONDS))
            assertEquals(0, saves.get())
        } finally { release.countDown(); pool.shutdownNow() }
    }
}
