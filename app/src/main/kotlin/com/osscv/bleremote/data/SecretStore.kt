package com.osscv.bleremote.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps API keys encrypted with a key that never leaves the phone's secure storage. They
 * are not part of backups or exports.
 */
class SecretStore(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("secrets", Context.MODE_PRIVATE)

    fun write(name: String, value: String?) {
        if (value.isNullOrBlank()) {
            sp.edit { remove(name) }
            return
        }
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.iv + cipher.doFinal(value.trim().toByteArray())
        sp.edit { putString(name, Base64.encodeToString(sealed, Base64.NO_WRAP)) }
    }

    /** Null when nothing is stored, or it can no longer be read (then it must be entered again). */
    fun read(name: String): String? {
        val sealed = sp.getString(name, null)?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() } ?: return null
        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV_SIZE))
            String(cipher.doFinal(sealed, IV_SIZE, sealed.size - IV_SIZE))
        }.getOrNull()
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }

    companion object {
        const val CLOUD_KEY = "cloud_key"
        const val SYNC_PASSWORD = "sync_password"
        const val MCP_TOKEN = "mcp_token"

        /** The link to another phone, typed or pasted last. */
        const val JOIN_LINK = "join_link"
        private const val PROVIDER = "AndroidKeyStore"
        private const val ALIAS = "ble_remote_secrets"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val IV_SIZE = 12
    }
}
