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
    val key: String get() = "${contentId.length}:$contentId:$season:$episode"
}

internal fun recentlyWatchedEntries(
    watched: List<WatchedItem>,
    progress: List<WatchProgress>
): List<RecentlyWatchedEntry> {
    val entries = mutableMapOf<String, RecentlyWatchedEntry>()
    fun offer(entry: RecentlyWatchedEntry) {
        if (entry.contentId.isBlank()) return
        val previous = entries[entry.key]
        if (previous == null || entry.watchedAt > previous.watchedAt ||
            (entry.watchedAt == previous.watchedAt && entry.completed && !previous.completed)
        ) {
            entries[entry.key] = entry.copy(poster = entry.poster ?: previous?.poster)
        } else if (previous.poster.isNullOrBlank() && !entry.poster.isNullOrBlank()) {
            entries[entry.key] = previous.copy(poster = entry.poster)
        }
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
