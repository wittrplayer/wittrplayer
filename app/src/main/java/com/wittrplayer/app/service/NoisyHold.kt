package com.wittrplayer.app.service

/**
 * "Pause when headphones are disconnected", for the moments in which nothing plays yet and the player is on its way to play: between
 * two episodes, and while an episode is looked up and loaded. The player itself pauses only what plays, so a headset that was pulled
 * out in such a moment changed nothing, and the next episode started on the speaker of the phone. With this, what is on its way
 * arrives paused.
 *
 * A request of the user counts from the moment it is made: after a disconnect, the next tap on Play plays.
 *
 * @param now a clock that only goes forward, in milliseconds
 */
class NoisyHold(private val now: () -> Long) {

    private var onItsWaySince = NOT
    private var noisyAt = NOT

    /** The user asked for something to play, in the app or with a button elsewhere. What happened before no longer counts. */
    fun userAsked() { onItsWaySince = now() }

    /** An episode ended, or one is being loaded to play. The first of these moments counts, until it [arrived]. */
    fun onItsWay() { if (onItsWaySince == NOT) onItsWaySince = now() }

    /** It plays, it was paused, or nothing follows. */
    fun arrived() { onItsWaySince = NOT }

    /** The headset was disconnected, and the setting says that this pauses. */
    fun becameNoisy() { noisyAt = now() }

    /** What is on its way must not start: the headset went since it set off. Not for ever, in case nothing ever arrived. */
    val holds: Boolean
        get() = onItsWaySince != NOT && noisyAt != NOT && noisyAt >= onItsWaySince && now() - onItsWaySince < LONGEST_WAY_MS

    private companion object {
        const val NOT = Long.MIN_VALUE
        const val LONGEST_WAY_MS = 2 * 60_000L   // a sign-off between two episodes and a slow lookup take seconds
    }
}
