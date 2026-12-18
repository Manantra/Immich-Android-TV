package nl.giejay.android.tv.immich.security

import javax.crypto.spec.SecretKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import org.junit.Assert.*
import org.junit.Test

class BoundCredentialCryptoTest {
    private val secret=SecretKeySpec(ByteArray(32){it.toByte()},"AES")
    private val server="https://photos.example.test:8443/immich"
    private val value="SyntheticKey_0123456789"
    @Test fun exactServerPortAndPathAreAuthenticated() {
        val blob=BoundCredentialCrypto.seal(secret,server,value)
        assertEquals(value,BoundCredentialCrypto.open(secret,server,blob))
        for (different in listOf("https://other.example.test:8443/immich","https://photos.example.test/immich",
            "https://photos.example.test:8443/other","https://photos.example.test:8443/immich/",
            "http://photos.example.test:8443/immich","HTTPS://photos.example.test:8443/immich",
            "$server?x=1","$server#fragment"))
            assertEquals("",BoundCredentialCrypto.open(secret,different,blob))
    }
    @Test fun randomNoncesAndTampering() {
        val first=BoundCredentialCrypto.seal(secret,server,value)
        val seen=HashSet<List<Byte>>()
        repeat(128) {
            val blob=BoundCredentialCrypto.seal(secret,server,value)
            assertTrue(seen.add(blob.take(12)))
            assertEquals(value,BoundCredentialCrypto.open(secret,server,blob))
        }
        for (i in first.indices) {
            val bad=first.clone();bad[i]=(bad[i].toInt() xor 1).toByte()
            assertEquals("",BoundCredentialCrypto.open(secret,server,bad))
        }
        for (i in 0 until first.size) assertEquals("",BoundCredentialCrypto.open(secret,server,first.copyOf(i)))
        assertEquals("",BoundCredentialCrypto.open(SecretKeySpec(ByteArray(32),"AES"),server,first))
    }
    @Test fun unboundLegacyCiphertextCannotBeAdopted() {
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,secret)
        val blob=c.iv+c.doFinal(value.toByteArray())
        assertEquals("",BoundCredentialCrypto.open(secret,server,blob))
    }
    @Test fun canonicalizationIncludesPathAndPort() {
        assertEquals(server,BoundCredentialCrypto.canonical(" HTTPS://PHOTOS.EXAMPLE.TEST:8443/immich/ "))
        assertNull(BoundCredentialCrypto.canonical("ftp://photos.example.test"))
        assertNull(BoundCredentialCrypto.canonical("https://user@photos.example.test"))
        assertNull(BoundCredentialCrypto.canonical("$server?token=x"))
        assertNull(BoundCredentialCrypto.canonical("$server#x"))
    }
}
