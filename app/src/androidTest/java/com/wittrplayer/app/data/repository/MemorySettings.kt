package com.wittrplayer.app.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.MyEpisodesSort
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Settings that are gone with the test. */
class MemorySettings(initial: Preferences = preferencesOf()) : DataStore<Preferences> {
    private val lock = Mutex()
    override val data = MutableStateFlow(initial)
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        lock.withLock { transform(data.value).also { data.value = it } }

    companion object {
        fun sortedBy(sort: MyEpisodesSort) = MemorySettings(preferencesOf(AppSettings.MY_EPISODES_SORT to sort.name))
    }
}

/** My Episodes in the user's own order, for a test about something else than sorting. */
fun myOrderOf(db: WittrPlayerDatabase) = MyEpisodesList(db, MemorySettings.sortedBy(MyEpisodesSort.MY_ORDER))
