package com.wittrplayer.app.service

import android.app.job.JobScheduler
import android.os.Handler
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wittrplayer.app.WittrPlayerApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** No job of the app may start while its main thread is still busy with the start, see [QuietStart]. */
@RunWith(AndroidJUnit4::class)
class QuietStartDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as WittrPlayerApp

    @Test
    fun aBusyMainThread_holdsTheWorkUp() = runBlocking {
        val main = Handler(Looper.getMainLooper())
        // As at a slow start: the first screen, and the player a moment after it
        var busyUntil = 0L
        main.post { Thread.sleep(3_000); main.postDelayed({ Thread.sleep(2_000); busyUntil = System.nanoTime() }, 300) }
        QuietStart.watch({ System.nanoTime() / 1_000_000 }) { withContext(Dispatchers.Main) {} }
        val calmFor = (System.nanoTime() - busyUntil) / 1_000_000
        assertTrue("The start was over before the main thread was done", busyUntil > 0)
        assertTrue("Only $calmFor ms after the main thread was done", calmFor >= 1_500)
    }

    @Test
    fun workManager_waitsForTheStart() {
        assertSame(QuietStart.executor, app.workManagerConfiguration.taskExecutor)
        // Once the start is over nothing is held up any more
        val done = CountDownLatch(1)
        runBlocking { QuietStart.await() }
        val from = System.nanoTime()
        QuietStart.executor.execute(done::countDown)
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertTrue((System.nanoTime() - from) / 1_000_000 < 1_500)
    }

    /** Android starts such a job by itself after a restart of the phone, when the app may just be starting. */
    @Test
    fun noJobIsKeptOverARestartOfThePhone() {
        assertEquals(emptyList<Int>(), app.getSystemService(JobScheduler::class.java).allPendingJobs.filter { it.isPersisted }.map { it.id })
    }
}
