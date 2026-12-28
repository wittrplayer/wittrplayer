package com.wittrplayer.app.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepStopTest {

    private var time = 1_000L
    private val stop = SleepStop { time }

    @Test
    fun `nothing starts by itself after the timer ran out, however long that takes`() {
        assertFalse(stop.holds)
        stop.ranOut(deviceIsLoading = false)
        time += 8 * 3_600_000L
        assertTrue(stop.holds)
    }

    @Test
    fun `the next thing that the user asks for plays`() {
        stop.ranOut(deviceIsLoading = true)
        stop.userPlays()
        assertFalse(stop.holds)
        assertFalse(stop.stopsDevice())
    }

    /** A device cannot be paused while it still loads, and starts when it has the episode. */
    @Test
    fun `a Cast device that was still loading is paused once, when it starts`() {
        stop.ranOut(deviceIsLoading = true)
        time += 4_000
        assertTrue(stop.stopsDevice())
        assertFalse("somebody pressed play on the device itself", stop.stopsDevice())
        assertTrue(stop.holds)
    }

    @Test
    fun `play on a device that was not loading, or much later, is left alone`() {
        stop.ranOut(deviceIsLoading = false)
        assertFalse(stop.stopsDevice())
        stop.ranOut(deviceIsLoading = true)
        time += 10 * 60_000L
        assertFalse(stop.stopsDevice())
    }
}
