package com.wittrplayer.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.wittrplayer.app.data.local.entity.BookProgress
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.ContinueBook
import com.wittrplayer.app.data.repository.FolderLevel
import com.wittrplayer.app.data.repository.FolderRow
import com.wittrplayer.app.ui.brokenWords
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** "Every" stood above "day Atlas" in the card "Continue" on a phone of 320 dp with the text of Android at 150%. */
class ContinueCardTest {

    @get:Rule val compose = createComposeRule()

    private var width by mutableStateOf(320.dp)
    private var scale by mutableFloatStateOf(1f)
    private var title by mutableStateOf("")

    private fun lines(text: String): TextLayoutResult = mutableListOf<TextLayoutResult>().also {
        compose.onNodeWithText(text).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!.invoke(it)
    }.single()

    @Test
    fun theNameOfABook_goesOnOnlyBetweenWords_andStaysWhole() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                WittrPlayerTheme {
                    val book = FeedEntity(id = 2, url = "content://x/tree/2", title = title, isVirtualFeed = true)
                    val progress = BookProgress(2, 12, 3, 1, 36_000_000, 12_000_000)
                    val level = FolderLevel(book.copy(id = 1), listOf(FolderRow("$title, row", "p", null, 2, null)), ContinueBook(book, progress), 2, null, null)
                    Box(Modifier.width(width)) {
                        LazyColumn { folderRows(level, FeedMenu(play = {}, update = {}, edit = {}, remove = {}), onContinue = {}) {} }
                    }
                }
            }
        }
        for (wide in listOf(320.dp, 411.dp)) for (size in listOf(1f, 1.3f, 1.5f, 2f)) for (name in listOf("Everyday Atlas", "The Extraordinary Understanding of Lighthouses")) {
            compose.runOnIdle { width = wide; scale = size; title = name }
            compose.waitForIdle()
            val case = "$name at $wide and $size"
            assertEquals(case, emptyList<String>(), compose.brokenWords())
            if (size <= 1.5f) assertEquals("$case stands there whole", name, lines(name).layoutInput.text.text)
            compose.onNodeWithText("Continue").assertIsDisplayed()
            assertTrue("$case: the button keeps its label on one line", lines("Continue").lineCount == 1)
        }
    }
}
