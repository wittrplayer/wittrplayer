package com.wittrplayer.app.service

/**
 * The sleep timer ran out. Pausing the player is not enough: between two episodes, while one is looked up or loaded, and while a Cast
 * device still fetches one, something is on its way that would play a moment later, and the night went on (session 38). So from then on
 * nothing starts by itself, until the user asks for something to play.
 *
 * @param now a clock that only goes forward, in milliseconds
 */
class SleepStop(private val now: () -> Long) {

    /** Nothing may start by itself. */
    var holds = false
        private set
    private var deviceLoadsUntil = NOT

    /** @param deviceIsLoading a Cast device has been sent an episode, and cannot be paused before it has it */
    fun ranOut(deviceIsLoading: Boolean) {
        holds = true
        deviceLoadsUntil = if (deviceIsLoading) now() + LONGEST_LOAD_MS else NOT
    }

    /** The user asked for something to play, in the app or with a button elsewhere. */
    fun userPlays() {
        holds = false
        deviceLoadsUntil = NOT
    }

    /**
     * A Cast device starts to play. True when that is what it was still loading as the timer ran out: pause it. Once only, and not for
     * ever, because someone can also press play on the device itself.
     */
    fun stopsDevice(): Boolean = (now() < deviceLoadsUntil).also { deviceLoadsUntil = NOT }

    private companion object {
        const val NOT = Long.MIN_VALUE
        const val LONGEST_LOAD_MS = 2 * 60_000L
    }
}
