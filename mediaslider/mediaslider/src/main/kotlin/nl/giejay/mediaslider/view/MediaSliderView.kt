package nl.giejay.mediaslider.view

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.children
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.DataSource
import nl.giejay.mediaslider.plugin.ALLOW_EXTERNAL_PLAYER
import nl.giejay.mediaslider.plugin.CONSTRAINED_TV_PLAYBACK
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.viewpager.widget.ViewPager
import com.google.common.collect.Iterables
import com.google.common.collect.Lists
import com.zeuskartik.mediaslider.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.giejay.mediaslider.adapter.ScreenSlidePagerAdapter
import nl.giejay.mediaslider.config.MediaSliderConfiguration
import nl.giejay.mediaslider.model.SliderItemType
import nl.giejay.mediaslider.model.SliderItemViewHolder
import nl.giejay.mediaslider.plugin.SliderViewPlugin
import nl.giejay.mediaslider.plugin.SliderViewPluginContext
import nl.giejay.mediaslider.util.FixedSpeedScroller
import nl.giejay.mediaslider.util.LoadMoreResult
import timber.log.Timber
import java.lang.reflect.Field

/**
 * Pager + metadata shell for the media slider. Timeline/memories chrome is provided
 * via pluggable view/controller/key plugins.
 */
open class MediaSliderView(context: Context) : ConstraintLayout(context) {
    // view elements
    protected val mainHandler = Handler(Looper.getMainLooper())
    protected val mPager: ViewPager
    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!destroyed && intent.action == "android.media.VOLUME_CHANGED_ACTION" && isConfigReady && config.items.isNotEmpty()) {
                if (currentItemType() == SliderItemType.VIDEO
                    && controller.currentPlayer?.isPlaying == true
                    && controller.currentPlayer?.volume == 0f
                ) {
                    Timber.i("Volume changed detected, unmuting video")
                    Toast.makeText(context, "Volume changed detected, unmuting video", Toast.LENGTH_SHORT).show()
                    controller.toggleMute()
                }
            }
        }
    }

    // config
    protected lateinit var config: MediaSliderConfiguration
        private set
    protected val isConfigReady: Boolean get() = this::config.isInitialized
    private var isVolumeReceiverRegistered = false

    // internal
    protected val controller: MediaSliderController
    private var defaultExoFactory: DataSource.Factory? = if (ALLOW_EXTERNAL_PLAYER) DefaultHttpDataSource.Factory() else null
    private var pagerAdapter: ScreenSlidePagerAdapter? = null
    private var loading = false
    private var destroyed = false
    private val settlement = PageSettlement()
    private var pagerScrollState = ViewPager.SCROLL_STATE_IDLE
    private val settleRunnable = Runnable { settleSelectedPage() }

    private fun scheduleSettlement() {
        if (!CONSTRAINED_TV_PLAYBACK || destroyed) return
        mainHandler.removeCallbacks(settleRunnable)
        mainHandler.post(settleRunnable)
    }
    private val ioScope = CoroutineScope(Job() + Dispatchers.IO)
    private val viewPlugins = mutableListOf<SliderViewPlugin>()
    private val viewPluginContext by lazy {
        SliderViewPluginContext(
            context,
            findViewById<ConstraintLayout>(R.id.plugin_layer),
            controller,
            ioScope
        ) { currentItem() }
    }

    init {
        inflate(getContext(), R.layout.slider, this)

        val playButton: View = findViewById(R.id.playPause)
        mPager = findViewById(R.id.pager)
        controller = MediaSliderController(
            context = context,
            mainHandler = mainHandler,
            pager = mPager,
            playButtonView = playButton,
            controllerRootView = this,
            onShuffleItems = ::shuffleItems,
        )
        playButton.setOnClickListener { toggleSlideshow(true) }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isVolumeReceiverRegistered) {
            val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            context.registerReceiver(volumeReceiver, filter)
            isVolumeReceiverRegistered = true
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (isVolumeReceiverRegistered) {
            try {
                context.unregisterReceiver(volumeReceiver)
            } catch (e: IllegalArgumentException) {
                Timber.e(e, "volumeReceiver not registered")
            }
            isVolumeReceiverRegistered = false
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (mPager.adapter == null) {
            return super.dispatchKeyEvent(event)
        }
        return controller.dispatchKeyEvent(event) { super.dispatchKeyEvent(event) }
    }

    open fun loadMediaSliderView(config: MediaSliderConfiguration) {
        if (destroyed || (CONSTRAINED_TV_PLAYBACK && pagerAdapter != null)) return
        this.config = config
        viewPlugins.clear()
        viewPlugins.addAll(config.viewPlugins)

        val listener: ExoPlayerListener = object : ExoPlayerListener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                controller.onPlaybackStateChanged(playbackState)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                controller.onIsPlayingChanged(isPlaying)
            }

            override fun onPlayerError(error: PlaybackException) {
                controller.onPlayerError(error)
            }
        }
        controller.initialize(config)
        viewPlugins.forEach { it.attachView(viewPluginContext.rootView) }
        viewPlugins.forEach { it.onLoadConfig(viewPluginContext, config) }
        initViewsAndSetAdapter(listener)
    }

    private fun setStartPosition() {
        if (config.items.isEmpty()) return
        if (CONSTRAINED_TV_PLAYBACK) {
            mPager.offscreenPageLimit = 1
            mPager.setCurrentItem(config.playback.startPosition.coerceIn(0, config.items.lastIndex), false)
            controller.restorePagerFocus()
            scheduleSettlement()
            return
        }
        val start = config.playback.startPosition
        if (start >= 0) {
            if (start > config.items.size) {
                mPager.currentItem = (config.items.size - 1)
                return
            }
            mPager.currentItem = start
        } else {
            mPager.currentItem = 0
        }
        mPager.offscreenPageLimit = 1
        controller.restorePagerFocus()
    }

    private fun initViewsAndSetAdapter(listener: ExoPlayerListener) {
        pagerAdapter = ScreenSlidePagerAdapter(
            context,
            config.items,
            config,
            { mPager.currentItem },
            listener,
            onPlayerReleased = { released ->
                if (controller.currentPlayer === released) controller.setCurrentPlayer(null)
            },
            onPageCreated = { scheduleSettlement() }
        )

        try {
            if (config.effects.enableSlideAnimation && config.effects.animationSpeedMillis > 0) {
                val mScroller: Field = ViewPager::class.java.getDeclaredField("mScroller")
                mScroller.isAccessible = true
                val scroller = FixedSpeedScroller(
                    mPager.context,
                    DecelerateInterpolator(0.75F),
                    config.effects.animationSpeedMillis,
                )
                mScroller.set(mPager, scroller)
            }
        } catch (e: Exception) {
            Timber.e(e, "Could not set scroller")
        }

        mPager.setAdapter(pagerAdapter)
        mPager.addOnPageChangeListener(object : ViewPager.OnPageChangeListener {
            override fun onPageScrolled(sliderItemIndex: Int, v: Float, i1: Int) {
                if (destroyed || sliderItemIndex !in config.items.indices) return
                if (config.loadMore != null && mPager.currentItem > config.items.size - 40 && !loading) {
                    loading = true
                    ioScope.launch {
                        val loadMore = config.loadMore ?: return@launch
                        val result: LoadMoreResult = loadMore()
                        addItemsMain(result.items)
                        if (!result.canLoadMore) {
                            config.loadMore = null
                        }
                        loading = false
                    }
                }
                if (CONSTRAINED_TV_PLAYBACK) {
                    if (i1 == 0) scheduleSettlement()
                    return
                }
                controller.stopPlayer()
                if (sliderItemIndex != mPager.currentItem) {
                    return
                }
                val sliderItem = config.items[sliderItemIndex]
                val mainItem = sliderItem.mainItem

                viewPlugins.forEach { plugin ->
                    plugin.onPageSettled(viewPluginContext, config, sliderItem, sliderItemIndex, mainHandler)
                }

                config.onAssetSelected(sliderItem)

                if (sliderItem.type == SliderItemType.VIDEO) {
                    val viewTag = (mPager.findViewWithTag<View>("view$sliderItemIndex") as? ExoPlayerView) ?: return
                    if (!viewTag.isReady()) return
                    val player = viewTag.getPlayer() ?: return
                    controller.setCurrentPlayer(player)
                    player.seekTo(0, 0)
                    if (player.playbackState == Player.STATE_IDLE && sliderItem.url != null) {
                        val factory = defaultExoFactory ?: return
                        prepareMedia(sliderItem.url!!, player, factory)
                    }
                    if (!config.playback.isVideoSoundEnable) {
                        player.volume = 0f
                    }
                    player.playWhenReady = true
                    controller.configureController(sliderItem, sliderItemIndex)
                } else {
                    pagerAdapter?.releaseInactivePlayers()
                    controller.setCurrentPlayer(null)
                    controller.configureController(sliderItem, sliderItemIndex)
                    if (controller.slideShowPlaying) {
                        controller.startTimerNextAsset()
                        val viewTag = mPager.findViewWithTag<ViewGroup>("view$sliderItemIndex") ?: return
                        val touchImageView = viewTag.children.first() as? TouchImageView
                        if (touchImageView != null && config.effects.zoomAndScrollPanorama) {
                            if (config.playback.interval >= 10 && mainItem.isPanorama) {
                                touchImageView.zoomAndScrollPanorama(config, sliderItem)
                            } else if (!mainItem.isPanorama) {
                                touchImageView.zoomAndPanEffect(config, sliderItem)
                            }
                        }
                    }
                }
            }

            override fun onPageSelected(i: Int) {
                if (destroyed) return
                if (CONSTRAINED_TV_PLAYBACK) {
                    releasePlayersForSelectedPage(i)
                    scheduleSettlement()
                }
                viewPlugins.forEach { it.onPageSelected(viewPluginContext, i) }
                if (!controller.isControllerVisible) {
                    controller.restorePagerFocus()
                }
            }

            override fun onPageScrollStateChanged(i: Int) {
                pagerScrollState = i
                if (i == ViewPager.SCROLL_STATE_IDLE) scheduleSettlement()
            }
        })
        // Register the listener before selecting the start page so the first asset
        // still gets onPageSelected / onPageSettled (metadata, date overlay, etc.).
        setStartPosition()
    }

    private fun releasePlayersForSelectedPage(index: Int) {
        val selected = mPager.findViewWithTag<View>("view$index") as? ExoPlayerView
        pagerAdapter?.releaseInactivePlayers(selected)
    }

    @SuppressLint("UnsafeOptInUsageError")
    private fun settleSelectedPage() {
        if (destroyed || !isConfigReady || pagerScrollState != ViewPager.SCROLL_STATE_IDLE) return
        val index = mPager.currentItem
        val item = config.items.getOrNull(index) ?: return
        val page = mPager.findViewWithTag<View>("view$index") ?: return
        val adapter = pagerAdapter ?: return
        if (!adapter.ownsPage(page, index, item)) return
        if (settlement.alreadySettled(index, page, item)) {
            if (item.type != SliderItemType.VIDEO ||
                (page is ExoPlayerView && page.getPlayer() != null && page.getPlayer() === controller.currentPlayer)) return
        }
        if (item.type == SliderItemType.VIDEO) {
            val video = page as? ExoPlayerView ?: return
            val factory = defaultExoFactory ?: return
            val url = item.url?.takeIf { it.isNotBlank() } ?: return
            if (!adapter.activateVideo(video, index)) return
            val player = video.getPlayer() ?: return
            settlement.mark(index, page, item)
            if (controller.currentPlayer !== player) {
                controller.setCurrentPlayer(player)
                video.showLoadingPoster(item.mainItem.thumbnailUrl)
                if (player.playbackState == Player.STATE_IDLE) prepareMedia(url, player, factory)
                if (!config.playback.isVideoSoundEnable) player.volume = 0f
                player.playWhenReady = true
            }
        } else {
            settlement.mark(index, page, item)
            adapter.releaseInactivePlayers()
            controller.setCurrentPlayer(null)
        }
        viewPlugins.forEach { it.onPageSettled(viewPluginContext, config, item, index, mainHandler) }
        config.onAssetSelected(item)
        controller.configureController(item, index)
        if (item.type == SliderItemType.IMAGE && controller.slideShowPlaying) {
            controller.startTimerNextAsset()
            val image = (page as? ViewGroup)?.children?.firstOrNull() as? TouchImageView
            if (image != null && config.effects.zoomAndScrollPanorama) {
                if (config.playback.interval >= 10 && item.mainItem.isPanorama) {
                    image.zoomAndScrollPanorama(config, item)
                } else if (!item.mainItem.isPanorama) {
                    image.zoomAndPanEffect(config, item)
                }
            }
        }
    }

    fun isDestroyed(): Boolean = destroyed

    fun onDestroy() {
        if (destroyed) return
        destroyed = true
        settlement.clear()
        ioScope.cancel()
        mPager.clearOnPageChangeListeners()
        mainHandler.removeCallbacksAndMessages(null)
        try {
            viewPlugins.forEach { it.onDestroy(viewPluginContext) }
        } finally {
            try {
                controller.onDestroy()
            } finally {
                mainHandler.removeCallbacksAndMessages(null)
                pagerAdapter?.releaseAllPages()
                mPager.adapter = null
                pagerAdapter = null
                defaultExoFactory = null
                viewPlugins.clear()
            }
        }
    }

    fun setDefaultExoFactory(defaultExoFactory: DataSource.Factory) {
        if (destroyed) return
        this.defaultExoFactory = defaultExoFactory
        scheduleSettlement()
    }

    suspend fun addItemsMain(items: List<SliderItemViewHolder>) = withContext(Dispatchers.Main) {
        addItems(items)
    }

    private fun addItems(items: List<SliderItemViewHolder>) {
        if (destroyed || !isConfigReady) return
        setItems(Lists.newArrayList(Iterables.concat(config.items, items)).distinct())
    }

    fun setItems(items: List<SliderItemViewHolder>) {
        if (destroyed || pagerAdapter == null) return
        if (items.isEmpty()) {
            Toast.makeText(context, "No items received to show in slideshow", Toast.LENGTH_SHORT).show()
            return
        }
        if (controller.slideShowPlaying) {
            // Cancel any pending auto-advance to avoid timing races when new items arrive.
            controller.cancelNextAssetTimer()
        }
        config.items = items
        settlement.clear()
        pagerAdapter!!.setItems(items)
        if (CONSTRAINED_TV_PLAYBACK) {
            scheduleSettlement()
            return
        }
        if (controller.slideShowPlaying && currentItemType() == SliderItemType.IMAGE) {
            controller.startTimerNextAsset()
        }
    }

    protected fun currentItem(): SliderItemViewHolder = config.items[mPager.currentItem]
    protected fun currentItemType(): SliderItemType = currentItem().type

    fun currentSlideIndex(): Int = mPager.currentItem

    fun isSlideshowPlaying(): Boolean = controller.slideShowPlaying

    fun isControllerVisible(): Boolean = controller.isControllerVisible

    fun setExternalOverlayActive(active: Boolean) {
        if (destroyed) return
        mPager.isFocusable = !active
        mPager.isFocusableInTouchMode = !active
        mPager.descendantFocusability = if (active) FOCUS_BLOCK_DESCENDANTS else FOCUS_AFTER_DESCENDANTS
        if (!active) controller.restorePagerFocus()
    }

    fun shuffleItems() {
        if (destroyed) return
        val currentList = config.items
        if (currentList.size <= 1) return
        val currentIndex = mPager.currentItem
        val currentItem = currentList.getOrNull(currentIndex)
        val remaining = currentList.filterIndexed { idx, _ -> idx != currentIndex }.shuffled()
        val reordered = if (currentItem != null) listOf(currentItem) + remaining else currentList.shuffled()
        if (controller.slideShowPlaying) controller.cancelNextAssetTimer()
        config.items = reordered
        pagerAdapter?.setItems(reordered)
        config.playback = config.playback.copy(startPosition = 0)
        mPager.setCurrentItem(0, false)
        if (CONSTRAINED_TV_PLAYBACK) {
            settlement.clear()
            scheduleSettlement()
            return
        }
        viewPlugins.forEach { it.onPageSettled(viewPluginContext, config, reordered[0], 0, mainHandler) }
        controller.configureController(reordered[0], 0)
        if (controller.slideShowPlaying && currentItemType() == SliderItemType.IMAGE) {
            controller.startTimerNextAsset()
        }
    }

    /** Delegates to [MediaSliderController.toggleSlideshow]. Part of the public API for external callers. */
    open fun toggleSlideshow(showPlayIndicator: Boolean) {
        if (!destroyed && isConfigReady && config.items.isNotEmpty()) controller.toggleSlideshow(showPlayIndicator)
    }


    companion object {
        @SuppressLint("UnsafeOptInUsageError")
        fun prepareMedia(mediaUrl: String, player: ExoPlayer, factory: DataSource.Factory) {
            val mediaUri = Uri.parse(mediaUrl)
            val mediaItem = MediaItem.fromUri(mediaUri)
            val mediaSource = ProgressiveMediaSource.Factory(factory).createMediaSource(mediaItem)
            player.setMediaSource(mediaSource, 0L)
            player.prepare()
        }
    }
}
