package nl.giejay.android.tv.immich.api

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.security.AmazonSessionGuard
import nl.giejay.android.tv.immich.shared.prefs.API_KEY
import nl.giejay.android.tv.immich.shared.prefs.PreferenceManager
import java.io.IOException

@OptIn(UnstableApi::class)
internal fun immichMediaDataSource(
    server: String = PreferenceManager.hostName,
    key: String = PreferenceManager.get(API_KEY),
): DataSource.Factory {
    if (!BuildConfig.AMAZON_BUILD) {
        return DefaultHttpDataSource.Factory().setDefaultRequestProperties(mapOf("x-api-key" to key))
    }
    val current = PreferenceManager.amazonSessionGuard(server, key)
    return sessionMediaFactory(server, key, current)
}

@OptIn(UnstableApi::class)
internal fun sessionMediaFactory(server: String, key: String, current: AmazonSessionGuard): DataSource.Factory {
    val factory = OkHttpDataSource.Factory(ApiClientFactory.secureClient(server, key, current))
    return DataSource.Factory { SessionMediaDataSource(factory.createDataSource(), current) }
}

/** Refuse new opens and further reads once the captured account is obsolete. */
@OptIn(UnstableApi::class)
internal class SessionMediaDataSource(
    private val delegate: DataSource,
    private val current: AmazonSessionGuard,
) : DataSource by delegate {
    private val staging = ByteArray(8192)

    private fun requireCurrent() {
        if (!current()) rejectObsolete()
    }

    private fun rejectObsolete(): Nothing {
        runCatching { delegate.close() }
        throw IOException("Immich session is no longer active")
    }

    override fun open(dataSpec: DataSpec): Long {
        requireCurrent()
        val length = delegate.open(dataSpec)
        requireCurrent()
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        requireCurrent()
        require(offset >= 0 && length >= 0 && offset <= buffer.size && length <= buffer.size - offset)
        if (length == 0) return 0
        try {
            val count = delegate.read(staging, 0, minOf(length, staging.size))
            val published = current.publishIfCurrent {
                if (count > 0) staging.copyInto(buffer, offset, 0, count)
            }
            if (!published) rejectObsolete()
            return count
        } finally {
            staging.fill(0)
        }
    }

    override fun close() {
        try {
            delegate.close()
        } finally {
            staging.fill(0)
        }
    }
}
