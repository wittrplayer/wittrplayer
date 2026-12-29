package com.wittrplayer.app.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.EpisodeSummary
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.MyEpisodesSort
import com.wittrplayer.app.data.settings.myEpisodesSort
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

/** My Episodes as it shows: the episodes, and the "Sort by" that gave them this order. They always change together. */
data class MyEpisodes(val sort: MyEpisodesSort, val episodes: List<EpisodeEntity>)

/**
 * The order of My Episodes (§7.5). Whatever shows the list or plays it asks here, so the screen, "Play All", the playlist and a car have the
 * same order. Only "My order" is stored with the list. Every other order is worked out from the episodes, so a new one falls into its place.
 */
class MyEpisodesList @Inject constructor(private val db: WittrPlayerDatabase, private val settings: DataStore<Preferences>) {

    private val sort: Flow<MyEpisodesSort> = settings.data.map { it.myEpisodesSort }.distinctUntilChanged()

    val shown: Flow<MyEpisodes> = inOrder(
        db.episodeDao().getMyEpisodesOrdered()
    ) { MyEpisodesOrder.Place(it.id, it.feedId, it.pubDate, it.filePath) }.map { (sort, episodes) -> MyEpisodes(sort, episodes) }

    val summaries: Flow<List<EpisodeSummary>> = inOrder(
        db.episodeDao().getMyEpisodesSummaries()
    ) { MyEpisodesOrder.Place(it.id, it.feedId, it.pubDate, it.filePath) }.map { it.second }

    suspend fun ids(): List<Long> = summaries.first().map { it.id }

    /**
     * Shows the list in another order from now on. "My order" begins with the order that shows at this moment. A queue that was started from
     * the list follows, as it does after a drag.
     */
    suspend fun sortBy(sort: MyEpisodesSort) {
        val before = ids()
        if (sort == MyEpisodesSort.MY_ORDER) db.episodeDao().reorderMyEpisodes(before)
        settings.edit { it[AppSettings.MY_EPISODES_SORT] = sort.name }
        val after = ids()
        db.smartPlaylistDao().getMyEpisodesPlaylist()?.let { db.queueSnapshotDao().reorderQueueFrom(it.id, before, after) }
    }

    /** The database is asked anew after a change of the sort order, so "My order" never shows the places from before that change. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> inOrder(stored: Flow<List<T>>, place: (T) -> MyEpisodesOrder.Place): Flow<Pair<MyEpisodesSort, List<T>>> =
        sort.flatMapLatest { sort ->
            if (sort != MyEpisodesSort.BY_PODCAST) stored.map { sort to MyEpisodesOrder.sort(it, sort, emptyMap(), place) }
            else combine(stored, db.feedDao().getTitles().distinctUntilChanged()) { episodes, titles ->
                sort to MyEpisodesOrder.sort(episodes, sort, titles.associate { it.id to it.title }, place)
            }
        }
}

/** The rules behind "Sort by" in My Episodes. */
object MyEpisodesOrder {

    /** What decides where an episode goes. [filePath] only for a file in a folder of the user. */
    data class Place(val id: Long, val feedId: Long, val pubDate: Long, val filePath: String? = null)

    /**
     * @param stored in the user's own order
     * @param titles of the podcasts. By podcast they go from A to Z, each with its newest episode first, and a book in the order of its files
     */
    fun <T> sort(stored: List<T>, sort: MyEpisodesSort, titles: Map<Long, String>, place: (T) -> Place): List<T> {
        val newestFirst = compareByDescending<Place> { it.pubDate }.thenBy { it.id }
        val order: Comparator<Place> = when (sort) {
            MyEpisodesSort.MY_ORDER     -> return stored
            MyEpisodesSort.NEWEST_FIRST -> newestFirst
            MyEpisodesSort.OLDEST_FIRST -> newestFirst.reversed()
            MyEpisodesSort.BY_PODCAST   -> {
                val names = titles.mapValues { it.value.trim().lowercase(Locale.getDefault()) }
                val files = stored.map(place).mapNotNull { episode -> episode.filePath?.let { episode.id to FilePathKey(it) } }.toMap()
                compareBy<Place>({ names[it.feedId].orEmpty() }, { it.feedId })
                    .then { a, b ->
                        val (first, second) = files[a.id] to files[b.id]
                        if (first != null && second != null) first.compareTo(second) else 0
                    }
                    .then(newestFirst)
            }
        }
        return stored.map { place(it) to it }.sortedWith { a, b -> order.compare(a.first, b.first) }.map { it.second }
    }
}
