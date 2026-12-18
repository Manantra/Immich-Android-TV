package nl.giejay.android.tv.immich.auth
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
class OfflineFixturePayloadTest {
    private val key = "syntheticFixtureKey123456789"
    private val hash = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
    private val payload = OfflineFixturePayload(setOf(hash))
    private fun data(host:String="https://fixture.invalid", value:String=key) = "IMTV-PAYLOAD-1\n$host\n$value".toByteArray()
    @Test fun exactAllowlistedKeyAccepted() { assertEquals("https://fixture.invalid" to key,payload.decode(data())) }
    @Test fun unknownKeyAndDummyRejected() { assertNull(payload.decode(data(value=key+"x")));assertNull(payload.decode(data(value="synthetic-only"))) }
    @Test fun foreignHostRejected() { assertNull(payload.decode(data(host="https://example.invalid")));assertNull(payload.decode(data(host="http://fixture.invalid"))) }
    @Test fun malformedBytesRejected() { assertNull(payload.decode(data(value=key+"\n")));assertNull(payload.decode(data(value=key+" ")));assertNull(payload.decode(byteArrayOf(-1)));assertNull(payload.decode(ByteArray(161))) }
    @Test fun strictModeHasNoLegacyFallback() {
        assertNull(payload.decode("https://fixture.invalid\n$key".toByteArray()))
        assertNull(payload.decode("IMTV-PAYLOAD-2\nhttps://fixture.invalid\n$key".toByteArray()))
        assertNull(payload.decode("IMTV-PAYLOAD-1\r\nhttps://fixture.invalid\n$key".toByteArray()))
        assertNull(payload.decode("IMTV-PAYLOAD-1\nhttps://fixture.invalid/\n$key".toByteArray()))
    }
    @Test fun defaultRemainsFixedDummy() { assertNotNull(OfflineFixturePayload().decode("https://fixture.invalid\nsynthetic-only".toByteArray()));assertNull(OfflineFixturePayload().decode(data())) }
}
