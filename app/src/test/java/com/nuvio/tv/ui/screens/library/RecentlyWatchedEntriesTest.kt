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

    private fun progress(time: Long, percent: Int) = WatchProgress(
        contentId = "movie", contentType = "movie", name = "Movie",
        poster = null, backdrop = null, logo = null, videoId = "movie",
        season = null, episode = null, episodeTitle = null, position = percent.toLong(),
        duration = 100, lastWatched = time
    )
}
