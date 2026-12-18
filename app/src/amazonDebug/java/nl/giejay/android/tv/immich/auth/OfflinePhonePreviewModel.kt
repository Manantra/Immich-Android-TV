package nl.giejay.android.tv.immich.auth

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State

/** Fixture-only screen. Real wire cryptography; no external transport or account save. */
internal class OfflinePhonePreviewModel(private val id: String, private val clock: () -> Long) : DefaultLifecycleObserver {
    private var session = OfflineHpkeWireSession.create(clock)
    private var account: OfflineFixtureAccountBinding? = null

    internal fun attachAccount(binding: OfflineFixtureAccountBinding) {
        check(!disposed && account == null && state() == State.WAITING && phoneToken == null)
        session.dispose()
        account = binding
        session = binding.session
    }

    internal class TargetPrompt(val server: String, val code: String) {
        override fun toString() = "TargetPrompt[redacted]"
    }
    private var pendingPrompt: TargetPrompt? = null
    private var claimed = false

    internal fun targetPrompt(): TargetPrompt? {
        if (state() != State.PENDING || claimed) return null
        val host = session.pendingTarget() ?: return null
        if (comparisonCode.length != 6) return null
        return pendingPrompt ?: TargetPrompt(host, comparisonCode).also { pendingPrompt = it }
    }

    // Main-thread claim bound to the exact rendered prompt; worker runs once.
    internal fun confirmationWork(rendered: TargetPrompt?, displayedServer: String, displayedCode: String): (() -> State)? {
        val current = targetPrompt() ?: return null
        if (rendered !== current) return null
        if (current.server != displayedServer || current.code != displayedCode) {
            cancel()
            return null
        }
        claimed = true
        pendingPrompt = null
        val target = session
        val code = current.code
        val once = java.util.concurrent.atomic.AtomicBoolean(false)
        return {
            if (once.compareAndSet(false,true)) target.confirmLocal(code)
            else target.state()
        }
    }
    private var expiryJob: Job? = null
    private var disposed = false
    var comparisonCode: String = ""
        private set
    // Debug-only, non-routable origin; never send the offer to any server.
    // Avoid caching a secret-bearing string in the view model.
    private var phoneToken: String? = null

    internal fun registrationId(): String? = session.offer()?.split('.')?.get(1)

    internal fun provisionPhoneToken(sid: String, token: String): Boolean {
        if (registrationId() != sid || phoneToken != null ||
            !token.matches(Regex("[0-9a-f]{64}"))) return false
        phoneToken = token
        return true
    }

    val qrPayload: String?
        get() {
            val offer = session.offer() ?: return null
            val token = phoneToken ?: return null
            return "https://example.invalid/#pairing=$offer&phone=$token"
        }

    private fun remainingMillis() = session.remainingLifetimeMillis()
    fun secondsRemaining(): Long = (remainingMillis() + 999L) / 1000L

    fun state(): State = session.state().also {
        if (it != State.PENDING) {
            comparisonCode = ""
            pendingPrompt = null
        }
        if (it != State.WAITING) phoneToken = null
    }

    fun simulate(): Boolean {
        if (state() != State.WAITING) return false
        return try {
            val offer = session.offer() ?: return false
            val (wire, code) = simulateWireSender(offer)
            val actual = session.receive(wire)
            if (actual != code) { cancel(); return false }
            comparisonCode = actual
            phoneToken = null
            true
        } catch (_: Exception) { cancel(); false }
    }

    // Internal synthetic transport seam, called only by separate instrumentation.
    // The receiver checks the exact fixture and derives its own comparison code.
    internal fun acceptSyntheticEnvelope(wire: String): Boolean {
        if (state() != State.WAITING) return false
        val code = session.receive(wire) ?: return false
        comparisonCode = code
        phoneToken = null
        return true
    }

    internal fun syntheticReceipt(): String? = session.receipt()

    internal fun acceptRemoteCancel(wire: String): String? =
        (account?.let { it.cancelRemote(wire) } ?: if (account == null) session.cancelRemote(wire) else null).also { state() }

    internal fun remainingNetworkLifetimeMillis(): Long = remainingMillis()


    fun confirm(): State {
        val current = state()
        if (current != State.PENDING) return current
        val prompt = targetPrompt() ?: return current
        return confirmationWork(prompt,prompt.server,prompt.code)?.invoke()?.also { state() } ?: state()
    }

    fun cancel(): Boolean = session.cancelLocal().also {
        comparisonCode = ""
        pendingPrompt = null
        phoneToken = null
        disposed = true
        account?.dispose() ?: session.dispose()
        expiryJob?.cancel()
        expiryJob = null
    }

    override fun onStart(owner: LifecycleOwner) {
        if (disposed) return
        expiryJob?.cancel()
        expiryJob = owner.lifecycleScope.launch {
            while (remainingMillis() > 0) delay(remainingMillis().coerceAtLeast(1L))
            // Trigger expiry even if no rendering or input occurs.
            state()
            account?.dispose()
        }
    }

    override fun onStop(owner: LifecycleOwner) { cancel() }
    override fun onDestroy(owner: LifecycleOwner) { cancel() }

    internal fun retainsMaterial() = session.retainsMaterial()
}
