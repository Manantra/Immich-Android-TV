package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.api.AmazonLoginVerifier
import nl.giejay.android.tv.immich.api.ApiClientFactory
import nl.giejay.android.tv.immich.api.LoginVerification
import nl.giejay.android.tv.immich.security.AmazonCredentialStore
import okhttp3.Call
import okhttp3.ConnectionSpec
import okhttp3.EventListener
import okhttp3.TlsVersion
import java.net.Proxy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import okhttp3.OkHttpClient
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Debug-only account integration. The wire still accepts exactly the fixed
 * synthetic credentials; map that logical fixture host to a trusted loopback
 * test origin. Never touches PreferenceManager or the global account epoch.
 * Actual verifier, HTTPS policy, and caller-supplied isolated credential store.
 */
internal class OfflineFixtureAccountBinding(
    port: Int,
    private val trust: Pair<SSLSocketFactory, X509TrustManager>,
    private val store: AmazonCredentialStore,
    private val epoch: AmazonAccountEpoch,
    clock: () -> Long,
    private val payload: OfflineFixturePayload = OfflineFixturePayload(),
    private val saveVerified: ((String, String) -> Boolean)? = null,
) {
    private val origin = "https://127.0.0.1:$port"
    private val ticket = epoch.reserve()
    private val stopped = AtomicBoolean(false)
    private fun current() = !stopped.get() && epoch.isCurrent(ticket)
    private val client = AtomicReference<OkHttpClient?>()
    private fun buildClient(key: String): OkHttpClient {
        check(current() && payload.accepts(key))
        val c = ApiClientFactory.secureClient(origin, key, ::current).newBuilder()
        .sslSocketFactory(trust.first, trust.second)
        .connectionSpecs(listOf(ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
            .tlsVersions(TlsVersion.TLS_1_3,TlsVersion.TLS_1_2).build()))
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .eventListener(object : EventListener() {
            override fun callStart(call: Call) {
                if (!current()) call.cancel()
            }
        }).build()
        check(client.compareAndSet(null,c))
        if (!current()) {
            client.compareAndSet(c,null)
            c.dispatcher.cancelAll()
            c.connectionPool.evictAll()
            error("Fixture closed")
        }
        return c
    }
    private val verifier = AmazonLoginVerifier { server, key ->
        check(server.trimEnd('/') == origin && payload.accepts(key))
        buildClient(key)
    }
    val session = OfflineHpkeWireSession.createBound(clock,
        verify = { host, key ->
            if (host != HOST || !payload.accepts(key) || !current()) LoginVerification.INVALID_INPUT
            else verifier.verify(origin, key)
        },
        save = { host, key ->
            if (host != HOST || !payload.accepts(key)) false
            else epoch.commit(ticket) { saveVerified?.invoke(origin,key) ?: store.save(host,key) }
        }, payload = payload)

    init { require(port in 1024..65535) }

    /** Cancel before the commit claim; never claim an already started save was undone. */
    fun cancelLocal(): Boolean {
        val cancelled = session.cancelLocal()
        if (cancelled) cancelIo()
        return cancelled
    }

    fun cancelRemote(value: String): String? =
        session.cancelRemote(value).also { if (it != null) cancelIo() }

    private fun cancelIo() {
        if (!stopped.compareAndSet(false,true)) return
        // Cancellation/commit gate is closed synchronously. TLS socket close
        // can perform I/O, so never cancel or evict sockets on the UI thread.
        val c = client.getAndSet(null) ?: return
        c.dispatcher.executorService.execute {
            try { c.dispatcher.cancelAll() }
            finally { c.connectionPool.evictAll() }
        }
    }

    fun dispose() {
        session.dispose()
        cancelIo()
    }

    companion object {
        const val HOST = "https://fixture.invalid"
        const val KEY = "synthetic-only"
    }
}
