package nl.giejay.android.tv.immich.security

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.preference.PreferenceManager as AndroidPrefs
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.MainActivity
import nl.giejay.android.tv.immich.shared.prefs.API_KEY
import nl.giejay.android.tv.immich.shared.prefs.HOST_NAME
import nl.giejay.mediaslider.view.ExoPlayerView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class VideoGalleryDeviceTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context=inst.targetContext
    private val tag="ImmichVideoGalleryTest"
    private val id="41a00000-0000-4000-8000-000000000001"
    private fun <T> main(block:()->T):T {
        val out=AtomicReference<T>();val error=AtomicReference<Throwable>()
        inst.runOnMainSync {try{out.set(block())}catch(t:Throwable){error.set(t)}}
        error.get()?.let{throw it};return out.get()
    }
    private fun waitFor(label:String,timeout:Long=25000,condition:()->Boolean) {
        val until=SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<until){if(condition())return;SystemClock.sleep(200)}
        fail(label)
    }
    private fun findVideo(v:View):ExoPlayerView? {
        if(v is ExoPlayerView&&v.isShown&&v.getPlayer()!=null)return v
        if(v is ViewGroup)for(i in 0 until v.childCount)findVideo(v.getChildAt(i))?.let{return it}
        return null
    }
    @Test fun actualGalleryRemoteAndContinuousPlayback(){
        assertTrue(BuildConfig.AMAZON_BUILD&&BuildConfig.DEBUG)
        val args=InstrumentationRegistry.getArguments()
        val port=checkNotNull(args.getString("videoPort")).toInt()
        require(port in 1024..65535)
        val host="https://127.0.0.1:$port"
        val prefs=AndroidPrefs.getDefaultSharedPreferences(context)
        val store=AmazonCredentialStore(prefs,HOST_NAME.key(),API_KEY.key())
        assertTrue(store.save(host,"SyntheticVideoKey_0123456789"))
        val activity=inst.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        try{
            // Host owns all input and accessibility queries. This observer never
            // creates a UiAutomation connection or injects key events.
            android.util.Log.i(tag,"HOST_NAV_READY")
            fun video()=main{findVideo(activity.window.decorView)}
            waitFor("Actual fullscreen video player missing",120000){video()!=null}
            val view=checkNotNull(video())
            val player=main{checkNotNull(view.getPlayer())}
            data class State(val position:Long,val playing:Boolean,val state:Int,val frames:Int,val error:Boolean)
            fun state()=main{State(player.currentPosition,player.isPlaying,player.playbackState,player.videoDecoderCounters?.renderedOutputBufferCount?:0,player.playerError!=null)}
            waitFor("Actual video did not start"){val s=state();!s.error&&s.playing&&s.frames>0}
            main{assertEquals(1280,player.videoSize.width);assertEquals(720,player.videoSize.height);assertTrue(player.duration in 719000L..721000L);assertEquals(Player.REPEAT_MODE_OFF,player.repeatMode);assertEquals(1f,player.playbackParameters.speed,0f)}
            val start=SystemClock.elapsedRealtime();val base=state()
            assertTrue("Start was not near beginning",base.position in 0L..2000L)
            android.util.Log.i(tag,"FULLSCREEN_RENDERED")
            android.util.Log.i(tag,"START_MS="+base.position+" START_FRAMES="+base.frames)
            var last=base.position;var lastAdvance=start;var worst=0L
            var nextReport=15000L
            var end=base
            while(true){
                SystemClock.sleep(500);val now=SystemClock.elapsedRealtime();val s=state()
                assertFalse("Player error",s.error)
                assertTrue("Unexpected backward playback",s.position+100>=last)
                assertTrue("Frame counter decreased",s.frames>=end.frames)
                if(s.position>last+100){last=s.position;lastAdvance=now}
                if(s.state!=Player.STATE_ENDED){worst=maxOf(worst,now-lastAdvance);assertTrue("Stall exceeds five seconds",worst<5000)}
                end=s
                if(now-start>=nextReport){
                    android.util.Log.i(tag,"PLAYBACK_PROGRESS_MS="+s.position+" RENDERED_FRAMES="+s.frames+" MAX_STALL_MS="+worst)
                    nextReport+=15000
                }
                if(s.state==Player.STATE_ENDED)break
                assertTrue("Natural end not reached within deadline",now-start<750000)
            }
            val elapsed=SystemClock.elapsedRealtime()-start
            assertTrue("Incorrect natural end",end.position in 719000L..721000L && !end.playing)
            assertTrue("Playback advanced too little",end.position-base.position>=717000)
            assertTrue("Playback duration not real time",elapsed in 715000L..750000L)
            assertTrue("Too few rendered frames",end.frames>=16500)
            android.util.Log.i(tag,"NATURAL_END_MS="+end.position+" ELAPSED_MS="+elapsed+" RENDERED_FRAMES="+end.frames+" MAX_STALL_MS="+worst)
            SystemClock.sleep(1000)
            assertEquals(Player.STATE_ENDED,state().state)
            assertFalse(state().playing)
            android.util.Log.i(tag,"HOST_REPLAY_READY")
            waitFor("Remote replay from natural end failed",15000){val s=state();s.playing&&s.position in 1000L..15000L}
            android.util.Log.i(tag,"REMOTE_REPLAY_OK")
            android.util.Log.i(tag,"HOST_BACK_READY")
            waitFor("Viewer did not release",20000){main{view.getPlayer()==null}}
            android.util.Log.i(tag,"PLAYER_RELEASED")
            // Give host a bounded window to verify restored gallery focus before teardown.
            val done=java.io.File(context.cacheDir,"video-gallery-host-done")
            waitFor("Host focus verification missing",25000){done.isFile}
            assertEquals("ok",done.readText())
            assertTrue(done.delete())
            android.util.Log.i(tag,"GALLERY_FOCUS_AND_RELEASE_OK")
        }finally{
            main{activity.finish()}
            assertTrue(store.clear())
        }
    }
}
