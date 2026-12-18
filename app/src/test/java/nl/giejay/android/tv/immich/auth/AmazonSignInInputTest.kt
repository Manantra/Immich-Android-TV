package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmazonSignInInputTest {
    private val server = "https://immich.example.org"

    @Test fun distinguishesMissingAndInvalidServer() {
        assertEquals(R.string.enter_server_url, amazonSignInInputError(" ", "key"))
        assertEquals(R.string.enter_valid_server_url, amazonSignInInputError("ftp://immich.example.org", "key"))
    }

    @Test fun distinguishesMissingAndInvalidKey() {
        assertEquals(R.string.amazon_enter_api_key, amazonSignInInputError(server, " "))
        assertEquals(R.string.amazon_invalid_api_key, amazonSignInInputError(server, "key with spaces"))
        assertEquals(R.string.amazon_invalid_api_key, amazonSignInInputError(server, "k".repeat(513)))
    }

    @Test fun acceptsValidInput() {
        assertNull(amazonSignInInputError(server, "synthetic-key"))
        assertNull(amazonSignInInputError("http://immich.example.org", "synthetic-key"))
    }
}
