package nl.giejay.android.tv.immich.api

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import javax.net.ssl.SSLHandshakeException

class AmazonLoginVerifierTest {
    private val server = "https://photos.example.test/Immich"
    private val key = "synthetic-key"
    private val validJson = """{"albums":{"items":[]},"assets":{"items":[]}}"""

    private fun verifier(interceptor: Interceptor) = AmazonLoginVerifier { url, apiKey ->
        ApiClientFactory.secureClient(url, apiKey).newBuilder().addInterceptor(interceptor).build()
    }

    private fun reply(code: Int, body: String, type: String = "application/json") = verifier { chain ->
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("test")
            .body(body.toResponseBody(type.toMediaType()))
            .build()
    }.verify(server, key)

    @Test
    fun acceptsEmptyLibraryAndUsesScopedReadOnlyProbe() {
        val result = verifier { chain ->
            val request = chain.request()
            assertEquals("$server/api/search/metadata", request.url.toString())
            assertEquals("POST", request.method)
            assertEquals(key, request.header("x-api-key"))
            assertFalse(request.url.toString().contains(key))
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            val json = buffer.readUtf8()
            assertTrue(json.contains("\"size\":1"))
            assertTrue(json.contains("\"withExif\":false"))
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(validJson.toResponseBody("application/json".toMediaType()))
                .build()
        }.verify(server, key)
        assertEquals(LoginVerification.ACCEPTED, result)
    }

    @Test
    fun rejectsInvalidInputWithoutContactingServer() {
        val verifier = AmazonLoginVerifier { _, _ -> error("Network must not be used") }
        assertEquals(LoginVerification.INVALID_INPUT, verifier.verify("ftp://photos.example.test", key))
        assertEquals(LoginVerification.INVALID_INPUT, verifier.verify(server, ""))
    }

    @Test
    fun distinguishesRejectedKeyAndMissingPermission() {
        assertEquals(LoginVerification.UNAUTHORIZED, reply(401, "{}"))
        assertEquals(LoginVerification.FORBIDDEN, reply(403, "{}"))
    }

    @Test
    fun rejectsRedirectsAndUnrelatedEndpoints() {
        assertEquals(LoginVerification.INVALID_RESPONSE, reply(302, "{}"))
        assertEquals(LoginVerification.INVALID_RESPONSE, reply(404, "{}"))
        assertEquals(LoginVerification.INVALID_RESPONSE, reply(204, ""))
    }

    @Test
    fun rejectsHtmlMalformedJsonAndWrongSchema() {
        assertEquals(LoginVerification.INVALID_RESPONSE, reply(200, "<html/>", "text/html"))
        listOf("{", "{}", "[]", "null", """{"assets":{"items":[]},"albums":{}}""").forEach {
            assertEquals(LoginVerification.INVALID_RESPONSE, reply(200, it))
        }
        assertEquals(LoginVerification.INVALID_RESPONSE, reply(200, validJson, "text/plain"))
    }

    @Test
    fun rejectsOversizedResponse() {
        assertEquals(LoginVerification.INVALID_RESPONSE, reply(200, validJson + " ".repeat(262_144)))
    }

    @Test
    fun distinguishesTemporaryServerFailures() {
        assertEquals(LoginVerification.SERVER_ERROR, reply(429, "{}"))
        assertEquals(LoginVerification.SERVER_ERROR, reply(503, "{}"))
    }

    @Test
    fun distinguishesTlsAndNetworkFailures() {
        val tls = verifier { throw SSLHandshakeException("synthetic TLS error") }.verify(server, key)
        val network = verifier { throw IOException("synthetic connection error") }.verify(server, key)
        assertEquals(LoginVerification.TLS_ERROR, tls)
        assertEquals(LoginVerification.NETWORK_ERROR, network)
    }
}
