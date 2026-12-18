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
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AuthenticatedMediaTransportTest {
    @Test fun authenticatedMediaTransport() {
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
            val client = ApiClientFactory.secureClient(address, dummy).newBuilder()
                .sslSocketFactory(tlsClient.socketFactory, manager)
                .dns(object : okhttp3.Dns { override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getByName("127.0.0.1")) }).build()
            val verifier = AmazonLoginVerifier { _, _ -> client }
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"assets":{"items":[]},"albums":{"items":[]}}"""))
            assertEquals(LoginVerification.ACCEPTED, verifier.verify(address, dummy))
            val assets = InstrumentationRegistry.getInstrumentation().context.assets
            val image = assets.open("manual-media.jpg").use { it.readBytes() }
            val video = assets.open("manual-media.mp4").use { it.readBytes() }
            val id = "00000000-0000-4000-8000-000000000001"
            val thumbnail = checkNotNull(nl.giejay.android.tv.immich.api.util.ApiUtil.getThumbnailUrl(address,id,"preview"))
            val playback = checkNotNull(nl.giejay.android.tv.immich.api.util.ApiUtil.getFileUrl(address,id,"VIDEO"))
            server.enqueue(MockResponse().setHeader("Content-Type","image/jpeg").setBody(okio.Buffer().write(image)))
            client.newCall(okhttp3.Request.Builder().url(thumbnail).build()).execute().use { response ->
                assertEquals(200,response.code)
                val bytes=checkNotNull(response.body).bytes()
                assertArrayEquals(image,bytes)
                val bitmap=checkNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,0,bytes.size))
                assertTrue(bitmap.width>0 && bitmap.height>0)
                bitmap.recycle()
            }
            server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range","bytes 0-4095/${video.size}").setHeader("Content-Type","video/mp4").setBody(okio.Buffer().write(video.copyOfRange(0,4096))))
            client.newCall(okhttp3.Request.Builder().url(playback).header("Range","bytes=0-4095").build()).execute().use { response ->
                assertEquals(206,response.code)
                assertArrayEquals(video.copyOfRange(0,4096),checkNotNull(response.body).bytes())
            }
            server.enqueue(MockResponse().setResponseCode(403))
            client.newCall(okhttp3.Request.Builder().url(thumbnail.replace(id,"00000000-0000-4000-8000-000000000002")).build()).execute().use { assertEquals(403,it.code) }
            val requests=(1..4).map { checkNotNull(server.takeRequest(2,TimeUnit.SECONDS)) }
            assertEquals("/Immich/api/search/metadata",requests[0].path)
            assertEquals("bytes=0-4095",requests[2].getHeader("Range"))
            requests.forEach { assertEquals(dummy,it.getHeader("x-api-key")); assertFalse(it.path.orEmpty().contains(dummy)) }

            // Stream the synthetic video through the same Media3 OkHttp adapter used by the app.
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    if (request.getHeader("x-api-key") != dummy || request.path != "/Immich/api/assets/$id/video/playback") return MockResponse().setResponseCode(403)
                    val range = request.getHeader("Range")
                    val start = range?.let { Regex("bytes=([0-9]+)-[0-9]*").matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 0
                    if (start !in video.indices) return MockResponse().setResponseCode(416)
                    val response = MockResponse().setHeader("Content-Type","video/mp4").setHeader("Accept-Ranges","bytes").setBody(okio.Buffer().write(video.copyOfRange(start,video.size)))
                    if (range != null) response.setResponseCode(206).setHeader("Content-Range","bytes $start-${video.lastIndex}/${video.size}")
                    return response
                }
            }
            val ins = InstrumentationRegistry.getInstrumentation()
            val ctx = ins.targetContext
            val player = java.util.concurrent.atomic.AtomicReference<androidx.media3.exoplayer.ExoPlayer>()
            val texture = java.util.concurrent.atomic.AtomicReference<android.graphics.SurfaceTexture>()
            val surface = java.util.concurrent.atomic.AtomicReference<android.view.Surface>()
            try {
                ins.runOnMainSync {
                    texture.set(android.graphics.SurfaceTexture(0))
                    surface.set(android.view.Surface(texture.get()))
                    val factory = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(client)
                    player.set(androidx.media3.exoplayer.ExoPlayer.Builder(ctx).setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(factory)).build())
                    player.get().apply { volume=0f; setVideoSurface(surface.get()); setMediaItem(androidx.media3.common.MediaItem.fromUri(playback)); prepare(); play() }
                }
                val deadline=android.os.SystemClock.elapsedRealtime()+25000
                var passed=false
                while(android.os.SystemClock.elapsedRealtime()<deadline) {
                    ins.runOnMainSync { val p=player.get(); passed=p.playerError==null && p.currentPosition>=2000 && (p.videoDecoderCounters?.renderedOutputBufferCount ?: 0)>0 }
                    if(passed) break
                    android.os.SystemClock.sleep(100)
                }
                assertTrue("HTTPS video did not render and advance",passed)
                val streamRequest=checkNotNull(server.takeRequest(2,TimeUnit.SECONDS))
                assertEquals(dummy,streamRequest.getHeader("x-api-key"))
            } finally { ins.runOnMainSync { player.get()?.release(); surface.get()?.release(); texture.get()?.release() } }

        } finally { server.shutdown() }
    }
}
