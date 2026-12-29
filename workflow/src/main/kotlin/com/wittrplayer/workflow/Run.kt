package com.wittrplayer.workflow

import java.io.File
import java.util.Random

/** A rule that did not hold. */
class Broken(val rule: String, val what: String)

/** Thrown by a step after it reported a broken rule, when the run cannot go on from there. */
class Stop : RuntimeException()

/** One thing that happens in a run, in the words of the plan. */
class Step(val words: String, val leavesAppGone: Boolean = false, val action: Run.() -> Unit)

/**
 * What the user did in one step, so that the rules know what may have changed. Everything that changes without an entry here, the app
 * did by itself.
 */
class Journal {
    /** Downloads the user deleted. */
    val deleted = HashSet<Long>()
    /** Episodes the user took out of My Episodes, or marked as played. */
    val leftMyEpisodes = HashSet<Long>()
    /** Episodes whose position the user moved. */
    val positionMoved = HashSet<Long>()
    var changedUpNext = false
    /** The user put episodes in My Episodes, or in another order. */
    var changedMyEpisodes = false
    /** Podcasts and folders that the user removed. */
    val removed = HashSet<Long>()
    /** The user asked for the clean-up of all downloads, so the limits hold for every podcast right away. */
    var cleanedUp = false
    /** The whole library was replaced, or the app itself: what was before says nothing. The step compares for itself. */
    var isNewLibrary = false
    /** The phone when the step began. */
    var netBefore = Net.WIFI
    var wasStorageFull = false
    var refreshedByHand = false
    /** What the step should leave: playing, not playing, or null when the rig cannot know. */
    var expectPlaying: Boolean? = null
}

/** What the rig knows about the run, apart from what the app says. */
class World {
    /** The general settings as chosen on the Settings screen: the key of the app, and the value it should store. */
    val general = LinkedHashMap<String, String>()
    /** A podcast's own settings as chosen on its Settings tab: the title of the podcast, the column, the value. */
    val own = HashMap<String, MutableMap<String, String>>()
    var net = Net.WIFI
    var isInCall = false
    var isStorageFull = false
    /** Episodes the user said yes to streaming over mobile data. */
    val streamConfirmed = HashSet<Long>()
    /** When the user last asked for new episodes by hand, in the time of the run. Such an update may go on for a while. */
    var updatedByHandAt = Long.MIN_VALUE
    /** A headset button reaches the app only after it has played since it started (there is no media button receiver, by choice).
     *  This is the process that last played */
    var playedAs: String? = null
    /** When a download was first seen waiting although nothing stood in its way, in the time of the PC. */
    val waitingSince = HashMap<Long, Long>()
    /** How many downloads there were at that moment: a queue that moves on is not stuck. */
    var downloads = 0
    /** The sleep timer ran out, and the user has done nothing since: how often the phone had been touched by then. See [Device.touches]. */
    var asleepAtTouch: Int? = null
    /** An older version of the app is installed. The rules are about the version of today, so they wait until it is updated. */
    var isOldApp = false
}

/** One run: a persona, a number, a device. It has the hands of the user ([tap], [scrollTo]) and the eyes of the rig ([state]). */
class Run(
    val number: Int, val persona: Persona, val label: String, val isSlow: Boolean, val device: Device, val dir: File, val apk: String,
    val days: Int?, private val directory: Directory? = null
) {
    /** Everything random in a run comes from its number and the name of its persona, and from nothing else. */
    private val seed = number * 1_000_003L + persona.name.fold(7L) { sum, c -> sum * 31 + c.code }
    val random = Random(seed)
    val world = World()
    var journal = Journal()
    private var offset = 0L
    val server = FakeServer(Random(seed xor 0x5DEECE66DL), persona.podcasts(Random(seed + 1)), persona.catalogue, ::now) { world.net }
    val broken = mutableListOf<Broken>()
    /** Broken rules about looks. The run goes on after one, and each is reported once. */
    val flaws = mutableListOf<Broken>()
    private val flawsSeen = HashSet<String>()
    private val steps = dir.resolve("steps.txt")
    var before: AppState? = null
    private var logcatRead = 0L

    val picker = Picker(this)

    /** The way of the device to the podcast directory, which a restart takes away. */
    fun reachDirectory() {
        if (directory == null) return
        if (server.directoryPort == 0) server.openDirectory(directory.tls())
        directory.reach(device, server.directoryPort)
    }

    /** The time of the run: that of the PC, plus the days that passed. */
    fun now() = System.currentTimeMillis() + offset

    fun passTime(millis: Long) {
        offset += millis
        device.setClock(now())
    }

    fun note(text: String) { steps.appendText("      $text\n") }
    fun stepLine(text: String) { steps.appendText("$text\n") }
    fun fail(rule: String, what: String) { broken += Broken(rule, what); note("BROKEN, $rule: $what") }

    /** A fault in how the screen looks. [place] is what makes it the same fault when it shows again. */
    fun flaw(rule: String, place: String, what: String) {
        if (!flawsSeen.add("$rule|$place")) return
        flaws += Broken(rule, what)
        note("BROKEN, $rule: $what (the run goes on)")
        runCatching { device.screenshot(dir.resolve("looks-${flaws.size}.png")) }
    }

    // ── The eyes ─────────────────────────────────────────────────────────────

    fun screen(): Screen = Screen(device.hook("ui")?.getAsJsonObject("ui"))
    /** Null when the app is not running. An app that is just starting may not have an answer yet, and is asked again. */
    fun stateNow(): AppState? {
        repeat(6) {
            val answer = device.hook("state") ?: return null
            if (answer.has("tables")) return AppState(answer)
            Thread.sleep(1000)
        }
        return null
    }

    /** The episode of the app for one of the server, and the other way. */
    fun served(episode: Ep): Episode? = server.episodeByGuid(episode.guid)
    fun podcastOf(feed: Fd): Podcast? = server.podcasts.firstOrNull { it.title == feed.title }

    /** A setting as it should apply to a podcast: its own if it has one, else the general one. */
    fun effective(feed: Fd?, column: String, key: String, default: String): String =
        feed?.let { world.own[it.title]?.get(column) } ?: world.general[key] ?: default

    // ── The hands ────────────────────────────────────────────────────────────

    /** Brings the app to the front, and starts it when it is not running. */
    fun openApp() {
        repeat(3) {
            device.launch()
            repeat(40) {
                val screen = screen()
                if (screen.top.isNotEmpty()) {
                    // The app offers the backups of an earlier installation; a user who starts afresh says no
                    if (screen.has("Earlier backups")) { tap("Not now"); Thread.sleep(700) }
                    return
                }
                Thread.sleep(500)
            }
        }
        throw RigProblem("The app does not come to the front")
    }

    /** The next episode of a list may ask to stream at any moment, also when the user is busy with something else, who then says no. */
    private fun cancelsStream(screen: Screen): Boolean {
        if (!screen.hasDialog || !screen.has("Mobile data") || !screen.has("Stream")) return false
        tap(screen.find("Cancel") ?: return false)
        note("The app asked about mobile data in the middle of this; the user said cancel")
        journal.expectPlaying = null
        Thread.sleep(1000)
        return true
    }

    /** Waits until the screen says [label]. */
    fun find(label: String, seconds: Int = 10): Node {
        var screen = screen()
        repeat(seconds * 2) {
            screen.find(label)?.let { return it }
            cancelsStream(screen)
            Thread.sleep(500)
            screen = screen()
        }
        throw RigProblem("Nothing on screen says \"$label\". It says: ${screen.words()}")
    }

    fun has(label: String, seconds: Int = 0): Boolean {
        repeat(seconds * 2 + 1) {
            if (screen().has(label)) return true
            if (seconds > 0) Thread.sleep(500)
        }
        return false
    }

    fun tap(node: Node) { device.tap(node.x, node.y) }

    /** Taps what says [label], after scrolling to it when it is not on screen. */
    fun tap(label: String, seconds: Int = 10) {
        tap(scrollTo(label, seconds))
        Thread.sleep(if (isSlow) 900 else 500)
    }

    /** A place of [node] that a finger can reach: not under the mini player, and not under Android's buttons as long as its list can move on. */
    internal fun isReachable(screen: Screen, node: Node): Boolean {
        if (node.height < 12) return false
        val list = screen.ancestors(node).firstOrNull { it.scroll != null }
        // Asking Android where its buttons are takes a moment, so only for what is near the lower end
        if (list != null && list.scroll!!.first < list.scroll.second && node.y > list.top + list.height * 85 / 100) {
            val buttons = device.navigationButtons()
            if (buttons != null && node.x in buttons[0]..buttons[2] && node.y in buttons[1]..buttons[3]) return false
        }
        val player = screen.tagged("mini_player") ?: return true
        // The full player, a dialog and an open panel lie over the mini player
        if (screen.tagged("player_sheet") != null || screen.hasDialog || screen.has("Close panel")) return true
        if (node === player || screen.ancestors(node).any { it === player }) return true
        return !(node.x in player.left..player.right && node.y in player.top..player.bottom)
    }

    /** Waits until [isDone], looking every half second. False when it did not come. */
    fun waitUntil(seconds: Int, isDone: () -> Boolean): Boolean {
        repeat(seconds * 2) { if (isDone()) return true; Thread.sleep(500) }
        return isDone()
    }

    /** What says [label] in the list, and not in the mini player, which shows the title of its episode too. */
    private fun inList(screen: Screen, label: String): Node? {
        val player = screen.tagged("mini_player")
        return screen.findAll(label).lastOrNull { node -> player == null || screen.ancestors(node).none { it === player } }
    }

    /**
     * The list a finger would move: the one on top. A panel that is open lies over the list of the screen behind it, and comes later
     * in what the app describes.
     */
    private fun listIn(screen: Screen): Node? {
        // Of those that lie in one another, as in a dialog that scrolls as a whole, the one that has somewhere to go
        val all = screen.top.filter { it.scroll != null }
        val lists = all.filter { (it.scroll?.second ?: 0.0) > 0.0 }.ifEmpty { all }
        val largest = lists.maxOfOrNull { it.width.toLong() * it.height } ?: return null
        return lists.last { it.width.toLong() * it.height >= largest * 3 / 10 }
    }

    /** The screen once its list has stopped moving: a tap on a list that still runs on only stops it. */
    internal fun screenAtRest(): Screen {
        var screen = screen()
        repeat(8) {
            Thread.sleep(350)
            val next = screen()
            if (listIn(next)?.scroll == listIn(screen)?.scroll) return next
            screen = next
        }
        return screen
    }

    /**
     * Scrolls the list on screen until it shows [label], first down to its end and then back up to its start. What shows but cannot be
     * tapped, because the edge of the list or the mini player covers it, is brought into the clear the way that it needs to go.
     */
    fun scrollTo(label: String, seconds: Int = 10, inList: Boolean = false): Node {
        fun Screen.shows(label: String) = if (inList) inList(this, label) else find(label)
        // First a moment for it to appear by itself, as long as there is nothing to scroll
        waitUntil(seconds) { screen().let { s -> s.shows(label) != null || s.top.any { it.scroll != null && it.scroll.second > 0 } } }
        var screen = screenAtRest()
        val trail = StringBuilder()
        var nudges = 0
        for (direction in listOf(1, -1)) {
            for (stroke in 0 until 150) {
                val node = screen.shows(label)
                if (node != null && isReachable(screen, node)) return node
                if (node == null && cancelsStream(screen)) { screen = screenAtRest(); continue }
                val list = listIn(screen)
                    ?: throw RigProblem("Nothing on screen says \"$label\", and nothing scrolls. It says: ${screen.words()}")
                val (at, end) = list.scroll!!
                if (node != null) {
                    // It is there and cannot be tapped: where it lies says why
                    trail.append(" !").append(at.toInt()).append('/').append(end.toInt()).append(':').append(node.top).append('-').append(node.bottom)
                    if (nudges++ >= 12) throw RigProblem("\"$label\" is on screen and does not come where it can be tapped (${trail.trim()})")
                    drag(list, isDown = node.y > list.y, percent = 20)
                } else {
                    trail.append(if (direction == 1) " v" else " ^").append(at.toInt()).append('/').append(end.toInt())
                    if ((direction == 1 && at >= end) || (direction == -1 && at <= 0.0)) break
                    // Near its start a list that is pulled down far looks for new episodes, so the last strokes are short
                    if (direction == 1) drag(list, isDown = true, percent = 30, millis = 600)
                    else drag(list, isDown = false, percent = if (at < 1000) 12 else 30, millis = 600)
                }
                screen = screenAtRest()
            }
        }
        throw RigProblem("Nothing on screen says \"$label\", also after scrolling (${trail.trim()}). It says: ${screen.words()}")
    }

    /**
     * Moves [list] by [percent] of its height, towards its end ([isDown]) or its start: in its upper part, clear of the mini player. The
     * finger is slow, so that the list does not run on and pass what is looked for.
     */
    private fun drag(list: Node, isDown: Boolean, percent: Int, millis: Int = 900) {
        val low = list.top + list.height * (25 + percent) / 100
        val high = list.top + list.height * 25 / 100
        if (isDown) device.swipe(list.x, low, list.x, high, millis) else device.swipe(list.x, high, list.x, low, millis)
    }

    /** The list on screen moves on by a third of its height. False at its end. */
    fun scrollOn(): Boolean {
        val list = listIn(screenAtRest()) ?: return false
        if (list.scroll!!.first >= list.scroll.second) return false
        drag(list, isDown = true, percent = 30)
        screenAtRest()
        return true
    }

    /** Presses "Play" when nothing plays. Between two episodes that button shows for a moment too, and is gone before a finger is there. */
    fun pressPlay() {
        if (waitUntil(3) { device.playing().isPlaying }) return
        screen().find("Play")?.let(::tap)
        Thread.sleep(500)
    }

    /** The keyboard may come by itself, and pushes a window with a field up: a tap where the field was would close that window. */
    internal fun atRest(field: () -> Node): Node {
        var at = field()
        repeat(8) {
            Thread.sleep(400)
            val now = field()
            if (now.top == at.top && now.bottom == at.bottom) return now
            at = now
        }
        return at
    }

    /** Puts [text] in the place of what the field says that now says [was], and looks whether it came through. */
    fun typeOver(was: String, text: String) {
        fun fields() = screen().top.filter { it.isEditable }
        // On a small screen with a card or the player below it, only the edge of the field may show: a finger then hits what is beside it
        for (stroke in 1..6) {
            val now = screenAtRest()
            val list = listIn(now) ?: break
            val field = now.top.lastOrNull { it.isEditable && it.text == was } ?: break
            if (field.height >= list.width / 12) break
            drag(list, isDown = field.y > list.y, percent = 20)
        }
        val place = fields().indexOfLast { it.text == was }
        if (place < 0) throw RigProblem("There is no field that says \"$was\"")
        fun field() = fields().getOrNull(place) ?: throw RigProblem("The field that said \"$was\" is gone")
        for (attempt in 1..4) {
            if (attempt == 1 || !device.isKeyboardUp()) {
                tap(atRest(::field))
                Thread.sleep(if (isSlow) 2000 else 600)
            }
            device.clearField(field().text?.length ?: 0)
            device.type(text)
            if (waitUntil(5) { field().text == text }) break
        }
        if (field().text != text) throw RigProblem("\"$text\" was typed, and the field says \"${field().text}\"")
        device.hideKeyboard()
    }

    fun type(text: String) {
        fun field() = screen().top.lastOrNull { it.isEditable } ?: throw RigProblem("There is no field to type in")
        val was = field().text.orEmpty()
        // A slow phone gives the field the keyboard later than the tap, and what is typed before that is lost
        for (attempt in 1..4) {
            // With the keyboard up the field has the cursor, and on a small screen a tap could land on a key
            if (attempt == 1 || !device.isKeyboardUp()) {
                tap(atRest(::field))
                Thread.sleep(if (isSlow) 2000 else 600)
            }
            field().text.orEmpty().let { if (it != was) device.clearField(it.length) }
            device.type(text)
            if (waitUntil(5) { text in field().text.orEmpty() }) break
        }
        if (text !in field().text.orEmpty()) throw RigProblem("\"$text\" was typed, and the field says \"${field().text}\"")
        Thread.sleep(600)
        device.hideKeyboard()
    }

    /** Back to My Episodes, with every panel, sheet, menu and dialog closed. */
    fun goHome() {
        openApp()
        repeat(8) {
            val screen = screen()
            val isHome = !screen.hasDialog && screen.tagged("player_sheet") == null && !screen.has("Close panel") && !screen.has("Back") &&
                screen.has("My Episodes")
            if (isHome) return
            if (screen.top.isEmpty()) openApp() else {
                device.back()
                // A slow phone needs a moment for it, and a second "Back" too early would leave the app. Times and numbers change by themselves
                fun Screen.names() = top.mapNotNull { it.label }.filter { name -> name.none(Char::isDigit) }.toSet()
                waitUntil(if (isSlow) 6 else 3) { screen().names() != screen.names() }
            }
            Thread.sleep(800)
        }
        throw RigProblem("No way back to My Episodes. The screen says: ${screen().words()}")
    }

    /** The "More options" button of the card that shows [title]: the first one at or below the title. */
    fun menuOf(title: String): Node {
        return buttonOf(title, "More options") ?: throw RigProblem("The card of \"$title\" has no menu on screen. It says: ${screen().words()}")
    }

    /**
     * The button [label] of the card that shows [title]. Every card ends with a row of buttons, the last of which is "More options":
     * the row of this card is the first one below its title.
     */
    fun buttonOf(title: String, label: String): Node? {
        repeat(6) {
            scrollTo(title, inList = true)
            val screen = screen()
            val name = inList(screen, title) ?: return@repeat
            val more = screen.findAll("More options").filter { it.top >= name.top - 4 }.minByOrNull { it.top }
            if (more != null && isReachable(screen, more)) {
                return screen.findAll(label).firstOrNull { it.y in more.top..more.bottom }
            }
            // The row is below the screen or behind the mini player: the list has to come up a little, slowly, so that it does not run on
            val list = listIn(screen) ?: return null
            drag(list, isDown = true, percent = 15)
            screenAtRest()
        }
        return null
    }

    // ── Rest ─────────────────────────────────────────────────────────────────

    /** Whether nothing stands in the way of a download: Wi-Fi, and room on the phone. */
    fun canDownload() = world.net == Net.WIFI && !world.isStorageFull

    /**
     * Waits until the app has come to rest: the database stopped changing, the server is no longer asked anything, and no download
     * is on its way. A download that does not finish in a while is left to the rule about stuck downloads. Null when the app is not
     * running.
     */
    fun rest(): AppState? {
        val quiet = server.latency + 2000
        val patience = System.currentTimeMillis() + (if (isSlow) 60_000 else 25_000)
        var last: String? = null
        var calm = 0
        var state = stateNow() ?: return null
        while (true) {
            val downloading = canDownload() && state.episodes.any { it.download == "DOWNLOADING" }
            val asked = server.requests.lastOrNull()?.let { now() - it.at < quiet } == true
            val picture = picture(state)
            calm = if (picture == last && !asked && (!downloading || System.currentTimeMillis() > patience)) calm + 1 else 0
            if (calm >= 2) return state
            if (System.currentTimeMillis() > patience + 90_000) return state
            last = picture
            Thread.sleep(700)
            state = stateNow() ?: return null
        }
    }

    /** What matters for "at rest": not the position of the episode that plays. */
    private fun picture(state: AppState): String =
        state.episodes.joinToString(",") { "${it.id}${it.download[0]}${it.download.length}${it.playState[0]}${if (it.isInMyEpisodes) 1 else 0}" } +
            "|${state.myEpisodes}|${state.current}|${state.waiting}|" + state.feeds.joinToString(",") { "${it.lastUpdated}${it.problem}" } +
            "|${state.files.size}"

    /** The crashes and freezes that Android wrote down since the last look. */
    fun crashes(): List<String> {
        val file = dir.resolve("logcat.txt")
        if (!file.isFile || file.length() <= logcatRead) return emptyList()
        val lines = file.inputStream().use { it.skip(logcatRead); it.readBytes() }.toString(Charsets.UTF_8).lines()
        logcatRead = file.length()
        val found = mutableListOf<String>()
        lines.forEachIndexed { i, line ->
            if ("FATAL EXCEPTION" in line && lines.drop(i + 1).take(4).any { "Process: ${Device.PACKAGE}" in it }) {
                found += "The app crashed: " + lines.drop(i + 1).take(4).joinToString(" / ") { it.substringAfter(": ").take(160) }
            }
            if ("ANR in ${Device.PACKAGE}" in line) found += "The app froze (Android: \"not responding\")"
        }
        // Nothing that a persona does takes away the right to write in the app's own folder, so every download that follows fails too
        if (lines.any { "WP.Download" in it && "EACCES" in it }) flaw("Files", "no right to write", "The app was not allowed to store a download in its own folder")
        // Android 11 and later write down who asks to hear about the network. The app needs that a few times, not all the time
        val busiest = lines.filter { "requestNetwork for uid" in it && ("RequestorPackageName: ${Device.PACKAGE}]" in it || "RequestorPkg: ${Device.PACKAGE}" in it) }.groupingBy { it.take(11) }.eachCount().values.maxOrNull() ?: 0
        if (busiest > 300) flaw("Quiet", "network", "The app asked Android $busiest times in one minute to be told about the network")
        return found
    }
}
