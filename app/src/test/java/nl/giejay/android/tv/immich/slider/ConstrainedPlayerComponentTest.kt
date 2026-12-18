package nl.giejay.android.tv.immich.slider

import android.view.View
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.mediaslider.adapter.ScreenSlidePagerAdapter
import nl.giejay.mediaslider.view.ExoPlayerView
import androidx.media3.exoplayer.ExoPlayer
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.kotlin.*

class ConstrainedPlayerComponentTest {
    private class Fixture {
        val adapter = mock<ScreenSlidePagerAdapter>(defaultAnswer = CALLS_REAL_METHODS)
        val current = mock<ExoPlayerView>()
        val neighbor = mock<ExoPlayerView>()
        val idle = mock<ExoPlayerView>()
        val active = mutableSetOf<View>(current, neighbor, idle)
        val released = mutableListOf<ExoPlayer?>()
        var position = 1
        init {
            val owner = ScreenSlidePagerAdapter::class.java
            owner.getDeclaredField("activePages").apply { isAccessible = true }.set(adapter, active)
            owner.getDeclaredField("currentIndex").apply { isAccessible = true }.set(adapter, { position })
            owner.getDeclaredField("onPlayerReleased").apply { isAccessible = true }.set(adapter, { p: ExoPlayer? -> released.add(p); Unit })
            whenever(current.isReady()).thenReturn(true)
            whenever(neighbor.isReady()).thenReturn(true)
            whenever(idle.isReady()).thenReturn(false)
            whenever(current.getPlayer()).thenReturn(mock<ExoPlayer>())
            whenever(neighbor.getPlayer()).thenReturn(mock<ExoPlayer>())
        }
    }

    @Test fun selectedReadyPageRetainsItsPlayerAndReleasesNeighborOnAmazon() {
        val f = Fixture()
        assertTrue(f.adapter.activateVideo(f.current, 1))
        verify(f.current, never()).releasePlayer()
        verify(f.idle, never()).releasePlayer()
        verify(f.neighbor, times(if (BuildConfig.AMAZON_BUILD) 1 else 0)).releasePlayer()
        assertEquals(if (BuildConfig.AMAZON_BUILD) listOf(f.neighbor.getPlayer()) else emptyList(), f.released)
    }

    @Test fun unselectedPageCannotActivate() {
        val f = Fixture()
        assertFalse(f.adapter.activateVideo(f.neighbor, 2))
        verify(f.current, never()).releasePlayer()
        verify(f.neighbor, never()).releasePlayer()
        assertTrue(f.released.isEmpty())
    }

    @Test fun detachedPageCannotActivate() {
        val f = Fixture()
        assertFalse(f.adapter.activateVideo(mock<ExoPlayerView>(), 1))
        verify(f.current, never()).releasePlayer()
    }

    @Test fun photoSelectionReleasesAllReadyVideoPagesOnAmazon() {
        val f = Fixture()
        f.adapter.releaseInactivePlayers()
        val expected = if (BuildConfig.AMAZON_BUILD) 1 else 0
        verify(f.current, times(expected)).releasePlayer()
        verify(f.neighbor, times(expected)).releasePlayer()
        verify(f.idle, never()).releasePlayer()
        assertEquals(expected * 2, f.released.size)
    }
}
