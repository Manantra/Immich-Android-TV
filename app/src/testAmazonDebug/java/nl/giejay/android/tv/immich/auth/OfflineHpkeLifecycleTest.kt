package nl.giejay.android.tv.immich.auth

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import org.junit.Assert.*
import org.junit.Test

class OfflineHpkeLifecycleTest {
    private var time = 0L
    private fun model() = OfflinePhonePreviewModel("fixture-id", { time })
    // Direct observer callbacks avoid requiring a main-thread dispatcher in JVM tests.
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
    }
    @Test fun stopBeforeTransferDisposes() {
        val m = model()
        assertTrue(m.retainsMaterial())
        m.onStop(owner)
        assertFalse(m.retainsMaterial())
        assertEquals(State.CANCELLED, m.state())
        assertFalse(m.simulate())
    }
    @Test fun stopPendingClearsCodeAndKeys() {
        val m = model()
        assertTrue(m.simulate())
        assertTrue(m.comparisonCode.matches(Regex("[0-9]{6}")))
        assertTrue(m.retainsMaterial())
        m.onStop(owner)
        assertEquals("", m.comparisonCode)
        assertFalse(m.retainsMaterial())
        assertEquals(State.CANCELLED, m.confirm())
    }
    @Test fun destroyAfterCommitDropsCachedReceipt() {
        val m = model()
        assertTrue(m.simulate())
        assertEquals(State.COMMITTED, m.confirm())
        assertTrue(m.retainsMaterial())
        m.onDestroy(owner)
        assertFalse(m.retainsMaterial())
        assertEquals(State.COMMITTED, m.state())
    }
    @Test fun deadlineClearsWaitingMaterial() {
        val m = model()
        time = 120000
        assertEquals(State.EXPIRED, m.state())
        assertFalse(m.retainsMaterial())
        assertFalse(m.simulate())
    }
    @Test fun deadlineClearsPendingMaterial() {
        val m = model()
        assertTrue(m.simulate())
        time = 120000
        assertEquals(State.EXPIRED, m.state())
        assertFalse(m.retainsMaterial())
        assertEquals("", m.comparisonCode)
    }
    @Test fun countdownUsesReceiverDeadline() {
        val m = model()
        time = 119999
        assertEquals(1L, m.secondsRemaining())
        time = 120000
        assertEquals(0L, m.secondsRemaining())
        assertEquals(State.EXPIRED, m.state())
        assertFalse(m.retainsMaterial())
    }
    @Test fun oldViewCannotReviveAndNewViewIndependent() {
        val a = model(); a.onDestroy(owner)
        val b = model(); assertTrue(b.simulate())
        assertFalse(a.simulate())
        assertEquals(State.COMMITTED, b.confirm())
        assertFalse(a.retainsMaterial())
        b.onDestroy(owner)
        assertFalse(b.retainsMaterial())
    }
}
