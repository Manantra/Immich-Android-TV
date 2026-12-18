package nl.giejay.android.tv.immich.auth

import nl.giejay.android.tv.immich.api.LoginVerification
import nl.giejay.android.tv.immich.auth.ExperimentalPhoneSession.State
import org.bouncycastle.crypto.AsymmetricCipherKeyPair
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.util.encoders.Hex
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Debug-only, fixture-only wire experiment; no transport or real credential access. */
internal class OfflineHpkeWireSession(
    private val id: String,
    secret: ByteArray,
    keyPair: AsymmetricCipherKeyPair,
    private val clock: () -> Long,
    verifyFixture: (String, String) -> LoginVerification = { _, _ -> LoginVerification.ACCEPTED },
    saveFixture: (String, String) -> Boolean = { _, _ -> true },
    private val payload: OfflineFixturePayload = OfflineFixturePayload(),
) {
    private val suite = HPKE(HPKE.mode_psk, HPKE.kem_P256_SHA256,
        HPKE.kdf_HKDF_SHA256, HPKE.aead_AES_GCM128)
    private var psk: ByteArray? = secret.copyOf()
    private var recipient: AsymmetricCipherKeyPair? = keyPair
    private val publicHex = Hex.toHexString(suite.serializePublicKey(keyPair.public))
    private val session = ExperimentalPhoneSession(id, clock, verifyFixture, saveFixture)
    private var failures = 0
    private var receiptKey: ByteArray? = null
    private var envelopeHash: String? = null
    private var terminalReceipt: String? = null
    private var disposed = false
    private var authenticatedTarget: String? = null

    @Synchronized fun pendingTarget(): String? =
        if (state() == State.PENDING) authenticatedTarget else null

    init {
        require(id.matches(Regex("[0-9a-f]{32}")) && secret.size == 32)
        require(publicHex.matches(Regex("04[0-9a-f]{128}")))
    }

    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8)
    private fun info() = bytes("immich-tv-hpke-wire-v2|$id")
    private fun aad() = bytes("immich-tv-hpke-envelope-v2|$id")

    @Synchronized fun offer(): String? {
        if (state() != State.WAITING) return null
        return psk?.let { "IMTV2.$id.$publicHex." + Hex.toHexString(it) }
    }

    fun remainingLifetimeMillis() = session.remainingLifetimeMillis()
    private fun withinLifetime() = remainingLifetimeMillis() > 0L

    @Synchronized fun state(): State = session.snapshot().also { current ->
        if (current != State.WAITING) recipient = null
        if (current != State.PENDING) authenticatedTarget = null
        if (!withinLifetime()) terminalReceipt = null
        when (current) {
            State.WAITING, State.PENDING, State.VERIFYING -> Unit
            State.COMMITTING -> {
                clearRoot()
                if (!withinLifetime()) clearReceiptKey()
            }
            else -> {
                val key = receiptKey
                val hash = envelopeHash
                try {
                    if (!disposed && withinLifetime() && key != null && hash != null &&
                        current in setOf(State.COMMITTED, State.REJECTED, State.STORAGE_FAILED, State.CANCELLED)) {
                        val tag = Mac.getInstance("HmacSHA256").apply {
                            init(SecretKeySpec(key, "HmacSHA256"))
                        }.doFinal(bytes("immich-tv-hpke-terminal-receipt-v2|$id|$hash|${current.name}"))
                        try {
                            terminalReceipt = "IMTV2R.$id.$hash.${current.name}." + Hex.toHexString(tag)
                        } finally { tag.fill(0) }
                    }
                } finally {
                    clearRoot()
                    clearReceiptKey()
                }
            }
        }
    }

    @Synchronized fun receipt(): String? {
        state()
        return terminalReceipt
    }

    private fun clearRoot() {
        psk?.fill(0)
        psk = null
        recipient = null
    }

    private fun clearReceiptKey() {
        receiptKey?.fill(0)
        receiptKey = null
        envelopeHash = null
    }

    private fun clear() {
        clearRoot()
        clearReceiptKey()
    }

    private fun fail(): String? {
        if (++failures >= 3) { session.cancelLocal(); clear() }
        return null
    }

    @Synchronized fun receive(wire: String): String? {
        if (state() != State.WAITING) return null
        val r = recipient ?: return null
        val secret = psk ?: return null
        if (wire.length !in 204..4300) return fail()
        val f = wire.split('.', limit = 5)
        if (f.size != 4 || f[0] != "IMTV2" || f[1] != id ||
            !f[2].matches(Regex("04[0-9a-f]{128}")) ||
            f[3].length !in 34..4130 || f[3].length % 2 != 0 ||
            !f[3].matches(Regex("[0-9a-f]+"))
        ) return fail()
        return try {
            val hpkeKey = deriveWireKey(secret, id, publicHex, "hpke-psk")
            val ctx = try {
                suite.setupPSKR(Hex.decode(f[2]), r, info(), hpkeKey, Hex.decode(id))
            } finally { hpkeKey.fill(0) }
            val plain = ctx.open(aad(), Hex.decode(f[3]))
            val credentials = try { payload.decode(plain) } finally { plain.fill(0) }
                ?: return fail()
            val b = ctx.export(bytes("immich-tv-hpke-confirm-v2"), 32)
            val code = try {
                val n = b.take(4).fold(0L) { acc, x -> (acc shl 8) or (x.toLong() and 255L) }
                String.format(Locale.ROOT, "%06d", n % 1_000_000L)
            } finally { b.fill(0) }
            val receiptMaterial = ctx.export(bytes("immich-tv-hpke-terminal-receipt-v2"), 32)
            val hash = Hex.toHexString(MessageDigest.getInstance("SHA-256").digest(bytes(wire)))
            if (!session.receiveAuthenticated(id, credentials.first, credentials.second, code)) {
                receiptMaterial.fill(0)
                state(); return null
            }
            authenticatedTarget = credentials.first
            receiptKey = receiptMaterial
            envelopeHash = hash
            recipient = null
            code
        } catch (_: Exception) { fail() }
    }

    private fun mac(secret: ByteArray, domain: String): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
            .doFinal(bytes("$domain|$id|$publicHex"))

    @Synchronized fun cancelRemote(wire: String): String? {
        if (state() !in setOf(State.WAITING, State.PENDING, State.VERIFYING)) return null
        val secret = psk ?: return null
        if (wire.length != 104) return null
        val f = wire.split('.', limit = 4)
        if (f.size != 3 || f[0] != "IMTV2C" || f[1] != id ||
            !f[2].matches(Regex("[0-9a-f]{64}"))) return null
        val received = Hex.decode(f[2])
        val requestKey = deriveWireKey(secret, id, publicHex, "cancel-request")
        val expected = try { mac(requestKey, "immich-tv-hpke-cancel-v2") }
            finally { requestKey.fill(0) }
        val ok = try { MessageDigest.isEqual(received, expected) }
            finally { received.fill(0); expected.fill(0) }
        if (!ok) return null
        val ackKey = deriveWireKey(secret, id, publicHex, "cancel-ack")
        val ack = try { mac(ackKey, "immich-tv-hpke-cancel-ack-v2") }
            finally { ackKey.fill(0) }
        return try {
            if (!session.cancelAuthenticated(id)) { state(); return null }
            "IMTV2A.$id." + Hex.toHexString(ack)
        } finally { ack.fill(0); state() }
    }

    // Never hold the wrapper monitor while verifier or storage callback runs.
    // The inner session owns the atomic commit/cancel linearization point.
    fun confirmLocal(code: String): State {
        val current = state()
        if (current != State.PENDING) return current
        session.confirmLocally(code)
        return state()
    }

    @Synchronized fun cancelLocal(): Boolean = session.cancelLocal().also { state() }

    /** View lifetime ended: cancel pre-commit; discard even cached receipts.
     * A claimed commit may still finish, but no receipt is emitted after disposal. */
    @Synchronized fun dispose() {
        disposed = true
        session.cancelLocal()
        clear()
        terminalReceipt = null
    }

    /** Debug test observation only; never returns actual key material. */
    @Synchronized internal fun retainsMaterial(): Boolean =
        psk != null || recipient != null || receiptKey != null ||
            envelopeHash != null || terminalReceipt != null


    companion object {
        fun create(clock: () -> Long): OfflineHpkeWireSession =
            createBound(clock, { _, _ -> LoginVerification.ACCEPTED }, { _, _ -> true })

        internal fun createBound(clock: () -> Long,
            verify: (String, String) -> LoginVerification,
            save: (String, String) -> Boolean,
            payload: OfflineFixturePayload = OfflineFixturePayload(),
        ): OfflineHpkeWireSession {
            val random = SecureRandom()
            val id = ByteArray(16).also(random::nextBytes)
            val secret = ByteArray(32).also(random::nextBytes)
            val suite = HPKE(HPKE.mode_psk, HPKE.kem_P256_SHA256,
                HPKE.kdf_HKDF_SHA256, HPKE.aead_AES_GCM128)
            return try { OfflineHpkeWireSession(Hex.toHexString(id), secret, suite.generatePrivateKey(), clock, verify, save, payload) }
            finally { secret.fill(0) }
        }
    }
}
