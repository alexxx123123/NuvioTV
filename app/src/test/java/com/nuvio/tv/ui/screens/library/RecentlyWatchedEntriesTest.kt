package com.nuvio.tv.ui.screens.library

import com.nuvio.tv.domain.model.LibraryEntry
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentlyWatchedEntriesTest {
    @Test
    fun completedMoviesAndIndividualEpisodesAppearNewestFirst() {
        val watched = listOf(
            WatchedItem("movie", "movie", "Movie", watchedAt = 20),
            WatchedItem("show", "series", "Show", 1, 1, 10),
            WatchedItem("show", "series", "Show", 1, 2, 30)
        )
        val rows = recentlyWatchedEntries(watched, emptyList())
        assertEquals(listOf(30L, 20L, 10L), rows.map { it.watchedAt })
        assertEquals(listOf(2, null, 1), rows.map { it.episode })
        assertTrue(rows.all { it.completed })
    }

    @Test
    fun newerPartialRewatchSupersedesOldCompletion() {
        val rows = recentlyWatchedEntries(
            listOf(WatchedItem("movie", "movie", "Movie", watchedAt = 10)),
            listOf(progress(20, 50))
        )
        assertEquals(1, rows.size)
        assertFalse(rows.single().completed)
        assertEquals(50, rows.single().percent)
    }

    @Test
    fun completedHistoryWinsTimestampTieAndZeroProgressIsExcluded() {
        val rows = recentlyWatchedEntries(
            listOf(WatchedItem("movie", "movie", "Movie", watchedAt = 10)),
            listOf(progress(10, 50), progress(30, 0).copy(contentId = "other"))
        )
        assertEquals(1, rows.size)
        assertTrue(rows.single().completed)
    }

    @Test
    fun duplicateWatchedRecordsKeepMostRecentTimestamp() {
        val rows = recentlyWatchedEntries(listOf(
            WatchedItem("movie", "movie", "Movie", watchedAt = 20),
            WatchedItem("movie", "movie", "Movie", watchedAt = 10),
            WatchedItem("unknown", "movie", "Unknown date", watchedAt = 0)
        ), emptyList())
        assertEquals(listOf(20L, 0L), rows.map { it.watchedAt })
    }

    @Test
    fun posterFromProgressSurvivesCompletedHistoryTie() {
        val rows = recentlyWatchedEntries(
            listOf(WatchedItem("movie", "movie", "Movie", watchedAt = 10)),
            listOf(progress(10, 50).copy(poster = "https://example.com/poster.jpg"))
        )
        assertTrue(rows.single().completed)
        assertEquals("https://example.com/poster.jpg", rows.single().poster)
    }

    @Test
    fun recentTitleSortUsesLatestEpisodeAndKeepsMovieAndSeriesSeparate() {
        val rows = recentlyWatchedEntries(
            listOf(
                WatchedItem("shared", "movie", "Movie", watchedAt = 20),
                WatchedItem("shared", "series", "Show", 1, 1, 30),
                WatchedItem("shared", "series", "Show", 1, 2, 40)
            ),
            listOf(progress(50, 20).copy(contentId = "other"))
        )
        val times = latestWatchTimes(rows)
        assertEquals(40L, times[recentTitleKey("tv", "shared")])
        assertEquals(20L, times[recentTitleKey("movie", "shared")])
        assertEquals(50L, times[recentTitleKey("movie", "other")])
        assertEquals(null, times[recentTitleKey("movie", "never")])
    }

    @Test
    fun `movie and whole show using the same provider ID remain separate`() {
        val rows = recentlyWatchedEntries(
            listOf(
                WatchedItem("tmdb:5", "movie", "Movie", watchedAt = 20),
                WatchedItem("tmdb:5", "series", "Series", watchedAt = 30)
            ), emptyList()
        )
        assertEquals(2, rows.size)
        assertEquals(2, rows.map { it.key }.distinct().size)
    }

    @Test
    fun `completion retains the episode name and source when available`() {
        val rows = recentlyWatchedEntries(
            listOf(WatchedItem("show", "series", "Show", 1, 2, 30)),
            listOf(progress(20, 50).copy(
                contentId = "show", contentType = "tv", season = 1, episode = 2,
                episodeTitle = "Episode title", addonBaseUrl = "https://example.invalid"
            ))
        )
        assertEquals(1, rows.size)
        assertTrue(rows.single().completed)
        assertEquals("Episode title", rows.single().episodeTitle)
        assertEquals("https://example.invalid", rows.single().addonBaseUrl)
    }

    @Test
    fun `saved sort matches explicit IMDB and TMDB aliases without confusing movies and series`() {
        val item = com.nuvio.tv.domain.model.LibraryEntry(
            id = "tmdb:8", type = "movie", name = "Title", poster = null,
            background = null, logo = null, description = null, releaseInfo = null,
            imdbRating = null, genres = emptyList(), addonBaseUrl = null,
            imdbId = "tt0000008", tmdbId = 8
        )
        val times = mapOf(recentTitleKey("movie", "tt0000008") to 30L,
            recentTitleKey("movie", "tmdb:8") to 20L,
            recentTitleKey("series", "tmdb:8") to 99L)
        assertEquals(30L, latestSavedWatchTime(item, times))
        assertEquals(0L, latestSavedWatchTime(item.copy(id = "tmdb:9", imdbId = null, tmdbId = 9), times))
    }

    @Test
    fun `cached identity is stable and recomputed for copied entries`() {
        val entry = recentlyWatchedEntries(listOf(
            WatchedItem("ab:c", "tv", "Show", 1, 2, 10)
        ), emptyList()).single()
        assertEquals(entry.key, entry.copy(title = "Updated title", watchedAt = 20).key)
        assertEquals(entry.key, entry.copy(contentType = "series").key)
        assertTrue(entry.key != entry.copy(contentId = "ab", episode = 3).key)
        assertTrue(entry.key != entry.copy(episode = 3).key)
    }

    @Test
    fun `large saved library sort matches the original comparator including ties and aliases`() {
        val entries = (1..3000).map { i ->
            LibraryEntry(
                id = "tmdb:$i", type = if (i % 2 == 0) "series" else "movie",
                name = if (i % 13 == 0) "" else if (i % 3 == 0) "Alpha" else "alpha",
                poster = null, background = null, logo = null, description = null,
                releaseInfo = null, imdbRating = null, genres = emptyList(), addonBaseUrl = null,
                imdbId = "tt$i", tmdbId = i, listedAt = (i % 7).toLong()
            )
        }.reversed()
        val times = buildMap<Pair<String, String>, Long> {
            entries.forEachIndexed { index, item ->
                if (index % 3 == 0) put(recentTitleKey(item.type, "tt${item.tmdbId}"), (index % 17 + 1).toLong())
                if (index % 5 == 0) put(recentTitleKey(item.type, item.id), (index % 11 + 1).toLong())
            }
        }
        for (watchTimes in listOf(times, emptyMap())) {
            val expected = entries.sortedWith(
                compareByDescending<LibraryEntry> { latestSavedWatchTime(it, watchTimes) }
                    .thenByDescending { it.listedAt }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name.ifBlank { it.id } }
                    .thenBy { it.id }
            )
            assertEquals(expected, sortSavedByLastWatched(entries, watchTimes))
        }
    }

    @Test
    fun `direct sort projection matches full history with mixed types and duplicate episodes`() {
        val watched = listOf(
            WatchedItem("movie", "movie", "Movie", watchedAt = 20),
            WatchedItem("show", "tv", "Show", 1, 1, 30),
            WatchedItem("show", "series", "Show", 1, 1, 10),
            WatchedItem("show", "anime", "Show", 1, 2, 40),
            WatchedItem("unknown", "movie", "Unknown", watchedAt = -1),
            WatchedItem("", "movie", "Invalid", watchedAt = 1000)
        )
        val progress = listOf(
            progress(50, 10),
            progress(60, 90).copy(contentId = "show", contentType = "series", season = 1, episode = 3),
            progress(70, 0).copy(contentId = "empty"),
            progress(80, 99).copy(contentId = "provider", isProviderPlaybackPosition = true),
            progress(90, 100).copy(contentId = " ")
        )
        assertEquals(latestWatchTimes(recentlyWatchedEntries(watched, progress)), latestWatchTimes(watched, progress))
        assertEquals(60L, latestWatchTimes(watched, progress)[recentTitleKey("tv", "show")])
        assertEquals(80L, latestWatchTimes(watched, progress)[recentTitleKey("movie", "provider")])
        assertFalse(latestWatchTimes(watched, progress).containsKey(recentTitleKey("movie", "empty")))
    }

    @Test
    fun `history navigation does not borrow source URL from a different alias ID`() {
        val history = recentlyWatchedEntries(
            listOf(WatchedItem("tt0000008", "movie", "Movie", watchedAt = 10)), emptyList()
        ).single()
        val saved = LibraryEntry(
            id = "tmdb:8", type = "movie", name = "Movie", poster = null,
            background = null, logo = null, description = null, releaseInfo = null,
            imdbRating = null, genres = emptyList(), addonBaseUrl = "https://saved.example",
            imdbId = "tt0000008", tmdbId = 8
        )
        assertEquals(null, historyAddonSource(history, saved))
        assertEquals("https://saved.example", historyAddonSource(history, saved.copy(id = history.contentId)))
        assertEquals("https://history.example", historyAddonSource(history.copy(addonBaseUrl = "https://history.example"), saved))
        assertEquals("https://saved.example", historyAddonSource(history.copy(addonBaseUrl = " "), saved.copy(id = history.contentId)))
    }

    private fun progress(time: Long, percent: Int) = WatchProgress(
        contentId = "movie", contentType = "movie", name = "Movie",
        poster = null, backdrop = null, logo = null, videoId = "movie",
        season = null, episode = null, episodeTitle = null, position = percent.toLong(),
        duration = 100, lastWatched = time
    )
}

