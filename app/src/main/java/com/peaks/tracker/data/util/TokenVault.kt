package com.peaks.tracker.data.util

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Community JWT vault: AES-256-GCM with a key that never leaves the
 * Android Keystore. Replaces the deprecated alpha `security-crypto`
 * EncryptedSharedPreferences and its plaintext fallback.
 *
 * If the Keystore is unavailable the token is kept in memory for the
 * session only — it is never written to disk in plaintext.
 */
class TokenVault(context: Context) {

    private val appContext = context.applicationContext
    private val store: SharedPreferences =
        appContext.getSharedPreferences(STORE_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var memoryOnlyToken: String? = null

    fun get(): String? {
        memoryOnlyToken?.let { return it }
        val encoded = store.getString(KEY_CIPHERTEXT, null) ?: return null
        return try {
            val raw = Base64.decode(encoded, Base64.NO_WRAP)
            val iv = raw.copyOfRange(0, GCM_IV_BYTES)
            val ciphertext = raw.copyOfRange(GCM_IV_BYTES, raw.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            // Key invalidated (e.g. lock-screen change) or corrupt data:
            // drop the unreadable token; the user simply logs in again.
            Log.w(TAG, "Stored token unreadable; clearing it", e)
            store.edit().remove(KEY_CIPHERTEXT).apply()
            null
        }
    }

    fun put(token: String?) {
        if (token.isNullOrBlank()) {
            memoryOnlyToken = null
            store.edit().remove(KEY_CIPHERTEXT).apply()
            return
        }
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val combined = cipher.iv + cipher.doFinal(token.toByteArray(Charsets.UTF_8))
            store.edit()
                .putString(KEY_CIPHERTEXT, Base64.encodeToString(combined, Base64.NO_WRAP))
                .apply()
            memoryOnlyToken = null
        } catch (e: Exception) {
            // No plaintext fallback: session-only token.
            Log.w(TAG, "Keystore unavailable; token kept in memory only", e)
            memoryOnlyToken = token
            store.edit().remove(KEY_CIPHERTEXT).apply()
        }
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return it.secretKey
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val TAG = "TokenVault"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "peaks_community_token_key"
        private const val STORE_NAME = "peaks_token_vault"
        private const val KEY_CIPHERTEXT = "community_auth_token_enc"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}
