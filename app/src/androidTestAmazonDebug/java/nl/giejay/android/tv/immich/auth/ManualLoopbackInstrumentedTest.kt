package nl.giejay.android.tv.immich.api

import androidx.test.ext.junit.runners.AndroidJUnit4
import nl.giejay.android.tv.immich.BuildConfig
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ManualLoopbackInstrumentedTest {
    @Test fun syntheticManualProbe() {
        assertTrue(BuildConfig.AMAZON_BUILD && BuildConfig.DEBUG)
        val server = MockWebServer()
        val ks = KeyStore.getInstance("PKCS12", org.bouncycastle.jce.provider.BouncyCastleProvider())
        val password = "fixture-only".toCharArray()
        InstrumentationRegistry.getInstrumentation().context.assets.open("manual-fixture.p12").use { ks.load(it, password) }
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, password) }
        password.fill(' ')
        val ca = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null); setCertificateEntry("fixture", ks.getCertificate("fixture")) }
        val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ca) }
        val manager = tm.trustManagers.single() as X509TrustManager
        val tlsServer = SSLContext.getInstance("TLS").apply { init(km.keyManagers, null, null) }
        val tlsClient = SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) }
        server.useHttps(tlsServer.socketFactory, false)
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        try {
            val address = "https://localhost:${server.port}/Immich"
            val dummy = "SyntheticFixtureOnly123456"
            assertEquals(LoginVerification.TLS_ERROR, AmazonLoginVerifier().verify(address, dummy))
            val verifier = AmazonLoginVerifier { host, value ->
                ApiClientFactory.secureClient(host, value).newBuilder()
                    .sslSocketFactory(tlsClient.socketFactory, manager)
                    .dns(object : okhttp3.Dns { override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getByName("127.0.0.1")) }).build()
            }
            server.enqueue(MockResponse().setResponseCode(401))
            assertEquals(LoginVerification.UNAUTHORIZED, verifier.verify(address, dummy))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"assets":{"items":[]},"albums":{"items":[]}}"""))
            assertEquals(LoginVerification.ACCEPTED, verifier.verify(address, dummy))
            repeat(2) {
                val request = checkNotNull(server.takeRequest(2, TimeUnit.SECONDS))
                assertEquals("POST", request.method)
                assertEquals("/Immich/api/search/metadata", request.path)
                assertEquals(dummy, request.getHeader("x-api-key"))
            }
        } finally { server.shutdown() }
    }
}
