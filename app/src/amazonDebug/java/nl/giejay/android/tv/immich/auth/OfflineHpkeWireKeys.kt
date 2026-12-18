package nl.giejay.android.tv.immich.auth

import org.bouncycastle.util.encoders.Hex
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** RFC 5869 HKDF-SHA256, 32 byte output, separate protocol roles. Debug only. */
internal fun deriveWireKey(root: ByteArray, id: String, publicHex: String, role: String): ByteArray {
    require(root.size == 32 && id.matches(Regex("[0-9a-f]{32}")))
    require(publicHex.matches(Regex("04[0-9a-f]{128}")))
    require(role in setOf("hpke-psk", "cancel-request", "cancel-ack"))
    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
    val salt = Hex.decode(id)
    val prk = hmac(salt, root)
    return try {
        hmac(prk, "immich-tv-hpke-key-v2|$role|$id|$publicHex".toByteArray(Charsets.UTF_8) + byteArrayOf(1))
    } finally { prk.fill(0); salt.fill(0) }
}
