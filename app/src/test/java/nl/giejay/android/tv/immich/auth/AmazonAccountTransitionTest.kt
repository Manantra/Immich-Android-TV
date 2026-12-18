package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.api.LoginVerification
import org.junit.Assert.*
import org.junit.Test

class AmazonAccountTransitionTest {
    @Test fun everyRejectedVerificationPreservesCredentials() {
        for (reason in LoginVerification.entries.filterNot { it == LoginVerification.ACCEPTED }) {
            var saves = 0
            val flow = AmazonAccountTransition({ _, _ -> reason }, { _, _ -> saves++; true }, { error("clear") })
            assertEquals(AccountTransitionResult.Rejected(reason), flow.signIn("https://example.test", "synthetic"))
            assertEquals(0, saves)
        }
    }

    @Test fun acceptedVerificationSavesExactlyOnceAfterVerification() {
        val calls = mutableListOf<String>()
        val flow = AmazonAccountTransition({ h, k ->
            assertEquals("https://example.test", h); assertEquals("synthetic", k)
            calls += "verify"; LoginVerification.ACCEPTED
        }, { h, k ->
            assertEquals("https://example.test", h); assertEquals("synthetic", k)
            calls += "save"; true
        }, { error("clear") })
        assertEquals(AccountTransitionResult.Changed, flow.signIn("https://example.test", "synthetic"))
        assertEquals(listOf("verify", "save"), calls)
    }

    @Test fun failedStorageCannotProduceSuccess() {
        val flow = AmazonAccountTransition({ _, _ -> LoginVerification.ACCEPTED }, { _, _ -> false }, { false })
        assertEquals(AccountTransitionResult.StorageFailed, flow.signIn("https://example.test", "synthetic"))
        assertEquals(AccountTransitionResult.StorageFailed, flow.signOut())
    }

    @Test fun signOutOnlyClears() {
        var clears = 0
        val flow = AmazonAccountTransition({ _, _ -> error("verify") }, { _, _ -> error("save") }, { clears++; true })
        assertEquals(AccountTransitionResult.Changed, flow.signOut())
        assertEquals(1, clears)
    }
}
