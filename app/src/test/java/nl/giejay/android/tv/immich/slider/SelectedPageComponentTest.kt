package nl.giejay.android.tv.immich.slider

import android.app.Application
import android.view.View
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.viewpager.widget.ViewPager
import nl.giejay.mediaslider.adapter.ScreenSlidePagerAdapter
import nl.giejay.mediaslider.config.MediaSliderConfiguration
import nl.giejay.mediaslider.model.SliderItem
import nl.giejay.mediaslider.model.SliderItemType
import nl.giejay.mediaslider.model.SliderItemViewHolder
import nl.giejay.mediaslider.plugin.SliderViewPlugin
import nl.giejay.mediaslider.view.ExoPlayerView
import nl.giejay.mediaslider.view.MediaSliderController
import nl.giejay.mediaslider.view.MediaSliderView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.kotlin.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class SelectedPageComponentTest {
    private fun item(id: String = "fixture") = SliderItemViewHolder(
        SliderItem(id, "https://example.test/api/assets/$id/video/playback", SliderItemType.VIDEO,
            1, emptyMap(), null, false)
    )

    private class Fixture(val model: SliderItemViewHolder) {
        val viewer = mock<MediaSliderView>(defaultAnswer = CALLS_REAL_METHODS)
        val pager = mock<ViewPager>()
        val adapter = mock<ScreenSlidePagerAdapter>()
        val controller = mock<MediaSliderController>()
        val page = mock<ExoPlayerView>()
        val player = mock<ExoPlayer>()
        var selected: ExoPlayer? = null
        var notifications = 0
        val owner = MediaSliderView::class.java
        fun set(name: String, value: Any?) = owner.getDeclaredField(name).apply {
            isAccessible = true
        }.set(viewer, value)
        init {
            set("mPager", pager)
            set("pagerAdapter", adapter)
            set("controller", controller)
            set("config", MediaSliderConfiguration(items = listOf(model), onAssetSelected = { notifications++ }))
            set("defaultExoFactory", mock<DataSource.Factory>())
            set("viewPlugins", mutableListOf<SliderViewPlugin>())
            val field = owner.getDeclaredField("settlement").apply { isAccessible = true }
            field.set(viewer, field.type.getDeclaredConstructor().apply { isAccessible = true }.newInstance())
            whenever(pager.currentItem).thenReturn(0)
            whenever(pager.findViewWithTag<View>("view0")).thenReturn(page)
            whenever(adapter.ownsPage(page, 0, model)).thenReturn(true)
            whenever(adapter.activateVideo(page, 0)).thenReturn(true)
            whenever(page.getPlayer()).thenReturn(player)
            whenever(player.playbackState).thenReturn(Player.STATE_IDLE)
            whenever(controller.currentPlayer).thenAnswer { selected }
            doAnswer { selected = it.getArgument<ExoPlayer?>(0); null }.whenever(controller).setCurrentPlayer(anyOrNull())
        }
        fun settle() = owner.getDeclaredMethod("settleSelectedPage").apply {
            isAccessible = true
        }.invoke(viewer)
    }

    @Test fun firstIdleVideoStartsExactlyOnceAndDuplicateSettlementDoesNotRestart() {
        val f = Fixture(item())
        f.settle()
        f.settle()
        verify(f.adapter, times(1)).activateVideo(f.page, 0)
        verify(f.player, times(1)).setMediaSource(any<MediaSource>(), eq(0L))
        verify(f.player, times(1)).prepare()
        verify(f.player, times(1)).playWhenReady = true
        verify(f.player, never()).seekTo(any<Int>(), any<Long>())
        assertEquals(1, f.notifications)
    }

    @Test fun missingPageWaitsUntilItExists() {
        val f = Fixture(item())
        whenever(f.pager.findViewWithTag<View>("view0")).thenReturn(null)
        f.settle()
        verify(f.adapter, never()).activateVideo(any(), any())
        whenever(f.pager.findViewWithTag<View>("view0")).thenReturn(f.page)
        f.settle()
        verify(f.player).prepare()
    }

    @Test fun obsoletePageAtSamePositionCannotStart() {
        val f = Fixture(item())
        whenever(f.adapter.ownsPage(f.page, 0, f.model)).thenReturn(false)
        f.settle()
        verify(f.adapter, never()).activateVideo(any(), any())
        verify(f.player, never()).prepare()
        assertEquals(0, f.notifications)
    }

    @Test fun noFactoryOrDestroyedOrScrollingCannotStart() {
        val f = Fixture(item())
        f.set("defaultExoFactory", null)
        f.settle()
        f.set("defaultExoFactory", mock<DataSource.Factory>())
        f.set("pagerScrollState", ViewPager.SCROLL_STATE_SETTLING)
        f.settle()
        f.set("pagerScrollState", ViewPager.SCROLL_STATE_IDLE)
        f.set("destroyed", true)
        f.settle()
        verify(f.adapter, never()).activateVideo(any(), any())
        verify(f.player, never()).prepare()
    }

    @Test fun selectedPhotoReleasesPlayersWithoutCastingPhotoToVideo() {
        val f = Fixture(item())
        val photo = android.widget.RelativeLayout(org.robolectric.RuntimeEnvironment.getApplication())
        whenever(f.pager.findViewWithTag<View>("view1")).thenReturn(photo)
        val method = f.owner.getDeclaredMethod("releasePlayersForSelectedPage", Int::class.javaPrimitiveType).apply { isAccessible = true }
        method.invoke(f.viewer, 1)
        verify(f.adapter).releaseInactivePlayers(null)
        method.invoke(f.viewer, 0)
        verify(f.adapter).releaseInactivePlayers(f.page)
        method.invoke(f.viewer, 2)
        verify(f.adapter, times(2)).releaseInactivePlayers(null)
    }

    @Test fun actualAdapterRejectsOldModelWithSamePosition() {
        val adapter = mock<ScreenSlidePagerAdapter>(defaultAnswer = CALLS_REAL_METHODS)
        val page = mock<View>()
        val old = item("same")
        val fresh = item("same")
        val owner = ScreenSlidePagerAdapter::class.java
        owner.getDeclaredField("activePages").apply { isAccessible = true }.set(adapter, mutableSetOf(page))
        owner.getDeclaredField("items").apply { isAccessible = true }.set(adapter, listOf(fresh))
        whenever(page.getTag(com.zeuskartik.mediaslider.R.id.slider_page_model)).thenReturn(old)
        assertFalse(adapter.ownsPage(page, 0, fresh))
        whenever(page.getTag(com.zeuskartik.mediaslider.R.id.slider_page_model)).thenReturn(fresh)
        assertTrue(adapter.ownsPage(page, 0, fresh))
    }
}
