package nl.giejay.android.tv.immich.api.util

import arrow.core.Either
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.mockito.Mockito.*
import retrofit2.Response
import nl.giejay.android.tv.immich.BuildConfig
import java.io.IOException

class AmazonPrivateErrorsTest {
    @Test fun serverBodyIsNotReadOrDisplayed() = runBlocking {
        assumeTrue(BuildConfig.AMAZON_BUILD)
        val body = mock(ResponseBody::class.java)
        val response = Response.error<String>(500, body)
        val result = ApiUtil.executeAPICall(200) { response }
        assertEquals(Either.Left("Immich request failed (HTTP 500)."), result)
        verify(body, never()).string()
        verify(body).close()
    }
    @Test fun exceptionMessageIsNotDisplayed() = runBlocking {
        assumeTrue(BuildConfig.AMAZON_BUILD)
        val result = ApiUtil.executeAPICall<String>(200) {
            throw IOException("https://private.example/api/assets/private-id?apiKey=synthetic-secret")
        }
        assertEquals(Either.Left(amazonApiFailure(null)), result)
    }
    @Test fun cancellationPropagates() = runBlocking {
        val cancellation = CancellationException("cancelled")
        try {
            ApiUtil.executeAPICall<String>(200) { throw cancellation }
            fail("Cancellation swallowed")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
    }
    @Test fun successRemainsUnchanged() = runBlocking {
        assertEquals(Either.Right("fixture"), ApiUtil.executeAPICall(200) { Response.success("fixture") })
    }
    @Test fun fixedMessagesCoverAuthRateLimitAndUnexpectedStatus() {
        assertEquals(amazonApiFailure(401), amazonApiFailure(403))
        assertTrue(amazonApiFailure(429).contains("later"))
        assertTrue(amazonApiFailure(503).contains("503"))
        assertEquals(amazonApiFailure(null), amazonApiFailure(200))
    }
}
