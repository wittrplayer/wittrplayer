package com.wittrplayer.workflow

import com.wittrplayer.workflow.steps.AfterTap
import com.wittrplayer.workflow.steps.afterTapOnPlay
import org.junit.Assert.assertEquals
import org.junit.Test

/** "Play" on an episode that stands at its last moment ends it at once. The rig must not look for it again: Binger 20. */
class AfterTapTest {
    @Test
    fun anEpisodeAtItsEnd_isOverAtOnce() {
        assertEquals(AfterTap.ENDED, afterTapOnPlay(came = false, playState = "PLAYED"))
        assertEquals("the player may still show it for a moment", AfterTap.ENDED, afterTapOnPlay(came = true, playState = "PLAYED"))
    }

    @Test
    fun anEpisodeThatPlays_hasStarted() = assertEquals(AfterTap.STARTED, afterTapOnPlay(came = true, playState = "IN_PROGRESS"))

    @Test
    fun aTapThatDidNothing_isTappedAgain() = assertEquals(AfterTap.NOTHING, afterTapOnPlay(came = false, playState = "NEW"))
}
