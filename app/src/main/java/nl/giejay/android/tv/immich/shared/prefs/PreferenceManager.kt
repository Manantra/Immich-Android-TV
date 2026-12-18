package nl.giejay.android.tv.immich.shared.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import kotlinx.coroutines.CoroutineScope
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.api.ImmichHttpsPolicy
import nl.giejay.android.tv.immich.security.AmazonCredentialStore
import nl.giejay.android.tv.immich.security.AmazonRecoveryStatus
import nl.giejay.android.tv.immich.security.AmazonSessionGuard
import nl.giejay.android.tv.immich.security.ApiKeyCipher
import nl.giejay.android.tv.immich.slider.FavoriteService
import nl.giejay.mediaslider.overlay.OverlayLayout
import nl.giejay.mediaslider.plugin.MediaRemoteControlsKeyEventPlugin
import nl.giejay.mediaslider.plugin.OverlayViewPlugin
import nl.giejay.mediaslider.plugin.SliderControllerPlugin
import nl.giejay.mediaslider.plugin.SliderKeyEventPlugin
import nl.giejay.mediaslider.plugin.SliderViewPlugin
import kotlin.reflect.KClass

enum class MetaDataScreen {
    SCREENSAVER,
    VIEWER,
}

/** Default Immich slider plugins with a shared [OverlayViewPlugin] instance. */
data class EnabledSliderPlugins(
    val controllerPlugins: List<SliderControllerPlugin>,
    val viewPlugins: List<SliderViewPlugin>,
    val keyEventPlugins: List<SliderKeyEventPlugin>,
)

object PreferenceManager {
    lateinit var sharedPreference: SharedPreferences
    private lateinit var liveSharedPreferences: LiveSharedPreferences

    // stores the typed values, not the internal PrefTypes (String, Int)
    private val liveContext: MutableMap<String, Any?> = mutableMapOf()

    @Volatile internal var amazonRecoveryStatus = AmazonRecoveryStatus.NONE
        private set

    fun isInitialized(): Boolean = ::sharedPreference.isInitialized

    fun <T : Any> subclasses(clazz: KClass<T>): List<KClass<out T>> =
        clazz.sealedSubclasses.flatMap { subclasses(it) + it }

    fun init(context: Context) {
        sharedPreference = PreferenceManager.getDefaultSharedPreferences(context)
        liveSharedPreferences = LiveSharedPreferences(sharedPreference)
        if (BuildConfig.AMAZON_BUILD) {
            amazonRecoveryStatus = amazonCredentials().recoverAtStartup()
            return
        }
        migrateApiKeyIfNeeded()
        subclasses(Pref::class).filter { it.objectInstance != null }.forEach { pref ->
            @Suppress("UNCHECKED_CAST")
            val prefInstance = pref.objectInstance!! as Pref<Any, *, *>
            liveSharedPreferences.subscribeTyped(prefInstance) { typeValue ->
                liveContext[prefInstance.key()] = typeValue
            }
        }
    }

    private fun migrateApiKeyIfNeeded() {
        val raw = sharedPreference.getString(API_KEY.key(), "") ?: return
        if (raw.isNotEmpty() && !ApiKeyCipher.isEncrypted(raw)) {
            API_KEY.save(sharedPreference, ApiKeyCipher.decryptOrAdoptLegacy(raw))
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> get(key: Pref<T, *, *>): T =
        if (BuildConfig.AMAZON_BUILD) key.getValue(sharedPreference)
        else liveContext[key.key()] as T ?: key.getValue(sharedPreference)

    val hostName: String
        get() = if (BuildConfig.AMAZON_BUILD) get(HOST_NAME) else normalizeHostName(get(HOST_NAME))

    fun <T, PREFTYPE> save(key: Pref<T, *, PREFTYPE>, value: T) {
        require(!BuildConfig.AMAZON_BUILD || (key != API_KEY && key != HOST_NAME)) {
            "Amazon credentials must be saved together"
        }
        if (!BuildConfig.AMAZON_BUILD) liveContext[key.key()] = value
        key.save(sharedPreference, value)
    }

    fun <T> subscribe(key: Pref<T, *, *>, onChange: (T) -> Unit) {
        liveSharedPreferences.subscribeTyped(key, onChange)
    }

    fun subscribeMultiple(keys: List<Pref<*, *, *>>, onChange: (Map<String, Any?>) -> Unit) {
        liveSharedPreferences.subscribeMultiple(keys, onChange)
    }

    fun isLoggedId(): Boolean = isValid(get(HOST_NAME), get(API_KEY))

    fun isValid(hostName: String?, apiKey: String?): Boolean =
        if (BuildConfig.AMAZON_BUILD) hostName != null && apiKey != null &&
            ImmichHttpsPolicy.validatedServer(hostName) != null && ImmichHttpsPolicy.validKey(apiKey)
        else isValidHostCredentials(hostName, apiKey)

    private fun amazonCredentials() = AmazonCredentialStore(
        sharedPreference, HOST_NAME.key(), API_KEY.key(),
        resetSelectionKeys = setOf(SCREENSAVER_ALBUMS.key(), SCREENSAVER_PEOPLE.key(),
            EXCLUDE_ASSETS_IN_ALBUM.key(), CHANNEL_ALBUMS.key())
    )

    internal fun saveAmazonCredentials(server: String, key: String): Boolean =
        amazonCredentials().save(server, key).also {
            if (it) amazonRecoveryStatus = AmazonRecoveryStatus.NONE
            nl.giejay.android.tv.immich.api.ApiClientFactory.cancelObsoleteCalls()
        }

    internal fun clearAmazonCredentials(): Boolean = amazonCredentials().clear().also {
        if (it) amazonRecoveryStatus = AmazonRecoveryStatus.NONE
        nl.giejay.android.tv.immich.api.ApiClientFactory.cancelObsoleteCalls()
    }

    internal fun amazonSessionGuard(server: String, key: String): AmazonSessionGuard =
        amazonCredentials().sessionGuard(server, key)

    fun removeApiSettings() {
        if (BuildConfig.AMAZON_BUILD) {
            check(nl.giejay.android.tv.immich.auth.AmazonAccountOrdering.epoch.invalidateAndClear {
                clearAmazonCredentials()
            }) { "Could not clear Amazon credentials" }
        } else {
            save(HOST_NAME, "")
            save(API_KEY, "")
        }
    }

    private fun removeStringSetItem(item: String, prefKey: StringSetPref) {
        save(prefKey, get(prefKey).filter { it != item }.toSet())
    }

    private fun addStringSetItem(item: String, prefKey: StringSetPref) {
        save(prefKey, get(prefKey) + item)
    }

    fun toggleStringSetItem(name: String, prefKey: StringSetPref) {
        if (get(prefKey).contains(name)) {
            removeStringSetItem(name, prefKey)
        } else {
            addStringSetItem(name, prefKey)
        }
    }

    fun itemInStringSet(name: String?, prefKey: StringSetPref): Boolean =
        name?.let { get(prefKey).contains(it) } ?: false

    fun getString(key: String, default: String): String =
        sharedPreference.getString(key, default)!!

    fun resolveOverlayLayout(screen: MetaDataScreen): OverlayLayout =
        when (screen) {
            MetaDataScreen.VIEWER -> get(SLIDER_OVERLAY_LAYOUT)
            MetaDataScreen.SCREENSAVER -> if (get(SCREENSAVER_USES_SLIDER_OVERLAY)) {
                get(SLIDER_OVERLAY_LAYOUT)
            } else {
                get(SCREENSAVER_OVERLAY_LAYOUT)
            }
        }

    /**
     * Builds a fresh set of base Immich slider plugins for one slider session.
     * [OverlayViewPlugin] is shared across view + controller lists; [MediaRemoteControlsKeyEventPlugin]
     * handles remote/D-pad seek and playback keys.
     */
    @Suppress("UnusedParameter")
    fun createEnabledSliderPlugins(scope: CoroutineScope, favoriteService: FavoriteService): EnabledSliderPlugins {
        val overlayPlugin = OverlayViewPlugin()
        val remoteControlsPlugin = MediaRemoteControlsKeyEventPlugin()
        return EnabledSliderPlugins(
            controllerPlugins = listOf(overlayPlugin),
            viewPlugins = listOf(overlayPlugin),
            keyEventPlugins = listOf(remoteControlsPlugin),
        )
    }
}
