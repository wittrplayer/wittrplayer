package com.wittrplayer.app.ui

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A setting is chosen and the screen closes in the same moment, as when the user taps a choice and then Back at once. */
class KeptChoiceTest {

    @get:Rule val folder = TemporaryFolder()

    private val key = booleanPreferencesKey("chosen")

    private fun settings(name: String) = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + SupervisorJob())) {
        folder.newFile("$name.preferences_pb").also { it.delete() }
    }

    @Test
    fun `a choice that is kept is stored, though its screen is gone before the write`() = runBlocking {
        val store = settings("kept")
        val screen = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        screen.keep { store.edit { it[key] = true } }
        screen.cancel()
        delay(500)
        assertEquals(true, store.data.first()[key])
        // and a choice made on a screen that has just closed, as the last tap before Back
        screen.keep { store.edit { it[key] = false } }.join()
        assertEquals(false, store.data.first()[key])
    }

    @Test
    fun `the way it was written before loses it`() = runBlocking {
        val store = settings("lost")
        val screen = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        screen.launch { store.edit { it[key] = true } }
        screen.cancel()
        delay(500)
        assertEquals("the settings refuse a write whose screen is gone", null, store.data.first()[key])
    }
}
