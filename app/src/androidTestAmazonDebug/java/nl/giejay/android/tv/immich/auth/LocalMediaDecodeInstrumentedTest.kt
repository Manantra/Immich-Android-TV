package nl.giejay.android.tv.immich.security

import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bumptech.glide.Glide
import nl.giejay.android.tv.immich.BuildConfig
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
@OptIn(UnstableApi::class)
class LocalMediaDecodeInstrumentedTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext
    private fun <T> main(block: () -> T): T {
        val result = AtomicReference<Result<T>>()
        ins.runOnMainSync { result.set(runCatching(block)) }
        return result.get().getOrThrow()
    }
    @Test fun decodeSyntheticImageAndVideo() {
        assertTrue(BuildConfig.DEBUG && BuildConfig.AMAZON_BUILD)
        val dir = checkNotNull(ctx.cacheDir).resolve("local-media-decode-qa")
        check(dir.mkdir())
        try {
            fun fixture(name: String): File = dir.resolve(name).also { f ->
                ins.context.assets.open(name).use { input -> f.outputStream().use { input.copyTo(it) } }
            }
            val image = fixture("manual-media.jpg")
            val target = Glide.with(ctx).asBitmap().load(image).submit(320,180)
            try {
                val bitmap = target.get(20, TimeUnit.SECONDS)
                assertTrue(bitmap.width > 0 && bitmap.height > 0)
                val colors = (0 until 8).flatMap { x -> (0 until 8).map { y -> bitmap.getPixel(x*bitmap.width/8,y*bitmap.height/8) } }.toSet()
                assertTrue("Image has no variation", colors.size > 1)
            } finally { main { Glide.with(ctx).clear(target) } }
            val video = fixture("manual-media.mp4")
            val texture = main { SurfaceTexture(0).apply { setDefaultBufferSize(1280,720) } }
            val surface = Surface(texture)
            val player = main { ExoPlayer.Builder(ctx).build() }
            try {
                main { player.volume=0f; player.setVideoSurface(surface); player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(video))); player.prepare(); player.play() }
                val deadline = SystemClock.elapsedRealtime()+25000
                var passed = false
                while(SystemClock.elapsedRealtime()<deadline) {
                    passed = main { assertNull(player.playerError); player.currentPosition >= 2000 && (player.videoDecoderCounters?.renderedOutputBufferCount ?: 0)>0 && player.videoSize.width>0 }
                    if(passed) break
                    SystemClock.sleep(100)
                }
                assertTrue("Video did not decode and advance",passed)
                main { assertTrue(player.playbackState in listOf(Player.STATE_READY,Player.STATE_ENDED)) }
            } finally { main { player.release(); surface.release(); texture.release() } }
        } finally { assertTrue(dir.deleteRecursively()) }
    }
}
