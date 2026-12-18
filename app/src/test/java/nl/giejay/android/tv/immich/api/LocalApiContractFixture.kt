package nl.giejay.android.tv.immich.api

import okhttp3.Dns
import okhttp3.mockwebserver.MockWebServer
import java.net.InetAddress
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** Synthetic loopback transport for API contract tests; session persistence is tested separately. */
internal class LocalApiContractFixture {
    val server = MockWebServer()
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val trust: X509TrustManager
    private val clientContext: SSLContext
    init {
        val password = "fixture-only".toCharArray()
        val keys = KeyStore.getInstance("PKCS12")
        checkNotNull(javaClass.getResourceAsStream("/relay-local-test-only.p12")).use { keys.load(it, password) }
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, password) }
        password.fill(' ')
        val ca = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null); setCertificateEntry("fixture", keys.getCertificate("fixture"))
        }
        val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ca) }
        trust = tm.trustManagers.single() as X509TrustManager
        val serverContext = SSLContext.getInstance("TLS").apply { init(km.keyManagers, arrayOf(trust), null) }
        clientContext = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        server.useHttps(serverContext.socketFactory, false)
        server.start(loopback, 0)
    }
    val baseUrl: String get() = "https://localhost:${server.port}"
    fun transport(apiKey: String): okhttp3.OkHttpClient =
        ApiClientFactory.secureClient(baseUrl, apiKey).newBuilder()
            .sslSocketFactory(clientContext.socketFactory, trust)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    require(hostname == "localhost")
                    return listOf(loopback)
                }
            })
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
    fun client(config: ApiClientConfig): ApiClient {
        require(config.hostName == baseUrl)
        return ApiClient(config, transport(config.apiKey))
    }
}
