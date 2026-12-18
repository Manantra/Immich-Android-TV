package nl.giejay.android.tv.immich.api

import nl.giejay.android.tv.immich.api.interceptor.ResponseLoggingInterceptor
import nl.giejay.android.tv.immich.api.util.UnsafeOkHttpClient
import nl.giejay.android.tv.immich.BuildConfig
import nl.giejay.android.tv.immich.shared.prefs.PreferenceManager
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import timber.log.Timber
import java.io.IOException

object ApiClientFactory {
    private val sessionCalls = SessionCallRegistry()

    internal fun cancelObsoleteCalls() = sessionCalls.cancelObsolete()

    fun getClient(disableSsl: Boolean, apiKey: String, debugMode: Boolean, server: String): OkHttpClient {
        if (BuildConfig.AMAZON_BUILD) {
            return secureClient(server, apiKey, PreferenceManager.amazonSessionGuard(server, apiKey))
        }
        val apiKeyInterceptor = interceptor(apiKey)
        val builder = if (disableSsl)
            UnsafeOkHttpClient.unsafeOkHttpClient()
        else OkHttpClient.Builder()
        builder.addInterceptor(apiKeyInterceptor)
        return if(debugMode){
            builder.addInterceptor(ResponseLoggingInterceptor()).build()
        } else
            builder.build()
    }

    internal fun secureClient(server: String, apiKey: String, isCurrent: () -> Boolean = { true }): OkHttpClient {
        val policy = ImmichHttpsPolicy(server)
        return OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .eventListener(sessionCalls.listener(isCurrent))
            .addInterceptor { chain ->
                if (!isCurrent()) throw IOException("Immich session is no longer active")
                val response = chain.proceed(policy.authenticate(chain.request(), apiKey))
                if (!isCurrent()) {
                    response.close()
                    throw IOException("Immich session is no longer active")
                }
                response
            }
            .build()
    }

    private fun interceptor(apiKey: String): Interceptor = Interceptor { chain ->
        try {
            val newRequest = chain.request().newBuilder()
                .addHeader("x-api-key", apiKey.trim())
                .build()
            chain.proceed(newRequest)
        } catch (e: Exception) {
            Timber.e(e, "Error adding API key header, invalid format")
            chain.proceed(chain.request()) // Proceed with the original request if there's an error
        }
    }
}