package com.wittrplayer.app.ui.screens.onboarding

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.work.WorkManager
import com.wittrplayer.app.data.backup.BackupStorage
import com.wittrplayer.app.data.repository.DownloadTestBed
import com.wittrplayer.app.data.repository.ImportStatus
import com.wittrplayer.app.data.repository.OpmlImporter
import com.wittrplayer.app.domain.usecase.feed.ImportOpmlUseCase
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The last page opened scrolled down on a small phone with large text, because all pages shared one place. */
@OptIn(ExperimentalTestApi::class)
class OnboardingScrollTest {

    @get:Rule val compose = createComposeRule()
    private val bed = DownloadTestBed()
    private val viewModel = ImportStatus(bed.db.importDao(), bed.db.feedDao(), bed.settings).let { status ->
        val importer = OpmlImporter(ImportOpmlUseCase(bed.feeds), WorkManager.getInstance(bed.context), status, bed.context)
        OnboardingViewModel(bed.settings, importer, status, BackupStorage(bed.context))
    }

    @After
    fun close() {
        runBlocking { viewModel.viewModelScope.coroutineContext.job.cancelAndJoin() }
        bed.close()
    }

    private fun place(): Float =
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()

    @Test
    fun everyPage_opensAtTheTop() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                Box(Modifier.size(320.dp, 480.dp)) { OnboardingScreen(viewModel) { } }
            }
        }
        val pages = listOf("Welcome to WittrPlayer" to "Get started", "Downloads and backups" to "Next", "Add your podcasts" to null)
        for ((title, button) in pages) {
            compose.waitUntilAtLeastOneExists(hasText(title), 5_000)
            compose.waitForIdle()
            assertEquals("$title opens at the top", 0f, place())
            if (button == null) continue
            compose.onNodeWithText(button).performScrollTo()
            assertTrue("$title was scrolled down to its button", place() > 0f)
            compose.onNodeWithText(button).performClick()
        }
    }
}
