package com.wittrplayer.app.ui.frame

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import com.wittrplayer.app.ui.unreachable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The buttons at the bottom of a panel when they are taller than the panel has room for: with large text they stand below each other.
 * The last ones were cut off, and the list above them was left with nothing. Text four times its size stands for a phone on its side.
 */
class PanelFooterTest {

    @get:Rule val compose = createComposeRule()

    private var fontScale by mutableFloatStateOf(1f)
    private val events = mutableListOf<String>()
    private val names = listOf("Downloads", "Playlists", "Settings", "Help", "About")

    @Test
    fun everyButtonCanBeReached_andTheListKeepsHalfThePanel() {
        compose.setContent {
            WittrPlayerTheme(false) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    Column(Modifier.width(320.dp).fillMaxHeight()) {
                        Box(Modifier.weight(1f).testTag("list")) { Text("The list") }
                        PanelFooter { FooterGrid(names.map { name -> FooterItem(name, Icons.Default.Settings) { events += name } }, oneRow = false) }
                    }
                }
            }
        }
        for (scale in listOf(1f, 2f, 4f)) {
            fontScale = scale
            compose.waitForIdle()
            assertEquals("${(scale * 100).toInt()}%: out of reach", emptyList<String>(), compose.unreachable())
            events.clear()
            names.forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed().performClick() }
            assertEquals(names, events)
            val list = compose.onNodeWithTag("list").fetchSemanticsNode().size.height
            val whole = compose.onRoot().fetchSemanticsNode().size.height
            assertTrue("${(scale * 100).toInt()}%: the list keeps $list of $whole", list >= whole * 0.4f)
        }
    }
}
