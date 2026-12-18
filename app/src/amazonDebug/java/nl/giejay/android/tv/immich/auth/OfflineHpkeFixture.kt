package nl.giejay.android.tv.immich.auth

import org.bouncycastle.crypto.AsymmetricCipherKeyPair
import org.bouncycastle.crypto.hpke.HPKE
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * Debug-only one-envelope HPKE PSK fixture. Not a transport, QR wire format,
 * real credential receiver, or production-ready protocol. No provider registration.
 */
internal class OfflineHpkeFixture(private val id: String) {
    internal class Envelope(val id: String, val enc: ByteArray, val ciphertext: ByteArray)
    internal class Sent(val envelope: Envelope, val comparisonCode: String)

    private val suite = HPKE(HPKE.mode_psk, HPKE.kem_P256_SHA256,
        HPKE.kdf_HKDF_SHA256, HPKE.aead_AES_GCM128)
    private var recipient: AsymmetricCipherKeyPair? = suite.generatePrivateKey()
    private var psk: ByteArray? = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private val info = "immich-tv-offline-hpke-fixture-v1|$id".toByteArray(Charsets.UTF_8)
    private val aad = "offline-fixture-v1|$id".toByteArray(Charsets.UTF_8)
    private val pskId = id.toByteArray(Charsets.UTF_8)
    private val label = "offline-fixture-confirm-v1".toByteArray(Charsets.UTF_8)
    private var failures = 0

    init { require(id.length in 1..128) }

    private fun code(bytes: ByteArray): String = try {
        val n = bytes.take(4).fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 255L) }
        String.format(Locale.ROOT, "%06d", n % 1_000_000L)
    } finally { bytes.fill(0) }

    @Synchronized fun simulateSender(): Sent? {
        val r = recipient ?: return null
        val secret = psk ?: return null
        val context = suite.SetupPSKS(r.public, info, secret, pskId)
        val plain = "synthetic-only".toByteArray(Charsets.UTF_8)
        return try {
            Sent(Envelope(id, context.encapsulation, context.seal(aad, plain)), code(context.export(label, 32)))
        } finally { plain.fill(0) }
    }

    @Synchronized fun openFixture(envelope: Envelope): String? {
        val r = recipient ?: return null
        val secret = psk ?: return null
        if (envelope.id != id || envelope.enc.size != 65 ||
            envelope.enc[0] != 4.toByte() || envelope.ciphertext.size != 30) return fail()
        return try {
            val context = suite.setupPSKR(envelope.enc.copyOf(), r, info, secret, pskId)
            val plain = context.open(aad, envelope.ciphertext.copyOf())
            val correct = try {
                MessageDigest.isEqual(plain, "synthetic-only".toByteArray(Charsets.UTF_8))
            } finally { plain.fill(0) }
            if (!correct) return fail()
            val comparison = code(context.export(label, 32))
            close()
            comparison
        } catch (_: Exception) { fail() }
    }

    private fun fail(): String? {
        failures++
        if (failures >= 3) close()
        return null
    }

    @Synchronized fun close() {
        psk?.fill(0)
        psk = null
        recipient = null
    }
}
