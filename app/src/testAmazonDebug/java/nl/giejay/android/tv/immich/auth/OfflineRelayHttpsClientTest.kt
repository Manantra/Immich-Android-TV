package nl.giejay.android.tv.immich.auth

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import nl.giejay.android.tv.immich.auth.OfflineRelayHttpsClient.Failure
import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test
import java.security.KeyStore
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class OfflineRelayHttpsClientTest {
    private val id = "1".repeat(32)
    private val phone = "2".repeat(64)
    private val tv = "3".repeat(64)
    private lateinit var server: MockWebServer
    private lateinit var trust: Pair<javax.net.ssl.SSLSocketFactory, X509TrustManager>
    private val clients = mutableListOf<OfflineRelayHttpsClient>()
    @Before fun setup() {
        val ks = KeyStore.getInstance("PKCS12")
        val password = "fixture-only".toCharArray()
        checkNotNull(javaClass.getResourceAsStream("/relay-local-test-only.p12")).use { ks.load(it,password) }
        val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        km.init(ks,password)
        val ca = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null,null); setCertificateEntry("fixture",ks.getCertificate("fixture")) }
        val tm = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ca) }
        val manager = tm.trustManagers.single() as X509TrustManager
        val ssl = SSLContext.getInstance("TLS").apply { init(km.keyManagers,arrayOf(manager),null) }
        val sslClient = SSLContext.getInstance("TLS").apply { init(null,arrayOf(manager),null) }
        trust = sslClient.socketFactory to manager
        server = MockWebServer()
        server.useHttps(ssl.socketFactory,false)
        server.start(java.net.InetAddress.getByName("127.0.0.1"),0)
        password.fill(' ')
    }
    @After fun cleanup() { clients.forEach { it.dispose() }; server.shutdown() }
    private fun origin() = "https://localhost:${server.port}/"
    private fun client(timeout: Long = 3000, trusted: Boolean = true, url: String = origin()) =
        OfflineRelayHttpsClient(url,id,if(trusted)trust else null,timeout).also { clients.add(it) }
    private fun response(code:Int,body:String="") = MockResponse().setResponseCode(code).setHeader("Content-Type","text/plain; charset=us-ascii").setBody(body)
    private fun registration() = "IMTV2T.$id.$phone.$tv"
    private fun ready(c:OfflineRelayHttpsClient) {
        server.enqueue(response(201,registration()))
        val r=c.register();assertEquals(201,r.status);assertEquals(phone,r.payload);assertNull(r.failure)
    }
    private fun envelope() = "E:IMTV2.$id.04"+"a".repeat(128)+"."+"b".repeat(34)
    private fun receipt() = "IMTV2R.$id."+"a".repeat(64)+".COMMITTED."+"b".repeat(64)
    @Test fun registrationAndRoleHeaders() {
        val c=client();ready(c)
        val create=server.takeRequest(2,TimeUnit.SECONDS)!!
        assertEquals("/v1/create",create.path)
        assertEquals("IMTV2B.$id",create.body.readUtf8())
        assertNull(create.getHeader("Authorization"));assertNull(create.getHeader("Cookie"))
        assertEquals("text/plain",create.getHeader("Content-Type"))
        server.enqueue(response(200,envelope()));assertEquals(envelope(),c.poll().payload)
        val poll=server.takeRequest(2,TimeUnit.SECONDS)!!
        assertEquals("/v1/poll",poll.path);assertEquals("Bearer $tv",poll.getHeader("Authorization"))
        assertEquals(id,poll.getHeader("X-Pairing-Session"));assertEquals("identity",poll.getHeader("Accept-Encoding"))
        assertFalse(poll.path!!.contains(tv));assertFalse(poll.body.readUtf8().contains(phone))
    }
    @Test fun unknownCertificateRejected() {
        val c=client(trusted=false);assertEquals(Failure.TLS,c.register().failure)
        assertEquals(0,server.requestCount)
    }
    @Test fun hostnameMismatchRejectedEvenWithTrust() {
        val c=client(url="https://127.0.0.1:${server.port}/")
        assertEquals(Failure.TLS,c.register().failure);assertEquals(0,server.requestCount)
    }
    @Test fun nonCanonicalOrInsecureOriginRejected() {
        for(url in listOf("http://localhost/","https://u:p@localhost/","https://localhost/?x=1","https://localhost/#x","https://localhost/path","https://LOCALHOST/","https://localhost"))
            assertThrows(IllegalArgumentException::class.java){client(url=url)}
    }
    @Test fun networkFixtureCannotTargetRemoteOrigin() {
        for (url in listOf("https://example.invalid:8443/", "https://10.0.2.2:8443/",
            "https://192.0.2.1:8443/", "https://127.0.0.1/", "https://[::1]:8443/")) {
            assertThrows(IllegalArgumentException::class.java) { client(url=url) }
        }
    }
    @Test fun redirectsNeverFollowed() {
        val c=client();server.enqueue(response(302).setHeader("Location",origin()+"other"))
        assertEquals(Failure.HTTP,c.register().failure);assertEquals(1,server.requestCount)
        assertEquals(Failure.INVALID_STATE,c.register().failure)
    }
    @Test fun malformedOrSameRoleTokenRejected() {
        for(bad in listOf("IMTV2T.$id.$phone.$phone",registration()+"x",registration().replace(id,"0".repeat(32)))) {
            val c=client();server.enqueue(response(201,bad))
            assertEquals(Failure.INVALID_RESPONSE,c.register().failure)
            assertEquals(Failure.INVALID_STATE,c.poll().failure)
        }
    }
    @Test fun oversizedChunkedResponseRejected() {
        val c=client();server.enqueue(response(201).setChunkedBody("a".repeat(4303),127))
        assertEquals(Failure.INVALID_RESPONSE,c.register().failure)
    }
    @Test fun contentTypeAndEncodingRejected() {
        val c=client();server.enqueue(response(201,registration()).setHeader("Content-Type","application/json"))
        assertEquals(Failure.INVALID_RESPONSE,c.register().failure)
        val d=client();server.enqueue(response(201,registration()).setHeader("Content-Encoding","gzip"))
        assertEquals(Failure.INVALID_RESPONSE,d.register().failure)
    }
    @Test fun malformedPollAndReceiptRejected() {
        val c=client();ready(c)
        server.enqueue(response(200,envelope().replace(id,"0".repeat(32))))
        assertEquals(Failure.INVALID_RESPONSE,c.poll().failure)
        assertEquals(Failure.INVALID_STATE,c.publishReceipt(receipt()+"x").failure)
        assertEquals(Failure.INVALID_STATE,c.acknowledge("bad").failure)
        assertEquals(2,server.requestCount)
    }
    @Test fun receiptAckAndClose() {
        val c=client();ready(c)
        server.enqueue(response(202));assertEquals(202,c.publishReceipt(receipt()).status)
        server.enqueue(response(202));assertEquals(202,c.acknowledge("IMTV2A.$id."+"a".repeat(64)).status)
        server.enqueue(response(204));assertEquals(204,c.closeRemote().status)
        assertEquals(Failure.CLOSED,c.poll().failure)
    }
    @Test fun boundedTotalTimeoutAndNoRetry() {
        val c=client(timeout=350)
        server.enqueue(response(201,registration()).setBodyDelay(2,TimeUnit.SECONDS))
        val before=System.nanoTime()
        assertEquals(Failure.NETWORK,c.register().failure)
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-before)<1800)
        assertEquals(Failure.INVALID_STATE,c.register().failure)
        assertTrue(server.requestCount<=1)
    }
    @Test fun serviceUnavailableRetryAfterZeroNotReplayed() {
        val c=client()
        server.enqueue(response(503).setHeader("Retry-After","0"))
        server.enqueue(response(201,registration()))
        val r=c.register()
        assertEquals(Failure.HTTP,r.failure)
        assertEquals(503,r.status)
        assertEquals(1,server.requestCount)
        assertEquals(Failure.INVALID_STATE,c.register().failure)
    }
    @Test fun tokenBearingPollNeverFollowsRedirect() {
        val c=client();ready(c)
        server.enqueue(response(307).setHeader("Location","http://localhost:"+server.port+"/other"))
        assertEquals(Failure.HTTP,c.poll().failure)
        assertEquals(2,server.requestCount)
        val registrationRequest=server.takeRequest(2,TimeUnit.SECONDS)!!
        val poll=server.takeRequest(2,TimeUnit.SECONDS)!!
        assertNull(registrationRequest.getHeader("Authorization"))
        assertEquals("/v1/poll",poll.path)
        assertEquals("Bearer $tv",poll.getHeader("Authorization"))
    }
    @Test fun negotiatedTlsAtLeast12() {
        val c=client();ready(c)
        val request=server.takeRequest(2,TimeUnit.SECONDS)!!
        assertTrue(request.handshake!!.tlsVersion in setOf(okhttp3.TlsVersion.TLS_1_2,okhttp3.TlsVersion.TLS_1_3))
    }
    @Test fun cancelInFlightAndRejectConcurrentCall() {
        val c=client(timeout=5000);ready(c);server.takeRequest(2,TimeUnit.SECONDS)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val executor=Executors.newSingleThreadExecutor()
        try {
            val pending=executor.submit<OfflineRelayHttpsClient.Reply>{c.poll()}
            assertNotNull(server.takeRequest(3,TimeUnit.SECONDS))
            assertEquals(Failure.BUSY,c.poll().failure)
            c.dispose()
            assertEquals(Failure.CLOSED,pending.get(2,TimeUnit.SECONDS).failure)
            assertEquals(Failure.CLOSED,c.poll().failure)
        } finally {c.dispose();executor.shutdownNow()}
    }
}
