package nl.giejay.android.tv.immich.screensaver

import org.junit.Assert.*
import org.junit.Test

class DreamSessionMonitorTest {
    @Test fun validSessionAllowsCallbacks() {
        val monitor = DreamSessionMonitor({ true }) { fail("unexpected invalidation") }
        assertTrue(monitor.allow())
        assertTrue(monitor.allow())
    }
    @Test fun obsoleteSessionInvalidatesOnce() {
        var current = true
        var exits = 0
        val monitor = DreamSessionMonitor({ current }) { exits++ }
        assertTrue(monitor.allow())
        current = false
        assertFalse(monitor.allow())
        assertFalse(monitor.allow())
        assertEquals(1, exits)
    }
    @Test fun oldSessionNeverRevives() {
        var current = false
        val monitor = DreamSessionMonitor({ current }) {}
        assertFalse(monitor.allow())
        current = true
        assertFalse(monitor.allow())
    }
    @Test fun stopSuppressesDelayedCallback() {
        val monitor = DreamSessionMonitor({ true }) { fail("unexpected invalidation") }
        monitor.stop()
        assertFalse(monitor.allow())
    }
    @Test fun brokenGuardFailsClosed() {
        var exits = 0
        val monitor = DreamSessionMonitor({ error("synthetic") }) { exits++ }
        assertFalse(monitor.allow())
        assertEquals(1, exits)
    }
}
