package com.wittrplayer.app.ui.screens.settings

import androidx.datastore.preferences.core.edit
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import com.google.gson.Gson
import com.wittrplayer.app.data.backup.BackupManager
import com.wittrplayer.app.data.backup.BackupStorage
import com.wittrplayer.app.data.backup.DownloadedFiles
import com.wittrplayer.app.data.backup.RestoreAppState
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.DownloadStrategy
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.repository.BookCovers
import com.wittrplayer.app.data.repository.BookFolder
import com.wittrplayer.app.data.repository.CategoryRepositoryImpl
import com.wittrplayer.app.data.repository.DownloadTestBed
import com.wittrplayer.app.data.repository.FolderReader
import com.wittrplayer.app.data.repository.PlaylistRepositoryImpl
import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import com.wittrplayer.app.data.repository.myOrderOf
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.FeedSettings
import com.wittrplayer.app.domain.usecase.category.CreateCategoryUseCase
import com.wittrplayer.app.domain.usecase.feed.MoveFeedToCategoryUseCase
import com.wittrplayer.app.domain.usecase.feed.ScanFolderFeedUseCase
import com.wittrplayer.app.service.FeedUpdateScheduler
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.screens.feeddetail.FeedDetailViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** A change to a setting about downloads takes effect at once, in Settings and in the settings of a podcast. It used to wait for the next feed update. */
@RunWith(AndroidJUnit4::class)
class DownloadSettingsTest {

    private val bed = DownloadTestBed()
    private val scheduler = FeedUpdateScheduler(WorkManager.getInstance(bed.context), bed.settings)
    private val settings = SettingsViewModel(
        bed.settings, scheduler, bed.downloads,
        BackupManager(
            bed.context, bed.db, bed.settings, bed.runner, DownloadedFiles(bed.context, bed.db),
            PlaylistRepositoryImpl(bed.db.smartPlaylistDao(), bed.episodes, bed.db.feedDao(), myOrderOf(bed.db)),
            object : RestoreAppState {
                override suspend fun pause() = Unit
                override suspend fun resume() = Unit
            },
            BackupStorage(bed.context)
        )
    )
    private var feedId = 0L

    @Before
    fun fill() = runBlocking {
        bed.settings.edit { it[AppSettings.GLOBAL_DOWNLOAD_COUNT] = 2 }
        feedId = bed.addFeed(FeedEntity(url = "https://example.com/feed", title = "Feed", lastUpdated = 1))
        for (n in 1..5) bed.addEpisode(feedId, n)
    }

    @After
    fun close() {
        bed.folder(feedId).deleteRecursively()
        bed.close()
    }

    private fun podcast() = FeedDetailViewModel(
        SavedStateHandle(mapOf(Screen.FeedEpisodes.ARG_FEED_ID to feedId)), bed.feeds, bed.episodeRepository,
        CategoryRepositoryImpl(bed.db, bed.db.categoryDao(), bed.db.feedDao(), bed.db.smartPlaylistDao(), Gson()), bed.downloads,
        MoveFeedToCategoryUseCase(bed.feeds),
        CreateCategoryUseCase(CategoryRepositoryImpl(bed.db, bed.db.categoryDao(), bed.db.feedDao(), bed.db.smartPlaylistDao(), Gson())),
        ScanFolderFeedUseCase(bed.feeds), bed.folderFeeds, BookFolder(bed.db.feedDao(), bed.episodes),
        BookCovers(bed.context, bed.db.feedDao(), bed.episodes, FolderReader(bed.context)), scheduler, bed.settings
    )

    private suspend fun change(edit: (FeedEntity) -> FeedEntity) = podcast().updateFeedProperties(edit(bed.db.feedDao().getFeedById(feedId)!!))

    private suspend fun line() = bed.episodes.getEpisodesForFeedList(feedId).filter { it.downloadState == DownloadStateEnum.DOWNLOADING }.map { it.guid }.sorted()

    private suspend fun awaitLine(vararg guids: String) {
        repeat(60) { if (line() == guids.toList()) return else delay(50) }
        assertEquals("in the line", guids.toList(), line())
    }

    private suspend fun awaitPlanned(before: Int) {
        repeat(60) { if (bed.planned.get() > before) return else delay(50) }
        throw AssertionError("Android was not asked to run the downloads")
    }

    /** One that the user asked for waits for Wi-Fi, and the app did not even start with the two newest. */
    private suspend fun waitForWifi() {
        bed.downloads.enqueueDownload(bed.episodes.getEpisodesForFeedList(feedId).single { it.guid == "g1" }.id)
        bed.networks.become(Connection.METERED)
        bed.downloads.autoDownloadNewEpisodes(feedId)
        assertEquals(listOf("g1"), line())
        assertEquals(listOf(Stage.WAITING_FOR_WIFI), bed.runner.line().map { it.stage })
    }

    @Test
    fun wifiOnlyOff_startsWhatWaits_andWhatTheAppHeldBack() = runBlocking {
        waitForWifi()
        val before = bed.planned.get()
        settings.setDownloadOnWifiOnly(false)
        awaitPlanned(before)
        awaitLine("g1", "g5")   // two at a time, and the one of the user counts
        assertTrue(bed.runner.line().all { it.stage == Stage.WAITING })
    }

    @Test
    fun wifiOnlyOff_forOnePodcast_doesTheSame() = runBlocking {
        waitForWifi()
        val before = bed.planned.get()
        change { it.copy(downloadOnlyOnWifi = false) }
        awaitPlanned(before)
        awaitLine("g1", "g5")   // two at a time, and the one of the user counts
    }

    /** What downloads over mobile data stops at once, as it does when the phone leaves Wi-Fi. */
    @Test
    fun wifiOnlyOn_makesItWaitAgain() = runBlocking {
        settings.setDownloadOnWifiOnly(false)
        delay(500)
        bed.networks.become(Connection.METERED)
        bed.downloads.autoDownloadNewEpisodes(feedId)
        awaitLine("g4", "g5")
        val before = bed.planned.get()
        settings.setDownloadOnWifiOnly(true)
        awaitPlanned(before)
        assertTrue(bed.runner.line().all { it.stage == Stage.WAITING_FOR_WIFI })
    }

    @Test
    fun theNumber_andTheKindOfDownloads_countAtOnce() = runBlocking {
        settings.setGlobalDownloadCount(3)
        awaitLine("g3", "g4", "g5")
        settings.setGlobalDownloadCount(1)
        awaitLine("g5")
        settings.setDownloadStrategy(DownloadStrategy.STREAM_NEWEST)
        awaitLine()
        settings.setDownloadStrategy(DownloadStrategy.DOWNLOAD_IN_ORDER)
        awaitLine("g1")   // what was to be streamed is not in the way
        settings.setDownloadStrategy(DownloadStrategy.MANUAL)
        awaitLine()
    }

    @Test
    fun theSameForOnePodcast() = runBlocking {
        change { it.copy(downloadCount = 3) }
        awaitLine("g3", "g4", "g5")
        change { it.copy(downloadStrategy = DownloadStrategy.MANUAL) }
        awaitLine()
        change { it.copy(downloadStrategy = DownloadStrategy.DOWNLOAD_NEWEST) }
        awaitLine("g3", "g4", "g5")
    }

    /** More may stay, so more may come. */
    @Test
    fun aHigherLimit_countsAtOnce() = runBlocking {
        bed.settings.edit { it[AppSettings.GLOBAL_DOWNLOAD_COUNT] = 3; it[AppSettings.GLOBAL_MAX_KEEP] = 1 }
        settings.setGlobalMaxKeep(5)
        awaitLine("g3", "g4", "g5")
    }

    /** As the texts of these settings promise: a mistaken choice can be corrected before anything is deleted. */
    @Test
    fun aLowerLimit_deletesNothingYet_andStartsNothing() = runBlocking {
        bed.settings.edit { it[AppSettings.GLOBAL_DOWNLOAD_COUNT] = 5; it[AppSettings.GLOBAL_DELETE_OLDER_THAN_DAYS] = FeedSettings.NEVER }
        val stored = bed.episodes.getEpisodesForFeedList(feedId).filter { it.guid in listOf("g1", "g2") }.map { episode ->
            val file = File(bed.folder(feedId).apply { mkdirs() }, "${episode.id}.mp3").apply { writeText("audio") }
            bed.episodes.upsertEpisode(episode.copy(downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = file.path))
            file
        }
        settings.setGlobalMaxKeep(1)
        settings.setGlobalDeleteOlderThanDays(7)
        change { it.copy(maxEpisodesToKeep = 1) }
        delay(1_500)
        assertTrue(stored.all { it.exists() })
        assertEquals(emptyList<String>(), line())
    }
}
