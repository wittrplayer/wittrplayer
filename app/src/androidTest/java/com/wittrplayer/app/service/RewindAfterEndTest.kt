package com.wittrplayer.app.service

import android.content.ComponentName
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.isFinished
import com.wittrplayer.app.data.repository.silence
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * An episode that has finished, with nothing after it, stays in the player at its end. "Delete played episodes" has removed its file
 * by then. Rewind did nothing there, in the app and on a headset: there was no file to go back in. Now the place moves, and the
 * episode waits there, paused.
 *
 * Uses the real service and the database of the app, so it replaces the queue on the device.
 */
@RunWith(AndroidJUnit4::class)
class RewindAfterEndTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val audio = File(context.cacheDir, "rewind-test.wav")
    private lateinit var db: WittrPlayerDatabase
    private lateinit var feed: FeedEntity
    private lateinit var controller: MediaController
    private var episode = 0L

    @Before
    fun addAnEpisode(): Unit = runBlocking {
        db = WittrPlayerDatabase.build(context)
        val new = FeedEntity(url = "https://example.com/rewind-test", title = "Rewind test")
        feed = new.copy(id = db.feedDao().insertFeed(new))
        audio.writeBytes(silence(60))
        episode = db.episodeDao().insertEpisodes(listOf(
            EpisodeEntity(
                feedId = feed.id, guid = "rewind-1", title = "Rewind test 1", url = "https://example.com/rewind-1.wav",
                downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = audio.path, duration = 60_000
            )
        )).single()
        controller = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java)))
            .buildAsync().get(15, TimeUnit.SECONDS)
    }

    @After
    fun cleanUp(): Unit = runBlocking {
        onMain { controller.release() }
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_STOP_PLAYBACK))
        waitUntil("stopped") { PlaybackStateHolder.currentlyPlayingEpisodeId != episode }
        db.feedDao().deleteFeed(feed)
        db.queueSnapshotDao().deactivateAllSnapshots()
        db.close()
        audio.delete()
    }

    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun place(): Long = onMain { controller.currentPosition }

    @Test
    fun rewind_movesThePlace_ofAnEpisodeThatFinishedAndWhoseFileIsGone_andItStaysPaused() {
        val intent = PlaybackService.playListIntent(context, NewQueue(listOf(episode)))
        context.startService(PlaybackService.playFromIntent(intent, 57_000))
        waitUntil("playing") { PlaybackStateHolder.isPlaying }
        waitUntil("finished") { !PlaybackStateHolder.isPlaying && runBlocking { db.episodeDao().getEpisodeById(episode)!!.isFinished } }
        Thread.sleep(1_000)
        audio.delete()   // as "Delete played episodes" does, where it is on
        val end = place()
        assertTrue("it stands at its end: $end", end >= 57_000)

        // The button of a headset or a car, and the one of the app
        onMain { controller.seekBack() }
        waitUntil("the place went back from $end by the button of a headset, and is ${place()}") { place() in 20_000 until end - 4_000 }
        val after = place()
        onMain { controller.seekTo(after - 10_000) }
        waitUntil("the place went back from $after by the button of the app, and is ${place()}") { place() in 5_000..after - 9_000 }
        Thread.sleep(1_000)
        assertFalse("it does not start by itself", PlaybackStateHolder.isPlaying)
        assertFalse(onMain { controller.playWhenReady })
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        repeat(200) { if (condition()) return else Thread.sleep(100) }
        throw AssertionError("Not $what after 20 seconds")
    }
}
