package nl.giejay.android.tv.immich.auth

import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.util.encoders.Hex
import java.util.Locale

/** Local synthetic sender only; offer never leaves the process. */
internal fun simulateWireSender(offer: String): Pair<String, String> {
    require(offer.matches(Regex("IMTV2\\.[0-9a-f]{32}\\.04[0-9a-f]{128}\\.[0-9a-f]{64}")))
    val f = offer.split('.')
    val id = f[1]
    val root = Hex.decode(f[3])
    val key = try { deriveWireKey(root, id, f[2], "hpke-psk") } finally { root.fill(0) }
    val suite = HPKE(HPKE.mode_psk, HPKE.kem_P256_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_AES_GCM128)
    val context = try {
        suite.SetupPSKS(suite.deserializePublicKey(Hex.decode(f[2])),
            "immich-tv-hpke-wire-v2|$id".toByteArray(), key, Hex.decode(id))
    } finally { key.fill(0) }
    val plain = "https://fixture.invalid\nsynthetic-only".toByteArray()
    val cipher = try { context.seal("immich-tv-hpke-envelope-v2|$id".toByteArray(), plain) }
        finally { plain.fill(0) }
    val material = context.export("immich-tv-hpke-confirm-v2".toByteArray(), 32)
    val code = try {
        val n = material.take(4).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 255L) }
        String.format(Locale.ROOT, "%06d", n % 1_000_000L)
    } finally { material.fill(0) }
    return "IMTV2.$id." + Hex.toHexString(context.encapsulation) + "." + Hex.toHexString(cipher) to code
}
