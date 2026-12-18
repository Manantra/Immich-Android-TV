package nl.giejay.android.tv.immich.security

import android.content.SharedPreferences
import nl.giejay.android.tv.immich.api.ImmichHttpsPolicy

internal enum class AmazonRecoveryStatus { NONE, REAUTH_REQUIRED, STORAGE_FAILED }

/** Persist the host and encrypted key in one transaction, never as independent writes. */
internal class AmazonCredentialStore(
    private val preferences: SharedPreferences,
    private val hostPreference: String,
    private val keyPreference: String,
    private val encrypt: (String, String) -> String = AmazonBoundApiKeyCipher::encrypt,
    private val resetSelectionKeys: Set<String> = emptySet(),
    private val decrypt: (String, String) -> String = AmazonBoundApiKeyCipher::decrypt
) {
    private val recoveryPreference = keyPreference + "_reauth_required_v2"

    fun save(server: String, key: String): Boolean {
        val normalized = BoundCredentialCrypto.canonical(server)
        if (normalized == null || !ImmichHttpsPolicy.validKey(key)) return false
        val encrypted = encrypt(normalized,key.trim())
        return AmazonBoundApiKeyCipher.isBound(encrypted) &&
            writePair(normalized, encrypted)
    }

    private fun writePair(host: String, encrypted: String): Boolean = synchronized(preferences) {
        val previous = snapshot()
        val previousRecovery = preferences.all[recoveryPreference] as? String
        val selections = resetSelectionKeys.associateWith { preferences.getStringSet(it, null)?.toSet() }
        val editor = preferences.edit().putString(hostPreference, host).putString(keyPreference, encrypted)
        resetSelectionKeys.forEach { editor.remove(it) }
        if (previousRecovery != null) editor.remove(recoveryPreference)
        val written = editor.commit()
        if (!written) {
            val rollback = preferences.edit()
                .putString(hostPreference, previous.first)
                .putString(keyPreference, previous.second)
            selections.forEach { (key, values) ->
                if (values == null) rollback.remove(key) else rollback.putStringSet(key, values)
            }
            if (previousRecovery != null) rollback.putString(recoveryPreference, previousRecovery)
            rollback.commit()
        }
        written
    }

    fun clear(): Boolean = writePair("", "")

    // Never decrypt/adopt a legacy record: its host was not authenticated.
    // The marker is written in the same commit as the removal of the old pair.
    fun recoverAtStartup(): AmazonRecoveryStatus = synchronized(preferences) {
        val (host,stored) = snapshot()
        if (!AmazonBoundApiKeyCipher.isBound(stored) && (stored.isNotEmpty() || host.isNotEmpty())) {
            val editor = preferences.edit().putString(hostPreference, "").putString(keyPreference, "")
                .putString(recoveryPreference, "required")
            resetSelectionKeys.forEach { editor.remove(it) }
            return@synchronized if (editor.commit()) AmazonRecoveryStatus.REAUTH_REQUIRED
                else AmazonRecoveryStatus.STORAGE_FAILED
        }
        // A v2 record that cannot be authenticated must not be used, but the
        // Keystore may be temporarily unavailable. Preserve it until explicit replacement.
        if (stored.isNotEmpty() && readKey(host to stored).isEmpty()) return@synchronized AmazonRecoveryStatus.REAUTH_REQUIRED
        if (preferences.all[recoveryPreference] == "required") AmazonRecoveryStatus.REAUTH_REQUIRED
        else AmazonRecoveryStatus.NONE
    }

    // Kept for older callers/tests; never silently adopts the legacy pair.
    fun discardLegacy() = recoverAtStartup() != AmazonRecoveryStatus.STORAGE_FAILED

    fun readKey(): String = readKey(snapshot())

    private fun readKey(pair: Pair<String,String>): String {
        if (!AmazonBoundApiKeyCipher.isBound(pair.second) ||
            pair.first != BoundCredentialCrypto.canonical(pair.first)) return ""
        return decrypt(pair.first,pair.second).takeIf { ImmichHttpsPolicy.validKey(it) }.orEmpty()
    }

    private fun snapshot(): Pair<String, String> {
        val values = preferences.all
        return (values[hostPreference] as? String).orEmpty() to
            (values[keyPreference] as? String).orEmpty()
    }

    /** Reject a client with mixed or obsolete credentials before it can send a request. */
    fun sessionGuard(server: String, key: String): AmazonSessionGuard {
        val original = snapshot()
        val keyMatches = ImmichHttpsPolicy.validKey(key) && readKey(original) == key.trim()
        val valid = AmazonBoundApiKeyCipher.isBound(original.second) && original.first == server && keyMatches
        return AmazonSessionGuard(preferences) { valid && snapshot() == original }
    }
}
