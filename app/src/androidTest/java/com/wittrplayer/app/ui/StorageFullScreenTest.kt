package com.wittrplayer.app.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.wittrplayer.app.service.StorageCheck
import com.wittrplayer.app.ui.startup.StorageFullScreen
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** What the app shows instead of itself when it starts on a phone whose storage is full. */
class StorageFullScreenTest {

    @get:Rule val compose = createComposeRule()

    private var fontScale by mutableFloatStateOf(1f)
    private var opened = 0

    @Test
    fun itSaysWhatIsWrongAndWhatToDo_andLeadsToTheStorageSettings_atEveryTextSize() {
        compose.setContent {
            WittrPlayerTheme(false) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { StorageFullScreen { opened++ } }
            }
        }
        for (scale in listOf(1f, 1.5f, 2f)) {
            fontScale = scale
            compose.waitForIdle()
            compose.onNodeWithText(StorageCheck.MESSAGE).assertIsDisplayed()
            assertEquals("${(scale * 100).toInt()}%", emptyList<String>(), compose.brokenWords() + compose.unreachable())
            compose.onNodeWithText("Open storage settings").performScrollTo().assertIsDisplayed().performClick()
        }
        assertEquals(3, opened)
    }
}
