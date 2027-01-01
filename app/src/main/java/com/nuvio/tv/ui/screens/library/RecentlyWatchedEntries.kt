package com.nuvio.tv.ui.screens.library

import com.nuvio.tv.domain.model.LibraryEntry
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
    // Identity is immutable. Compute once rather than allocating during every grid
    // lookup and sort comparison; a data-class copy recalculates it automatically.
    val key: String = run {
        val (type, id) = recentTitleKey(contentType, contentId)
        "${type.length}:$type:${id.length}:$id:$season:$episode"
    }
}

internal fun recentlyWatchedEntries(
    watched: List<WatchedItem>,
    progress: List<WatchProgress>
): List<RecentlyWatchedEntry> {
    val entries = mutableMapOf<String, RecentlyWatchedEntry>()
    fun offer(entry: RecentlyWatchedEntry) {
        if (entry.contentId.isBlank()) return
        val key = entry.key
        val previous = entries[key]
        val incomingWins = previous == null || entry.watchedAt > previous.watchedAt ||
            (entry.watchedAt == previous.watchedAt && entry.completed && !previous.completed)
        val latest = if (incomingWins) entry else checkNotNull(previous)
        val older = if (incomingWins) previous else entry
        entries[key] = latest.copy(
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
    // Avoid a temporary filtered list for long playback histories.
    progress.forEach { item ->
        val completed = item.isCompleted()
        if (!hasHistoryActivity(item, completed)) return@forEach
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


// Keep eligibility identical to the history grid, including provider playback positions.
private fun hasHistoryActivity(item: WatchProgress, completed: Boolean = item.isCompleted()): Boolean =
    completed || item.isInProgress()

/** The Saved sort needs only the newest date per title, not a sorted list of episode cards. */
internal fun latestWatchTimes(
    watched: List<WatchedItem>,
    progress: List<WatchProgress>
): Map<Pair<String, String>, Long> {
    val times = mutableMapOf<Pair<String, String>, Long>()
    fun offer(type: String, id: String, time: Long) {
        if (id.isBlank()) return
        val key = recentTitleKey(type, id)
        val previous = times[key] ?: 0L
        times[key] = maxOf(previous, time)
    }
    watched.forEach { offer(it.contentType, it.contentId, it.watchedAt) }
    progress.forEach { item ->
        if (hasHistoryActivity(item)) offer(item.contentType, item.contentId, item.lastWatched)
    }
    return times
}

// A saved title can provide artwork for an explicit IMDb/TMDB alias, but its add-on
// URL is tied to the saved ID. Never navigate to an alias with an unrelated source.
internal fun historyAddonSource(entry: RecentlyWatchedEntry, saved: LibraryEntry?): String? =
    entry.addonBaseUrl?.takeIf { it.isNotBlank() }
        ?: saved?.takeIf { it.id == entry.contentId }?.addonBaseUrl?.takeIf { it.isNotBlank() }

// Only match IDs that the saved item's provider explicitly supplies. Do not infer from titles.
internal fun savedTitleKeys(entry: com.nuvio.tv.domain.model.LibraryEntry): Set<Pair<String, String>> =
    buildSet {
        add(recentTitleKey(entry.type, entry.id))
        entry.imdbId?.takeIf { it.isNotBlank() }?.let { add(recentTitleKey(entry.type, it)) }
        entry.tmdbId?.let { add(recentTitleKey(entry.type, "tmdb:$it")) }
    }

internal fun latestSavedWatchTime(
    entry: LibraryEntry,
    times: Map<Pair<String, String>, Long>
): Long = savedTitleKeys(entry).maxOfOrNull { times[it] ?: 0L } ?: 0L

/** Preserve the previous date and title tie-breakers while resolving aliases only once per item. */
internal fun sortSavedByLastWatched(
    items: List<LibraryEntry>,
    times: Map<Pair<String, String>, Long>
): List<LibraryEntry> = items
    .map { entry -> entry to latestSavedWatchTime(entry, times) }
    .sortedWith(
        compareByDescending<Pair<LibraryEntry, Long>> { it.second }
            .thenByDescending { it.first.listedAt }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.first.name.ifBlank { it.first.id } }
            .thenBy { it.first.id }
    )
    .map { it.first }
