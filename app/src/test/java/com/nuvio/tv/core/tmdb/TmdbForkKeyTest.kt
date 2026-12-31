package com.nuvio.tv.core.tmdb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TmdbForkKeyTest {
    @Test
    fun acceptsOnlyV3HexKeyShape() {
        assertTrue(validTmdbApiKey("1234567890abcdef1234567890ABCDEF"))
        assertFalse(validTmdbApiKey(""))
        assertFalse(validTmdbApiKey("Bearer token"))
        assertFalse(validTmdbApiKey("1234567890abcdef1234567890ABCDE!"))
    }

    @Test
    fun onlyAddsKeyToOfficialHttpsTmdbHost() {
        val key = "1234567890abcdef1234567890ABCDEF"
        val request = okhttp3.Request.Builder()
            .url("https://api.themoviedb.org/3/movie/1?api_key=&language=en").build()
        val updated = withForkTmdbKey(request, key)
        assertEquals(key, updated.url.queryParameter("api_key"))
        assertEquals("en", updated.url.queryParameter("language"))
        assertEquals("", withForkTmdbKey(request, null).url.queryParameter("api_key"))
        listOf("http://api.themoviedb.org/3/movie/1", "https://example.invalid/3/movie/1",
            "https://api.themoviedb.org.example.invalid/3/movie/1").forEach { url ->
            assertNull(withForkTmdbKey(okhttp3.Request.Builder().url(url).build(), key).url.queryParameter("api_key"))
        }
    }
}
