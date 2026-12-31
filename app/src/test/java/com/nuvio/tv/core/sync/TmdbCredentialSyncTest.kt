package com.nuvio.tv.core.sync

import com.nuvio.tv.core.tmdb.TmdbKeyTarget
import com.nuvio.tv.data.remote.supabase.SupabaseProviderCredential
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class TmdbCredentialSyncTest {
    private val key = "0123456789abcdef0123456789abcdef"

    private fun row(provider: String, value: String) = SupabaseProviderCredential(
        provider = provider,
        credentialJson = buildJsonObject { put("api_key", value) }
    )

    @Test fun missingIsNotAClear() {
        assertSame(TmdbRemoteCredential.Missing, tmdbRemoteCredential(listOf(row("mdblist", "other"))))
    }

    @Test fun clearTombstoneIsNotMissing() {
        assertSame(TmdbRemoteCredential.Cleared, tmdbRemoteCredential(listOf(row("tmdb", ""))))
    }

    @Test fun readsTmdbOnly() {
        val remote = tmdbRemoteCredential(listOf(row("debrid:torbox", "other"), row("TMDB", " $key ")))
        assertEquals(key, (remote as TmdbRemoteCredential.Present).key)
    }

    @Test(expected = IllegalStateException::class)
    fun invalidRemoteKeyDoesNotClearOrReplaceLocal() {
        tmdbRemoteCredential(listOf(row("tmdb", "invalid")))
    }

    @Test(expected = IllegalStateException::class)
    fun duplicateRowsRejected() {
        tmdbRemoteCredential(listOf(row("tmdb", key), row("TMDB", "")))
    }

    @Test fun onlyMissingRowsWithValidLocalKeysCanBeSeeded() {
        assertTrue(shouldSeedTmdbCredential(TmdbRemoteCredential.Missing, key))
        assertFalse(shouldSeedTmdbCredential(TmdbRemoteCredential.Missing, null))
        assertFalse(shouldSeedTmdbCredential(TmdbRemoteCredential.Missing, ""))
        assertFalse(shouldSeedTmdbCredential(TmdbRemoteCredential.Cleared, key))
        assertFalse(shouldSeedTmdbCredential(TmdbRemoteCredential.Present(key), key))
    }

    @Test fun uploadContainsOnlyTmdbAndUsesCorrectProfile() {
        val body = tmdbCredentialParams(3, key, "client-test")
        assertEquals("3", body.getValue("p_profile_id").jsonPrimitive.content)
        val rows = body.getValue("p_credentials").jsonArray
        assertEquals(1, rows.size)
        val row = rows.single().jsonObject
        assertEquals("tmdb", row.getValue("provider").jsonPrimitive.content)
        assertEquals(key, row.getValue("credential_json").jsonObject.getValue("api_key").jsonPrimitive.content)
        assertEquals("client-test", body.getValue("p_origin_client_id").jsonPrimitive.content)
    }

    @Test(expected = IllegalArgumentException::class)
    fun blankCannotBeUploaded() {
        tmdbCredentialParams(1, "", "client-test")
    }

    @Test fun localStorageSeparatesAccountProfileAndBackend() {
        val base = TmdbKeyTarget("a", 1, "https://api.nuvio.tv")
        assertNotEquals(base.filename(), base.copy(account = "b").filename())
        assertNotEquals(base.filename(), base.copy(profileId = 2).filename())
        assertNotEquals(base.filename(), base.copy(server = "https://example.invalid").filename())
        assertNotEquals(base.filename(), base.copy(account = null).filename())
        assertTrue(base.filename().endsWith("_p1"))
    }
}
