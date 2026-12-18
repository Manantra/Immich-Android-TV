package nl.giejay.android.tv.immich.api

import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ImmichHttpsPolicyTest {
    private val policy = ImmichHttpsPolicy("https://photos.example.test:8443/Immich")

    @Test
    fun acceptsConfiguredHttpsApiAndReplacesExistingHeader() {
        val request = Request.Builder()
            .url("https://photos.example.test:8443/Immich/api/assets/abc/video/playback")
            .addHeader("x-api-key", "old")
            .addHeader("Range", "bytes=0-1023")
            .build()
        val authenticated = policy.authenticate(request, " test-key ")
        assertEquals(listOf("test-key"), authenticated.headers("x-api-key"))
        assertEquals(request.url, authenticated.url)
        assertEquals("bytes=0-1023", authenticated.header("Range"))
    }

    @Test
    fun rejectsForeignHostsPortsSchemesAndPaths() {
        listOf(
            "https://foreign.example.test:8443/Immich/api/assets",
            "https://photos.example.test/Immich/api/assets",
            "http://photos.example.test:8443/Immich/api/assets",
            "https://photos.example.test:8443/immich/api/assets",
            "https://photos.example.test:8443/Immich/api-other/assets",
            "https://photos.example.test:8443/Immich/api/../other",
            "https://user:pass@photos.example.test:8443/Immich/api/assets"
        ).forEach { url ->
            assertThrows(IOException::class.java) {
                policy.authenticate(Request.Builder().url(url).build(), "test-key")
            }
        }
    }

    @Test
    fun rejectsCredentialsInQueryAndInvalidKeys() {
        listOf("apiKey", "APIKEY", "x-api-key", "%61piKey").forEach { parameter ->
            assertThrows(IOException::class.java) {
                policy.authenticate(
                    Request.Builder()
                        .url("https://photos.example.test:8443/Immich/api/assets?$parameter=secret")
                        .build(),
                    "test-key"
                )
            }
        }
        val request = Request.Builder().url("https://photos.example.test:8443/Immich/api/assets").build()
        listOf("", "a b", "a\nb", "a\tb").forEach { key ->
            assertThrows(IOException::class.java) { policy.authenticate(request, key) }
        }
    }

    @Test
    fun rejectsUnsafeServerConfiguration() {
        listOf("ftp://photos.example.test", "https://user:pass@photos.example.test",
            "https://photos.example.test?a=b", "https://photos.example.test#fragment").forEach {
            assertNull(ImmichHttpsPolicy.validatedServer(it))
        }
        assertTrue(ImmichHttpsPolicy.validatedServer("https://photos.example.test") != null)
    }

    @Test
    fun acceptsExplicitHttpButRejectsSchemeAndAuthorityChanges() {
        val root = "http://photos.example.test:2283"
        val policy = ImmichHttpsPolicy(root)
        assertEquals(80, ImmichHttpsPolicy.validatedServer("http://photos.example.test")?.port)
        assertEquals("key", policy.authenticate(Request.Builder().url("$root/api/assets").build(), "key").header("x-api-key"))
        for (url in listOf("https://photos.example.test:2283/api/assets", "http://foreign.example.test:2283/api/assets", "http://photos.example.test:2284/api/assets")) {
            assertThrows(IOException::class.java) { policy.authenticate(Request.Builder().url(url).build(), "key") }
        }
    }

    @Test
    fun secureClientDoesNotFollowRedirects() {
        val client = ApiClientFactory.secureClient("https://photos.example.test", "test-key")
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
    }

    @Test
    fun secureClientRejectsForeignRequestBeforeNetworkAccess() {
        val client = ApiClientFactory.secureClient("https://photos.example.test", "test-key")
        val request = Request.Builder().url("https://foreign.example.test/api/assets").build()
        val exception = assertThrows(IOException::class.java) {
            client.newCall(request).execute().close()
        }
        assertEquals("Request rejected by Immich HTTPS policy", exception.message)
    }

    @Test
    fun rejectsObsoleteSessionBeforeNetworkAccess() {
        val client = ApiClientFactory.secureClient("https://photos.example.test", "test-key") { false }
        val request = Request.Builder().url("https://photos.example.test/api/assets").build()
        val exception = assertThrows(IOException::class.java) {
            client.newCall(request).execute().close()
        }
        assertEquals("Immich session is no longer active", exception.message)
    }

    @Test
    fun rejectsResponseWhenAccountChangedDuringRequest() {
        var current = true
        val client = ApiClientFactory.secureClient("https://photos.example.test", "test-key") { current }
            .newBuilder()
            .addInterceptor { chain ->
                current = false
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("old account response".toResponseBody())
                    .build()
            }
            .build()
        val request = Request.Builder().url("https://photos.example.test/api/assets").build()
        val exception = assertThrows(IOException::class.java) {
            client.newCall(request).execute().close()
        }
        assertEquals("Immich session is no longer active", exception.message)
    }

    @Test fun canonicalPrivateAndPublicServersRemainSupported() {
        val pairs = mapOf(
            " https://PHOTOS.example.test:443/ " to "https://photos.example.test/",
            "HTTPS://localhost:8443/Immich" to "https://localhost:8443/Immich",
            "https://nas" to "https://nas/",
            "https://192.168.1.20:65535/base-path/" to "https://192.168.1.20:65535/base-path/",
            "https://[::1]:8443" to "https://[::1]:8443/",
            "https://[fd00:0:0:0:0:0:0:1]/home~media" to "https://[fd00::1]/home~media",
            "https://xn--bcher-kva.example.test" to "https://xn--bcher-kva.example.test/",
            "https://photos.example.test:1/a_b/0.1" to "https://photos.example.test:1/a_b/0.1"
        )
        pairs.forEach { (raw, expected) ->
            assertEquals(raw, expected, ImmichHttpsPolicy.validatedServer(raw)?.toString())
        }
    }

    @Test fun rejectsAmbiguousRawAuthorityAndBasePathBeforeNormalization() {
        val host = "photos.example.test"
        val invalid = listOf(
            "https:$host", "https:/$host", "https:///$host", "https://\\$host",
            "https://@$host", "https://:@$host", "https://user@$host",
            "https://$host.", "https://$host..", "https://$host:", "https://$host:0",
            "https://$host:000443", "https://$host:+443", "https://$host:65536",
            "https://$host:999999999999", "https://$host:443:443",
            "https://$host/%2e", "https://$host/%252e%252e", "https://$host/a/../b",
            "https://$host/a/./b", "https://$host/a//b", "https://$host//",
            "https://$host/a%2fb", "https://$host/a%5cb", "https://$host/a;b",
            "https://$host/a\\b", "https://$host/?", "https://$host/#",
            "https://$host/\u0000", "https://$host/\n", "\thttps://$host", "https://$host\r",
            "https://pho\ntos.example.test", "https://pho%74os.example.test",
            "https://photos\u3002example.test", "https://bücher.example.test",
            "https://127.1", "https://2130706433", "https://0177.0.0.1",
            "https://0x7f.0.0.1", "https://256.0.0.1", "https://1.2.3.04",
            "https://[fe80::1%25eth0]", "https://[::1]junk", "https://::1",
            "https://[not-ip]", "https://[::1]:", "https://-bad.test", "https://bad-.test",
            "https://bad_name.test", "https://a..test", "https://" + "a".repeat(64) + ".test"
        )
        invalid.forEach { assertNull(it, ImmichHttpsPolicy.validatedServer(it)) }
    }

    @Test fun limitsRawInputAndKeyWithoutSilentlyDroppingControlCharacters() {
        val prefix = "https://photos.example.test/"
        assertTrue(ImmichHttpsPolicy.validatedServer(prefix + "a".repeat(2048-prefix.length)) != null)
        assertNull(ImmichHttpsPolicy.validatedServer(prefix + "a".repeat(2049-prefix.length)))
        for (c in 0..31) {
            assertNull(ImmichHttpsPolicy.validatedServer(prefix + c.toChar()))
            assertFalse(ImmichHttpsPolicy.validKey("key" + c.toChar()))
        }
        assertFalse(ImmichHttpsPolicy.validKey("key\u007f"))
        assertFalse(ImmichHttpsPolicy.validKey("key\u00a0"))
        assertTrue(ImmichHttpsPolicy.validKey("  " + "k".repeat(512) + "  "))
        assertFalse(ImmichHttpsPolicy.validKey("k".repeat(513)))
        assertFalse(ImmichHttpsPolicy.validKey(" ".repeat(1024) + "k"))
    }

    @Test fun rejectsEncodedPathAndAlternateHostBeforeDownstreamInterceptor() {
        var calls = 0
        val root = "https://photos.example.test:8443/Immich"
        val client = ApiClientFactory.secureClient(root,"synthetic-key").newBuilder()
            .addInterceptor { calls++; error("Rejected request reached downstream interceptor") }.build()
        val invalid = listOf(
            "$root/api/a%2Fb", "$root/api/a%5Cb", "$root/api/a%252Fb",
            "$root/api/%252e%252e/other", "$root/api/a;b", "$root/api//assets",
            "$root/api/a%00b", "$root/api/%61ssets", "$root/api/a%3fb",
            "$root/api/assets#fragment", "$root/api/assets?%2561piKey=secret",
            "$root/api/assets?api_key=secret", "$root/api/assets?access_token=secret",
            "$root/api/assets?token=secret", "$root/api/assets?x=1;apiKey=secret",
            "$root/api/assets?x%3BapiKey=secret",
            "$root/api/assets?path=" + "a".repeat(8192),
            "https://photos.example.test.:8443/Immich/api/assets"
        ).map { Request.Builder().url(it).build() } +
            Request.Builder().url("$root/api/assets").header("Host","other.example.test").build()
        invalid.forEach {
            assertThrows(IOException::class.java) { client.newCall(it).execute().close() }
        }
        assertEquals(0,calls)
    }

    @Test fun preservesLegitimateEncodedQueryValuesAndRange() {
        val url = okhttp3.HttpUrl.Builder().scheme("https").host("photos.example.test").port(8443)
            .addPathSegments("Immich/api/view/folder")
            .addQueryParameter("path", "/photos/2026/Grüße; 100%")
            .build()
        val request = Request.Builder().url(url).header("Range","bytes=100-199").build()
        val result = policy.authenticate(request,"key")
        assertEquals("/photos/2026/Grüße; 100%",result.url.queryParameter("path"))
        assertEquals("bytes=100-199",result.header("Range"))
        assertEquals("key",result.header("x-api-key"))
        val local = ImmichHttpsPolicy("https://[::1]:8443")
        assertEquals("key",local.authenticate(Request.Builder().url("https://[::1]:8443/api/assets").build(),"key").header("x-api-key"))
    }

    @Test fun invalidServerAndKeyNeverConstructVerifierClient() {
        val verifier = AmazonLoginVerifier { _, _ -> error("Invalid input reached client factory") }
        for (url in listOf("https://example.test/a%2fb","https://@example.test","https://example.test.","https://127.1")) {
            assertEquals(LoginVerification.INVALID_INPUT,verifier.verify(url,"key"))
        }
        assertEquals(LoginVerification.INVALID_INPUT,verifier.verify("https://example.test","x".repeat(513)))
    }

    @Test fun generatedDelimiterMatrixFailsClosed() {
        val root = "https://photos.example.test"
        val atoms = listOf("%2f","%2F","%5c","%5C","%25","%00","%2e","%3f","%40","%23","%3b","%0a","%0d","%09")
        for (a in atoms) for (b in atoms) {
            assertNull(ImmichHttpsPolicy.validatedServer("$root/base$a$b/path"))
            assertThrows(IOException::class.java) {
                ImmichHttpsPolicy(root).authenticate(Request.Builder().url("$root/api/a"+a+b+"z").build(),"key")
            }
        }
    }
}
