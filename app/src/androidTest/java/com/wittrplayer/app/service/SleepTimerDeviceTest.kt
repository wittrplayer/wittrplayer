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
 * The sleep timer stops playback at every moment. It used to miss the half second between two episodes, in which the app stores the one
 * that ended and looks up the next (session 38). A test makes that moment longer: it holds the database, so the app has to wait for it.
 *
 * Uses the real service and the database of the app, so it replaces the queue on the device. The Cast device is one of the test.
 */
@RunWith(AndroidJUnit4::class)
class SleepTimerDeviceTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val audio = File(context.cacheDir, "sleep-test.wav")
    private val server = TestServer()
    private lateinit var db: WittrPlayerDatabase
    private lateinit var feed: FeedEntity
    private lateinit var controller: MediaController
    private lateinit var cast: TestCastDevice
    private var ids = emptyList<Long>()

    /** Plays like a player of the phone. As a real device, it cannot be paused while it still loads. */
    private class TestCastDevice(context: Context) : CastDevice {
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
        /** As CastSupport reports it: the player is idle by then. */
        fun end() { exo.stop(); listener?.onEnded(CastDevice.End.FINISHED) }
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

    private fun <T> onMain(block: () -> T): T {
        var result: T? = null
        instrumentation.runOnMainSync { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun command(action: String) { context.startService(PlaybackService.intent(context, action)) }

    private fun sleepIn(millis: Long) {
        context.startService(PlaybackService.intent(context, PlaybackService.ACTION_SET_SLEEP_TIMER).putExtra(PlaybackService.EXTRA_SLEEP_DURATION_MS, millis))
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        repeat(300) { if (condition()) return else Thread.sleep(50) }
        throw AssertionError("Not $what after 15 seconds")
    }

    private fun isPlaying(id: Long) = PlaybackStateHolder.isPlaying && PlaybackStateHolder.currentlyPlayingEpisodeId == id

    /** Keeps the app from storing anything during [block], at most two seconds: SQLite gives up after two and a half. */
    private fun holdingTheDatabase(block: () -> Unit) {
        val database = db.openHelper.writableDatabase
        database.beginTransactionNonExclusive()
        val since = SystemClock.elapsedRealtime()
        try { block() } finally { database.endTransaction() }
        assertTrue("the test held the database too long", SystemClock.elapsedRealtime() - since < 2_400)
    }

    private fun play(fromMs: Long, queue: List<Long> = ids) {
        context.startService(PlaybackService.playFromIntent(PlaybackService.playListIntent(context, NewQueue(queue)), fromMs))
        waitUntil("playing") { isPlaying(queue.first()) }
    }

    /** Plays the last seconds of the first episode, and does [block] in the moment after its end. */
    private fun betweenTwoEpisodes(block: () -> Unit) {
        play(fromMs = 57_000)
        waitUntil("near its end") { onMain { controller.currentPosition } > 59_000 }
        holdingTheDatabase {
            waitUntil("at its end") { onMain { controller.playbackState } == Player.STATE_ENDED }
            block()
        }
    }

    private fun assertStaysSilent() {
        repeat(40) {
            assertFalse("episode ${ids.indexOf(PlaybackStateHolder.currentlyPlayingEpisodeId) + 1} plays after the sleep timer", it > 3 && PlaybackStateHolder.isPlaying)
            Thread.sleep(100)
        }
        assertFalse(onMain { controller.playWhenReady })
        assertEquals(SleepTimer.Off, PlaybackStateHolder.sleepTimer.value)
    }

    @Test
    fun whileItPlays() {
        play(fromMs = 0)
        sleepIn(300)
        waitUntil("paused") { !PlaybackStateHolder.isPlaying }
        assertStaysSilent()
    }

    @Test
    fun betweenTwoEpisodes_andTheNextTapOnPlayPlays() {
        betweenTwoEpisodes { sleepIn(200); Thread.sleep(700) }
        assertStaysSilent()
        onMain { controller.play() }
        waitUntil("playing again") { PlaybackStateHolder.isPlaying }
    }

    @Test
    fun whileAnEpisodeLoads() {
        holdingTheDatabase {
            context.startService(PlaybackService.playListIntent(context, NewQueue(ids)))
            Thread.sleep(300)
            sleepIn(200)
            Thread.sleep(700)
        }
        assertStaysSilent()
    }

    @Test
    fun afterAnEpisodeThatCannotBePlayed() {
        val url = server.url("/slow-missing.mp3")   // 404, after three seconds
        val broken = runBlocking { db.episodeDao().insertEpisodes(listOf(EpisodeEntity(feedId = feed.id, guid = url, title = "Broken", url = url))).single() }
        context.startService(PlaybackService.playListIntent(context, NewQueue(listOf(broken) + ids)))
        waitUntil("asked for") { server.requests.any { "slow-missing" in it } }
        Thread.sleep(2_300)
        holdingTheDatabase { Thread.sleep(1_000); sleepIn(100); Thread.sleep(500) }
        assertStaysSilent()
    }

    @Test
    fun atTheEndOfTheEpisode() {
        play(fromMs = 57_000)
        command(PlaybackService.ACTION_SLEEP_AT_EPISODE_END)
        waitUntil("ended") { !PlaybackStateHolder.isPlaying }
        assertStaysSilent()
    }

    @Test
    fun atTheEndOfTheEpisode_chosenInTheMomentAfterIt() {
        betweenTwoEpisodes { command(PlaybackService.ACTION_SLEEP_AT_EPISODE_END); Thread.sleep(300) }
        assertStaysSilent()
    }

    /** "This episode" cannot go on. Another one is not what the user wanted to fall asleep to. */
    @Test
    fun atTheEndOfTheEpisode_whichBreaksOff() {
        val url = server.url("/slow-missing.mp3")
        val broken = runBlocking { db.episodeDao().insertEpisodes(listOf(EpisodeEntity(feedId = feed.id, guid = url, title = "Broken", url = url))).single() }
        context.startService(PlaybackService.playListIntent(context, NewQueue(listOf(broken) + ids)))
        waitUntil("asked for") { server.requests.any { "slow-missing" in it } }
        command(PlaybackService.ACTION_SLEEP_AT_EPISODE_END)
        waitUntil("reported") { runBlocking { db.episodeDao().getEpisodeById(broken)!!.playbackError != null } }
        assertStaysSilent()
    }

    // ── On a Cast device ─────────────────────────────────────────────────────

    private fun castPlays() {
        onMain { cast.listener!!.onConnected() }
        play(fromMs = 0)
        assertTrue("on the device", onMain { cast.player.isPlaying })
    }

    @Test
    fun onACastDevice_whileItPlays() {
        castPlays()
        sleepIn(300)
        waitUntil("paused") { !PlaybackStateHolder.isPlaying }
        assertStaysSilent()
    }

    @Test
    fun onACastDevice_betweenTwoEpisodes() {
        castPlays()
        holdingTheDatabase {
            onMain { cast.end() }
            sleepIn(200)
            Thread.sleep(700)
        }
        assertStaysSilent()
    }

    @Test
    fun onACastDevice_atTheEndOfTheEpisode() {
        castPlays()
        command(PlaybackService.ACTION_SLEEP_AT_EPISODE_END)
        Thread.sleep(300)
        onMain { cast.end() }
        assertStaysSilent()
    }

    @Test
    fun onACastDevice_thatStillLoads() {
        val url = server.url("/slow.wav")   // three seconds
        val slow = runBlocking { db.episodeDao().insertEpisodes(listOf(EpisodeEntity(feedId = feed.id, guid = url, title = "Slow", url = url))).single() }
        onMain { cast.listener!!.onConnected() }
        context.startService(PlaybackService.playListIntent(context, NewQueue(listOf(slow) + ids)))
        waitUntil("loading") { onMain { cast.player.playbackState } == Player.STATE_BUFFERING }
        sleepIn(200)
        waitUntil("loaded") { onMain { cast.player.playbackState } == Player.STATE_READY }
        assertStaysSilent()
        assertFalse(onMain { cast.player.playWhenReady })
    }
}
