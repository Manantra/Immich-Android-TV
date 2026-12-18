package nl.giejay.android.tv.immich.screensaver

import android.annotation.SuppressLint
import android.service.dreams.DreamService
import android.view.KeyEvent
import android.widget.Toast
import nl.giejay.android.tv.immich.api.immichMediaDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import nl.giejay.android.tv.immich.R
import nl.giejay.android.tv.immich.api.ApiClient
import nl.giejay.android.tv.immich.shared.prefs.PreferenceManager
import nl.giejay.android.tv.immich.shared.prefs.SCREENSAVER_ENABLED
import nl.giejay.mediaslider.config.MediaSliderConfiguration
import nl.giejay.mediaslider.util.MediaSliderListener
import nl.giejay.mediaslider.view.MediaSliderView
import timber.log.Timber

class ScreenSaverService : DreamService(), MediaSliderListener, ScreenSaverAssetLoader.Host {
    private var ioScope = CoroutineScope(Job() + Dispatchers.IO)
    private var mediaSliderView: MediaSliderView? = null
    private val session: DreamSessionBinding = DreamSessionBinding {
        stopMedia()
        finish()
    }

    private fun stopMedia() {
        session.stop()
        ioScope.cancel()
        val slider = mediaSliderView
        mediaSliderView = null
        try {
            slider?.onDestroy()
        } finally {
            slider?.visibility = android.view.View.GONE
        }
    }

    @SuppressLint("UnsafeOptInUsageError")
    override fun onDreamingStarted() {
        stopMedia()
        ioScope = CoroutineScope(Job() + Dispatchers.IO)
        Timber.i("Starting screensaver")
        when (
            resolveScreenSaverStartAction(
                isLoggedIn = PreferenceManager.isLoggedId(),
                enabled = PreferenceManager.get(SCREENSAVER_ENABLED),
            )
        ) {
            ScreenSaverStartAction.SHOW_NOT_LOGGED_IN -> {
                showScreenSaverMessage(R.string.screensaver_not_possible)
                finish()
                return
            }
            ScreenSaverStartAction.EXIT_SILENTLY -> {
                finish()
                return
            }
            ScreenSaverStartAction.START -> Unit
        }
        if (!session.start()) return
        mediaSliderView = MediaSliderView(this)
        mediaSliderView!!.setDefaultExoFactory(
            immichMediaDataSource()
        )
        setContentView(mediaSliderView)
        isInteractive = true
        ScreenSaverAssetLoader(
            ioScope,
            ApiClient.getClient(screenSaverApiClientConfig()),
            this
        ).start()
    }

    override fun onDreamingStopped() {
        stopMedia()
        super.onDreamingStopped()
    }

    override fun showScreenSaverMessage(messageRes: Int, longDuration: Boolean) {
        if (mediaSliderView != null && !session.allow()) return
        Toast.makeText(
            this,
            getString(messageRes),
            if (longDuration) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
        ).show()
    }

    override fun exitScreenSaver() {
        stopMedia()
        finish()
    }

    override fun onScreenSaverConfigurationReady(configuration: MediaSliderConfiguration) {
        if (!session.allow()) return
        mediaSliderView?.loadMediaSliderView(configuration)
        mediaSliderView?.toggleSlideshow(false)
    }

    override fun onButtonPressed(keyEvent: KeyEvent): Boolean {
        if ((keyEvent.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyEvent.keyCode == KeyEvent.KEYCODE_ENTER) && mediaSliderView?.isControllerVisible() == false) {
            finish()
            return true
        }
        return false
    }
}

internal enum class ScreenSaverStartAction {
    START,
    SHOW_NOT_LOGGED_IN,
    EXIT_SILENTLY,
}

internal fun resolveScreenSaverStartAction(
    isLoggedIn: Boolean,
    enabled: Boolean,
): ScreenSaverStartAction = when {
    !isLoggedIn -> ScreenSaverStartAction.SHOW_NOT_LOGGED_IN
    !enabled -> ScreenSaverStartAction.EXIT_SILENTLY
    else -> ScreenSaverStartAction.START
}
