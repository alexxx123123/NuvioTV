package com.nuvio.tv.ui.screens.library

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

    private fun progress(time: Long, percent: Int) = WatchProgress(
        contentId = "movie", contentType = "movie", name = "Movie",
        poster = null, backdrop = null, logo = null, videoId = "movie",
        season = null, episode = null, episodeTitle = null, position = percent.toLong(),
        duration = 100, lastWatched = time
    )
}

