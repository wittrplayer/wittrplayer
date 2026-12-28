package com.wittrplayer.workflow

/**
 * An app with nothing to do does almost nothing: no loop, no timer that looks whether something changed. Measured from outside, as the
 * processor time that Android counted for the app. An app that is idle uses less than 1% of one processor; one that asked in a loop
 * used 75% and more, also while every download waited for Wi-Fi.
 */
object Quiet {
    private const val WINDOW_MS = 5_000L
    /** Of one processor. Far above an idle app, and far below a loop. */
    private const val MOST_PERCENT = 10
    /** The tail of the last step, and now and then the clean-up of memory, is not a loop: only what goes on this many times is. */
    private const val LOOKS = 4
    /** While something waits after every step, and otherwise after every so many, because it takes time. */
    private const val EVERY = 6

    /** Nothing plays, and no download can go on. [state] is that of an app at rest. */
    private fun isIdle(run: Run, state: AppState): Boolean {
        if (run.world.isInCall || run.device.playing().isPlaying) return false
        return state.episodes.filter { it.download == "DOWNLOADING" }.all { waits(run, state, it) }
    }

    private fun waits(run: Run, state: AppState, episode: Ep): Boolean = when (run.world.net) {
        Net.OFF    -> true
        Net.WIFI   -> false
        Net.MOBILE -> !episode.mobileAllowed && run.effective(state.feed(episode), "downloadOnlyOnWifi", "download_on_wifi_only", "true") in listOf("true", "1")
    }

    fun check(run: Run, state: AppState?, step: Int) {
        if (state == null) return
        val waiting = state.episodes.count { it.download == "DOWNLOADING" }
        if (waiting == 0 && step % EVERY != 0) return
        if (!isIdle(run, state)) return
        var least = Int.MAX_VALUE
        for (look in 0 until LOOKS) {
            Thread.sleep(1500)   // what the rig asked the app for is work too
            val asked = run.server.requests.size
            val from = run.device.processorMillis() ?: return
            val began = System.nanoTime()
            Thread.sleep(WINDOW_MS)
            val used = (run.device.processorMillis() ?: return) - from
            val percent = (used * 100_000_000 / (System.nanoTime() - began)).toInt()
            if (run.server.requests.size != asked || used < 0) return   // it had something to do after all, or it is another process
            least = minOf(least, percent)
            if (least <= MOST_PERCENT) break
        }
        if (least > MOST_PERCENT && isIdle(run, run.stateNow() ?: return)) {
            val what = if (waiting > 0) "$waiting downloads waited and nothing else was going on" else "the app had nothing to do"
            run.flaw("Quiet", if (waiting > 0) "waiting" else "idle", "While $what, it kept a processor busy for $least% of the time")
        } else run.note("At rest${if (waiting > 0) ", with $waiting downloads waiting" else ""}: $least% of a processor")
    }
}
