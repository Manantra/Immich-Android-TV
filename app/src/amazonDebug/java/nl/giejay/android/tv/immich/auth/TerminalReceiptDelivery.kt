package nl.giejay.android.tv.immich.auth

import kotlinx.coroutines.delay
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State

/** Transport result is not the local account outcome, nor proof the phone read it. */
internal enum class ReceiptDelivery { ACCEPTED_BY_RELAY, UNKNOWN }

internal fun localLibraryAvailable(state: State): Boolean = state == State.COMMITTED

internal suspend fun deliverTerminalReceipt(
    receipt: String?,
    remaining: () -> Long,
    send: suspend (String) -> OfflineRelayHttpsClient.Reply,
    pause: suspend (Long) -> Unit = { delay(it) },
): ReceiptDelivery {
    if (receipt == null) return ReceiptDelivery.UNKNOWN
    repeat(3) { attempt ->
        if (remaining() <= 0L) return ReceiptDelivery.UNKNOWN
        val reply = send(receipt)
        if (reply.status == 202 && reply.failure == null) return ReceiptDelivery.ACCEPTED_BY_RELAY
        val retryable = reply.failure == OfflineRelayHttpsClient.Failure.NETWORK ||
            (reply.failure == OfflineRelayHttpsClient.Failure.HTTP &&
                (reply.status == 429 || reply.status in 500..599))
        if (!retryable || attempt == 2 || remaining() <= 500L) return ReceiptDelivery.UNKNOWN
        pause(500L)
    }
    return ReceiptDelivery.UNKNOWN
}
