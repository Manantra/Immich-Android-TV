package nl.giejay.android.tv.immich.screensaver

import android.content.SharedPreferences
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.shared.prefs.API_KEY
import nl.giejay.android.tv.immich.shared.prefs.HOST_NAME
import nl.giejay.android.tv.immich.shared.prefs.PreferenceManager

/** Main-thread owner. Stop is terminal, even if credentials subsequently become valid again. */
internal class DreamSessionMonitor(
    private val current: () -> Boolean,
    private val onInvalidated: () -> Unit,
) {
    private var active = true
    fun allow(): Boolean {
        if (!active) return false
        if (!runCatching { current() }.getOrDefault(false)) {
            active = false
            onInvalidated()
            return false
        }
        return true
    }
    fun stop() { active = false }
}

/** SharedPreferences delivers change callbacks on the main thread. */
internal class DreamSessionBinding(private val onInvalidated: () -> Unit) {
    private var monitor: DreamSessionMonitor? = null
    private var preferences: SharedPreferences? = null
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == HOST_NAME.key() || key == API_KEY.key()) allow()
    }

    fun start(): Boolean {
        stop()
        val guard = if (BuildConfig.AMAZON_BUILD) {
            runCatching {
                PreferenceManager.amazonSessionGuard(
                    PreferenceManager.hostName, PreferenceManager.get(API_KEY)
                )
            }.getOrElse { { false } }
        } else { { true } }
        monitor = DreamSessionMonitor(guard) {
            stop()
            onInvalidated()
        }
        if (BuildConfig.AMAZON_BUILD) {
            preferences = PreferenceManager.sharedPreference
            preferences?.registerOnSharedPreferenceChangeListener(listener)
        }
        return allow()
    }

    fun allow(): Boolean = monitor?.allow() == true

    fun stop() {
        monitor?.stop()
        monitor = null
        preferences?.unregisterOnSharedPreferenceChangeListener(listener)
        preferences = null
    }
}
