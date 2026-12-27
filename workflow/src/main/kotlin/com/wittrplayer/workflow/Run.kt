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
}

/** One run: a persona, a number, a device. It has the hands of the user ([tap], [scrollTo]) and the eyes of the rig ([state]). */
class Run(
    val number: Int, val persona: Persona, val label: String, val isSlow: Boolean, val device: Device, val dir: File, val apk: String,
    val days: Int?
) {
    /** Everything random in a run comes from its number and the name of its persona, and from nothing else. */
    private val seed = number * 1_000_003L + persona.name.fold(7L) { sum, c -> sum * 31 + c.code }
    val random = Random(seed)
    val world = World()
    var journal = Journal()
    private var offset = 0L
    val server = FakeServer(Random(seed xor 0x5DEECE66DL), persona.podcasts(Random(seed + 1)), ::now) { world.net }
    val broken = mutableListOf<Broken>()
    /** Broken rules about looks. The run goes on after one, and each is reported once. */
    val flaws = mutableListOf<Broken>()
    private val flawsSeen = HashSet<String>()
    private val steps = dir.resolve("steps.txt")
    var before: AppState? = null
    private var logcatRead = 0L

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

    /** Waits until the screen says [label]. */
    fun find(label: String, seconds: Int = 10): Node {
        var screen = screen()
        repeat(seconds * 2) {
            screen.find(label)?.let { return it }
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

    /** A place of [node] that a finger can reach: not under the mini player. */
    private fun isReachable(screen: Screen, node: Node): Boolean {
        if (node.height < 12) return false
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
    private fun screenAtRest(): Screen {
        var screen = screen()
        repeat(8) {
            Thread.sleep(350)
            val next = screen()
            if (listIn(next)?.scroll == listIn(screen)?.scroll) return next
            screen = next
        }
        return screen
    }

    /** Scrolls the list on screen until it shows [label], first down to its end and then back up to its start. */
    fun scrollTo(label: String, seconds: Int = 10, inList: Boolean = false): Node {
        fun Screen.shows(label: String) = if (inList) inList(this, label) else find(label)
        // First a moment for it to appear by itself, as long as there is nothing to scroll
        waitUntil(seconds) { screen().let { s -> s.shows(label) != null || s.top.any { it.scroll != null && it.scroll.second > 0 } } }
        var screen = screenAtRest()
        val trail = StringBuilder()
        for (direction in listOf(1, -1)) {
            for (stroke in 0 until 40) {
                screen.shows(label)?.takeIf { isReachable(screen, it) }?.let { return it }
                val list = listIn(screen)
                    ?: throw RigProblem("Nothing on screen says \"$label\", and nothing scrolls. It says: ${screen.words()}")
                val (at, end) = list.scroll!!
                val isFound = screen.shows(label) != null
                trail.append(if (direction == 1) " v" else " ^").append(at.toInt()).append('/').append(end.toInt())
                if (!isFound && ((direction == 1 && at >= end) || (direction == -1 && at <= 0.0))) break
                // A short stroke in the upper part of the list: clear of the mini player, and never far enough to pass an item by
                val from = list.top + list.height * 55 / 100
                val to = list.top + list.height * 25 / 100
                if (direction == 1) device.swipe(list.x, from, list.x, to, 600) else device.swipe(list.x, to, list.x, from, 600)
                screen = screenAtRest()
            }
        }
        throw RigProblem("Nothing on screen says \"$label\", also after scrolling (${trail.trim()}). It says: ${screen.words()}")
    }

    fun type(text: String) {
        val field = screen().top.lastOrNull { it.isEditable } ?: throw RigProblem("There is no field to type in")
        tap(field)
        Thread.sleep(600)
        device.type(text)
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
            if (screen.top.isEmpty()) openApp() else device.back()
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
            device.swipe(list.x, list.top + list.height * 50 / 100, list.x, list.top + list.height * 35 / 100, 900)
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
        return found
    }
}
