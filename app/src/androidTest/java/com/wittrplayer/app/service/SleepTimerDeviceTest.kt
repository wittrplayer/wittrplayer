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
 * that ended and looks up the next (session 38).
 */
@RunWith(AndroidJUnit4::class)
class SleepTimerDeviceTest : PlaybackMoments() {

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
