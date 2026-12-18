package nl.giejay.android.tv.immich.auth

import android.os.SystemClock
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.api.AmazonLoginVerifier
import nl.giejay.android.tv.immich.api.LoginVerification
import nl.giejay.android.tv.immich.shared.prefs.PreferenceManager

/** Offline, unwired adapter: shares the real verifier and paired storage callbacks. */
internal fun bindExperimentalPhoneAccount(
    id: String,
    clockMillis: () -> Long,
    epoch: AmazonAccountEpoch,
    verify: (String, String) -> LoginVerification,
    save: (String, String) -> Boolean,
): ExperimentalPhoneSession {
    val ticket = epoch.reserve()
    return ExperimentalPhoneSession(
        sessionId = id,
        clockMillis = clockMillis,
        verify = { host, key ->
            if (epoch.isCurrent(ticket)) verify(host, key) else LoginVerification.INVALID_INPUT
        },
        save = { host, key -> epoch.commit(ticket) { save(host, key) } },
    )
}

// No UI or network entry point calls this factory in this quarantined candidate.
internal fun experimentalAmazonPhoneSession(id: String): ExperimentalPhoneSession {
    check(BuildConfig.AMAZON_BUILD)
    return bindExperimentalPhoneAccount(
        id, SystemClock::elapsedRealtime, AmazonAccountOrdering.epoch,
        AmazonLoginVerifier()::verify, PreferenceManager::saveAmazonCredentials,
    )
}
