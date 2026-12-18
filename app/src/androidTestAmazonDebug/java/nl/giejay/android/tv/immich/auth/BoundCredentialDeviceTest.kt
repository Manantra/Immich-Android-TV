package nl.giejay.android.tv.immich.security

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.api.sessionMediaFactory
import nl.giejay.android.tv.immich.shared.prefs.API_KEY
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class BoundCredentialDeviceTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private val key="SyntheticVideoKey_0123456789"
    private val prefs=context.getSharedPreferences("immich_bound_device_test_only",0)
    private fun store()=AmazonCredentialStore(prefs,"hostName","apiKey")
    @Test fun realKeystoreRejectsMixedAndUnboundCredentials() {
        assertTrue(BuildConfig.AMAZON_BUILD && BuildConfig.DEBUG)
        assertTrue(prefs.edit().clear().commit())
        val host="https://photos.example.test:8443/immich"
        val s=store()
        try {
            assertTrue(s.save(host,key))
            val ciphertext=prefs.getString("apiKey","").orEmpty()
            assertTrue(ciphertext.startsWith("v2:"))
            assertFalse(ciphertext.contains(key))
            assertEquals(key,s.readKey())
            assertEquals(key,API_KEY.getValue(prefs))
            val guard=s.sessionGuard(host,key)
            assertTrue(guard())
            for (bad in listOf("https://other.example.test:8443/immich","https://photos.example.test/immich","https://photos.example.test:8443/other","$host/")) {
                assertTrue(prefs.edit().putString("hostName",bad).commit())
                assertEquals("",s.readKey())
                assertEquals("",API_KEY.getValue(prefs))
                assertFalse(s.sessionGuard(bad,key)())
                assertFalse(guard())
            }
            assertTrue(prefs.edit().putString("hostName",host).putString("apiKey",ciphertext.dropLast(4)+"AAAA").commit())
            assertEquals("",s.readKey())
            val v1=ApiKeyCipher.encrypt(key,false)
            assertTrue(v1.startsWith("v1:"))
            assertTrue(prefs.edit().putString("apiKey",v1).commit())
            assertEquals("",API_KEY.getValue(prefs))
            assertTrue(s.discardLegacy())
            assertEquals("",prefs.getString("hostName",null))
            assertEquals("",prefs.getString("apiKey",null))
            assertTrue(s.save(host,key))
            assertEquals(key,API_KEY.getValue(prefs))
            assertTrue(s.clear())
            assertEquals("",API_KEY.getValue(prefs))
        }finally { prefs.edit().clear().commit() }
    }

    private fun <T> main(block:()->T): T {
        val out=AtomicReference<T>()
        val error=AtomicReference<Throwable>()
        inst.runOnMainSync { try {out.set(block())}catch(t:Throwable){error.set(t)} }
        error.get()?.let { throw it }
        return out.get()
    }
    private fun waitFor(label:String,timeout:Long=20000,condition:()->Boolean) {
        val until=SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<until) {
            if(condition())return
            SystemClock.sleep(100)
        }
        fail(label)
    }
    @Test fun realHttpsVideoAndSessionRevocation() {
        assertTrue(BuildConfig.AMAZON_BUILD && BuildConfig.DEBUG)
        val port=checkNotNull(InstrumentationRegistry.getArguments().getString("videoPort")).toInt()
        assertTrue(port in 1024..65535)
        val host="https://127.0.0.1:$port"
        val url="$host/api/fixture/video"
        val s=store()
        assertTrue(prefs.edit().clear().commit())
        assertTrue(s.save(host,key))
        val guard=s.sessionGuard(host,key)
        val factory=sessionMediaFactory(host,key,guard)
        val firstFrame=AtomicBoolean(false)
        val failure=AtomicReference<PlaybackException>()
        var player:ExoPlayer?=null
        var texture:SurfaceTexture?=null
        var surface:Surface?=null
        try {
            main {
                texture=SurfaceTexture(0).apply{setDefaultBufferSize(1280,720)}
                surface=Surface(texture)
                player=ExoPlayer.Builder(context).build().apply {
                    volume=0f
                    setVideoSurface(surface)
                    addListener(object:Player.Listener {
                        override fun onRenderedFirstFrame(){firstFrame.set(true)}
                        override fun onPlayerError(error:PlaybackException){failure.set(error)}
                    })
                    setMediaSource(ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(url)))
                    prepare()
                    play()
                }
            }
            val p=checkNotNull(player)
            fun state()=main { check(failure.get()==null){"Playback error"}; p.currentPosition to p.playbackState }
            waitFor("Video did not render and advance") { firstFrame.get() && state().first>=2000 }
            main { assertEquals(1280,p.videoSize.width);assertEquals(720,p.videoSize.height);p.pause() }
            val paused=state().first
            SystemClock.sleep(700)
            assertTrue(kotlin.math.abs(state().first-paused)<250)
            main { p.seekTo(8000);p.play() }
            waitFor("Seek and resume did not advance") { state().first>=9000 && state().second==Player.STATE_READY }
            main { p.pause();p.release();player=null }
            assertTrue(s.clear())
            assertFalse(guard())
            val obsolete=factory.createDataSource()
            try { obsolete.open(DataSpec(android.net.Uri.parse(url)));fail("Obsolete session opened media") }
            catch(_:IOException){}finally{obsolete.close()}
        }finally{
            main {player?.release();surface?.release();texture?.release()}
            prefs.edit().clear().commit()
        }
    }
}
