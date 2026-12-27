package com.wittrplayer.app.ui.screens.addfeed

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.FeedPreview
import com.wittrplayer.app.ui.brokenWords
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import com.wittrplayer.app.ui.unreachable
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The preview of a podcast on a small phone with large text, upright and on its side: "Subscribe" stood below the end of a screen that
 * did not scroll. The room is what is left between the bar of the screen and the mini player.
 */
class AddFeedContentTest {

    @get:Rule val compose = createComposeRule()

    private var fontScale by mutableFloatStateOf(1f)
    private var room by mutableStateOf(DpSize(320.dp, 500.dp))
    private var isSubscribed by mutableStateOf(false)
    private val events = mutableListOf<String>()

    private val feed = FeedEntity(
        url = "http://127.0.0.1:1/preview", title = "The Unhurried Timetable, with a second line to its name", author = "Ada Brook and Joe Pemberton",
        description = "A programme about railways, their timetables and the people who keep them. ".repeat(4)
    )

    @Test
    fun subscribeAndEverythingElseCanBeReached_onASmallPhone_withLargeText_uprightAndOnItsSide() {
        compose.setContent {
            WittrPlayerTheme(false) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    Box(Modifier.size(room)) {
                        AddFeedContent(
                            Modifier, "http://127.0.0.1:1/preview", {}, AddFeedUiState.Preview(FeedPreview(feed.copy(id = if (isSubscribed) 7 else 0), emptyList())),
                            outsideLinkTarget = "127.0.0.1", onFetch = { events += "fetch" }, onReset = { events += "cancel" }, onSubscribe = { events += "subscribe" }
                        )
                    }
                }
            }
        }
        // Upright with the keyboard open, upright, and on its side: 320dp high less the bar and the mini player
        val rooms = listOf(DpSize(320.dp, 500.dp), DpSize(320.dp, 240.dp), DpSize(640.dp, 170.dp))
        for (scale in listOf(1f, 1.5f, 2f)) for (one in rooms) for (subscribed in listOf(false, true)) {
            fontScale = scale; room = one; isSubscribed = subscribed
            compose.waitForIdle()
            val where = "${(scale * 100).toInt()}% in $one"
            assertEquals("$where: out of reach", emptyList<String>(), compose.unreachable())
            assertEquals("$where: broken words", emptyList<String>(), compose.brokenWords())
            events.clear()
            val go = if (subscribed) "Open" else "Subscribe"
            for (button in listOf(go, "Cancel", "Fetch Preview")) compose.onNodeWithText(button).performScrollTo().assertIsDisplayed().performClick()
            assertEquals(where, listOf("subscribe", "cancel", "fetch"), events)
        }
    }
}
