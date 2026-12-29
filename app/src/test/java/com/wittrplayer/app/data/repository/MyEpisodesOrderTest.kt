package com.wittrplayer.app.data.repository

import androidx.datastore.preferences.core.preferencesOf
import com.wittrplayer.app.data.repository.MyEpisodesOrder.Place
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.MyEpisodesSort
import com.wittrplayer.app.data.settings.myEpisodesSort
import org.junit.Assert.assertEquals
import org.junit.Test

class MyEpisodesOrderTest {

    private val stored = listOf(
        Place(1, feedId = 10, pubDate = 300), Place(2, feedId = 20, pubDate = 500), Place(3, feedId = 10, pubDate = 400), Place(4, feedId = 30, pubDate = 100, filePath = "CD1/10.mp3"),
        Place(5, feedId = 30, pubDate = 900, filePath = "CD1/2.mp3"), Place(6, feedId = 20, pubDate = 300)
    )

    private fun sorted(sort: MyEpisodesSort, titles: Map<Long, String> = mapOf(10L to "beta", 20L to "Alpha", 30L to "Book")) =
        MyEpisodesOrder.sort(stored, sort, titles) { it }.map { it.id }

    @Test
    fun `each order puts the episodes where it says`() {
        assertEquals(listOf(5L, 2L, 3L, 1L, 6L, 4L), sorted(MyEpisodesSort.NEWEST_FIRST))
        assertEquals(sorted(MyEpisodesSort.NEWEST_FIRST).reversed(), sorted(MyEpisodesSort.OLDEST_FIRST))
        assertEquals(stored.map { it.id }, sorted(MyEpisodesSort.MY_ORDER))
    }

    @Test
    fun `by podcast goes from A to Z, newest first in each, and a book follows its files`() {
        assertEquals(listOf(2L, 6L, 3L, 1L, 5L, 4L), sorted(MyEpisodesSort.BY_PODCAST))
    }

    @Test
    fun `two podcasts of the same name stay apart`() {
        assertEquals(listOf(3L, 1L, 2L, 6L, 5L, 4L), sorted(MyEpisodesSort.BY_PODCAST, mapOf(10L to "Same", 20L to "same", 30L to "Z")))
    }

    @Test
    fun `newest first until the user chooses, and for a choice that this version does not know`() {
        assertEquals(MyEpisodesSort.NEWEST_FIRST, preferencesOf().myEpisodesSort)
        assertEquals(MyEpisodesSort.NEWEST_FIRST, preferencesOf(AppSettings.MY_EPISODES_SORT to "SOMETHING").myEpisodesSort)
        // Stored by name, in the settings and in backups
        assertEquals(listOf("NEWEST_FIRST", "OLDEST_FIRST", "BY_PODCAST", "MY_ORDER"), MyEpisodesSort.entries.map { it.name })
    }
}
