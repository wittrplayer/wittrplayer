package com.wittrplayer.app.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.datastore.preferences.core.edit
import com.wittrplayer.app.data.local.entity.ImportItemEntity
import com.wittrplayer.app.data.local.entity.ImportOutcome
import com.wittrplayer.app.data.local.entity.SmartPlaylistEntity
import com.wittrplayer.app.data.repository.ImportNotice
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.MiniPlayerSize
import com.wittrplayer.app.service.PlaybackMessages
import com.wittrplayer.app.ui.components.IMPORT_COMPLETE
import com.wittrplayer.app.ui.navigation.Screen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every message and the card about an import stand clear of the mini player and of the buttons of Android: without a player, and with
 * both looks in both sizes. Run it with three buttons and with gestures, upright and on its side: it reads where the buttons are.
 */
class MessagesTest : PlayingApp() {

    private var playlistId = 0L

    @After
    fun removeImport() = runBlocking {
        db.importDao().clear()
        settings.edit { it.remove(AppSettings.IMPORT_NOTICE) }
        db.smartPlaylistDao().getPlaylistById(playlistId)?.let { db.smartPlaylistDao().deletePlaylist(it) }
        Unit
    }

    private fun insets(): Insets = compose.runOnUiThread {
        ViewCompat.getRootWindowInsets(compose.activity.window.decorView)!!.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
    }

    private fun bounds(text: String): Rect {
        var last: Rect? = null
        compose.waitUntil("$text stands still", 10_000) {
            val now = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
            (now != null && now == last).also { last = now; if (!it) Thread.sleep(100) }
        }
        return last!!
    }

    private fun assertClear(what: String, found: Rect) {
        val root = root()
        val android = insets()
        assertTrue("$what has a size: $found", found.height > 0 && found.width > 0)
        assertTrue("$what is above the buttons of Android: $found in $root with $android", found.bottom <= root.bottom - android.bottom + 1f)
        assertTrue("$what is not beside them: $found in $root with $android", found.left >= android.left - 1f && found.right <= root.right - android.right + 1f)
        if (hasPlayer()) assertTrue("$what is above the player: $found and ${player()}", found.bottom <= player().top + 1f)
    }

    /** Nothing loaded, then both looks in both sizes. */
    private fun inEveryLook(check: (String) -> Unit) {
        for (floating in listOf(false, true)) { setLook(floating); check("no player, floating $floating") }
        play()
        for (floating in listOf(false, true)) for (size in MiniPlayerSize.entries) {
            setLook(floating, size)
            compose.waitUntil("the look changes", 5_000) { player().left > root().left == floating }
            waitForPlayer()
            check("$size player, floating $floating")
        }
    }

    private fun finishAnImport() = runBlocking {
        db.importDao().clear()
        db.feedDao().upsertFeed(db.feedDao().getFeedById(feedId)!!.copy(lastUpdated = 1L))
        db.importDao().insert(listOf(ImportItemEntity(title = "Player podcast", feedId = feedId, outcome = ImportOutcome.NEW)))
        settings.edit { it[AppSettings.IMPORT_NOTICE] = ImportNotice.NEW.name }
        Unit
    }

    /** How long a message stays is counted by the clock of the test. */
    private fun waitUntilGone(text: String) {
        compose.mainClock.advanceTimeBy(12_000)
        compose.waitUntil("$text is gone", 10_000) { !isShown(text) }
    }

    private fun say(text: String) = compose.runOnUiThread { PlaybackMessages.message.value = text }

    @Test
    fun theCardAboutAnImport_andAMessageAboveIt_areClearOfEverything() {
        finishAnImport()
        inEveryLook { look ->
            val card = bounds(IMPORT_COMPLETE)
            for (button in listOf("Show", "Later")) assertClear("$button ($look)", bounds(button))
            val text = "A message with $look"
            say(text)
            val message = bounds(text)
            assertClear(text, message)
            assertTrue("$look: the message leaves the card free: $message and $card", message.bottom <= card.top + 1f)
            waitUntilGone(text)
        }
        tap("Later")
        compose.waitUntil("the card is gone", 5_000) { !isShown(IMPORT_COMPLETE) }
    }

    @Test
    fun aMessageOfAScreen_andOneOfTheApp_areClearOfEverything() {
        playlistId = runBlocking { db.smartPlaylistDao().upsertPlaylist(SmartPlaylistEntity(name = "Message playlist", sortOrder = 99)) }
        inEveryLook { look ->
            compose.runOnIdle { screen.value = Screen.SmartPlaylists }
            compose.waitUntil("the playlists are open", 10_000) { isShown("Smart Playlists") }
            val lists = compose.onAllNodes(hasScrollToNodeAction())
            compose.waitUntil("the playlist is found", 10_000) {
                isShown("Message playlist") || lists.fetchSemanticsNodes().indices.any { runCatching { lists[it].performScrollToNode(hasText("Message playlist")) }.isSuccess }
            }
            tap("Message playlist")
            tap("Editor")
            tapDescription("Save")
            assertClear("the message of the screen ($look)", bounds("Playlist saved"))
            waitUntilGone("Playlist saved")
            compose.runOnIdle { screen.value = Screen.MyEpisodes }
            compose.waitUntil("back on My Episodes", 10_000) { shownCount("Podcasts") == 1 }
            say("A message with $look")
            assertClear("the message of the app ($look)", bounds("A message with $look"))
            waitUntilGone("A message with $look")
        }
        tapDescription("Podcasts")   // above an open panel too
        compose.waitUntil(10_000) { shownCount("Close panel") == 1 }
        say("A message over a panel")
        val android = insets()
        assertTrue(bounds("A message over a panel").bottom <= root().bottom - android.bottom + 1f)
    }
}
