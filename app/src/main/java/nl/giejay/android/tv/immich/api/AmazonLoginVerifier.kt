package nl.giejay.android.tv.immich.api

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.HttpURLConnection
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

internal enum class LoginVerification {
    ACCEPTED, INVALID_INPUT, UNAUTHORIZED, FORBIDDEN, TLS_ERROR,
    NETWORK_ERROR, INVALID_RESPONSE, SERVER_ERROR
}

/** Read-only probe using an existing required permission; no credentials are saved here. */
internal class AmazonLoginVerifier(
    private val clientFactory: (String, String) -> OkHttpClient = { server, key ->
        ApiClientFactory.secureClient(server, key)
    }
) {
    fun verify(server: String, key: String): LoginVerification {
        val origin = ImmichHttpsPolicy.validatedServer(server)
        if (origin == null || !ImmichHttpsPolicy.validKey(key)) return LoginVerification.INVALID_INPUT
        val endpoint = origin.newBuilder()
            .encodedPath(origin.encodedPath.trimEnd('/') + "/api/search/metadata")
            .build()
        val request = Request.Builder()
            .url(endpoint)
            .header("Accept", "application/json")
            .post("""{"page":1,"size":1,"withExif":false}""".toRequestBody("application/json".toMediaType()))
            .build()
        val client = clientFactory(origin.toString(), key)
            .newBuilder()
            .callTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
        return try {
            client.newCall(request).execute().use(::classify)
        } catch (_: SSLException) {
            LoginVerification.TLS_ERROR
        } catch (_: IOException) {
            LoginVerification.NETWORK_ERROR
        }
    }

    private fun classify(response: Response): LoginVerification = when (response.code) {
        HttpURLConnection.HTTP_OK -> {
            if (isSearchResponse(response)) LoginVerification.ACCEPTED else LoginVerification.INVALID_RESPONSE
        }
        HttpURLConnection.HTTP_UNAUTHORIZED -> LoginVerification.UNAUTHORIZED
        HttpURLConnection.HTTP_FORBIDDEN -> LoginVerification.FORBIDDEN
        in HttpURLConnection.HTTP_INTERNAL_ERROR..LAST_SERVER_ERROR, TOO_MANY_REQUESTS -> LoginVerification.SERVER_ERROR
        else -> LoginVerification.INVALID_RESPONSE
    }

    private fun isSearchResponse(response: Response): Boolean {
        val type = response.body?.contentType()
        if (type?.subtype != "json" || type.type != "application") return false
        return try {
            val bytes = response.peekBody(MAX_RESPONSE_BYTES + 1).bytes()
            bytes.size <= MAX_RESPONSE_BYTES && validSearchJson(bytes.toString(Charsets.UTF_8))
        } catch (_: SerializationException) {
            false
        }
    }

    private fun validSearchJson(body: String): Boolean {
        val root = Json.parseToJsonElement(body) as? JsonObject ?: return false
        return hasItems(root["assets"]) && hasItems(root["albums"])
    }

    private fun hasItems(element: JsonElement?): Boolean =
        element is JsonObject && element["items"] is JsonArray

    private companion object {
        const val MAX_RESPONSE_BYTES = 262_144L
        const val LAST_SERVER_ERROR = 599
        const val TOO_MANY_REQUESTS = 429
    }
}
