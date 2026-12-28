package com.wittrplayer.app.widget

import android.appwidget.AppWidgetManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A widget with a period wakes the phone each time, also at night with nothing new to show. The list widget did so every hour. */
class WidgetPeriodTest {

    @Test
    fun noWidgetWakesThePhoneOnATimer() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val own = AppWidgetManager.getInstance(context).installedProviders.filter { it.provider.packageName == context.packageName }
        assertTrue("${own.size} widgets", own.size >= 2)
        own.forEach { assertEquals(it.provider.shortClassName, 0, it.updatePeriodMillis) }
    }
}
