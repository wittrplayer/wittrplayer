package com.wittrplayer.workflow

import com.google.gson.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The rule about the order of My Episodes, which has to notice what is wrong and leave alone what is right. */
class MyEpisodesTest {

    private fun episode(id: Long, feed: Long, day: Long) = Ep(JsonObject().apply { addProperty("id", id); addProperty("feedId", feed); addProperty("pubDate", day) })
    private val stored = listOf(episode(1, 7, 20), episode(2, 8, 30), episode(3, 7, 40), episode(4, 8, 10))
    private fun order(sort: String) = MyEpisodes.sorted(sort, stored) { if (it.feedId == 7L) "the Zoo" else "Apples" }.map { it.id }

    @Test
    fun `each order`() {
        assertEquals(listOf(3L, 2L, 1L, 4L), order("NEWEST_FIRST"))
        assertEquals(listOf(4L, 1L, 2L, 3L), order("OLDEST_FIRST"))
        assertEquals(listOf(2L, 4L, 3L, 1L), order("BY_PODCAST"))
        assertEquals(listOf(1L, 2L, 3L, 4L), order("MY_ORDER"))
    }

    @Test
    fun `a card in the wrong place is found, also when only a part of the list shows`() {
        assertNull(MyEpisodes.outOfPlace(listOf(3, 1, 4), order("NEWEST_FIRST")))
        assertEquals(1L to 2L, MyEpisodes.outOfPlace(listOf(3, 1, 2), order("NEWEST_FIRST")))
        assertNull("one that is not in the list says nothing", MyEpisodes.outOfPlace(listOf(9, 3), order("NEWEST_FIRST")))
    }

    @Test
    fun `in the user's own order a new one is at the chosen end`() {
        assertNull(MyEpisodes.wrongEnd(listOf(5, 6, 1, 2), setOf(1, 2), setOf(5, 6), onTop = true))
        assertEquals(6L, MyEpisodes.wrongEnd(listOf(5, 1, 2, 6), setOf(1, 2), setOf(5, 6), onTop = true))
        assertEquals(5L, MyEpisodes.wrongEnd(listOf(5, 1, 2, 6), setOf(1, 2), setOf(5, 6), onTop = false))
        assertNull(MyEpisodes.wrongEnd(listOf(5), emptySet(), setOf(5), onTop = false))
    }
}
