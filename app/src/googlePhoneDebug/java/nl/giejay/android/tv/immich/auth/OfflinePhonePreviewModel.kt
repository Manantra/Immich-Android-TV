package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.api.LoginVerification
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State

/** Fixture-only UI state. Never invokes actual account verification or storage. */
internal class OfflinePhonePreviewModel(
    private val id: String,
    private val clock: () -> Long,
    val comparisonCode: String = "482719",
) {
    private val started = clock()
    private val session = ExperimentalPhoneSession(id, clock,
        verify = { _, _ -> LoginVerification.ACCEPTED },
        save = { _, _ -> true })
    val qrPayload = "https://example.invalid/#offline-preview=" + id
    fun state(): State = session.snapshot()
    fun secondsRemaining(): Long = ((120_000L - (clock() - started)).coerceIn(0L, 120_000L) + 999L) / 1000L
    fun simulate(): Boolean = session.receiveAuthenticated(id, "https://fixture.invalid", "synthetic-only", comparisonCode)
    fun confirm(): State = session.confirmLocally(comparisonCode)
    fun cancel(): Boolean = session.cancelLocal()
}
