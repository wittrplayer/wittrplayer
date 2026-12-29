package com.wittrplayer.app.service

import com.wittrplayer.app.data.repository.DownloadProgress.Stage
import com.wittrplayer.app.data.repository.DownloadRunner
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Looks at the waiting downloads at once, whenever the user does something that says "now": opening the app or Downloads, tapping a
 * download, or changing a setting about downloads.
 *
 * Otherwise Android decides when the app may look, and it can think otherwise about the network than the app does. A download that
 * could go on then waited for up to a quarter of an hour (`DownloadJobs.pauseAfter`). While the app is on the screen it needs no job of
 * Android to download, so it starts by itself, and stops doing so as soon as a job has taken over.
 *
 * This happens only when something asks. Nothing here runs on a timer, so downloads that wait cost nothing.
 */
@Singleton
class DownloadCheck @Inject constructor(private val runner: DownloadRunner, private val keeper: DownloadKeeper) {

    private val asked = Channel<Unit>(Channel.CONFLATED)

    /** Look now, or as soon as the app is on the screen. */
    fun ask() { asked.trySend(Unit) }

    /** Runs for as long as the app is on the screen, and looks when that begins. */
    suspend fun whileOpen(): Unit = coroutineScope {
        var own: Job? = null
        ask()
        for (one in asked) {
            keeper.update()
            runner.tryAgain()
            if (own?.isActive != true && runner.line().any { it.stage == Stage.WAITING }) {
                own = launch { runner.runUntil { !it.isBusy || keeper.isRunning } }
            }
        }
    }
}
