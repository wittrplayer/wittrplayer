package com.wittrplayer.app.data.repository

import org.junit.Assert.assertArrayEquals
import com.wittrplayer.app.service.FailureReasons
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.FeedEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import androidx.datastore.preferences.core.edit
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.MyEpisodesSort
import com.wittrplayer.app.service.PlaybackStateHolder
import kotlinx.coroutines.flow.first
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** What a finished download leaves behind, in the database and on the disk. */
@RunWith(AndroidJUnit4::class)
class FinishedDownloadTest {

    private val bed = DownloadTestBed()

    @After
    fun close() = bed.close()

    private suspend fun download(feedId: Long, n: Int = 1): Long {
        val id = bed.addEpisode(feedId, n)
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.finishDownloads()
        return id
    }

    private suspend fun assertDownloaded(id: Long) {
        val episode = bed.episode(id)
        assertEquals(DownloadStateEnum.DOWNLOADED, episode.downloadState)
        assertArrayEquals(TestServer.AUDIO, File(episode.localFilePath!!).readBytes())
        assertEquals("no unfinished file is left", emptyList<PartFile>(), PartFile.all(bed.runner.partsFolder))
        assertEquals(65_536L, episode.fileSizeBytes)
        assertTrue(episode.downloadedAt != null && episode.isInMyEpisodes)
    }

    /** What is in My Episodes, as its screen shows it. */
    private suspend fun shown() = bed.episodeRepository.getMyEpisodes().first().episodes.map { it.id }

    /** Two episodes in My Episodes, the first of them playing from there. Then one download by the app and one by the user. */
    private suspend fun downloadsWhilePlaying(sort: MyEpisodesSort?, onTop: Boolean): Pair<List<Long>, List<Long>> {
        bed.settings.edit {
            if (sort != null) it[AppSettings.MY_EPISODES_SORT] = sort.name
            it[AppSettings.ADD_AUTO_DOWNLOADS] = true
            it[AppSettings.ADD_MANUAL_DOWNLOADS] = true
            it[AppSettings.DOWNLOADS_ON_TOP] = onTop
        }
        val feedId = bed.addFeed()
        val (one, two, automatic, manual) = listOf(1, 5, 9, 3).map { bed.addEpisode(feedId, it) }
        PlaylistRepositoryImpl(bed.db.smartPlaylistDao(), bed.episodes, bed.db.feedDao(), MyEpisodesList(bed.db, bed.settings)).seedDefaultPlaylistsIfNeeded()
        listOf(one, two).forEach { bed.episodes.joinMyEpisodes(it, 1); bed.episodes.appendToMyEpisodes(it, false) }
        val list = bed.db.smartPlaylistDao().getMyEpisodesPlaylist()!!.id
        bed.episodeRepository.buildQueueSnapshot(list, listOf(one, two), startEpisodeId = one).getOrThrow()
        PlaybackStateHolder.currentlyPlayingEpisodeId = one
        try {
            for ((id, isManual) in listOf(automatic to false, manual to true)) {
                bed.episodes.claimDownload(id, isManual)
                val file = File(bed.folder(feedId).apply { mkdirs() }, "$id.mp3").apply { writeText("audio") }
                assertTrue(bed.finished.record(bed.episode(id), file))
            }
        } finally { PlaybackStateHolder.currentlyPlayingEpisodeId = -1L }
        val queue = bed.db.queueSnapshotDao().let { dao -> dao.getSnapshotItemsList(dao.getActiveSnapshotOnce()!!.id).map { it.episodeId } }
        val names = mapOf(one to 1L, two to 5L, automatic to 9L, manual to 3L)
        return shown().map(names::getValue) to queue.map(names::getValue)
    }

    @Test
    fun inASortedView_downloadsFallIntoPlace_andUpNextStaysAsItIs() = runBlocking {
        // By the numbers, which are the dates. The place that was chosen for "My order" does not count
        assertEquals(listOf(9L, 5L, 3L, 1L) to listOf(1L, 5L), downloadsWhilePlaying(sort = null, onTop = true))
    }

    @Test
    fun oldestFirst_putsThemInTheirPlaceToo() = runBlocking {
        assertEquals(listOf(1L, 3L, 5L, 9L) to listOf(1L, 5L), downloadsWhilePlaying(MyEpisodesSort.OLDEST_FIRST, onTop = true))
    }

    @Test
    fun inMyOrder_theChosenPlaceCountsForBothKinds_andTheTopPlaysNext() = runBlocking {
        val (list, queue) = downloadsWhilePlaying(MyEpisodesSort.MY_ORDER, onTop = true)
        assertEquals("both came above what waited", setOf(9L, 3L), list.filter { it != 1L }.take(2).toSet())
        assertEquals(1L, queue.first())
        assertEquals(setOf(9L, 3L), queue.subList(1, 3).toSet())
        assertEquals(5L, queue.last())
    }

    @Test
    fun inMyOrder_theBottomCountsForBothKinds_andUpNextStaysAsItIs() = runBlocking {
        assertEquals(listOf(1L, 5L, 9L, 3L) to listOf(1L, 5L), downloadsWhilePlaying(MyEpisodesSort.MY_ORDER, onTop = false))
    }

    /** The app was killed right after the complete file moved to its place. */
    @Test
    fun aFileThatTheDatabaseDoesNotKnowYet_isRecordedAtTheNextStart() = runBlocking {
        val feedId = bed.addFeed()
        val id = bed.addEpisode(feedId, 1)
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        val part = PartFile(bed.runner.partsFolder, id)
        part.openAt(0).use { it.write(TestServer.AUDIO) }
        part.writeInfo(PartInfo("hash", total = 65_536, stored = 65_536))
        part.moveTo(File(bed.folder(feedId), "Test episode 1_$id.mp3"))
        bed.downloads.continueDownloads()
        assertDownloaded(id)
        assertEquals(emptyList<String>(), bed.server.requests)
    }

    @Test
    fun switchingToManual_orCancellingTooLate_keepsIt() = runBlocking {
        val feedId = bed.addFeed()
        val id = download(feedId)
        bed.downloads.cancelFeedDownloads(feedId)
        bed.downloads.cancelDownload(id)
        assertDownloaded(id)
    }

    @Test
    fun unfinishedFiles_goWhenNobodyWantsThem() = runBlocking {
        val feedId = bed.addFeed()
        val ids = (1..5).map { bed.addEpisode(feedId, it) }
        val (claimed, failed, old, dismissed) = ids
        bed.episodes.claimDownload(claimed, isManual = true)
        listOf(failed, old).forEach { bed.episodes.markDownloadFailed(it, FailureReasons.CONNECTION_LOST) }
        (ids + 987_654L).forEach { bed.part(it).apply { parentFile!!.mkdirs(); writeText("audio") } }
        bed.part(old).setLastModified(System.currentTimeMillis() - 8 * 86_400_000L)
        File(bed.runner.partsFolder, "$dismissed.info.new").writeText("half")   // the app was killed while writing it
        bed.runner.tidy()
        assertFalse(File(bed.runner.partsFolder, "$dismissed.info.new").exists())
        assertEquals(setOf(claimed, failed), PartFile.all(bed.runner.partsFolder).map { it.episodeId }.toSet())
        assertEquals(DownloadStateEnum.NOT_DOWNLOADED, bed.episode(dismissed).downloadState)
    }

    @Test
    fun unsubscribing_deletesItOnlyWhenAsked() = runBlocking {
        for (deleteDownloads in listOf(false, true)) {
            val feedId = bed.addFeed()
            download(feedId)
            val file = bed.folder(feedId).listFiles()!!.single()
            bed.feeds.deleteFeed(feedId, deleteDownloads)
            assertNull(bed.db.feedDao().getFeedById(feedId))
            assertEquals(!deleteDownloads, file.exists())
            // Kept files also survive the cleanup of folders without a feed (P3-5)
            bed.folder(feedId).setLastModified(System.currentTimeMillis() - 3 * 86_400_000L)
            bed.downloads.runGlobalRetentionCleanup()
            assertEquals(!deleteDownloads, file.exists())
            assertEquals(!deleteDownloads, bed.folder(feedId).exists())
            bed.folder(feedId).deleteRecursively()
        }
    }

    @Test
    fun cleanup_deletesOldFilesWithoutAnEpisode() = runBlocking {
        val feedId = bed.addFeed()
        val id = download(feedId)
        val downloaded = bed.folder(feedId).listFiles()!!.single()
        val leftover = File(bed.folder(feedId), "Merged away_987654.mp3").apply { writeText("audio") }
        val new = File(bed.folder(feedId), "Just now_987655.mp3").apply { writeText("audio") }
        listOf(downloaded, leftover).forEach { it.setLastModified(System.currentTimeMillis() - 3 * 86_400_000L) }

        bed.downloads.runGlobalRetentionCleanup()
        assertDownloaded(id)
        assertEquals(setOf(downloaded.name, new.name), bed.folder(feedId).list()!!.toSet())
    }

    @Test
    fun hiddenFeeds_keepTheirDownloads() = runBlocking {
        val feedId = bed.addFeed(FeedEntity(url = "https://example.com/hidden", title = "Hidden", isHidden = true))
        download(feedId)
        bed.folder(feedId).setLastModified(System.currentTimeMillis() - 3 * 86_400_000L)
        bed.downloads.runGlobalRetentionCleanup()
        assertEquals(1, bed.folder(feedId).listFiles()!!.size)
    }

    @Test
    fun aFileThatIsGone_canBeDownloadedAgain() = runBlocking {
        val feedId = bed.addFeed()
        val id = download(feedId)
        bed.folder(feedId).listFiles()!!.forEach { it.delete() }
        bed.downloads.enqueueDownload(id, mobileAllowed = true)
        bed.finishDownloads()
        assertDownloaded(id)
    }
}
