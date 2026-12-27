package com.wittrplayer.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.data.settings.MiniPlayerSize
import com.wittrplayer.app.ui.brokenWords
import com.wittrplayer.app.ui.frame.AppBar
import com.wittrplayer.app.ui.frame.MoreMenu
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * On a phone of 320dp the title in the mini player and in the bar of a screen has the width of one short word. It goes on at the next
 * line only between two words, at every text size, and a word that is too long for the line ends with an ellipsis.
 */
class NarrowTitlesTest {

    @get:Rule val compose = createComposeRule()

    private var fontScale by mutableFloatStateOf(1f)
    private var size by mutableStateOf(MiniPlayerSize.LARGE)
    private var isFloating by mutableStateOf(false)
    private var title by mutableStateOf("")
    private var buttons by mutableStateOf(0)

    private val scales = listOf(1f, 1.15f, 1.3f, 1.5f, 2f)

    /** The titles in which the workflow tests found a broken word, and some of one long word. */
    private val titles = listOf(
        "Harbour number 7", "Workshop number 12", "Almanac number 10", "Counting sheep for a living (part 7)",
        "Left-handed tools, and what Joe Pemberton said about it afterwards", "Keeping bees in a city, and what Joe Pemberton said about it afterwards",
        "Left-handed tools (part 1)", "Unpronounceable", "An extraordinarily uncharacteristic afternoon", "Rhabarberbarbarabar"
    )

    private fun shown(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        return results.single()
    }

    @Test
    fun theMiniPlayer_breaksNoWord_inBothLooksAndSizes_atEveryTextSize() {
        compose.setContent {
            WittrPlayerTheme(false) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    Column(Modifier.width(320.dp)) {
                        MiniPlayerBar(
                            size, title, "38 min left", null, isPlaying = true, progress = { 0.4f }, onTap = {}, onRewind = {}, onPlayPause = {},
                            onForward = {}, isFloating = isFloating
                        )
                    }
                }
            }
        }
        val found = mutableListOf<String>()
        for (scale in scales) for (one in MiniPlayerSize.entries) for (floating in listOf(false, true)) for (text in titles) {
            fontScale = scale; size = one; isFloating = floating; title = text
            compose.waitForIdle()
            val where = "${(scale * 100).toInt()}% $one${if (floating) " floating" else ""}"
            compose.brokenWords().forEach { found += "$where: $it" }
            val layout = shown(text)
            assertTrue("$where: \"$text\" is on ${layout.lineCount} lines", layout.lineCount <= if (one == MiniPlayerSize.LARGE) 2 else 1)
            // What is shown starts as the title does, and a word that lost its end says so
            val words = layout.layoutInput.text.text.split(" ")
            words.zip(text.split(" ")).forEach { (shownWord, word) ->
                assertTrue("$where: \"$shownWord\" for \"$word\"", shownWord == word || shownWord.endsWith("…") && word.startsWith(shownWord.dropLast(1)))
            }
        }
        assertEquals("words that break in the middle", emptyList<String>(), found)
    }

    @Test
    fun theTitleOfAScreen_breaksNoWord_besideAllItsButtons_andAShortWordStaysWhole() {
        compose.setContent {
            WittrPlayerTheme(false) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    Column(Modifier.width(320.dp)) {
                        // The buttons stand for Cast, which is there only with a device to cast to, and for what a screen adds itself
                        AppBar(
                            title, onBack = {},
                            actions = { repeat(buttons) { IconButton(onClick = {}) { Icon(Icons.Default.Search, contentDescription = "Button $it") } } },
                            menuButton = { MoreMenu { } }
                        )
                    }
                }
            }
        }
        val screens = listOf(
            "Downloads", "Settings", "Manage podcasts", "Smart Playlists", "Search Podcasts", "Add Podcast", "Add Folder", "Manage Categories",
            "Backup & Restore", "About", "Help", "Open-source licences", "My Episodes", "Unpronounceable", "The Extraordinarily Long Podcast"
        )
        val found = mutableListOf<String>()
        for (scale in scales) for (extra in 0..2) for (text in screens) {
            fontScale = scale; buttons = extra; title = text
            compose.waitForIdle()
            val where = "${(scale * 100).toInt()}% with $extra more buttons"
            compose.brokenWords().forEach { found += "$where: $it" }
            assertTrue("$where: \"$text\" is on ${shown(text).lineCount} lines", shown(text).lineCount <= 2)
            // Beside Back, Cast, Up next and a menu, the name of every screen of the app is there in full. Cast is counted as it is:
            // the button is there only on a phone with a device to cast to
            val inBar = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().count { it.layoutInfo.isPlaced && it.size.width > 0 }
            if (inBar <= 4 && text != "Unpronounceable" && text != "The Extraordinarily Long Podcast") {
                assertEquals(where, text, shown(text).layoutInput.text.text)
            }
        }
        assertEquals("words that break in the middle", emptyList<String>(), found)
    }
}
