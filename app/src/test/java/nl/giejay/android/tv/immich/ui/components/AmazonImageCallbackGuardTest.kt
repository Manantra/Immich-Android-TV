package nl.giejay.android.tv.immich.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AmazonImageCallbackGuardTest {
    @Test fun currentAmazonAccountMayShowImage() {
        assertTrue(amazonImageCallbackAllowed(true) { true })
    }
    @Test fun obsoleteAmazonAccountMayNotShowImage() {
        assertFalse(amazonImageCallbackAllowed(true) { false })
    }
    @Test fun brokenSessionGuardFailsClosed() {
        assertFalse(amazonImageCallbackAllowed(true) { throw IllegalStateException("guard unavailable") })
    }
    @Test fun invalidatedAccountBlocksLaterCallback() {
        var current = true
        val guard = { current }
        assertTrue(amazonImageCallbackAllowed(true, guard))
        current = false
        assertFalse(amazonImageCallbackAllowed(true, guard))
    }
    @Test fun googleBehaviorPreserved() {
        assertTrue(amazonImageCallbackAllowed(false) { throw IllegalStateException("not consulted") })
    }
}
