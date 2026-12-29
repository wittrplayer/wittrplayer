package com.wittrplayer.app.service

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.cast.CastDevice
import com.wittrplayer.app.cast.CastSupport
import com.wittrplayer.app.data.local.WittrPlayerDatabase
import com.wittrplayer.app.data.local.entity.DownloadStateEnum
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.repository.TestServer
import com.wittrplayer.app.data.repository.silence
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * For tests of the moments in which nothing plays and something is on its way to play. A test makes such a moment longer: it holds the
 * database, so the app has to wait for it.
 *
 * Uses the real service and the database of the app, so it replaces the queue on the device. The Cast device is one of the test.
 */
abstract class PlaybackMoments {

    protected val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val context = instrumentation.targetContext
    protected val audio = File(context.cacheDir, "sleep-test.wav")
    protected val server = TestServer()
    protected lateinit var db: WittrPlayerDatabase
    protected lateinit var feed: FeedEntity
    protected lateinit var controller: MediaController
    protected lateinit var cast: TestCastDevice
    protected var ids = emptyList<Long>()

    /** Plays like a player of the phone. As a real device, it cannot be paused while it still loads. */
    protected class TestCastDevice(context: Context) : CastDevice {
        private val exo = ExoPlayer.Builder(context).build()
        var listener: CastDevice.Listener? = null
        override val player: Player = object : ForwardingPlayer(exo) {
            override fun pause() { if (playbackState != STATE_BUFFERING) super.pause() }
            override fun setPlayWhenReady(playWhenReady: Boolean) { if (playWhenReady) super.setPlayWhenReady(true) else if (playbackState != STATE_BUFFERING) super.setPlayWhenReady(false) }
        }
        override val speeds = 0.5f..2f
        override fun start(listener: CastDevice.Listener) { this.listener = listener }
        override fun onLoad() = Unit
        override fun onStopped() = Unit
        override suspend fun loadedEpisodeId(): Long? = null
        override fun release() { listener = null; exo.release() }
        /** As CastSupport reports it: the player is idle and empty by then. */
        fun end() { exo.stop(); exo.clearMediaItems(); listener?.onEnded(CastDevice.End.FINISHED) }
    }

    @Before
    fun start(): Unit = runBlocking {
        db = WittrPlayerDatabase.build(context)
        val new = FeedEntity(url = "https://example.com/sleep-test", title = "Sleep test")
        feed = new.copy(id = db.feedDao().insertFeed(new))
        audio.writeBytes(silence(60))
        server.rawPages["/a.wav"] = silence(60)
        server.rawPages["/slow.wav"] = silence(60)
        ids = db.episodeDao().insertEpisodes((1..3).map { n ->
            EpisodeEntity(
                feedId = feed.id, guid = "sleep-$n", title = "Sleep test $n", url = server.url("/a.wav"),
                downloadState = DownloadStateEnum.DOWNLOADED, localFilePath = audio.path, duration = 60_000
            )
        })
        instrumentation.runOnMainSync { cast = TestCastDevice(context) }
        PlaybackService.createCastDevice = { cast }
        // A service that an earlier test left behind has no device of this test
        for (attempt in 1..20) {
            controller = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java)))
                .buildAsync().get(15, TimeUnit.SECONDS)
            if (cast.listener != null) break
            onMain { controller.release() }
            command(PlaybackService.ACTION_STOP_PLAYBACK)
            Thread.sleep(500)
        }
        assertTrue("the service has the device of this test", cast.listener != null)
    }

    @After
    fun cleanUp(): Unit = runBlocking {
        command(PlaybackService.ACTION_STOP_PLAYBACK)
        waitUntil("stopped") { PlaybackStateHolder.currentlyPlayingEpisodeId <= 0 }
        if (cast.listener != null) onMain { cast.listener?.onDisconnected() }
        onMain { controller.release() }
        PlaybackService.createCastDevice = CastSupport::create
        db.feedDao().deleteFeed(feed)
        db.queueSnapshotDao().deactivateAllSnapshots()
        db.close()
        audio.delete()
        server.close()
    }

    protected fun <T> onMain(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    protected fun command(action: String) { context.startService(PlaybackService.intent(context, action)) }

    protected fun sleepIn(millis: Long) {
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_SET_SLEEP_TIMER).putExtra(PlaybackService.EXTRA_SLEEP_DURATION_MS, millis))
    }

    protected fun waitUntil(what: String, condition: () -> Boolean) {
        repeat(300) { if (condition()) return else Thread.sleep(50) }
        throw AssertionError("Not $what after 15 seconds")
    }

    protected fun isPlaying(id: Long) = PlaybackStateHolder.isPlaying && PlaybackStateHolder.currentlyPlayingEpisodeId == id

    /** Keeps the app from storing anything during [block], at most two seconds: SQLite gives up after two and a half. */
    protected fun holdingTheDatabase(block: () -> Unit) {
        val database = db.openHelper.writableDatabase
        database.beginTransactionNonExclusive()
        val since = SystemClock.elapsedRealtime()
        try { block() } finally { database.endTransaction() }
        assertTrue("the test held the database too long", SystemClock.elapsedRealtime() - since < 2_400)
    }

    protected fun play(fromMs: Long, queue: List<Long> = ids) {
        context.startService(PlaybackService.playFromIntent(PlaybackService.playListIntent(context, NewQueue(queue)), fromMs))
        waitUntil("playing") { isPlaying(queue.first()) }
    }

    /**
     * Plays the last seconds of the first episode, and does [block] in the moment after its end.
     *
     * The controller only reckons the position by the clock. Where the sound comes slowly, as on the emulator of CI, the end is
     * further off than it says. So the database is held in rounds, until the episode has really ended.
     */
    protected fun betweenTwoEpisodes(block: () -> Unit) {
        play(fromMs = 57_000)
        waitUntil("near its end") { onMain { controller.currentPosition } > 58_000 }
        fun hasEnded() = onMain { controller.playbackState } != Player.STATE_READY
        val since = SystemClock.elapsedRealtime()
        var done = false
        while (!done) {
            assertTrue("the episode did not end within 15 seconds", SystemClock.elapsedRealtime() - since < 15_000)
            holdingTheDatabase {
                val round = SystemClock.elapsedRealtime()
                while (!hasEnded() && SystemClock.elapsedRealtime() - round < 1_300) Thread.sleep(20)
                if (hasEnded()) { block(); done = true }
            }
        }
    }
}
