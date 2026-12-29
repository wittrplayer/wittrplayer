package com.wittrplayer.app.ui.frame

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** A message takes the touches on itself and no others: "Show all" stood right above one, and did nothing. */
class MessageTouchTest {

    @get:Rule val compose = createComposeRule()

    private val state = SnackbarHostState()
    private var below = 0
    private var result: SnackbarResult? = null

    /** A message at the bottom of an area of 320 x 160 dp, and one large button below it. */
    private fun show(message: String) {
        lateinit var scope: CoroutineScope
        compose.setContent {
            scope = rememberCoroutineScope()
            WittrPlayerTheme(false) {
                Box(Modifier.width(320.dp).height(160.dp)) {
                    Box(Modifier.fillMaxSize().testTag("below").clickable { below++ })
                    Box(Modifier.align(Alignment.BottomCenter)) { Messages(state) }
                }
            }
        }
        compose.runOnIdle { scope.launch { result = state.showSnackbar(message, "Undo", duration = SnackbarDuration.Indefinite) } }
        compose.waitForIdle()
    }

    private fun tapAt(x: Float, y: Float) {
        compose.onNodeWithTag("below").performTouchInput { click(Offset(x.dp.toPx(), y.dp.toPx())) }
        compose.waitForIdle()
    }

    @Test
    fun aTapBesideAMessage_goesToWhatStandsThere_andOneOnItDoesNot() {
        show("Player closed")
        val top = compose.onNodeWithText("Undo").getUnclippedBoundsInRoot().top.value   // of its button, inside the message
        tapAt(160f, 100f - 12f)   // well above it
        assertEquals("far above", 1, below)
        tapAt(160f, 160f - 6f)    // in the gap below it
        assertEquals("right below the message", 2, below)
        tapAt(6f, 120f)
        assertEquals("right beside the message", 3, below)
        tapAt(100f, top + 10f)
        assertEquals("on the message", 3, below)
        compose.onNodeWithText("Undo").performClick()
        compose.waitUntil(5_000) { result == SnackbarResult.ActionPerformed }
    }

    @Test
    fun aLongMessage_scrolls() {
        show("A long message. ".repeat(60).trim())
        compose.onNodeWithText("Undo").performScrollTo().performClick()
        compose.waitUntil(5_000) { result == SnackbarResult.ActionPerformed }
    }
}
