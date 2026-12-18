package nl.giejay.android.tv.immich.api.util

import nl.giejay.android.tv.immich.BuildConfig
import arrow.core.Either
import kotlinx.coroutines.CancellationException
import nl.giejay.android.tv.immich.api.model.ImmichErrorResponse
import nl.giejay.android.tv.immich.api.model.toDisplayMessage
import nl.giejay.android.tv.immich.api.serializer.ApiJson
import nl.giejay.android.tv.immich.shared.prefs.API_KEY
import nl.giejay.android.tv.immich.shared.prefs.PreferenceManager
import retrofit2.HttpException
import retrofit2.Response
import timber.log.Timber
import java.util.UUID

/** Never expose arbitrary response text or exception messages on Fire OS. */
internal fun amazonApiFailure(status: Int?): String = when (status ?: -1) {
    401, 403 -> "Immich access denied. Check the API key and its permissions."
    429 -> "Too many requests. Please try again later."
    in 400..599 -> "Immich request failed (HTTP $status)."
    else -> "Could not fetch data from Immich. Please check the connection."
}

object ApiUtil {

    fun getThumbnailUrl(
        assetId: String?,
        format: String,
        loadEdited: Boolean = false,
        includeApiKey: Boolean = false,
    ): String? = getThumbnailUrl(
        hostName = hostName(),
        assetId = assetId,
        format = format,
        loadEdited = loadEdited,
        // api key is added here for home screen channel poster art, since the launcher fetches it
        // in its own process, without our OkHttp interceptor
        apiKey = if (!BuildConfig.AMAZON_BUILD && includeApiKey) PreferenceManager.get(API_KEY) else null,
    )

    fun getThumbnailUrl(
        hostName: String,
        assetId: String?,
        format: String,
        loadEdited: Boolean = false,
        apiKey: String? = null,
    ): String? {
        if (hostName.isBlank() || assetId.isNullOrBlank()) return null
        val base = "${mediaHost(hostName)}/api/assets/$assetId/thumbnail?size=$format&edited=$loadEdited"
        return if (!BuildConfig.AMAZON_BUILD && !apiKey.isNullOrBlank()) "$base&apiKey=$apiKey" else base
    }

    private fun mediaHost(host: String) = if (BuildConfig.AMAZON_BUILD) host else host.lowercase()

    private fun mediaKeyQuery(key: String) = if (BuildConfig.AMAZON_BUILD) "" else "?apiKey=$key"

    private fun hostName(): String {
        return PreferenceManager.hostName
    }

    fun getFileUrl(
        hostName: String,
        assetId: String?,
        type: String,
        forceOriginal: Boolean = false,
        loadEdited: Boolean = false,
        apiKey: String? = null,
    ): String? {
        if (hostName.isBlank() || assetId.isNullOrBlank()) return null
        val host = mediaHost(hostName)
        val resolvedApiKey = if (BuildConfig.AMAZON_BUILD) "" else apiKey ?: if ((forceOriginal || type == "VIDEO") && PreferenceManager.isInitialized()) {
            PreferenceManager.get(API_KEY)
        } else {
            ""
        }
        return when {
            forceOriginal -> "$host/api/assets/$assetId/original" + mediaKeyQuery(resolvedApiKey)
            type == "VIDEO" -> "$host/api/assets/$assetId/video/playback" + mediaKeyQuery(resolvedApiKey)
            else -> "$host/api/assets/$assetId/original?edited=$loadEdited"
        }
    }

    fun getFileUrl(
        assetId: String?,
        type: String,
        forceOriginal: Boolean = false,
        loadEdited: Boolean = false,
    ): String? = getFileUrl(hostName(), assetId, type, forceOriginal, loadEdited)

    fun getPersonThumbnail(personId: UUID): String =
        getPersonThumbnail(hostName(), personId.toString()).orEmpty()

    fun getPersonThumbnail(hostName: String, personId: String): String? {
        if (hostName.isBlank()) return null
        return "${mediaHost(hostName)}/api/people/$personId/thumbnail"
    }

    suspend fun <T> executeAPICall(expectedStatus: Int, handler: suspend () -> Response<T>): Either<String, T> {
        try {
            val res = handler()
            if (!BuildConfig.AMAZON_BUILD) logCorrelationId(res)
            return when (val code = res.code()) {
                expectedStatus -> {
                    res.body()?.let { Either.Right(it) }
                        ?: Either.Left("Did not receive a input from the server")
                }
                else -> {
                    if (BuildConfig.AMAZON_BUILD) {
                        res.errorBody()?.close()
                        return Either.Left(amazonApiFailure(code))
                    }
                    val bodyString: String? = res.errorBody()?.string()
                    if(bodyString?.contains("required permission: all") == true){
                        Either.Left("API key is missing the permission \"all\". Please adapt your permissions in the Immich web interface.")
                    } else {
                        val parsed = parseErrorBodySafely(bodyString)
                        val baseMessage = parsed?.message?.toDisplayMessage(bodyString ?: "Unknown error") ?: (bodyString ?: "Unknown error")
                        val validationErrors = parsed?.errors?.map { it.message.toDisplayMessage("") }?.filter { it.isNotBlank() }?.joinToString(", ")
                        val message = if (!validationErrors.isNullOrBlank()) {
                            "$baseMessage: $validationErrors"
                        } else {
                            baseMessage
                        }
                        Either.Left("Invalid status ($code) returned by Immich Server: $message")
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            if (BuildConfig.AMAZON_BUILD) return Either.Left(amazonApiFailure(e.code()))
            Timber.e(e, "Could not fetch items due to http error")
            return Either.Left("Could not fetch data from API, status: ${e.code()}")
        } catch (e: Exception) {
            if (BuildConfig.AMAZON_BUILD) return Either.Left(amazonApiFailure(null))
            Timber.e(e, "Could not fetch items, unknown error")
            return Either.Left("Could not fetch data from API, response: ${e.message}")
        }
    }

    private fun parseErrorBodySafely(body: String?): ImmichErrorResponse? {
        if (body.isNullOrBlank()) return null
        return try {
            ApiJson.decodeFromString<ImmichErrorResponse>(body)
        } catch (e: Exception) {
            Timber.w(e, "Could not parse structured error response, falling back to raw message")
            null
        }
    }

    private fun logCorrelationId(res: Response<*>) {
        val correlationId = res.headers()["X-Correlation-ID"]
        if (correlationId != null) {
            Timber.d("X-Correlation-ID: $correlationId")
        }
    }
}