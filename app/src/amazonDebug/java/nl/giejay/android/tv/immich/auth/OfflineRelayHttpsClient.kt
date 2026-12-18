package nl.giejay.android.tv.immich.auth

import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.ConnectionSpec
import okhttp3.TlsVersion
import okio.BufferedSink
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/**
 * Unwired Amazon debug transport experiment. Origin is trusted configuration,
 * never an address obtained from a QR or relay response. No account data.
 * The only custom trust hook is for an isolated test certificate.
 * All network methods are blocking and must run off the UI thread.
 */
internal class OfflineRelayHttpsClient(
    origin: String,
    private val id: String,
    testTls: Pair<SSLSocketFactory, X509TrustManager>? = null,
    timeoutMillis: Long = 5_000L,
) {
    enum class Failure { CLOSED, BUSY, INVALID_STATE, INVALID_RESPONSE, TLS, NETWORK, HTTP }
    // Not a data class: avoid automatic token/body logging.
    class Reply(val status: Int = 0, val payload: String? = null, val failure: Failure? = null)

    private val endpoint = requireNotNull(origin.toHttpUrlOrNull()).also {
        require(it.isHttps && it.username.isEmpty() && it.password.isEmpty() &&
            it.encodedPath == "/" && it.query == null && it.fragment == null &&
            origin == it.toString())
        // This authorized network fixture candidate cannot target a remote host.
        // localhost is retained solely for the negative hostname test.
        require(it.host in setOf("127.0.0.1", "localhost") && it.port in 1024..65535)
    }
    private val client = OkHttpClient.Builder().apply {
        require(timeoutMillis in 100..12_000)
        connectionSpecs(listOf(ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
            .tlsVersions(TlsVersion.TLS_1_3, TlsVersion.TLS_1_2).build()))
        proxy(Proxy.NO_PROXY)
        cookieJar(CookieJar.NO_COOKIES)
        followRedirects(false)
        followSslRedirects(false)
        retryOnConnectionFailure(false)
        callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        connectTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        readTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        writeTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        if (testTls != null) sslSocketFactory(testTls.first, testTls.second)
    }.build()
    private val lock = Any()
    private var active: Call? = null
    private var closed = false
    private var attempted = false
    private var tvToken: String? = null

    init { require(id.matches(ID)) }

    private fun failed(reason: Failure, status: Int = 0) = Reply(status, failure = reason)
    private fun validEnvelope(value: String): Boolean {
        if (value.length > 4302 || !value.startsWith("E:")) return false
        val f = value.substring(2).split('.', limit = 5)
        return f.size == 4 && f[0] == "IMTV2" && f[1] == id &&
            f[2].matches(POINT) && f[3].length in 34..4130 &&
            f[3].length % 2 == 0 && f[3].matches(HEX)
    }
    private fun validCancel(value: String, prefix: String): Boolean {
        val f = value.split('.', limit = 4)
        return f.size == 3 && f[0] == prefix && f[1] == id && f[2].matches(TOKEN)
    }
    private fun validReceipt(value: String): Boolean {
        val f = value.split('.', limit = 6)
        return f.size == 5 && f[0] == "IMTV2R" && f[1] == id &&
            f[2].matches(TOKEN) && f[3] in TERMINAL && f[4].matches(TOKEN)
    }
    fun register(): Reply = exchange("create", "IMTV2B.$id")
    fun poll(): Reply = exchange("poll", "")
    fun acknowledge(value: String): Reply {
        if (value.length != 104 || !validCancel(value, "IMTV2A")) return failed(Failure.INVALID_STATE)
        return exchange("ack", value)
    }
    fun publishReceipt(value: String): Reply {
        if (value.length > 240 || !validReceipt(value)) return failed(Failure.INVALID_STATE)
        return exchange("receipt", value)
    }
    fun closeRemote(): Reply = try { exchange("close", "") } finally { dispose() }

    /** Local cancellation is immediate and does not wait for a blocking call. */
    fun dispose() {
        val call = synchronized(lock) {
            if (closed) return
            closed = true
            tvToken = null
            active
        }
        // Mark closed before scheduling socket cleanup, including TLS close.
        client.dispatcher.executorService.execute {
            try { call?.cancel() }
            finally { client.connectionPool.evictAll() }
        }
    }

    private fun exchange(operation: String, body: String): Reply {
        val call = synchronized(lock) {
            if (closed) return failed(Failure.CLOSED)
            if (active != null) return failed(Failure.BUSY)
            if (operation == "create") {
                if (attempted) return failed(Failure.INVALID_STATE)
                attempted = true
            } else if (tvToken == null) return failed(Failure.INVALID_STATE)
            val request = Request.Builder()
                .url(endpoint.newBuilder().addPathSegment("v1").addPathSegment(operation).build())
                .header("Accept", "text/plain")
                .header("Accept-Encoding", "identity")
                .header("Cache-Control", "no-store")

            if (operation != "create") {
                request.header("X-Pairing-Session", id)
                request.header("Authorization", "Bearer " + checkNotNull(tvToken))
            }
            // Prevent automatic HTTP follow-up/replay even for Retry-After: 0.
            val bytes = body.toByteArray(Charsets.US_ASCII)
            request.post(object : RequestBody() {
                override fun contentType() = "text/plain".toMediaType()
                override fun contentLength() = bytes.size.toLong()
                override fun isOneShot() = true
                override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
            })
            client.newCall(request.build()).also { active = it }
        }
        return try {
            call.execute().use { response ->
                val expected = when (operation) {
                    "create" -> setOf(201)
                    "poll" -> setOf(200, 204)
                    "close" -> setOf(204)
                    else -> setOf(202)
                }
                if (response.code !in expected) return failed(Failure.HTTP, response.code)
                val responseBody = response.body ?: return failed(Failure.INVALID_RESPONSE)
                val encoding = response.headers("Content-Encoding")
                if (encoding.isNotEmpty() && encoding != listOf("identity")) return failed(Failure.INVALID_RESPONSE)
                if (responseBody.contentLength() > MAX_BODY) return failed(Failure.INVALID_RESPONSE)
                val source = responseBody.source()
                if (source.request(MAX_BODY + 1)) return failed(Failure.INVALID_RESPONSE)
                val bytes = source.readByteArray()
                val value = try {
                    if (bytes.any { it.toInt() !in 32..126 }) return failed(Failure.INVALID_RESPONSE)
                    String(bytes, Charsets.US_ASCII)
                } finally { bytes.fill(0) }
                if (response.code != 204) {
                    val type = responseBody.contentType()
                    if (type?.type != "text" || type.subtype != "plain") return failed(Failure.INVALID_RESPONSE)
                }
                synchronized(lock) {
                    if (closed) return failed(Failure.CLOSED)
                    when {
                        operation == "create" -> {
                            val f = value.split('.', limit = 5)
                            if (f.size != 4 || f[0] != "IMTV2T" || f[1] != id ||
                                !f[2].matches(TOKEN) || !f[3].matches(TOKEN) || f[2] == f[3])
                                return failed(Failure.INVALID_RESPONSE)
                            tvToken = f[3]
                            Reply(201, f[2]) // Never return the TV capability.
                        }
                        operation == "poll" && response.code == 200 ->
                            if (validEnvelope(value) || (value.length == 104 && validCancel(value, "IMTV2C")))
                                Reply(200, value) else failed(Failure.INVALID_RESPONSE)
                        value.isNotEmpty() -> failed(Failure.INVALID_RESPONSE)
                        else -> Reply(response.code)
                    }
                }
            }
        } catch (_: SSLException) {
            synchronized(lock) { failed(if (closed) Failure.CLOSED else Failure.TLS) }
        } catch (_: IOException) {
            synchronized(lock) { failed(if (closed) Failure.CLOSED else Failure.NETWORK) }
        } finally {
            synchronized(lock) { if (active === call) active = null }
        }
    }

    private companion object {
        const val MAX_BODY = 4302L
        val ID = Regex("[0-9a-f]{32}")
        val TOKEN = Regex("[0-9a-f]{64}")
        val POINT = Regex("04[0-9a-f]{128}")
        val HEX = Regex("[0-9a-f]+")
        val TERMINAL = setOf("COMMITTED", "REJECTED", "STORAGE_FAILED", "CANCELLED")
    }
}
