package nl.giejay.android.tv.immich.auth

import java.security.MessageDigest

/** Accept only the non-routable logical fixture and explicitly scoped test keys.
 * The allowlist contains digests, never the API keys. No production host support.
 */
internal class OfflineFixturePayload(private val allowed: Set<String> = emptySet()) {
    init { require(allowed.size <= 4 && allowed.all { it.matches(Regex("[0-9a-f]{64}")) }) }
    fun accepts(key: String): Boolean {
        if (allowed.isEmpty()) return key == "synthetic-only"
        if (!key.matches(Regex("[A-Za-z0-9]{16,128}"))) return false
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.US_ASCII))
        val encoded = digest.joinToString("") { "%02x".format(it.toInt() and 255) }
        return allowed.any { MessageDigest.isEqual(it.toByteArray(Charsets.US_ASCII),encoded.toByteArray(Charsets.US_ASCII)) }
    }
    fun decode(bytes: ByteArray): Pair<String,String>? {
        // The network controller always supplies a nonempty digest allowlist.
        // Its only accepted wire plaintext is the versioned format.
        if (allowed.isNotEmpty()) {
            val parsed = VersionedPairingPayload.decode(bytes) ?: return null
            if (parsed.server() != "https://fixture.invalid" || !accepts(parsed.key())) return null
            return parsed.server() to parsed.key()
        }
        // Historical in-process dummy vectors only. No fallback from strict mode.
        if (bytes.size !in 1..160 || bytes.any { it.toInt() !in 32..126 && it.toInt() != 10 }) return null
        val text = String(bytes,Charsets.US_ASCII)
        val fields = text.split('\n',limit=3)
        if (fields.size != 2 || fields[0] != "https://fixture.invalid" || !accepts(fields[1])) return null
        return fields[0] to fields[1]
    }
}
