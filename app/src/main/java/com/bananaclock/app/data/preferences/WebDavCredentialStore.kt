package com.bananaclock.app.data.preferences

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WebDavCredentialStore @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("webdav_secure", Context.MODE_PRIVATE)
    private val alias = "BananaClock.WebDavCredential"

    fun save(password: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ciphertext = cipher.doFinal(password.toByteArray())
        val encrypted = ByteBuffer.allocate(4 + cipher.iv.size + ciphertext.size).apply {
            putInt(cipher.iv.size); put(cipher.iv); put(ciphertext)
        }.array()
        prefs.edit().putString("password", Base64.encodeToString(encrypted, Base64.NO_WRAP)).apply()
    }
    fun read(): String? = prefs.getString("password", null)?.let { encoded ->
        runCatching {
            val bytes = Base64.decode(encoded, Base64.NO_WRAP); val buffer = ByteBuffer.wrap(bytes); val iv = ByteArray(buffer.int); buffer.get(iv); val ciphertext = ByteArray(buffer.remaining()); buffer.get(ciphertext)
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }.doFinal(ciphertext).toString(Charsets.UTF_8)
        }.getOrNull()
    }
    fun clear() { prefs.edit().remove("password").apply() }
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(alias)) {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec); generateKey() }
        }
        return (store.getEntry(alias, null) as KeyStore.SecretKeyEntry).secretKey
    }
}
