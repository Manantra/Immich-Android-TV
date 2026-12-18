package nl.giejay.android.tv.immich.slider

import android.view.View
import android.view.ViewGroup
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import nl.giejay.mediaslider.adapter.ScreenSlidePagerAdapter
import nl.giejay.mediaslider.view.ExoPlayerView
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.kotlin.*

class PlayerTeardownComponentTest {
    private fun field(owner: Class<*>, name: String) =
        owner.getDeclaredField(name).apply { isAccessible = true }

    private class VideoFixture {
        val surface = mock<PlayerView>()
        val player = mock<ExoPlayer>()
        val listener = mock<Player.Listener>()
        val video = mock<ExoPlayerView>(defaultAnswer = CALLS_REAL_METHODS)
        init {
            val owner = ExoPlayerView::class.java
            owner.getDeclaredField("playerView").apply { isAccessible = true }.set(video, surface)
            owner.getDeclaredField("player").apply { isAccessible = true }.set(video, player)
            owner.getDeclaredField("playerListener").apply { isAccessible = true }.set(video, listener)
            doNothing().whenever(video).clearPoster()
        }
    }

    @Test fun playerReleaseDetachesSurfaceAndListenerAndIsIdempotent() {
        val f = VideoFixture()
        f.video.releasePlayer()
        f.video.releasePlayer()
        inOrder(f.player, f.surface) {
            verify(f.player).removeListener(f.listener)
            verify(f.surface).player = null
            verify(f.player).release()
        }
        verify(f.player, times(1)).release()
        assertNull(f.video.getPlayer())
        assertFalse(f.video.isReady())
    }

    @Test fun listenerAndPosterCleanupFailuresCannotPreventRelease() {
        val f = VideoFixture()
        doThrow(IllegalStateException("synthetic")).whenever(f.player).removeListener(f.listener)
        doThrow(IllegalStateException("synthetic")).whenever(f.video).clearPoster()
        f.video.releasePlayer()
        verify(f.surface).player = null
        verify(f.player).release()
        assertNull(f.video.getPlayer())
    }

    @Test fun pagerReleasesAllTrackedPlayersDespiteOneFailureAndDoesNotRepeat() {
        val adapter = mock<ScreenSlidePagerAdapter>(defaultAnswer = CALLS_REAL_METHODS)
        val one = mock<ExoPlayerView>()
        val two = mock<ExoPlayerView>()
        val active = mutableSetOf<View>(one, two)
        val owner = ScreenSlidePagerAdapter::class.java
        field(owner, "activePages").set(adapter, active)
        field(owner, "progressBars").set(adapter, hashMapOf<Int, android.widget.ProgressBar>())
        field(owner, "failedPositions").set(adapter, mutableSetOf<String>())
        field(owner, "onPlayerReleased").set(adapter, { _: ExoPlayer? -> Unit })
        doThrow(IllegalStateException("synthetic")).whenever(one).releasePlayer()
        adapter.releaseAllPages()
        adapter.releaseAllPages()
        val container = mock<ViewGroup>()
        adapter.destroyItem(container, 0, one)
        adapter.destroyItem(container, 1, two)
        verify(one, times(1)).releasePlayer()
        verify(two, times(1)).releasePlayer()
        verify(container).removeView(one)
        verify(container).removeView(two)
        assertTrue(active.isEmpty())
    }
}
