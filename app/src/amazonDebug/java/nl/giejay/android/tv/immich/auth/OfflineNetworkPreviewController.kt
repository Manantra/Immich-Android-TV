package nl.giejay.android.tv.immich.auth

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import java.io.File
import android.content.Context
import nl.giejay.android.tv.immich.R
import nl.giejay.android.tv.immich.shared.prefs.PreferenceManager
import nl.giejay.android.tv.immich.security.AmazonCredentialStore
import android.os.SystemClock
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Amazon debug only. All state/UI changes on main; all blocking HTTPS off main.
 * The private fixture config contains only the loopback port and public test CA.
 * No usable default endpoint; no live account or external origin.
 */
internal class OfflineNetworkPreviewController(
    private val model: OfflinePhonePreviewModel,
    private val fixtureDir: File,
    private val context: Context,
    private val changed: () -> Unit,
) : DefaultLifecycleObserver {
    private var client: OfflineRelayHttpsClient? = null
    private var worker: Job? = null
    private var confirmJob: Job? = null
    private var stopped = false
    private var cancelAckAccepted = false
    var notice: String = "Connecting to local HTTPS fixture"
        private set
    val canOpenLibrary: Boolean get() = localLibraryAvailable(model.state())
    var closing = false
        private set

    private fun configure(): OfflineRelayHttpsClient {
        val portFile = File(fixtureDir,"port")
        val caFile = File(fixtureDir,"ca.pem")
        require(portFile.isFile && portFile.length() in 4..6 && caFile.isFile && caFile.length() in 1..8192)
        val raw = portFile.readText(Charsets.US_ASCII).trim()
        val port = raw.toIntOrNull() ?: error("Missing fixture")
        require(raw == port.toString() && port in 1024..65535)
        val ca = caFile.inputStream().use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
        ca.checkValidity()
        require(ca.basicConstraints >= 0)
        // The private CA must equal the public test anchor embedded in this
        // disposable debug candidate. No runtime replacement of trust.
        val pinned = context.resources.openRawResource(R.raw.fixture_media_ca).use {
            CertificateFactory.getInstance("X.509").generateCertificate(it)
        }
        require(java.security.MessageDigest.isEqual(ca.encoded,pinned.encoded))
        val keys = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null,null);setCertificateEntry("fixture-ca",ca)
        }
        val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {init(keys)}
        val manager = tm.trustManagers.single() as X509TrustManager
        val tls = SSLContext.getInstance("TLS").apply {init(null,arrayOf(manager),null)}
        val accountFile = File(fixtureDir,"account-port")
        require(accountFile.isFile && accountFile.length() in 4..6)
        val rawAccount = accountFile.readText(Charsets.US_ASCII).trim()
        val accountPort = rawAccount.toIntOrNull() ?: error("Missing account fixture")
        require(rawAccount == accountPort.toString() && accountPort in 1024..65535 && accountPort != port)
        val prefs = context.getSharedPreferences("immich_account_fixture_only", Context.MODE_PRIVATE)
        val store = AmazonCredentialStore(prefs,"host","key",resetSelectionKeys=setOf("selection"))
        val allowlist = File(fixtureDir,"fixture-key-digests")
        require(allowlist.isFile && allowlist.length() in 64..260)
        val lines = allowlist.readLines()
        require(lines.size in 2..4 && lines.toSet().size == lines.size)
        val payload = OfflineFixturePayload(lines.toSet())
        // Only this test-only controller, running in a fresh isolated UID,
        // writes the ordinary preference pair and shares regular account ordering.
        val binding = OfflineFixtureAccountBinding(accountPort,tls.socketFactory to manager,store,
            AmazonAccountOrdering.epoch,SystemClock::elapsedRealtime,payload,
            saveVerified = { origin, key -> PreferenceManager.saveAmazonCredentials(origin,key) })
        model.attachAccount(binding)
        val id = checkNotNull(model.registrationId())
        return OfflineRelayHttpsClient("https://127.0.0.1:$port/",id,tls.socketFactory to manager)
    }

    override fun onStart(owner: LifecycleOwner) {
        if (stopped || worker != null) return
        worker = owner.lifecycleScope.launch {
            try {
                // Configure on main only for assigning ownership; no network here.
                // Bounded private certificate/port reads, not remote inputs.
                val c = configure()
                val id = checkNotNull(model.registrationId())
                client = c
                val registration = withContext(Dispatchers.IO) { c.register() }
                if (stopped || model.state() != State.WAITING) return@launch
                check(registration.status == 201 && registration.failure == null)
                check(model.provisionPhoneToken(id,checkNotNull(registration.payload)))
                notice = "Local HTTPS registration complete"
                changed()
                while (!stopped) {
                    val state = model.state()
                    if (state !in setOf(State.WAITING,State.PENDING,State.VERIFYING,State.COMMITTING)) {
                        if (state in setOf(State.COMMITTED,State.CANCELLED,State.REJECTED,State.STORAGE_FAILED)) {
                            val receipt = model.syntheticReceipt()
                            notice = "Phone confirmation pending"
                            changed()
                            val result = deliverTerminalReceipt(receipt,model::remainingNetworkLifetimeMillis,
                                send = { value -> withContext(Dispatchers.IO) { c.publishReceipt(value) } })
                            if (stopped) return@launch
                            notice = when {
                                result == ReceiptDelivery.ACCEPTED_BY_RELAY -> "Relay accepted completion message"
                                cancelAckAccepted && receipt == null -> "Relay accepted cancellation acknowledgement"
                                else -> "Phone confirmation unknown"
                            }
                            changed()
                            // Do not delete the terminal message on navigation.
                            // The relay's fixed TTL permits a slow phone to retrieve it.
                        }
                        c.dispose()
                        return@launch
                    }
                    val response = withContext(Dispatchers.IO) { c.poll() }
                    if (stopped) return@launch
                    check(response.failure == null)
                    if (response.status == 200) {
                        val value = checkNotNull(response.payload)
                        when {
                            value.startsWith("E:") && model.state() == State.WAITING -> {
                                check(model.acceptSyntheticEnvelope(value.substring(2)))
                            }
                            value.startsWith("IMTV2C.") -> {
                                // A late cancel after local commit is not acknowledged.
                                val ack = model.acceptRemoteCancel(value)
                                if (ack != null) {
                                    val reply = withContext(Dispatchers.IO) { c.acknowledge(ack) }
                                    check(reply.status == 202 && reply.failure == null)
                                    cancelAckAccepted = true
                                } else if (model.state() in setOf(State.WAITING,State.PENDING,State.VERIFYING)) {
                                    error("Invalid cancel")
                                }
                            }
                        }
                    } else check(response.status == 204)
                    changed()
                    delay(700)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!stopped) {
                    // Cancel only before the irreversible claim. A concurrent
                    // commit is allowed to finish; its local outcome remains visible.
                    model.cancel()
                    notice = if (model.state() in setOf(State.COMMITTING,State.COMMITTED,State.REJECTED,State.STORAGE_FAILED))
                        "Phone confirmation unknown"
                    else "Local HTTPS fixture unavailable — session closed"
                    changed()
                }
                client?.dispose()
            } finally {
                client?.dispose()
            }
        }
    }

    fun confirm(owner: LifecycleOwner, prompt: OfflinePhonePreviewModel.TargetPrompt?, server: String, code: String) {
        if (stopped || confirmJob != null) return
        val work = model.confirmationWork(prompt,server,code) ?: return
        confirmJob = owner.lifecycleScope.launch {
            withContext(Dispatchers.IO) { work() }
            if (!stopped) changed()
        }
        changed()
    }

    fun requestExit(navigate: () -> Unit) {
        if (closing || model.state() == State.COMMITTING) return
        closing = true
        // Navigation never waits for a relay. Terminal receipt, if published,
        // stays remotely available until the original short session TTL.
        stop()
        navigate()
    }

    private fun stop() {
        if (stopped) return
        stopped = true
        client?.dispose()
        client = null
        worker?.cancel()
        model.cancel()
        confirmJob?.cancel()
        changed()
    }
    override fun onStop(owner: LifecycleOwner) { stop() }
    override fun onDestroy(owner: LifecycleOwner) { stop() }


}
