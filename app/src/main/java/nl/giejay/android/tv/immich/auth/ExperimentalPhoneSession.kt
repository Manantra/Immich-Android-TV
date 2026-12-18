package nl.giejay.android.tv.immich.auth

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import nl.giejay.android.tv.immich.api.ImmichHttpsPolicy
import nl.giejay.android.tv.immich.api.LoginVerification

/**
 * Quarantined session state experiment. No route, transport, account or storage is wired.
 * Only an authenticated transport adapter may call receiveAuthenticated/cancelAuthenticated.
 * Confirmation is a local TV action. Create one object per QR session.
 */
internal class ExperimentalPhoneSession(
    private val sessionId: String,
    private val clockMillis: () -> Long,
    private val verify: (String, String) -> LoginVerification,
    private val save: (String, String) -> Boolean,
    private val lifetimeMillis: Long = 120_000L,
) : DefaultLifecycleObserver {
    internal enum class State {
        WAITING, PENDING, VERIFYING, COMMITTING, COMMITTED, CANCELLED, EXPIRED, REJECTED, STORAGE_FAILED
    }

    private class Pending(val host: String, val key: String, val code: String)
    private val lock = Any()
    private val started = clockMillis()
    private var state = State.WAITING
    private var pending: Pending? = null

    init {
        require(sessionId.isNotBlank())
        require(lifetimeMillis in 1..120_000)
    }

    private fun finish(result: State): State {
        pending = null
        state = result
        return state
    }

    private fun expire() {
        if (state in setOf(State.WAITING, State.PENDING, State.VERIFYING) &&
            clockMillis() - started >= lifetimeMillis
        ) finish(State.EXPIRED)
    }

    fun remainingLifetimeMillis(): Long = synchronized(lock) {
        (lifetimeMillis - (clockMillis() - started)).coerceIn(0L, lifetimeMillis)
    }

    fun snapshot(): State = synchronized(lock) {
        expire()
        state
    }

    fun receiveAuthenticated(id: String, host: String, key: String, code: String): Boolean =
        synchronized(lock) {
            expire()
            if (id != sessionId || state != State.WAITING ||
                host.length > 1024 || key.length > 1024 ||
                code.length != 6 || !code.all { it in '0'..'9' } ||
                ImmichHttpsPolicy.validatedServer(host)?.isHttps != true || !ImmichHttpsPolicy.validKey(key)
            ) return@synchronized false
            pending = Pending(host, key, code)
            state = State.PENDING
            true
        }

    fun cancelAuthenticated(id: String): Boolean = synchronized(lock) {
        expire()
        if (id != sessionId) return@synchronized false
        cancelLocked()
    }

    fun cancelLocal(): Boolean = synchronized(lock) {
        expire()
        cancelLocked()
    }

    private fun cancelLocked(): Boolean {
        if (state !in setOf(State.WAITING, State.PENDING, State.VERIFYING)) return false
        finish(State.CANCELLED)
        return true
    }

    /** Worker-thread only. A successful cancel before the commit claim precludes saving. */
    fun confirmLocally(code: String): State {
        val item = synchronized(lock) {
            expire()
            if (state != State.PENDING) return state
            val candidate = pending ?: return finish(State.REJECTED)
            if (candidate.code != code) return finish(State.REJECTED)
            pending = null
            state = State.VERIFYING
            candidate
        }
        val verified = try {
            verify(item.host, item.key) == LoginVerification.ACCEPTED
        } catch (_: Exception) {
            false
        }
        synchronized(lock) {
            expire()
            if (state != State.VERIFYING) return state
            if (!verified) return finish(State.REJECTED)
            // Linearization point: cancellation after this claim is TOO LATE,
            // even if the storage callback has not yet returned.
            state = State.COMMITTING
        }
        val saved = try {
            save(item.host, item.key)
        } catch (_: Exception) {
            false
        }
        return synchronized(lock) { finish(if (saved) State.COMMITTED else State.STORAGE_FAILED) }
    }

    override fun onStop(owner: LifecycleOwner) { cancelLocal() }
    override fun onDestroy(owner: LifecycleOwner) { cancelLocal() }
}
