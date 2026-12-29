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

    /** What the app does while it is on the screen, during [block]. */
    private suspend fun CoroutineScope.open(block: suspend CoroutineScope.() -> Unit) {
        val app = launch(Dispatchers.IO) { bed.check.whileOpen() }
        block()
        app.cancelAndJoin()
    }

    private fun requests() = bed.server.requests.count { it.startsWith("GET") }

    private suspend fun awaitRequests(atLeast: Int) = withTimeout(8_000) { while (requests() < atLeast) delay(20) }

    /** Android decides when a job runs, and it can wait for a quarter of an hour. The user who looks at the app does not. */
    @Test
    fun openingTheApp_startsWhatCanGoOn_withoutAJobOfAndroid() = showing {
        addWaiting(2)
        delay(1_000)
        assertEquals("nothing runs the downloads", 0, requests())
        open { withTimeout(8_000) { while (bed.episodes.getClaims().isNotEmpty()) delay(20) } }
        assertEquals(2, requests())
    }

    /** With the app open, a change of the network or of a setting was found out only by a job. */
    @Test
    fun aDownloadThatIsTapped_orASettingThatChanged_startsAtOnce_whileTheAppIsOpen() = showing {
        addWaiting(1)
        bed.networks.become(Connection.METERED)
        open {
            delay(1_000)
            assertEquals(0, requests())
            bed.settings.edit { it[AppSettings.DOWNLOAD_ON_WIFI_ONLY] = false }
            bed.downloads.settingsChanged()
            awaitRequests(1)
        }
    }

    /** On a network where Android finds no internet a download is tried once. Whoever looks at the app gets one more try, and not an endless row. */
    @Test
    fun aNetworkThatAndroidDoubts_getsOneMoreTry_eachTimeTheUserLooks() = showing {
        bed.networks.become(Connection.UNMETERED, hasInternet = false)
        val feed = bed.addFeed()
        bed.downloads.enqueueDownload(bed.addEpisode(feed, 1, path = "/cut.mp3"))
        open {
            awaitRequests(1)
            delay(3_000)
            val tried = requests()
            assertTrue("tried $tried times", tried <= 2)
            bed.episodes.getClaims().forEach { bed.episodes.setDownloadRetry(it.id, attempts = 0, retryAt = 0) }
            bed.downloads.checkNow()
            awaitRequests(tried + 1)
        }
    }

    /** The battery: with everything waiting, an open app does nothing until something asks. */
    @Test
    fun whileAllWait_anOpenAppLooksOnce() = showing {
        addWaiting(5)
        bed.networks.become(Connection.METERED)
        awaitStage(Stage.WAITING_FOR_WIFI)
        open {
            delay(1_500)
            val (asked, looked, planned) = Triple(bed.networks.asked.get(), bed.networks.looked.get(), bed.planned.get())
            delay(8_000)
            assertEquals("asked to hear about the network", asked, bed.networks.asked.get())
            assertEquals("looked at the connection", looked, bed.networks.looked.get())
            assertEquals("planned a job", planned, bed.planned.get())
        }
    }

    @Test
    fun aJobOfAndroid_takesOver() = showing {
        val feed = bed.addFeed()
        bed.downloads.enqueueDownload(bed.addEpisode(feed, 1, path = "/crawl.mp3"))
        open {
            awaitRequests(1)
            bed.isJobRunning = true
            withTimeout(8_000) { while (bed.runner.isRunning(shown.single().episode.id)) delay(20) }   // nobody runs it here once the job does
        }
    }
}
