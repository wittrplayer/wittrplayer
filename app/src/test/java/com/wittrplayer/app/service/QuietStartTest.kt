package com.wittrplayer.app.service

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the app may ask Android for jobs after it started. A main thread that is busy from one time to another answers at the end of it. */
@OptIn(ExperimentalCoroutinesApi::class)
class QuietStartTest {

    private suspend fun TestScope.over(vararg busy: LongRange): Long {
        QuietStart.watch({ currentTime }) { busy.firstOrNull { currentTime in it }?.let { delay(it.last - currentTime) } }
        return currentTime
    }

    @Test
    fun `a calm start is over in two seconds`() = runTest { assertEquals(2_000L, over()) }

    @Test
    fun `a first screen that takes eight seconds is waited for`() = runTest { assertTrue(over(0L..8_000L) in 9_900L..10_500L) }

    @Test
    fun `the player that is built after the first screen is waited for too`() = runTest {
        // Run 36 of the Commuter: the first screen, a moment, the list, a moment, the player
        assertTrue(over(0L..8_800L, 9_000L..11_600L, 12_100L..20_100L, 20_500L..26_500L) in 28_400L..29_000L)
    }

    @Test
    fun `short work now and then does not hold it up`() = runTest { assertEquals(2_800L, over(100L..250L, 700L..850L, 1_500L..1_650L), 900L) }

    @Test
    fun `a phone that is never calm gets its jobs after forty seconds, at a moment when it answers`() = runTest {
        val end = over(*Array(100) { it * 1_000L..it * 1_000L + 900 })
        assertTrue("$end", end in 40_000L..41_000L)
    }

    private fun assertEquals(expected: Long, actual: Long, within: Long) = assertTrue("$actual", actual in expected - within..expected + within)
}
