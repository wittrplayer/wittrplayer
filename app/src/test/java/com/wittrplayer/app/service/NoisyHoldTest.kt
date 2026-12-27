package com.wittrplayer.app.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoisyHoldTest {

    private var time = 1_000L
    private val hold = NoisyHold { time }

    @Test
    fun `a headset that goes between two episodes keeps the next one from starting`() {
        hold.onItsWay()            // the episode ended
        time += 40
        hold.becameNoisy()
        time += 60
        hold.onItsWay()            // the next one is loaded: the way began when the first ended
        assertTrue(hold.holds)
    }

    @Test
    fun `and one that goes while an episode is looked up and loaded`() {
        hold.userAsked()           // a tap on an episode
        hold.onItsWay()
        time += 15
        hold.becameNoisy()
        assertTrue(hold.holds)
    }

    @Test
    fun `at the very moment the episode ends it holds too`() {
        hold.onItsWay()
        hold.becameNoisy()
        assertTrue(hold.holds)
    }

    @Test
    fun `a headset that went earlier, while something played, does not stop what the user asks for afterwards`() {
        hold.becameNoisy()         // the player paused itself for this
        hold.arrived()
        time += 5_000
        hold.userAsked()
        hold.onItsWay()
        assertFalse(hold.holds)
    }

    @Test
    fun `after it held, the next tap on Play plays`() {
        hold.onItsWay()
        time += 10
        hold.becameNoisy()
        assertTrue(hold.holds)
        hold.arrived()             // loaded, paused
        assertFalse(hold.holds)
        time += 3_000
        hold.userAsked()
        assertFalse(hold.holds)
    }

    @Test
    fun `nothing on its way, nothing held, and a way that never ended is forgotten`() {
        assertFalse(hold.holds)
        hold.becameNoisy()
        assertFalse(hold.holds)
        hold.onItsWay()            // an episode ended and nothing followed
        time += 3 * 60_000
        hold.becameNoisy()
        assertFalse(hold.holds)
    }
}
