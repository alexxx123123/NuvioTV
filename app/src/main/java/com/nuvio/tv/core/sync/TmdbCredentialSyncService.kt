package com.nuvio.tv.core.sync

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tmdb.TmdbForkKeyStore
import com.nuvio.tv.core.tmdb.TmdbKeyTarget
import com.nuvio.tv.core.tmdb.TmdbLocalCredential
import com.nuvio.tv.core.tmdb.validTmdbApiKey
import com.nuvio.tv.data.remote.supabase.SupabaseProviderCredential
import com.nuvio.tv.domain.model.ServerConfiguration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private const val TMDB_PROVIDER = "tmdb"
private const val TMDB_FIELD = "api_key"

data class TmdbCredentialUiState(
    val configured: Boolean = false,
    val syncEnabled: Boolean = false,
    val syncAvailable: Boolean = false,
    val ready: Boolean = false
)

internal sealed interface TmdbRemoteCredential {
    data object Missing : TmdbRemoteCredential
    data object Cleared : TmdbRemoteCredential
    class Present(val key: String) : TmdbRemoteCredential
}

internal fun tmdbRemoteCredential(rows: List<SupabaseProviderCredential>): TmdbRemoteCredential {
    val matching = rows.filter { it.provider.equals(TMDB_PROVIDER, ignoreCase = true) }
    if (matching.isEmpty()) return TmdbRemoteCredential.Missing
    check(matching.size == 1) { "Unexpected TMDB credential response" }
    val value = matching.single().credentialJson[TMDB_FIELD] as? JsonPrimitive
    check(value != null && value.isString) { "Invalid TMDB credential response" }
    val key = value.content.trim()
    if (key.isEmpty()) return TmdbRemoteCredential.Cleared
    check(validTmdbApiKey(key)) { "Unsupported TMDB credential format" }
    return TmdbRemoteCredential.Present(key)
}

internal fun shouldSeedTmdbCredential(remote: TmdbRemoteCredential, localKey: String?): Boolean =
    remote === TmdbRemoteCredential.Missing && localKey != null && validTmdbApiKey(localKey)

internal fun tmdbCredentialParams(profileId: Int, key: String, clientId: String): JsonObject {
    require(validTmdbApiKey(key))
    return buildJsonObject {
        put("p_profile_id", profileId)
        put("p_credentials", buildJsonArray {
            addJsonObject {
                put("provider", TMDB_PROVIDER)
                put("credential_json", buildJsonObject { put(TMDB_FIELD, key) })
            }
        })
        put("p_origin_client_id", clientId)
    }
}

/**
 * Fork-only adapter to Nuvio's existing provider credential RPCs. Uses a dedicated, no-cache,
 * no-logging client and a token pinned to the selected account so account switches cannot send a
 * previous account's key with the new account's session. Other provider rows are never written.
 */
@Singleton
class TmdbCredentialSyncService @Inject constructor(
    private val store: TmdbForkKeyStore,
    private val auth: AuthManager,
    private val profiles: ProfileManager,
    private val server: ServerConfiguration,
    private val identity: SyncClientIdentity
) {
    private val mutex = Mutex()
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scheduledPull: Job? = null
    private var scheduledTarget: TmdbKeyTarget? = null
    private val json = Json { ignoreUnknownKeys = true }
    private val http by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    val state = combine(auth.authState, profiles.activeProfileId, profiles.activeProfileReady, store.revision) { _, _, _, _ ->
        val target = store.currentTarget()
        val local = target?.let(store::read)
        TmdbCredentialUiState(
            configured = local?.key != null,
            syncEnabled = local?.syncEnabled == true,
            syncAvailable = target?.account != null && supportedServer(),
            ready = target != null
        )
    }

    private fun supportedServer(): Boolean =
        BuildConfig.FORK_BUILD && !server.isCustom && server.isSecure

    private fun cloudAvailable(target: TmdbKeyTarget): Boolean =
        supportedServer() && target.account != null

    private fun requireTarget(target: TmdbKeyTarget) {
        check(store.currentTarget() == target) { "TMDB credential target changed" }
    }

    private fun target(): TmdbKeyTarget =
        checkNotNull(store.currentTarget()) { "Wait for the active profile" }

    // Invoked by the existing startup/foreground/realtime provider credential sync.
    @Synchronized
    fun requestPull(profileId: Int) {
        if (!supportedServer()) return
        val target = store.currentTarget() ?: return
        if (target.profileId != profileId || !cloudAvailable(target) || !store.read(target).syncEnabled) return
        if (scheduledPull?.isActive == true && scheduledTarget == target) return
        scheduledPull?.cancel()
        scheduledTarget = target
        scheduledPull = background.launch { syncFromRemote(profileId) }
    }

    private suspend fun syncFromRemote(profileId: Int) = withContext(Dispatchers.IO) {
        if (!supportedServer()) return@withContext
        mutex.withLock {
            val target = store.currentTarget() ?: return@withLock
            if (target.profileId != profileId || !cloudAvailable(target) || !store.read(target).syncEnabled) {
                return@withLock
            }
            try {
                pullOrSeed(target)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Offline/auth/backend failure: keep the local key and retry on the next sync.
                // Do not log exceptions containing server responses or credential payloads.
            }
        }
    }

    suspend fun setEnabled(enabled: Boolean): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val target = target()
            check(!enabled || cloudAvailable(target))
            val local = store.read(target)
            store.write(target, TmdbLocalCredential(local.key, enabled))
            if (!enabled) return@withLock true
            try {
                pullOrSeed(target)
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
    }

    suspend fun save(value: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val target = target()
            val key = value.trim()
            require(validTmdbApiKey(key))
            val local = store.read(target)
            if (!local.syncEnabled || !cloudAvailable(target)) {
                store.write(target, TmdbLocalCredential(key, false))
                return@withLock true
            }
            // Only an explicit Save is allowed to overwrite a remote row. Persist the local key
            // with sync paused first: failed/cancelled uploads must not lose that explicit edit.
            store.write(target, TmdbLocalCredential(key, false))
            try {
                rpc(target, "sync_push_provider_credentials", tmdbCredentialParams(target.profileId, key, identity.currentClientId()))
                requireTarget(target)
                store.write(target, TmdbLocalCredential(key, true))
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
    }

    // Removing from this TV is deliberately not a cloud deletion.
    suspend fun removeLocal() = withContext(Dispatchers.IO) {
        mutex.withLock { store.write(target(), TmdbLocalCredential(null, false)) }
    }

    private suspend fun pullOrSeed(target: TmdbKeyTarget) {
        requireTarget(target)
        val local = store.read(target)
        if (!local.syncEnabled) return
        var remote = pull(target)
        requireTarget(target)
        val localKey = local.key
        if (shouldSeedTmdbCredential(remote, localKey) && localKey != null) {
            // Insert if absent, never overwrite an existing key or a clear tombstone.
            rpc(target, "sync_seed_provider_credentials", tmdbCredentialParams(target.profileId, localKey, identity.currentClientId()))
            remote = pull(target)
            check(remote !== TmdbRemoteCredential.Missing) { "TMDB seed not confirmed" }
        }
        requireTarget(target)
        when (remote) {
            TmdbRemoteCredential.Missing -> Unit
            TmdbRemoteCredential.Cleared -> if (local.key != null) {
                store.write(target, TmdbLocalCredential(null, true))
            }
            is TmdbRemoteCredential.Present -> if (remote.key != local.key) {
                store.write(target, TmdbLocalCredential(remote.key, true))
            }
        }
    }

    private suspend fun pull(target: TmdbKeyTarget): TmdbRemoteCredential {
        val result = rpc(target, "sync_pull_provider_credentials", buildJsonObject {
            put("p_profile_id", target.profileId)
        })
        return tmdbRemoteCredential(json.decodeFromString<List<SupabaseProviderCredential>>(result))
    }

    private suspend fun rpc(target: TmdbKeyTarget, method: String, body: JsonObject): String {
        requireTarget(target)
        check(cloudAvailable(target))
        val token = checkNotNull(auth.hostedAccessToken(checkNotNull(target.account))) { "Nuvio session unavailable" }
        val request = Request.Builder()
            .url(server.backendUrl.trimEnd('/') + "/rest/v1/rpc/" + method)
            .header("apikey", server.publishableKey)
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        // The caller is already on Dispatchers.IO; token is captured before sending.
        http.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "TMDB credential RPC failed: HTTP ${response.code}" }
            return response.body?.string().orEmpty()
        }
    }
}
