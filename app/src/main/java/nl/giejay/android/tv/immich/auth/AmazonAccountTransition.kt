package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.api.LoginVerification

internal sealed interface AccountTransitionResult {
    data object Changed : AccountTransitionResult
    data class Rejected(val reason: LoginVerification) : AccountTransitionResult
    data object StorageFailed : AccountTransitionResult
}

internal class AmazonAccountTransition(
    private val verify: (String, String) -> LoginVerification,
    private val save: (String, String) -> Boolean,
    private val clear: () -> Boolean,
    private val epoch: AmazonAccountEpoch? = null,
) {
    fun signIn(host: String, key: String): AccountTransitionResult {
        val ticket = epoch?.reserve()
        val result = verify(host, key)
        if (result != LoginVerification.ACCEPTED) return AccountTransitionResult.Rejected(result)
        val saved = if (ticket != null) checkNotNull(epoch).commit(ticket) { save(host, key) }
            else save(host, key)
        return if (saved) AccountTransitionResult.Changed else AccountTransitionResult.StorageFailed
    }

    fun signOut(): AccountTransitionResult =
        if (epoch?.invalidateAndClear(clear) ?: clear()) AccountTransitionResult.Changed else AccountTransitionResult.StorageFailed
}
