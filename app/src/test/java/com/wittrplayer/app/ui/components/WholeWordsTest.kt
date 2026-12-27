package com.wittrplayer.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class WholeWordsTest {

    @Test
    fun `a line that ends between two letters breaks a word, one that ends at a space or at the end does not`() {
        val text = "Harbour number 7"
        assertEquals(5, WholeWords.breakInWord(text, listOf(5, 16)))      // "Harbo" and "ur number 7"
        assertEquals(-1, WholeWords.breakInWord(text, listOf(8, 16)))     // "Harbour " and "number 7"
        assertEquals(-1, WholeWords.breakInWord(text, listOf(16)))
        assertEquals(-1, WholeWords.breakInWord("Left-handed tools", listOf(5, 17)))   // after the hyphen
        assertEquals(10, WholeWords.breakInWord("Counting sheep for a living", listOf(9, 10, 27)))
    }

    @Test
    fun `the broken word keeps its longest beginning that fits with an ellipsis, and the rest of the title stays`() {
        val fits = { word: String -> word.length <= 6 }
        assertEquals("Harbo… number 7", WholeWords.shorten("Harbour number 7", 5, fits))
        assertEquals("The Almanac of unpro… things", WholeWords.shorten("The Almanac of unpronounceable things", 18, fits))
        // When nothing fits, one letter stays
        assertEquals("D…", WholeWords.shorten("Downloads", 3) { false })
    }

    @Test
    fun `a title gets smaller in steps of a tenth, down to the smallest size and no further`() {
        assertEquals(listOf(1f), WholeWords.sizes(1f))
        assertEquals(4, WholeWords.sizes(0.7f).size)
        assertEquals(0.7f, WholeWords.sizes(0.7f).last(), 0.001f)
        assertEquals("Downloads", WholeWords.longestWord("Downloads"))
        assertEquals("Categories", WholeWords.longestWord("Manage Categories"))
    }
}
