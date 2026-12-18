package nl.giejay.android.tv.immich.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import nl.giejay.android.tv.immich.api.ImmichHttpsPolicy
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** v2 authenticates the complete canonical server (including port and base path). */
internal object BoundCredentialCrypto {
    private const val PREFIX = "immich-tv/amazon-credential/v2\u0000"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    fun canonical(server: String): String? =
        ImmichHttpsPolicy.validatedServer(server)?.toString()?.trimEnd('/')
    private fun aad(server: String): ByteArray {
        require(server == canonical(server))
        return (PREFIX + server).toByteArray(Charsets.UTF_8)
    }
    fun seal(key: SecretKey, server: String, plaintext: String): ByteArray {
        require(ImmichHttpsPolicy.validKey(plaintext) && plaintext == plaintext.trim())
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE,key)
        require(cipher.iv.size == 12)
        cipher.updateAAD(aad(server))
        val bytes = plaintext.toByteArray(Charsets.UTF_8)
        return try { cipher.iv + cipher.doFinal(bytes) } finally { bytes.fill(0) }
    }
    fun open(key: SecretKey,server: String,combined: ByteArray): String {
        if (combined.size !in 29..(28 + ImmichHttpsPolicy.MAX_KEY_LENGTH)) return ""
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,combined,0,12))
            cipher.updateAAD(aad(server))
            val bytes=cipher.doFinal(combined,12,combined.size-12)
            try {
                String(bytes,Charsets.UTF_8).takeIf { it==it.trim() && ImmichHttpsPolicy.validKey(it) }.orEmpty()
            } finally { bytes.fill(0) }
        } catch (_: Exception) { "" }
    }
}

/** Separate alias prevents the old unbound cipher from creating a valid v2 record. */
internal object AmazonBoundApiKeyCipher {
    private const val STORE="AndroidKeyStore"
    private const val ALIAS="immich_api_key_bound_v2"
    private const val PREFIX="v2:"
    private const val MAX_STORED_LENGTH = 3 + 4 * ((28 + ImmichHttpsPolicy.MAX_KEY_LENGTH + 2) / 3)
    fun isBound(stored: String)=stored.startsWith(PREFIX)
    fun encrypt(server: String,plaintext: String): String = try {
        PREFIX + Base64.encodeToString(BoundCredentialCrypto.seal(createKey(),server,plaintext),Base64.NO_WRAP)
    } catch (_: Exception) { "" }
    fun decrypt(server: String,stored: String): String {
        if (stored.length > MAX_STORED_LENGTH || !isBound(stored) || server!=BoundCredentialCrypto.canonical(server)) return ""
        return try {
            val key=existingKey() ?: return ""
            val bytes=Base64.decode(stored.removePrefix(PREFIX),Base64.NO_WRAP)
            BoundCredentialCrypto.open(key,server,bytes)
        } catch (_: Exception) { "" }
    }
    @Synchronized private fun existingKey(): SecretKey? =
        KeyStore.getInstance(STORE).apply { load(null) }.getKey(ALIAS,null) as? SecretKey
    @Synchronized private fun createKey(): SecretKey = existingKey() ?: KeyGenerator
        .getInstance(KeyProperties.KEY_ALGORITHM_AES,STORE)
        .apply { init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build()) }.generateKey()
}
