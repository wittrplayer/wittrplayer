package com.wittrplayer.app.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Work for Android's job scheduler waits until the start of the app is over.
 *
 * Android gives an app 8 seconds to answer when it starts a job, and the answer comes from the main thread. On a slow phone that
 * thread is busy for longer than that while the first screen and the player are built, most of all right after the phone started.
 * A job that Android starts in that time ends in "WittrPlayer isn't responding". After a restart of the phone Android knows no jobs
 * of the app: the app plans them all again at its start, and those that are due start at once. So nothing is planned until the main
 * thread has been answering promptly for a while.
 *
 * WorkManager keeps to this through [executor], also for what it plans by itself, and [DownloadJobs] calls [await].
 */
object QuietStart {
    /** An answer within this time is prompt. */
    internal const val PROMPT_MS = 200L
    internal const val PAUSE_MS = 250L
    /** So many prompt answers in a row, about two seconds, and the start is over. */
    internal const val CALM_ANSWERS = 8
    /** A phone that is never calm gets its jobs too: after this, one answer is enough. Android ends a broadcast that waits for a minute. */
    internal const val LONGEST_MS = 40_000L

    private val isOver by lazy {
        CoroutineScope(Dispatchers.Default).async(start = CoroutineStart.LAZY) {
            watch({ System.nanoTime() / 1_000_000 }) { withContext(Dispatchers.Main) {} }
        }
    }

    /** Returns at once when the start is over, which is for good. */
    suspend fun await() = isOver.await()

    private val threads by lazy { Executors.newCachedThreadPool { Thread(it, "work-tasks") } }

    /** For WorkManager's own bookkeeping, which it does one task after the other. The work itself has other threads. */
    val executor = Executor { task ->
        threads.execute {
            if (!isOver.isCompleted) runBlocking { isOver.await() }
            task.run()
        }
    }

    /** @param ask returns when the main thread has answered */
    internal suspend fun watch(now: () -> Long, ask: suspend () -> Unit) {
        val from = now()
        var calm = 0
        while (calm < CALM_ANSWERS) {
            val asked = now()
            ask()
            calm = if (now() - asked <= PROMPT_MS) calm + 1 else 0
            if (now() - from >= LONGEST_MS) return
            delay(PAUSE_MS)
        }
    }
}
