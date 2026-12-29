package com.wittrplayer.app.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.wittrplayer.app.data.backup.BackupStorage
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.ImportItemEntity
import com.wittrplayer.app.data.local.entity.ImportOutcome
import com.wittrplayer.app.data.local.entity.SmartPlaylistEntity
import com.wittrplayer.app.data.repository.DownloadTestBed
import com.wittrplayer.app.data.repository.ImportStatus
import com.wittrplayer.app.data.repository.OpmlImporter
import com.wittrplayer.app.data.settings.AppSettings
import com.wittrplayer.app.data.settings.MiniPlayerSize
import com.wittrplayer.app.data.settings.OnboardingStep
import com.wittrplayer.app.domain.usecase.feed.ImportOpmlUseCase
import com.wittrplayer.app.ui.components.IMPORT_COMPLETE
import com.wittrplayer.app.ui.navigation.Screen
import com.wittrplayer.app.ui.screens.about.Licence
import com.wittrplayer.app.ui.screens.onboarding.OnboardingScreen
import com.wittrplayer.app.ui.screens.onboarding.OnboardingViewModel
import com.wittrplayer.app.ui.startup.StorageFullScreen
import com.wittrplayer.app.ui.theme.WittrPlayerTheme
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Nothing that a user reads or taps stands under the buttons or the gesture bar of Android, under the status bar or a camera cut-out, or
 * behind the keyboard: see SafeArea. This walks through every screen, both panels, the player, and every menu and dialog that a tap opens.
 *
 * It reads from the device where Android draws, so run it with three buttons and with gestures, upright and on its side, with a cut-out,
 * and on a small screen (docs/TEST_EMULATORS.md).
 */
class SafeAreaTest : PlayingApp() {

    private companion object { const val TAG = "SafeAreaTest" }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val found = LinkedHashSet<String>()
    private var playlistId = 0L
    private var categoryId = 0L
    private var shelfId = 0L

    /** What the app would open outside itself, such as a file picker, does not open: the walk stays in the app. */
    private val nothingOutside = object : Instrumentation.ActivityMonitor() {
        override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? =
            if (intent.component?.packageName == instrumentation.targetContext.packageName) null
            else Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
    }

    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    @Before
    fun prepare() = runBlocking {
        shell("settings put secure show_ime_with_hard_keyboard 1")
        instrumentation.uiAutomation.serviceInfo = instrumentation.uiAutomation.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        instrumentation.addMonitor(nothingOutside)
        clear()   // a walk that broke off leaves its things behind
        playlistId = db.smartPlaylistDao().upsertPlaylist(SmartPlaylistEntity(name = "Safe playlist", sortOrder = -1))
        categoryId = db.categoryDao().upsertCategory(CategoryEntity(name = "Safe category", sortOrder = 1))
        // Books, two folders deep, so that there is a folder between them
        shelfId = db.feedDao().upsertFeed(FeedEntity(url = "content://safe/tree/b", title = "Safe books", isVirtualFeed = true, virtualFeedFolderPath = "content://safe/tree/b", pathInFolder = ""))
        for (n in 1..8) {
            val book = db.feedDao().upsertFeed(FeedEntity(
                url = "content://safe/tree/b/$n", title = "Safe book $n", isVirtualFeed = true, virtualFeedFolderPath = "content://safe/tree/b/$n",
                inFolder = shelfId, pathInFolder = "Writer/Safe book $n", autoUpdate = false
            ))
            db.episodeDao().insertEpisodes(listOf(EpisodeEntity(feedId = book, guid = "b$n", title = "Part $n", url = "content://safe/$n", filePath = "$n.mp3")))
        }
    }

    @After
    fun tidy() = runBlocking {
        instrumentation.removeMonitor(nothingOutside)
        clear()
    }

    private suspend fun clear() {
        db.importDao().clear()
        settings.edit { it.remove(AppSettings.IMPORT_NOTICE) }
        db.smartPlaylistDao().getPlaylistById(playlistId)?.let { db.smartPlaylistDao().deletePlaylist(it) }
        db.categoryDao().getCategoryById(categoryId)?.let { db.categoryDao().deleteCategory(it) }
        db.feedDao().getAllFeedsList().filter { it.url.startsWith("content://safe/") }.forEach { db.feedDao().deleteFeed(it) }
    }

    // ── Where Android draws, and what stands there ───────────────────────────

    /** The top of the keyboard on the screen, or null. A window of Android tells it: the app is not asked. */
    private fun keyboardTop(): Float? = instrumentation.uiAutomation.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let { window ->
        android.graphics.Rect().also(window::getBoundsInScreen).takeIf { it.height() > 0 }?.top?.toFloat()
    }

    /** The part of the screen that belongs to the app. */
    private fun free(): Rect {
        val keyboard = keyboardTop()
        return compose.runOnUiThread {
            val window = compose.activity.window.decorView
            val android = ViewCompat.getRootWindowInsets(window)!!.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val at = IntArray(2).also(window::getLocationOnScreen)
            val bottom = (at[1] + window.height - android.bottom).toFloat()
            Rect((at[0] + android.left).toFloat(), (at[1] + android.top).toFloat(), (at[0] + window.width - android.right).toFloat(), minOf(bottom, keyboard ?: bottom))
        }
    }

    private fun SemanticsNode.words(): String? = config.getOrNull(SemanticsProperties.EditableText)?.text?.takeIf { it.isNotEmpty() }
        ?: config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text } ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()

    /** What shows of it, on the screen. A dialog and a menu are windows of their own, with places of their own. */
    private fun SemanticsNode.shown(): Rect = boundsInRoot.translate(positionOnScreen - positionInRoot)

    private val content = hasClickAction() or SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) or SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)

    /** Looks at everything that shows now, in every window of the app. */
    private fun look(where: String) {
        compose.waitForIdle()
        fun crossing(): List<String> {
            val free = free()
            return compose.onAllNodes(content, useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { node ->
                val words = node.words()
                val shown = node.shown()
                if (!node.layoutInfo.isPlaced || shown.width < 1f || shown.height < 1f || words == "Close panel") return@mapNotNull null   // the shade beside a panel
                val sides = listOfNotNull(
                    "left".takeIf { shown.left < free.left - 1.5f }, "top".takeIf { shown.top < free.top - 1.5f },
                    "right".takeIf { shown.right > free.right + 1.5f }, "bottom".takeIf { shown.bottom > free.bottom + 1.5f }
                )
                if (sides.isEmpty()) null else "\"${words ?: "something to tap"}\" crosses the $sides: $shown in $free"
            }
        }
        // A window or the keyboard can still be on its way
        var now = crossing()
        for (again in 1..10) if (now.isEmpty()) return else { Thread.sleep(150); compose.waitForIdle(); now = crossing() }
        now.forEach { report("$where: $it") }
    }

    /** Also in the log, in case the walk breaks off. */
    private fun report(what: String) {
        if (found.add("${(fontScale * 100).toInt()}% $what")) Log.w(TAG, "${(fontScale * 100).toInt()}% $what")
    }

    /** Most of what shows further down, so that nothing is passed over. False at the end. */
    private fun scrollOnePage(): Boolean {
        val lists = compose.onAllNodes(hasScrollAction())
        var moved = false
        for (index in lists.fetchSemanticsNodes().indices) {
            fun at() = runCatching { lists[index].fetchSemanticsNode() }.getOrNull()?.takeIf { it.layoutInfo.isPlaced }
            val node = at() ?: continue
            val range = node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) ?: continue
            if (node.config.getOrNull(SemanticsActions.ScrollBy) == null || node.boundsInRoot.height < 1f || range.value() >= range.maxValue()) continue
            val before = range.value()
            runCatching { lists[index].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, node.boundsInRoot.height * 0.7f) } }
            compose.waitForIdle()
            if (at()?.config?.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value?.invoke() != before) moved = true
        }
        return moved
    }

    private fun scrollToTheEnd() {
        val lists = compose.onAllNodes(hasScrollAction())
        for (index in lists.fetchSemanticsNodes().indices) {
            val node = runCatching { lists[index].fetchSemanticsNode() }.getOrNull() ?: return
            if (node.layoutInfo.isPlaced && node.config.getOrNull(SemanticsActions.ScrollBy) != null) runCatching { lists[index].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) } }
        }
        compose.waitForIdle()
    }

    private fun assertNothingFound() = assertEquals("under the buttons of Android, the status bar, a cut-out or the keyboard:\n" + found.joinToString("\n"), 0, found.size)

    // ── The way through the app ──────────────────────────────────────────────

    private fun windows() = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size

    private fun closeWindows() {
        for (attempt in 1..6) {
            if (windows() <= 1 && keyboardTop() == null) return
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            compose.waitForIdle()
            Thread.sleep(150)
        }
    }

    /** Every screen of the app with the way to open it. A new [Screen] has to be added here: [everyScreen_isInTheWalk]. */
    private val screens: Map<Screen, () -> String> = mapOf(
        Screen.MyEpisodes to { Screen.MyEpisodes.route }, Screen.AllPublished to { Screen.AllPublished.route }, Screen.Settings to { Screen.Settings.route },
        Screen.AddFeed to { Screen.AddFeed.route }, Screen.CategoryManagement to { Screen.CategoryManagement.route },
        Screen.SmartPlaylists to { Screen.SmartPlaylists.route }, Screen.Downloads to { Screen.Downloads.route },
        Screen.FeedEpisodes to { Screen.FeedEpisodes.createRoute(feedId) }, Screen.FeedSettings to { Screen.FeedSettings.createRoute(feedId) },
        Screen.Folder to { Screen.Folder.createRoute(shelfId, "Writer") }, Screen.Playlist to { Screen.Playlist.createRoute(playlistId) },
        Screen.PodcastSearch to { Screen.PodcastSearch.route }, Screen.EpisodeNotes to { Screen.EpisodeNotes.createRoute(first) },
        Screen.BackupRestore to { Screen.BackupRestore.route }, Screen.AddFolderFeed to { Screen.AddFolderFeed.route }, Screen.About to { Screen.About.route },
        Screen.Help to { Screen.Help.route }, Screen.Licences to { Screen.Licences.route },
        Screen.LicenceText to { Screen.LicenceText.createRoute(Licence.entries.first()) }
    )

    /** Opens it anew, whatever was open. */
    private fun open(to: Screen) {
        closeWindows()
        // Back first, and then on, as a user goes. In one go the new screen stands there while the field of the old one loses the cursor:
        // Android 8 then gives it to the field of the new one, and the keyboard comes up
        compose.runOnUiThread { navigation.popBackStack(Screen.MyEpisodes.route, inclusive = false) }
        compose.waitForIdle()
        compose.runOnUiThread {
            navigation.navigate(screens.getValue(to)()) { if (to == Screen.MyEpisodes) popUpTo(Screen.MyEpisodes.route) { inclusive = true } }
        }
        compose.waitUntil("$to is open", 10_000) { shownCount(if (to == Screen.MyEpisodes) "Podcasts" else "Back") > 0 && navigation.currentDestination?.route == to.route }
        Thread.sleep(250)   // until the screen before it has faded
        compose.waitForIdle()
    }

    private fun openPanel(description: String) {
        open(Screen.MyEpisodes)
        // On a small phone on its side a message can stand over the button for as long as it is there
        repeat(4) {
            if (shownCount("Close panel") > 0) return@repeat
            if (it > 0) Log.w(TAG, "The tap on \"$description\" opened no panel, with ${windows()} windows and ${compose.onAllNodes(content).fetchSemanticsNodes().mapNotNull { node -> node.words()?.take(30) }.takeLast(12)}")
            tapDescription(description)
            Thread.sleep(if (it == 0) 300 else 3_000)
        }
        compose.waitUntil("the panel is open", 10_000) { shownCount("Close panel") == 1 }
        compose.waitForIdle()
    }

    private fun closePanel() {
        closeWindows()
        repeat(3) { if (shownCount("Close panel") > 0) back() }
        compose.waitUntil("the panel is closed", 10_000) { shownCount("Close panel") == 0 }
    }

    @Test
    fun everyScreen_isInTheWalk() {
        val all = Screen::class.java.declaredClasses.map { it.simpleName }.toSet() - "Companion" - "FullPlayer"   // the player is a sheet, see below
        assertEquals(all, screens.keys.map { it.javaClass.simpleName }.toSet())
    }

    @Test
    fun everyScreen_bothPanels_andThePlayer_withoutAPlayer_andWithBothLooks() {
        fun walk(player: String) {
            for (scale in listOf(1f, 2f)) {
                compose.runOnIdle { fontScale = scale }
                for (screen in screens.keys) {
                    open(screen)
                    look("$screen, $player")
                    scrollToTheEnd()
                    look("the end of $screen, $player")
                }
                for (panel in listOf("Podcasts", "Up next, ")) {
                    openPanel(panel)
                    look("the panel $panel, $player")
                    scrollToTheEnd()
                    look("the end of the panel $panel, $player")
                    closePanel()
                }
            }
        }
        walk("no player")
        compose.runOnIdle { fontScale = 1f }
        open(Screen.MyEpisodes)
        play()
        for (floating in listOf(false, true)) {
            setLook(floating, if (floating) MiniPlayerSize.SMALL else MiniPlayerSize.LARGE)
            waitForPlayer()
            walk(if (floating) "floating player" else "player as a bar")
        }
        for (floating in listOf(false, true)) {
            setLook(floating)
            walkWithTheImportCard(if (floating) "floating player" else "player as a bar")
        }
        for (scale in listOf(1f, 2f)) {
            compose.runOnIdle { fontScale = scale }
            open(Screen.MyEpisodes)
            compose.runOnIdle { screen.value = Screen.FullPlayer }
            compose.waitUntil("the player is open", 10_000) { isShown("Now playing") }
            Thread.sleep(400)
            look("the player")
            scrollToTheEnd()
            look("the end of the player")
            back()
            compose.waitUntil("the player is closed", 10_000) { !isShown("Now playing") }
        }
        assertNothingFound()
    }

    /** The card about a finished import stands below every screen. */
    private fun walkWithTheImportCard(player: String) {
        runBlocking { db.importDao().insert(listOf(ImportItemEntity(title = "Player podcast", feedId = feedId, outcome = ImportOutcome.KNOWN))) }
        for (scale in listOf(1f, 2f)) {
            compose.runOnIdle { fontScale = scale }
            for (screen in listOf(Screen.MyEpisodes, Screen.FeedEpisodes, Screen.Settings)) {
                open(screen)
                compose.waitUntil("the card is there", 10_000) { isShown(IMPORT_COMPLETE) }
                look("$screen with the card about an import, $player")
            }
        }
        runBlocking { db.importDao().clear() }
        compose.waitUntil("the card is gone", 10_000) { !isShown(IMPORT_COMPLETE) }
    }

    /** What shows instead of the app: the welcome of a new installation, and the message that the storage is full. */
    @Test
    fun theWelcome_andTheMessageThatTheStorageIsFull() {
        val bed = DownloadTestBed()
        val welcome = ImportStatus(bed.db.importDao(), bed.db.feedDao(), bed.settings).let { status ->
            OnboardingViewModel(bed.settings, OpmlImporter(ImportOpmlUseCase(bed.feeds), WorkManager.getInstance(bed.context), status, bed.context), status, BackupStorage(bed.context))
        }
        var showsWelcome by mutableStateOf(true)
        compose.runOnUiThread {
            compose.activity.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    WittrPlayerTheme(false) { if (showsWelcome) OnboardingScreen(welcome) { } else StorageFullScreen { } }
                }
            }
        }
        fun lookAtBothEnds(what: String) {
            for (scale in listOf(1f, 2f)) {
                compose.runOnIdle { fontScale = scale }
                compose.waitForIdle()
                assertTrue("$what shows something", compose.onAllNodes(content).fetchSemanticsNodes().isNotEmpty())
                look(what)
                scrollToTheEnd()
                look("the end of $what")
            }
        }
        try {
            for (step in OnboardingStep.entries) {
                welcome.goTo(step)
                compose.waitUntil("the step $step", 10_000) { welcome.step.value == step }
                lookAtBothEnds("the welcome, $step")
            }
            compose.runOnIdle { showsWelcome = false }
            lookAtBothEnds("the message that the storage is full")
        } finally {
            runBlocking { welcome.viewModelScope.coroutineContext.job.cancelAndJoin() }
            bed.close()
        }
        assertNothingFound()
    }

    /** Taps that would leave the walk, or need a server or minutes. What they open is a window of Android, or a screen that is walked anyway. */
    private val leftAlone = Regex("Skip|Not now|Update .*|Look for new.*|Refresh.*|Stop playback|Open the player", RegexOption.IGNORE_CASE)

    private fun taps(): List<Pair<String, SemanticsNode>> {
        val top = compose.onAllNodes(isRoot()).fetchSemanticsNodes().last()
        return compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { node ->
            node.root === top.root && node.layoutInfo.isPlaced && node.boundsInRoot.height > 1f && node.config.getOrNull(SemanticsProperties.Disabled) == null &&
                node.config.getOrNull(SemanticsActions.SetText) == null
        }.mapNotNull { node ->
            val name = node.words() ?: node.children.firstNotNullOfOrNull { it.words() } ?: return@mapNotNull null
            name.replace(Regex("\\d+"), "#") to node
        }.distinctBy { it.first }.filterNot { leftAlone.matches(it.first) }
    }

    private fun press(name: String): Boolean {
        val node = taps().firstOrNull { it.first == name }?.second ?: return false
        compose.runOnUiThread { node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() }
        compose.waitForIdle()
        Thread.sleep(120)
        compose.waitForIdle()
        return true
    }

    /** The windows that were opened, by the first words in them. */
    private val opened = LinkedHashSet<String>()

    private fun lookAtWindow(path: String) {
        look(path)
        opened += compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().let { nodes ->
            val top = compose.onAllNodes(isRoot()).fetchSemanticsNodes().last()
            nodes.firstOrNull { it.root === top.root }?.words().orEmpty()
        }
        typeInFields(path)
        scrollToTheEnd()
        look("$path, at its end")
    }

    /** Taps each text field, and looks with the keyboard on the screen. */
    private fun typeInFields(path: String) {
        val count = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size
        for (index in 0 until count) {
            val fields = compose.onAllNodes(hasSetTextAction())
            if (runCatching { fields[index].performSemanticsAction(SemanticsActions.OnClick) }.isFailure) continue
            var waited = 0
            while (keyboardTop() == null && waited++ < 50) Thread.sleep(100)
            assertTrue("$path: the keyboard came up", keyboardTop() != null)
            Thread.sleep(500)
            look("$path, typing")
            if (windows() == 1 && hasPlayer()) report("$path: the mini player takes the room of what is typed")
            val field = runCatching { fields[index].fetchSemanticsNode() }.getOrNull() ?: continue
            val shown = field.shown()
            // On a phone on its side the keyboard can leave less than a field with its label
            if (shown.height < minOf(field.size.height * 0.6f, 40 * compose.density.density)) report("$path: the field that is typed in shows only $shown of ${field.size}")
            typed += path
        }
    }

    private val typed = LinkedHashSet<String>()

    /** From each screen, every tap that opens a menu or a dialog, and from a menu every tap that opens a dialog. */
    private fun openEverything(where: String, isStillThere: () -> Boolean, seen: MutableSet<String>, reopen: () -> Unit) {
        Log.i(TAG, "At $where, after ${opened.size} windows")
        reopen()
        typeInFields(where)
        reopen()
        val pages = mutableListOf(taps().map { it.first })
        while (pages.size < 30 && scrollOnePage()) pages += taps().map { it.first }
        val names = pages.flatMapIndexed { page, taps -> taps.map { it to page } }.distinctBy { it.first }
        for ((name, page) in names) {
            if (!seen.add(name)) continue
            fun again(): Boolean {
                closeWindows()
                if (isStillThere() && press(name)) return true
                reopen()
                repeat(page) { scrollOnePage() }
                return press(name)
            }
            if (!again()) continue
            look("$where > $name")
            if (windows() < 2) continue
            lookAtWindow("$where > $name")
            val isMenu = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.IsPopup)).fetchSemanticsNodes().isNotEmpty()
            if (!isMenu) continue   // the buttons of a dialog do what they say, and that is not looked at here
            for (item in taps().map { it.first }) {
                if (!seen.add("$name > $item") || !again() || !press(item)) continue
                look("$where > $name > $item")
                if (windows() >= 2) lookAtWindow("$where > $name > $item")
            }
        }
        closeWindows()
    }

    private fun everyMenuAndDialog(scale: Float) {
        compose.runOnIdle { compose.activity.window.decorView.let { Log.i(TAG, "The screen is ${it.width} x ${it.height}") } }
        play()
        pauseIfPlaying()
        setLook(floating = true)
        compose.runOnIdle { fontScale = scale }
        val seen = HashSet<String>()
        for (screen in screens.keys) openEverything(
            "$screen", { navigation.currentDestination?.route == screen.route && shownCount("Close panel") == 0 && !isShown("Now playing") }, seen
        ) { closePlayerAndPanels(); open(screen) }
        for (panel in listOf("Podcasts", "Up next, ")) openEverything("the panel $panel", { shownCount("Close panel") > 0 }, seen) { closePlayerAndPanels(); openPanel(panel) }
        closePlayerAndPanels()
        openEverything("the player", { isShown("Now playing") && shownCount("Close panel") == 0 }, seen) {
            closePlayerAndPanels()
            if (!hasPlayer()) play()
            compose.runOnIdle { this.screen.value = Screen.FullPlayer }
            compose.waitUntil("the player is open", 10_000) { isShown("Now playing") }
            Thread.sleep(350)
        }
        closePlayerAndPanels()
        Log.i(TAG, "Opened ${opened.size} windows: $opened. Typed in $typed")
        assertNothingFound()
        // The walk goes by what it finds. These are the ones that it must have found, or it proves little
        val missing = listOf("Sort by", "Sleep timer", "New category", "Speed").filter { title -> opened.none { it.contains(title, ignoreCase = true) } }
        assertEquals("windows that the walk did not come to, of ${opened.size}: $opened", emptyList<String>(), missing)
        assertTrue("typed in $typed", typed.size >= 4)
    }

    private fun pauseIfPlaying() { if (com.wittrplayer.app.service.PlaybackStateHolder.isPlaying) pause() }

    private fun closePlayerAndPanels() {
        closeWindows()
        repeat(3) { if (shownCount("Close panel") > 0 || isShown("Now playing")) { back(); Thread.sleep(300); compose.waitForIdle() } }
    }

    @Test
    fun everyMenuAndDialog_andTheKeyboard() = everyMenuAndDialog(1f)

    @Test
    fun everyMenuAndDialog_andTheKeyboard_withLargeText() = everyMenuAndDialog(2f)
}
