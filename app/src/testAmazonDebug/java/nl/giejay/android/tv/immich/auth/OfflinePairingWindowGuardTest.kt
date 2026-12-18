package nl.giejay.android.tv.immich.auth

import android.app.Activity
import android.view.WindowManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[33])
class OfflinePairingWindowGuardTest {
    @Test fun acquiredFlagRemovedWithoutAffectingOtherFlags() {
        val c=Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val w=c.get().window
            val secure=WindowManager.LayoutParams.FLAG_SECURE
            w.clearFlags(secure)
            val before=w.attributes.flags
            val guard=OfflinePairingWindowGuard(w)
            assertEquals(before or secure,w.attributes.flags)
            guard.close()
            assertEquals(before,w.attributes.flags)
            w.addFlags(secure)
            guard.close()
            assertTrue(w.attributes.flags and secure!=0)
        }finally{c.destroy()}
    }
    @Test fun preexistingSecureFlagPreserved() {
        val c=Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val w=c.get().window
            w.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            val before=w.attributes.flags
            OfflinePairingWindowGuard(w).close()
            assertEquals(before,w.attributes.flags)
        }finally{c.destroy()}
    }
}
