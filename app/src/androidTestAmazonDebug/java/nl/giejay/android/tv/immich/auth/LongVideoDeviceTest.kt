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
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.api.sessionMediaFactory
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class LongVideoDeviceTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private val key="SyntheticVideoKey_0123456789"
    private val prefs=context.getSharedPreferences("immich_long_video_test_only",0)
    private fun <T> main(block:()->T):T {
        val out=AtomicReference<T>();val error=AtomicReference<Throwable>()
        inst.runOnMainSync {try{out.set(block())}catch(t:Throwable){error.set(t)}}
        error.get()?.let{throw it};return out.get()
    }
    private fun waitFor(label:String,timeout:Long=25000,condition:()->Boolean) {
        val until=SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<until){if(condition())return;SystemClock.sleep(100)}
        fail(label)
    }
    @Test fun rangeAndContinuousPlayback() {
        assertTrue(BuildConfig.AMAZON_BUILD && BuildConfig.DEBUG)
        val args=InstrumentationRegistry.getArguments()
        val port=checkNotNull(args.getString("videoPort")).toInt()
        assertTrue(port in 1024..65535)
        val host="https://127.0.0.1:$port"
        val uri=android.net.Uri.parse("$host/api/fixture/video")
        val store=AmazonCredentialStore(prefs,"hostName","apiKey")
        assertTrue(prefs.edit().clear().commit());assertTrue(store.save(host,key))
        val guard=store.sessionGuard(host,key)
        val factory=sessionMediaFactory(host,key,guard)
        var player:ExoPlayer?=null
        var texture:SurfaceTexture?=null
        var surface:Surface?=null
        val firstFrame=AtomicBoolean(false)
        val failure=AtomicReference<PlaybackException>()
        try {
            // Verify a real nonzero byte range through the same app data source.
            val direct=factory.createDataSource()
            try {
                assertEquals(4096L,direct.open(DataSpec.Builder().setUri(uri).setPosition(1048576L).setLength(4096L).build()))
                val bytes=ByteArray(4096);var n=0
                while(n<bytes.size){val k=direct.read(bytes,n,bytes.size-n);assertTrue(k>0);n+=k}
                val digest=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){ "%02x".format(it.toInt() and 255) }
                assertEquals(args.getString("rangeDigest"),digest)
                assertEquals(-1,direct.read(ByteArray(1),0,1))
            }finally{direct.close()}
            android.util.Log.i("ImmichLongVideoTest","RANGE_BYTES_VERIFIED")
            main {
                texture=SurfaceTexture(0).apply{setDefaultBufferSize(1280,720)}
                surface=Surface(texture)
                player=ExoPlayer.Builder(context).setLoadControl(DefaultLoadControl.Builder()
                    .setBufferDurationsMs(5000,10000,500,1000).setPrioritizeTimeOverSizeThresholds(true).build()).build().apply {
                    volume=0f
                    setVideoSurface(surface)
                    addListener(object:Player.Listener {
                        override fun onRenderedFirstFrame(){firstFrame.set(true)}
                        override fun onPlayerError(error:PlaybackException){failure.set(error)}
                    })
                    setMediaSource(ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(uri)))
                    prepare();play()
                }
            }
            val p=checkNotNull(player)
            fun state()=main{check(failure.get()==null){"Playback error"};p.currentPosition to p.playbackState}
            waitFor("Initial render") {firstFrame.get()&&state().first>=2000}
            main {assertEquals(1280,p.videoSize.width);assertEquals(720,p.videoSize.height);assertTrue(p.duration in 719000L..721000L)}
            val start=SystemClock.elapsedRealtime();val base=state().first
            var last=base;var worstStall=0L
            var lastAdvance=start
            while(SystemClock.elapsedRealtime()-start<90000) {
                SystemClock.sleep(500)
                val now=SystemClock.elapsedRealtime();val position=state().first
                assertTrue("Unexpected backward playback",position+100>=last)
                if(position>last+100){lastAdvance=now;last=position}
                worstStall=maxOf(worstStall,now-lastAdvance)
                assertTrue("Playback stalled longer than five seconds",worstStall<5000)
            }
            val advance=state().first-base
            assertTrue("Insufficient continuous progress",advance>=85000 && advance<=96000)
            android.util.Log.i("ImmichLongVideoTest","CONTINUOUS_MS="+advance+" MAX_STALL_MS="+worstStall)
            main{p.pause()}
            val paused=state().first;SystemClock.sleep(900);assertTrue(kotlin.math.abs(state().first-paused)<250)
            for(target in longArrayOf(300000,650000,30000,710000)){
                main{p.seekTo(target);p.play()}
                waitFor("Seek/resume failed"){val (pos,st)=state();pos in (target+1000)..(target+15000)&&st==Player.STATE_READY}
                android.util.Log.i("ImmichLongVideoTest","SEEK_OK_MS="+target)
            }
            main{p.release();player=null}
            // A stream already opened before signout must not deliver further bytes.
            val obsolete=factory.createDataSource()
            try{
                obsolete.open(DataSpec.Builder().setUri(uri).setPosition(2097152L).setLength(65536L).build())
                assertTrue(obsolete.read(ByteArray(64),0,64)>0)
                assertTrue(store.clear());assertFalse(guard())
                val target=ByteArray(128){0x55.toByte()}
                try{obsolete.read(target,0,target.size);fail("Old stream delivered bytes")}catch(_:IOException){}
                assertTrue(target.all{it==0x55.toByte()})
            }finally{obsolete.close()}
            val stale=factory.createDataSource()
            try{stale.open(DataSpec(uri));fail("Old session opened stream")}catch(_:IOException){}finally{stale.close()}
            android.util.Log.i("ImmichLongVideoTest","REVOKED_OPEN_AND_READ_BLOCKED")
        }finally{
            main{player?.release();surface?.release();texture?.release()}
            prefs.edit().clear().commit()
        }
    }
}
