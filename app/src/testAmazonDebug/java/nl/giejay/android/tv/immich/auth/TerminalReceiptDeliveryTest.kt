package nl.giejay.android.tv.immich.auth

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import nl.giejay.android.tv.immich.auth.OfflineRelayHttpsClient.Failure
import nl.giejay.android.tv.immich.auth.OfflineRelayHttpsClient.Reply
import org.junit.Assert.*
import org.junit.Test

class TerminalReceiptDeliveryTest {
    private val receipt = "opaque-fixture"
    private var remaining = 120000L
    private var calls = 0
    private suspend fun deliver(value: String? = receipt, vararg replies: Reply): ReceiptDelivery =
        deliverTerminalReceipt(value,{remaining},send = {
            assertEquals(receipt,it)
            replies[calls++]
        },pause = { remaining -= it })

    @Test fun onlyLocalCommitOpensLibrary() {
        for (state in State.entries) assertEquals(state == State.COMMITTED,localLibraryAvailable(state))
    }
    @Test fun absentReceiptNeverClaimed() = runBlocking {
        assertEquals(ReceiptDelivery.UNKNOWN,deliver(null))
        assertEquals(0,calls)
    }
    @Test fun acceptedByRelayNotPhoneDelivery() = runBlocking {
        assertEquals(ReceiptDelivery.ACCEPTED_BY_RELAY,deliver(receipt,Reply(202)))
        assertEquals(1,calls)
    }
    @Test fun boundedRetriesReuseExactReceipt() = runBlocking {
        assertEquals(ReceiptDelivery.ACCEPTED_BY_RELAY,deliver(receipt,Reply(503,failure=Failure.HTTP),Reply(failure=Failure.NETWORK),Reply(202)))
        assertEquals(3,calls)
    }
    @Test fun sustainedOutageLeavesLocalCommitAvailable() = runBlocking {
        val fail=Reply(503,failure=Failure.HTTP)
        assertEquals(ReceiptDelivery.UNKNOWN,deliver(receipt,fail,fail,fail))
        assertEquals(3,calls)
        assertTrue(localLibraryAvailable(State.COMMITTED))
        assertFalse(localLibraryAvailable(State.STORAGE_FAILED))
    }
    @Test fun noRetryForTlsOrConflict() = runBlocking {
        for (failure in listOf(Reply(failure=Failure.TLS),Reply(409,failure=Failure.HTTP),Reply(202,failure=Failure.INVALID_RESPONSE))) {
            calls=0
            assertEquals(ReceiptDelivery.UNKNOWN,deliver(receipt,failure))
            assertEquals(1,calls)
        }
    }
    @Test fun expiryBeforeFirstAttempt() = runBlocking {
        remaining=0
        assertEquals(ReceiptDelivery.UNKNOWN,deliver())
        assertEquals(0,calls)
    }
    @Test fun noRetryAtDeadline() = runBlocking {
        remaining=500
        assertEquals(ReceiptDelivery.UNKNOWN,deliver(receipt,Reply(failure=Failure.NETWORK)))
        assertEquals(1,calls)
    }
    @Test fun expiryDuringPausePreventsRetry() = runBlocking {
        val result=deliverTerminalReceipt(receipt,{remaining},send={calls++;Reply(failure=Failure.NETWORK)},pause={remaining=0})
        assertEquals(ReceiptDelivery.UNKNOWN,result)
        assertEquals(1,calls)
    }
    @Test fun cancellationPropagates() = runBlocking {
        try {
            deliverTerminalReceipt(receipt,{remaining},send={throw CancellationException("fixture")})
            fail("Cancellation swallowed")
        } catch (_: CancellationException) { assertTrue(localLibraryAvailable(State.COMMITTED)) }
    }
}
