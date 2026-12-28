package com.wittrplayer.app.data.repository

import androidx.datastore.preferences.core.edit
import com.wittrplayer.app.data.network.Connection
import com.wittrplayer.app.data.network.Networks
import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import com.wittrplayer.app.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * While every download waits, the app waits too: until Android says that the network changed. It used to ask Android up to 12,000 times a
 * minute, because Android answers each time with what there is now, and that counted as a change (session 38).
 */
class WaitingDownloadsTest {

    private val bed = DownloadTestBed()
    @Volatile private var shown: List<ActiveDownload> = emptyList()
    private val updates = AtomicInteger()

    @After
    fun close() = bed.close()

    /** Shows the downloads, as a screen does, during [block]. */
    private fun showing(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        val screen = launch(Dispatchers.IO) { bed.downloads.getActiveDownloads().collect { shown = it; updates.incrementAndGet() } }
        block()
        screen.cancelAndJoin()
    }

    private suspend fun awaitStage(stage: Stage) = withTimeout(5_000) { while (shown.isEmpty() || shown.any { it.progress.stage != stage }) delay(20) }

    private suspend fun addWaiting(count: Int) {
        val feed = bed.addFeed()
        for (n in 1..count) bed.downloads.enqueueDownload(bed.addEpisode(feed, n))
    }

    @Test
    fun whileAllWait_theAppAsksNothing_andHearsAboutAChange() = showing {
        addWaiting(5)
        bed.networks.become(Connection.METERED)
        awaitStage(Stage.WAITING_FOR_WIFI)
        delay(500)
        val (asked, looked, seen) = Triple(bed.networks.asked.get(), bed.networks.looked.get(), updates.get())
        delay(12_000)   // longer than the ten seconds of the timer that there was
        assertEquals("asked to hear about the network", asked, bed.networks.asked.get())
        assertEquals("looked at the connection", looked, bed.networks.looked.get())
        assertEquals("updates of the list", seen, updates.get())

        bed.networks.become(Connection.UNMETERED)
        awaitStage(Stage.WAITING)
        bed.networks.become(Connection.NONE)
        awaitStage(Stage.WAITING_FOR_WIFI)
        assertTrue("the same listener heard it", bed.networks.asked.get() <= asked + 1)
    }

    /** The list listened to the network anew for each download that finished: 300 times a minute after the import of a long list. */
    @Test
    fun whileManyFinish_theListListensToTheNetworkOnce() = showing {
        addWaiting(12)
        awaitStage(Stage.WAITING)
        val asked = bed.networks.asked.get()
        bed.finishDownloads()
        withTimeout(5_000) { while (shown.isNotEmpty()) delay(20) }
        assertTrue("asked ${bed.networks.asked.get() - asked} times", bed.networks.asked.get() - asked <= 1)   // the downloads themselves
    }

    /** The ten seconds of the timer used to find these out. */
    @Test
    fun aSettingAboutWifi_showsAtOnce_theGeneralOneAndThatOfThePodcast() = showing {
        addWaiting(1)
        bed.networks.become(Connection.METERED)
        awaitStage(Stage.WAITING_FOR_WIFI)
        bed.settings.edit { it[AppSettings.DOWNLOAD_ON_WIFI_ONLY] = false }
        awaitStage(Stage.WAITING)
        val feed = bed.db.feedDao().getFeedById(shown.single().episode.feedId)!!
        bed.db.feedDao().upsertFeed(feed.copy(downloadOnlyOnWifi = true))
        awaitStage(Stage.WAITING_FOR_WIFI)
        bed.db.feedDao().upsertFeed(feed.copy(downloadOnlyOnWifi = false))
        awaitStage(Stage.WAITING)
    }

    @Test
    fun aNewAttempt_showsWhenItsTimeComes() = showing {
        addWaiting(1)
        awaitStage(Stage.WAITING)
        bed.episodes.setDownloadRetry(shown.single().episode.id, attempts = 1, retryAt = System.currentTimeMillis() + 3_000)
        awaitStage(Stage.RETRYING)
        awaitStage(Stage.WAITING)
    }

    /** The real one: Android also reports every change in the strength of the signal, which is no news for the downloads. */
    @Test
    fun aNetworkThatStaysTheSame_isReportedOnceOrTwice() = runBlocking {
        val news = AtomicInteger()
        val listener = launch(Dispatchers.IO) { Networks(bed.context).changes.collect { news.incrementAndGet() } }
        delay(4_000)
        listener.cancelAndJoin()
        assertTrue("${news.get()}", news.get() in 1..3)
    }
}
