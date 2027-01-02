package com.loomis.stream.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore (AES-256-GCM) storage for cloud AI API credentials.
 * Keys are encrypted with a non-exportable Keystore key and stored only in app-private storage
 * (android:allowBackup="false"). Keys are never logged.
 */
class AiKeyVault(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val lock = Any()

    var openAiKey: String
        get() = read(KEY_OPENAI)
        set(value) { write(KEY_OPENAI, value.trim()) }

    var geminiKey: String
        get() = read(KEY_GEMINI)
        set(value) { write(KEY_GEMINI, value.trim()) }

    fun saveOpenAiKey(value: String): Boolean = write(KEY_OPENAI, value.trim())
    fun saveGeminiKey(value: String): Boolean = write(KEY_GEMINI, value.trim())

    fun hasOpenAiKey(): Boolean = openAiKey.isNotEmpty()
    fun hasGeminiKey(): Boolean = geminiKey.isNotEmpty()

    fun masked(raw: String): String = when {
        raw.isEmpty() -> "Not set"
        raw.length <= 8 -> "••••••••"
        else -> raw.take(4) + "••••" + raw.takeLast(4)
    }

    fun clearAll() = synchronized(lock) {
        prefs.edit().clear().apply()
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun write(name: String, value: String): Boolean = synchronized(lock) {
        if (value.isEmpty()) {
            prefs.edit().remove(name).apply()
            return@synchronized true
        }
        runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val iv = cipher.iv
            val ct = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + ct.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(ct, 0, combined, 1 + iv.size, ct.size)
            val enc = Base64.encodeToString(combined, Base64.NO_WRAP)
            prefs.edit().putString(name, enc).apply()
            true
        }.getOrDefault(false)
    }

    private fun read(name: String): String = synchronized(lock) {
        val enc = prefs.getString(name, null) ?: return@synchronized ""
        runCatching {
            val combined = Base64.decode(enc, Base64.NO_WRAP)
            if (combined.size < 14) return@runCatching ""
            val ivLen = combined[0].toInt() and 0xff
            if (ivLen < 12 || combined.size <= 1 + ivLen) return@runCatching ""
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val ct = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrDefault("")
    }

    private companion object {
        const val PREFS_NAME = "loomis_ai_vault"
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "loomis_ai_master_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_OPENAI = "openai_key"
        const val KEY_GEMINI = "gemini_key"
    }
}
