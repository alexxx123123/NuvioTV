package com.nuvio.tv.ui.screens.library

import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem

/** A latest recorded watch per movie/episode, not an event-by-event replay log. */
internal data class RecentlyWatchedEntry(
    val contentId: String,
    val contentType: String,
    val title: String,
    val season: Int?,
    val episode: Int?,
    val episodeTitle: String?,
    val watchedAt: Long,
    val completed: Boolean,
    val percent: Int?,
    val addonBaseUrl: String?,
    val poster: String? = null
) {
    val key: String get() {
        val (type, id) = recentTitleKey(contentType, contentId)
        return "${type.length}:$type:${id.length}:$id:$season:$episode"
    }
}

internal fun recentlyWatchedEntries(
    watched: List<WatchedItem>,
    progress: List<WatchProgress>
): List<RecentlyWatchedEntry> {
    val entries = mutableMapOf<String, RecentlyWatchedEntry>()
    fun offer(entry: RecentlyWatchedEntry) {
        if (entry.contentId.isBlank()) return
        val previous = entries[entry.key]
        val incomingWins = previous == null || entry.watchedAt > previous.watchedAt ||
            (entry.watchedAt == previous.watchedAt && entry.completed && !previous.completed)
        val latest = if (incomingWins) entry else checkNotNull(previous)
        val older = if (incomingWins) previous else entry
        entries[entry.key] = latest.copy(
            title = latest.title.ifBlank { older?.title.orEmpty() },
            poster = latest.poster?.takeIf { it.isNotBlank() } ?: older?.poster,
            episodeTitle = latest.episodeTitle?.takeIf { it.isNotBlank() } ?: older?.episodeTitle,
            addonBaseUrl = latest.addonBaseUrl?.takeIf { it.isNotBlank() } ?: older?.addonBaseUrl
        )
    }
    // Prefer actual watched records to progress at the same timestamp.
    watched.forEach { item ->
        offer(RecentlyWatchedEntry(
            item.contentId, item.contentType, item.title, item.season, item.episode,
            null, item.watchedAt, true, null, null, item.poster
        ))
    }
    progress.filter { it.isCompleted() || it.isInProgress() }.forEach { item ->
        val completed = item.isCompleted()
        offer(RecentlyWatchedEntry(
            item.contentId, item.contentType, item.name, item.season, item.episode,
            item.episodeTitle, item.lastWatched, completed,
            if (completed) null else (item.progressPercentage * 100).toInt(),
            item.addonBaseUrl, item.poster
        ))
    }
    return entries.values.sortedWith(
        compareByDescending<RecentlyWatchedEntry> { it.watchedAt }
            .thenBy { it.key }
    )
}


/** Sort whole saved titles by the most recent movie or episode activity. */
internal fun recentTitleKey(type: String, id: String): Pair<String, String> =
    (if (com.nuvio.tv.domain.model.isSeriesLikeType(type)) "series" else type.trim().lowercase(java.util.Locale.ROOT)) to id

internal fun latestWatchTimes(entries: List<RecentlyWatchedEntry>): Map<Pair<String, String>, Long> =
    entries.groupingBy { recentTitleKey(it.contentType, it.contentId) }
        .fold(0L) { latest, entry -> maxOf(latest, entry.watchedAt) }


// Only match IDs that the saved item's provider explicitly supplies. Do not infer from titles.
internal fun savedTitleKeys(entry: com.nuvio.tv.domain.model.LibraryEntry): Set<Pair<String, String>> =
    buildSet {
        add(recentTitleKey(entry.type, entry.id))
        entry.imdbId?.takeIf { it.isNotBlank() }?.let { add(recentTitleKey(entry.type, it)) }
        entry.tmdbId?.let { add(recentTitleKey(entry.type, "tmdb:$it")) }
    }

internal fun latestSavedWatchTime(
    entry: com.nuvio.tv.domain.model.LibraryEntry,
    times: Map<Pair<String, String>, Long>
): Long = savedTitleKeys(entry).maxOfOrNull { times[it] ?: 0L } ?: 0L
