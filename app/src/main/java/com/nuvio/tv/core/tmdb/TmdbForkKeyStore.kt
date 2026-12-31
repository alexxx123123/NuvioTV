package com.nuvio.tv.core.tmdb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** Device-local credential, outside backups/sync, encrypted by Android Keystore. */
@Singleton
class TmdbForkKeyStore @Inject constructor(@ApplicationContext context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "fork_tmdb_key"))
    private val alias = "nuvio_fork_tmdb_api_key"
    private var loaded = false
    private var cached: String? = null

    @Synchronized
    fun get(): String? {
        if (!loaded) {
            cached = runCatching {
                val bytes = file.readFully()
                require(bytes.size > 12)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
                String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
                    .takeIf(::validTmdbApiKey)
            }.getOrNull()
            loaded = true
        }
        return cached
    }

    @Synchronized
    fun save(value: String) {
        val clean = value.trim()
        require(validTmdbApiKey(clean))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == 12)
        val bytes = cipher.iv + cipher.doFinal(clean.toByteArray(Charsets.UTF_8))
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
        cached = clean
        loaded = true
    }

    @Synchronized
    fun clear() {
        file.delete()
        cached = null
        loaded = true
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }
}

internal fun validTmdbApiKey(value: String): Boolean =
    value.length == 32 && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }


/** Do not transmit the local key to any other host or an insecure connection. */
internal fun withForkTmdbKey(request: okhttp3.Request, key: String?): okhttp3.Request {
    if (key == null || !validTmdbApiKey(key) || !request.url.isHttps ||
        request.url.host != "api.themoviedb.org") return request
    val url = request.url.newBuilder().setQueryParameter("api_key", key).build()
    return request.newBuilder().url(url).build()
}
