package com.wittrplayer.app.ui

import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeFilter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** The screen of a podcast whose filter leaves nothing. */
class EmptyFilterTest : PlayingApp() {

    /** "No episodes yet" stood above it. */
    @Test
    fun aFilterThatLeavesNothing_saysOneThing_withAWayOut() {
        runBlocking {
            db.feedDao().upsertFeed(db.feedDao().getFeedById(feedId)!!.copy(lastUpdated = 1L, episodeFilter = EpisodeFilter.DOWNLOADED))
            ids.forEach { db.episodeDao().updateDownloadState(it, DownloadStateEnum.NOT_DOWNLOADED, null) }
        }
        tapDescription("Podcasts")
        compose.waitUntil(10_000) { shownCount("Close panel") == 1 }
        tap("Player podcast")
        compose.waitUntil("the filter says so", 10_000) { isShown("No downloaded episodes. The podcast has 12 episodes.") }
        assertEquals("nothing else says that it is empty", false, isShown("No episodes yet"))
        tap("Show all")
        compose.waitUntil("everything is back", 10_000) { isShown("Player episode 1") }
    }
}
