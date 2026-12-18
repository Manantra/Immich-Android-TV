package nl.giejay.android.tv.immich.api

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.Dns
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class AmazonManualTlsBoundaryTest {
    @Test fun actualHttpsRedirectsAndUntrustedPeerNeverReceiveForwardedKey() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val password = "fixture-only".toCharArray()
        val ks = KeyStore.getInstance("PKCS12")
        checkNotNull(javaClass.getResourceAsStream("/relay-local-test-only.p12")).use { ks.load(it,password) }
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks,password) }
        password.fill(' ')
        val ca = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null,null);setCertificateEntry("fixture",ks.getCertificate("fixture"))
        }
        val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ca) }
        val manager = tm.trustManagers.single() as X509TrustManager
        val sslServer = SSLContext.getInstance("TLS").apply { init(km.keyManagers,arrayOf(manager),null) }
        val sslClient = SSLContext.getInstance("TLS").apply { init(null,arrayOf(manager),null) }
        val origin = MockWebServer()
        val target = MockWebServer()
        origin.useHttps(sslServer.socketFactory,false)
        target.useHttps(sslServer.socketFactory,false)
        origin.start(loopback,0)
        target.start(loopback,0)
        try {
            val server = "https://localhost:" + origin.port + "/base"
            val key = "SyntheticManualBoundaryKey_123"
            fun verifier(trusted: Boolean) = AmazonLoginVerifier { address, apiKey ->
                val client = ApiClientFactory.secureClient(address,apiKey).newBuilder()
                    .dns(object : Dns { override fun lookup(hostname: String): List<InetAddress> = listOf(loopback) })
                if (trusted) client.sslSocketFactory(sslClient.socketFactory,manager)
                client.build()
            }
            fun response(code: Int) = MockResponse().setResponseCode(code)
            origin.enqueue(response(200).setHeader("Content-Type","application/json")
                .setBody("""{"assets":{"items":[]},"albums":{"items":[]}}"""))
            assertEquals(LoginVerification.ACCEPTED,verifier(true).verify(server,key))
            val first = origin.takeRequest(2,TimeUnit.SECONDS)!!
            assertEquals("/base/api/search/metadata",first.path)
            assertEquals(key,first.getHeader("x-api-key"))
            assertEquals("POST",first.method)
            assertEquals(LoginVerification.TLS_ERROR,verifier(false).verify(server,key))
            assertEquals(LoginVerification.TLS_ERROR,verifier(true).verify(server.replace("localhost","mismatch.example.test"),key))
            assertEquals(1,origin.requestCount)
            val locations = listOf(
                "https://localhost:" + target.port + "/base/api/search/metadata",
                "https://mismatch.example.test:" + target.port + "/base/api/search/metadata",
                "http://localhost:" + target.port + "/base/api/search/metadata",
                "https://localhost:" + origin.port + "/other",
                "/base/api/other"
            )
            var expected = 1
            for (code in listOf(301,302,303,307,308)) for (location in locations) {
                origin.enqueue(response(code).setHeader("Location",location))
                assertEquals(LoginVerification.INVALID_RESPONSE,verifier(true).verify(server,key))
                val req=origin.takeRequest(2,TimeUnit.SECONDS)!!
                assertEquals("/base/api/search/metadata",req.path)
                assertEquals(key,req.getHeader("x-api-key"))
                assertEquals(++expected,origin.requestCount)
                assertEquals(0,target.requestCount)
            }
        } finally {
            origin.shutdown()
            target.shutdown()
        }
    }
}
