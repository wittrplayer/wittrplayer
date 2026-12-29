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
import android.app.NotificationManager
import android.media.AudioManager
import android.view.KeyEvent
import androidx.media3.common.util.Util
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Pause holds at every moment, from wherever it comes: also between two episodes, while one is looked up, and after one that cannot be
 * played. What was on its way is then loaded and waits, and the next tap on Play plays it.
 */
@RunWith(AndroidJUnit4::class)
class PauseDeviceTest : PlaybackMoments() {

    private fun assertStaysPaused(at: Long? = ids[1]) {
        repeat(40) {
            assertFalse("episode ${ids.indexOf(PlaybackStateHolder.currentlyPlayingEpisodeId) + 1} plays after Pause", it > 3 && PlaybackStateHolder.isPlaying)
            Thread.sleep(100)
        }
        assertFalse(onMain { controller.playWhenReady })
        if (at == null) return
        assertEquals("what was on its way is there", at.toString(), onMain { controller.currentMediaItem?.mediaId })
        onMain { controller.play() }
        waitUntil("playing again") { isPlaying(at) }
    }

    /** What the button in the app does, see PlaybackViewModel. */
    private fun tapInApp() = onMain { if (Util.shouldShowPlayButton(controller)) controller.play() else controller.pause() }

    /** A key of a headset or a car. Android passes it on to the app that played last. */
    private fun press(key: Int) = context.getSystemService(AudioManager::class.java).run {
        dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
    }

    /** The button in the notification of the player, whatever it is called at this moment. */
    private fun tapInNotification() {
        val actions = context.getSystemService(NotificationManager::class.java).activeNotifications.flatMap { it.notification.actions.orEmpty().toList() }
        val button = actions.firstOrNull { it.title.toString() in listOf("Play", "Pause") } ?: throw AssertionError("The notification has ${actions.map { it.title }}")
        button.actionIntent.send()
    }

    @Test
    fun betweenTwoEpisodes_inTheApp() {
        betweenTwoEpisodes { tapInApp(); Thread.sleep(300) }
        assertStaysPaused()
    }

    /** Sent as "pause", whatever the button shows: a watch, for example. */
    @Test
    fun betweenTwoEpisodes_byAnotherController() {
        betweenTwoEpisodes { onMain { controller.pause() }; Thread.sleep(300) }
        assertStaysPaused()
    }

    @Test
    fun betweenTwoEpisodes_inTheNotification() {
        betweenTwoEpisodes { tapInNotification(); Thread.sleep(500) }
        assertStaysPaused()
    }

    /** One button for both, as on most headsets. */
    @Test
    fun betweenTwoEpisodes_withTheButtonOfAHeadset() {
        betweenTwoEpisodes { press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); Thread.sleep(1_000) }
        assertStaysPaused()
    }

    /** A car and most Bluetooth devices send "pause". */
    @Test
    fun betweenTwoEpisodes_withThePauseKeyOfACar() {
        betweenTwoEpisodes { press(KeyEvent.KEYCODE_MEDIA_PAUSE); Thread.sleep(700) }
        assertStaysPaused()
    }

    @Test
    fun betweenTwoEpisodes_onTheWidget() {
        betweenTwoEpisodes { command(PlaybackService.ACTION_TOGGLE_PLAYBACK); Thread.sleep(300) }
        assertStaysPaused()
    }

    @Test
    fun betweenTwoEpisodes_pausedAndPlayedAgain_goesOnWithTheNext() {
        betweenTwoEpisodes { tapInApp(); Thread.sleep(200); tapInApp(); Thread.sleep(200) }
        waitUntil("playing the next") { isPlaying(ids[1]) }
    }

    @Test
    fun whileAnEpisodeIsLookedUp() {
        play(fromMs = 0)
        holdingTheDatabase {
            context.startService(PlaybackService.playListIntent(context, NewQueue(ids), ids[2]))
            Thread.sleep(300)
            onMain { controller.pause() }
            Thread.sleep(300)
        }
        assertStaysPaused(at = ids[2])
    }

    @Test
    fun afterAnEpisodeThatCannotBePlayed() {
        val url = server.url("/slow-missing.mp3")   // 404, after three seconds. The player asks four times
        val broken = runBlocking { db.episodeDao().insertEpisodes(listOf(EpisodeEntity(feedId = feed.id, guid = url, title = "Broken", url = url))).single() }
        context.startService(PlaybackService.playListIntent(context, NewQueue(listOf(broken) + ids)))
        waitUntil("asked for four times") { server.requests.count { "slow-missing" in it } >= 4 }
        Thread.sleep(2_300)
        holdingTheDatabase { Thread.sleep(1_200); tapInApp(); Thread.sleep(300) }
        assertStaysPaused(at = ids[0])
    }

    /** With nothing after it, the episode that ended starts again, as ever. */
    @Test
    fun afterTheLastEpisode() {
        play(fromMs = 57_000, queue = ids.take(1))
        waitUntil("ended") { onMain { controller.playbackState } == Player.STATE_ENDED && !PlaybackStateHolder.isPlaying }
        Thread.sleep(1_000)
        tapInApp()
        waitUntil("playing again") { isPlaying(ids[0]) }
    }

    @Test
    fun onACastDevice_betweenTwoEpisodes() {
        onMain { cast.listener!!.onConnected() }
        play(fromMs = 0)
        holdingTheDatabase {
            onMain { cast.end() }
            onMain { controller.pause() }
            Thread.sleep(500)
        }
        assertStaysPaused()
    }

    @Test
    fun onACastDevice_thatStillLoads() {
        val url = server.url("/slow.wav")   // three seconds
        val slow = runBlocking { db.episodeDao().insertEpisodes(listOf(EpisodeEntity(feedId = feed.id, guid = url, title = "Slow", url = url))).single() }
        onMain { cast.listener!!.onConnected() }
        context.startService(PlaybackService.playListIntent(context, NewQueue(listOf(slow) + ids)))
        waitUntil("loading") { onMain { cast.player.playbackState } == Player.STATE_BUFFERING }
        onMain { controller.pause() }
        waitUntil("loaded") { onMain { cast.player.playbackState } == Player.STATE_READY }
        assertStaysPaused(at = slow)
    }
}
