package dev.johnrinehart.fsend

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object AppPrefs {
    private const val PREFS_NAME = "fsend_server_auth"
    private const val KEY_CUSTOM_SERVER = "custom_server"
    private const val KEY_AUTO_ACCEPT = "auto_accept"
    private const val KEY_LOCAL_ONLY = "local_only"
    const val DEFAULT_SERVER = "fsend.johnrinehart.dev:443"

    fun loadServer(context: Context): String =
        prefs(context).getString(KEY_CUSTOM_SERVER, "").orEmpty().trim()

    fun saveServer(context: Context, server: String) {
        prefs(context).edit().putString(KEY_CUSTOM_SERVER, server.trim()).apply()
    }

    fun effectiveServer(context: Context): String = loadServer(context).ifEmpty { DEFAULT_SERVER }

    fun loadAutoAccept(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_ACCEPT, false)

    fun saveAutoAccept(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_ACCEPT, enabled).apply()
    }

    fun loadLocalOnly(context: Context): Boolean = prefs(context).getBoolean(KEY_LOCAL_ONLY, false)

    fun saveLocalOnly(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LOCAL_ONLY, enabled).apply()
    }

    internal fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}

internal object ServerAuthStore {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "fsend_server_auth_v1"
    private const val CIPHER_SPEC = "AES/GCM/NoPadding"
    private const val KEY_IV = "iv"
    private const val KEY_CIPHERTEXT = "ct"
    private const val GCM_TAG_BITS = 128
    private const val KEY_SIZE_BITS = 256
    private const val DEFAULT_HOST = "fsend.johnrinehart.dev"

    fun hasSavedPassword(context: Context): Boolean = load(context).isNotEmpty()

    fun resolveForTransfer(
        context: Context,
        typedPassword: String,
        serverOverride: String,
    ): String {
        val cleaned = trimTrailingNewlines(typedPassword)
        val defaultServer = isDefaultServer(serverOverride)
        return when {
            cleaned.isNotEmpty() -> {
                if (defaultServer) {
                    save(context, cleaned)
                }
                cleaned
            }
            defaultServer -> load(context)
            else -> ""
        }
    }

    fun importFromFileAndShred(context: Context, path: String): Boolean {
        val file = File(path)
        if (!file.isFile) {
            return false
        }
        return try {
            val rawBytes = file.readBytes()
            val secret = trimTrailingNewlines(String(rawBytes, StandardCharsets.UTF_8))
            val byteLen = rawBytes.size
            rawBytes.fill(0)
            runCatching {
                file.setWritable(true)
                file.writeBytes(ByteArray(byteLen))
            }
            file.delete()
            if (secret.isEmpty()) {
                false
            } else {
                save(context, secret)
                hasSavedPassword(context)
            }
        } catch (_: IOException) {
            file.delete()
            false
        }
    }

    fun save(context: Context, rawPassword: String) {
        val cleaned = trimTrailingNewlines(rawPassword)
        val prefs = AppPrefs.prefs(context)
        if (cleaned.isEmpty()) {
            prefs.edit().remove(KEY_IV).remove(KEY_CIPHERTEXT).apply()
            return
        }
        try {
            val cipher = Cipher.getInstance(CIPHER_SPEC)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val encrypted = cipher.doFinal(cleaned.toByteArray(StandardCharsets.UTF_8))
            prefs
                .edit()
                .putString(KEY_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putString(KEY_CIPHERTEXT, Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .apply()
        } catch (_: GeneralSecurityException) {
            prefs.edit().remove(KEY_IV).remove(KEY_CIPHERTEXT).apply()
        }
    }

    fun load(context: Context): String {
        val prefs = AppPrefs.prefs(context)
        val ivB64 = prefs.getString(KEY_IV, null)
        val ctB64 = prefs.getString(KEY_CIPHERTEXT, null)
        if (ivB64.isNullOrEmpty() || ctB64.isNullOrEmpty()) {
            return ""
        }
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val key = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (key == null) {
                ""
            } else {
                val iv = Base64.decode(ivB64, Base64.NO_WRAP)
                val ct = Base64.decode(ctB64, Base64.NO_WRAP)
                val cipher = Cipher.getInstance(CIPHER_SPEC)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                String(cipher.doFinal(ct), StandardCharsets.UTF_8)
            }
        } catch (_: GeneralSecurityException) {
            ""
        } catch (_: IllegalArgumentException) {
            ""
        } catch (_: IOException) {
            ""
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) {
            return existing
        }
        val spec =
            KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .build()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(spec)
        return generator.generateKey()
    }

    private fun isDefaultServer(serverOverride: String): Boolean {
        val addrPart = serverOverride.substringBefore(',').trim()
        if (addrPart.isEmpty()) {
            return true
        }
        val withScheme =
            if (addrPart.startsWith("http://") || addrPart.startsWith("https://")) {
                addrPart
            } else {
                "https://$addrPart"
            }
        val host = runCatching { URI(withScheme).host.orEmpty() }.getOrDefault("")
        return host.lowercase(Locale.ROOT) == DEFAULT_HOST
    }

    private fun trimTrailingNewlines(value: String): String = value.trimEnd {
        it == '\r' || it == '\n'
    }
}
