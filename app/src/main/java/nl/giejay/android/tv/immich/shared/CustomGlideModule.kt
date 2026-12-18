package nl.giejay.android.tv.immich.shared

import android.content.Context
import nl.giejay.android.tv.immich.BuildConfig
import com.bumptech.glide.load.engine.cache.DiskCacheAdapter
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.request.RequestOptions
import com.bumptech.glide.Glide
import com.bumptech.glide.GlideBuilder
import com.bumptech.glide.Registry
import com.bumptech.glide.annotation.GlideModule
import com.bumptech.glide.integration.okhttp3.OkHttpUrlLoader
import com.bumptech.glide.load.engine.cache.DiskCache
import com.bumptech.glide.load.engine.cache.InternalCacheDiskCacheFactory
import com.bumptech.glide.load.model.GlideUrl
import com.bumptech.glide.module.AppGlideModule
import nl.giejay.android.tv.immich.api.ApiClientFactory
import nl.giejay.android.tv.immich.shared.prefs.API_KEY
import nl.giejay.android.tv.immich.shared.prefs.DEBUG_MODE
import nl.giejay.android.tv.immich.shared.prefs.DEFAULT_IMAGE_CACHE_SIZE_MB
import nl.giejay.android.tv.immich.shared.prefs.DISABLE_SSL_VERIFICATION
import nl.giejay.android.tv.immich.shared.prefs.IMAGE_CACHE_SIZE_MB
import nl.giejay.android.tv.immich.shared.prefs.LiveSharedPreferences
import nl.giejay.android.tv.immich.shared.prefs.PreferenceManager
import com.bumptech.glide.signature.ObjectKey
import java.util.UUID
import nl.giejay.android.tv.immich.shared.prefs.HOST_NAME
import java.io.File
import java.io.InputStream


@GlideModule
class CustomGlideModule : AppGlideModule() {
    private var factory: OkHttpUrlLoader.Factory = OkHttpUrlLoader.Factory()
    private var registry: Registry? = null
    private val prefs: LiveSharedPreferences =
        LiveSharedPreferences(PreferenceManager.sharedPreference)

    init {
        if (!BuildConfig.AMAZON_BUILD) observeGoogleCredentials()
    }

    private fun observeGoogleCredentials() {
        prefs.listenMultiple(listOf(API_KEY.key(), HOST_NAME.key(), DEBUG_MODE.key(), DISABLE_SSL_VERIFICATION.key()))
            .observeForever {
                reloadFactory(
                    PreferenceManager.get(API_KEY), // listenMultiple's raw value is still encrypted
                    it[DISABLE_SSL_VERIFICATION.key()] == true
                )
            }
    }

    private fun reloadFactory(apiKey: String, disableSsl: Boolean) {
        factory = if (PreferenceManager.isLoggedId()) {
            OkHttpUrlLoader.Factory(
                ApiClientFactory.getClient(
                    disableSsl,
                    apiKey,
                    // never enable debug mode of responses in glide, too much data
                    false,
                    PreferenceManager.hostName
                )
            )
        } else {
            OkHttpUrlLoader.Factory()
        }
        this.registry?.replace(
            GlideUrl::class.java,
            InputStream::class.java, factory
        )
    }

    override fun applyOptions(context: Context, builder: GlideBuilder) {
        if (BuildConfig.AMAZON_BUILD) {
            builder.setDiskCache { DiskCacheAdapter() }
            builder.setDefaultRequestOptions(Glide.RequestOptionsFactory { amazonImageOptions() })
            return
        }
        // Glide builds its disk cache once per process, so a changed size applies on the next start.
        // Preferences may not be set up yet when Glide is touched first (e.g. by a service).
        val megabytes = if (PreferenceManager.isInitialized()) {
            PreferenceManager.get(IMAGE_CACHE_SIZE_MB)
        } else {
            DEFAULT_IMAGE_CACHE_SIZE_MB
        }
        val cacheBytes = imageCacheBytes(megabytes)
        discardCacheOverLimit(File(context.cacheDir, DiskCache.Factory.DEFAULT_DISK_CACHE_DIR), cacheBytes)
        builder.setDiskCache(InternalCacheDiskCacheFactory(context, cacheBytes))
    }

    override fun registerComponents(
        context: Context, glide: Glide, registry: Registry
    ) {
        if (BuildConfig.AMAZON_BUILD) {
            installAmazonImageLoader(registry)
            return
        }
        registerPlatformImageDecoders(glide, registry)
        this.registry = registry
        // override default loader with one that attaches headers
        registry.replace(
            GlideUrl::class.java,
            InputStream::class.java, factory
        )
    }
}


internal fun refreshAmazonImageLoader(context: Context) {
    val glide = Glide.get(context)
    installAmazonImageLoader(glide.registry)
    Glide.with(context.applicationContext).setDefaultRequestOptions(amazonImageOptions())
    glide.clearMemory()
}

private fun amazonImageOptions() = RequestOptions()
    .diskCacheStrategy(DiskCacheStrategy.NONE)
    .skipMemoryCache(true)
    .signature(ObjectKey(UUID.randomUUID()))

private fun installAmazonImageLoader(registry: Registry) {
    val client = ApiClientFactory.getClient(
        false, PreferenceManager.get(API_KEY), false, PreferenceManager.hostName
    )
    registry.replace(GlideUrl::class.java, InputStream::class.java, OkHttpUrlLoader.Factory(client))
}
