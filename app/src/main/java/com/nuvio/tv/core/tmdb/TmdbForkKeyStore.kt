package com.nuvio.tv.core.tmdb

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.ServerConfiguration
import javax.inject.Provider
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

internal data class TmdbKeyTarget(val account: String?, val profileId: Int, val server: String) {
    fun filename(): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$server\u0000$account".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return "key_${digest}_p$profileId"
    }
}

// Not a data class: avoid accidentally including the credential in diagnostic toString().
internal class TmdbLocalCredential(val key: String?, val syncEnabled: Boolean)

/** Local secrets encrypted by Android Keystore; cloud consent is scoped to account/profile/device. */
@Singleton
class TmdbForkKeyStore @Inject constructor(
    @ApplicationContext context: Context,
    private val authManager: Provider<AuthManager>,
    private val profileManager: Provider<ProfileManager>,
    private val server: ServerConfiguration
) : ProfileScopedCredentialStore {
    private val legacy = AtomicFile(File(context.noBackupFilesDir, "fork_tmdb_key"))
    private val directory = File(context.noBackupFilesDir, "fork_tmdb_credentials")
    private val alias = "nuvio_fork_tmdb_api_key"
    private val cache = mutableMapOf<String, TmdbLocalCredential>()
    private val _revision = MutableStateFlow(0L)
    internal val revision = _revision.asStateFlow()

    internal fun currentTarget(): TmdbKeyTarget? {
        val profiles = profileManager.get()
        if (!profiles.activeProfileReady.value) return null
        val profile = profiles.activeProfileId.value
        return when (val auth = authManager.get().authState.value) {
            AuthState.Loading -> null
            AuthState.SignedOut -> TmdbKeyTarget(null, profile, server.backendUrl)
            is AuthState.FullAccount -> TmdbKeyTarget(auth.userId, profile, server.backendUrl)
        }
    }

    @Synchronized
    fun get(): String? = currentTarget()?.let { read(it).key }

    @Synchronized
    internal fun read(target: TmdbKeyTarget): TmdbLocalCredential {
        val name = target.filename()
        return cache.getOrPut(name) {
            val scoped = AtomicFile(File(directory, name))
            if (scoped.baseFile.exists() || File(directory, "$name.bak").exists()) {
                runCatching {
                    val json = JSONObject(decrypt(scoped))
                    TmdbLocalCredential(json.optString("key").takeIf(::validTmdbApiKey),
                        json.optBoolean("sync", false))
                }.getOrElse { TmdbLocalCredential(null, false) }
            } else {
                // Keep an older device-local key usable until the user explicitly migrates it.
                val old = runCatching { decrypt(legacy).takeIf(::validTmdbApiKey) }.getOrNull()
                TmdbLocalCredential(old, false)
            }
        }
    }

    @Synchronized
    internal fun write(target: TmdbKeyTarget, value: TmdbLocalCredential) {
        require(currentTarget() == target)
        require(value.key == null || validTmdbApiKey(value.key))
        check(directory.exists() || directory.mkdirs())
        val file = AtomicFile(File(directory, target.filename()))
        val payload = JSONObject().put("key", value.key ?: "").put("sync", value.syncEnabled)
        encrypt(file, payload.toString())
        // Once a scoped value is explicitly stored, the old device-global credential must not
        // become another account's key. Clearing the cache also drops legacy fallback values.
        legacy.delete()
        cache.clear()
        cache[target.filename()] = value
        _revision.value++
    }

    @Synchronized
    override fun removeProfile(profileId: Int) {
        directory.listFiles()?.filter {
            it.name.endsWith("_p$profileId") || it.name.endsWith("_p$profileId.bak") ||
                it.name.endsWith("_p$profileId.new")
        }?.forEach { it.delete() }
        legacy.delete()
        cache.clear()
        _revision.value++
    }

    @Synchronized
    override fun clearAllProfiles() {
        directory.deleteRecursively()
        legacy.delete()
        cache.clear()
        _revision.value++
    }

    private fun decrypt(file: AtomicFile): String {
        val bytes = file.readFully()
        require(bytes.size > 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8)
    }

    private fun encrypt(file: AtomicFile, value: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        check(cipher.iv.size == 12)
        val bytes = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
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
