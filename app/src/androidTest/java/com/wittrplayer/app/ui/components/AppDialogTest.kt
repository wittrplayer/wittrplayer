package com.wittrplayer.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import com.wittrplayer.app.ui.unreachable
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * A dialog that is taller than its window: on a small phone with large text, or on one that lies on its side. Text three and four
 * times its size stands for those here. Everything in the dialog can be reached, which Material's own dialog did not allow.
 */
class AppDialogTest {

    @get:Rule val compose = createComposeRule()

    private var fontScale by mutableFloatStateOf(1f)
    private var kind by mutableIntStateOf(0)
    private val events = mutableListOf<String>()

    private fun show() = compose.setContent {
        WittrPlayerTheme(false) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                when (kind) {
                    // As the choice of a category: a list, a text field and a button in the text
                    0 -> AppDialog(
                        onDismissRequest = {}, title = { Text("Add to a category?") },
                        text = {
                            Column {
                                LazyColumn(Modifier.heightIn(max = 160.dp)) {
                                    items(8) { Row { RadioButton(selected = false, onClick = { events += "category $it" }); Text("Category $it") } }
                                }
                                Text("Create new")
                                OutlinedTextField("", {}, label = { Text("Name") })
                                TextButton(onClick = { events += "add" }) { Text("Add") }
                            }
                        },
                        confirmButton = { TextButton(onClick = { events += "skip" }) { Text("Skip") } }
                    )
                    // As removing a podcast with protected episodes: a long title and three buttons below each other
                    1 -> AppDialog(
                        onDismissRequest = {}, title = { Text("Remove The Extraordinarily Unhurried Timetable with Ada Brook and Joe Pemberton?") },
                        text = { Text("Its episodes and downloads are removed from this phone. ".repeat(6)) },
                        confirmButton = {
                            Column {
                                TextButton(onClick = { events += "keep" }) { Text("Remove, keep protected") }
                                TextButton(onClick = { events += "anyway" }) { Text("Remove anyway") }
                                TextButton(onClick = { events += "cancel" }) { Text("Cancel") }
                            }
                        }
                    )
                    // As the choices of a setting: a text that scrolls by itself, inside the dialog that scrolls
                    3 -> AppDialog(
                        onDismissRequest = {}, title = { Text("Text size") },
                        text = {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                repeat(12) { Row { RadioButton(selected = it == 2, onClick = { events += "choice $it" }); Text("Choice $it") } }
                            }
                        },
                        confirmButton = { TextButton(onClick = { events += "done" }) { Text("Done") } }
                    )
                    // As the sleep timer: a button, and a text field below it
                    4 -> AppDialog(
                        onDismissRequest = {}, title = { Text("Sleep timer") },
                        text = { Column { TextButton(onClick = {}) { Text("End of episode") }; OutlinedTextField("", {}, label = { Text("Name") }) } },
                        confirmButton = { TextButton(onClick = {}) { Text("Close") } }
                    )
                    // A notice: nothing but text, and its last sentence says what to do
                    else -> AppDialog(
                        onDismissRequest = {}, title = { Text("Backups") },
                        text = { Text("WittrPlayer keeps backups in a folder that you choose. ".repeat(8) + "Then choose Use this folder.") },
                        confirmButton = { TextButton(onClick = { events += "choose" }) { Text("Choose a folder") } },
                        dismissButton = { TextButton(onClick = { events += "later" }) { Text("Not now") } }
                    )
                }
            }
        }
    }

    /** The keyboard would hide the choices above the field, as "End of episode" in the sleep timer on a small phone with Android 8. */
    @Test
    fun aTextField_waitsForATap() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
        kind = 4
        show()
        compose.waitForIdle()
        Thread.sleep(1_000)
        compose.waitForIdle()
        compose.onNodeWithText("Name").assertIsNotFocused()
        compose.onNodeWithText("Name").performScrollTo().performClick()
        compose.onNodeWithText("Name").assertIsFocused()
    }

    @Test
    fun everythingInADialogCanBeReached_alsoWhenItIsTallerThanItsWindow() {
        show()
        val buttons = listOf(listOf("Add", "Skip"), listOf("Remove, keep protected", "Remove anyway", "Cancel"), listOf("Choose a folder", "Not now"), listOf("Choice 11", "Done"))
        val answers = listOf(listOf("add", "skip"), listOf("keep", "anyway", "cancel"), listOf("choose", "later"), listOf("done"))
        for (scale in listOf(1f, 2f, 3f, 4f)) for (one in 0..3) {
            fontScale = scale; kind = one
            compose.waitForIdle()
            val where = "${(scale * 100).toInt()}% dialog $one"
            assertEquals("$where: out of reach", emptyList<String>(), compose.unreachable())
            events.clear()
            for (button in buttons[one]) compose.onNodeWithText(button).performScrollTo().assertIsDisplayed().performClick()
            assertEquals(where, answers[one], events.filterNot { it.startsWith("choice") })
            if (one == 0) compose.onNodeWithText("Name").performScrollTo().assertIsDisplayed()
            // The end of a long text can be read
            if (one == 2) compose.onNodeWithText("Then choose Use this folder.", substring = true).performScrollTo().assertIsDisplayed()
        }
    }
}
