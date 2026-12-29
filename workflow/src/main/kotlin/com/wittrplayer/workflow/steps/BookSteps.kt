package com.wittrplayer.workflow.steps

import com.wittrplayer.workflow.Node
import com.wittrplayer.workflow.AppState
import com.wittrplayer.workflow.Ep
import com.wittrplayer.workflow.Fd
import com.wittrplayer.workflow.Picker
import com.wittrplayer.workflow.RigProblem
import com.wittrplayer.workflow.Run
import com.wittrplayer.workflow.Step
import com.wittrplayer.workflow.Steps
import com.wittrplayer.workflow.Steps.openPodcasts
import com.wittrplayer.workflow.Tone
import com.wittrplayer.workflow.Words
import java.util.Random

/** An audiobook on the phone: a folder with its parts, or with a folder for each CD. [path] is its place on the shelf. */
class AudioBook(val path: List<String>, val parts: MutableList<Pair<String, Int>>) {
    val title get() = path.last()
    val folder get() = path.joinToString("/")
}

/** A folder with audiobooks, some of them in a folder of their writer. */
class Shelf(random: Random, count: Int) {
    val name = "Books"
    private val words = Words(random)
    val books = MutableList(count) { i ->
        val title = words.book()
        val path = if (random.nextBoolean()) listOf(words.person(), title) else listOf(title)
        // One of them has more than nine parts, without a zero before the number: 2 comes before 10
        val parts = if (i == 0) 11 else 2 + random.nextInt(4)
        val discs = i % 3 == 1
        AudioBook(path, MutableList(parts) { p ->
            val file = "$title ${if (i == 0) "${p + 1}" else "%02d".format(p + 1)}.wav"
            (if (discs) "CD${1 + p * 2 / parts}/$file" else file) to if (i == 0) 20 + random.nextInt(15) else 35 + random.nextInt(40)
        })
    }
    fun more(random: Random): AudioBook = words.book().let { title -> AudioBook(listOf(title), MutableList(2) { p -> "$title 0${p + 1}.wav" to 35 + random.nextInt(30) }) }
}

/** Books in folders on the phone. */
object BookSteps {
    private const val ROOT = "/sdcard/${Picker.FOLDER}"

    private fun Run.put(shelf: Shelf, book: AudioBook, parts: List<Pair<String, Int>> = book.parts) {
        val local = dir.resolve("audio").apply { deleteRecursively() }
        for ((path, seconds) in parts) local.resolve("${book.folder}/$path").apply { parentFile.mkdirs() }.writeBytes(Tone.wav(seconds))
        // The folder first, then what is in it: "push" into a folder that is there puts it inside
        val place = "$ROOT/${shelf.name}"
        fun isThere(path: String) = "yes" in device.sh("[ -d '$path' ] && echo yes")
        // On a device that has just started the storage may come a moment later, and what was made before that is gone
        fun make(): Boolean { device.sh("mkdir -p '$place'"); Thread.sleep(500); return isThere(place) }
        if (!waitUntil(30) { make() && make() }) throw RigProblem("The folder for the books could not be made")
        for (folder in local.listFiles()!!) {
            device.adb("push", folder.path, "$place/", seconds = 300)
            if (!isThere("$place/${folder.name}")) throw RigProblem("The book \"${folder.name}\" was not copied into a folder of its own")
        }
        local.deleteRecursively()
    }

    /** The app looks into the folder when the user asks: "Rescan folder". */
    private fun Run.rescan() {
        tap("Menu")
        tap("Rescan folder")
        Thread.sleep(if (isSlow) 9000 else 4000)
    }

    fun putBooks(shelf: Shelf) = Step("Copy ${shelf.books.size} audiobooks to the phone: " + shelf.books.joinToString { "\"${it.folder}\" (${it.parts.size} parts)" }) {
        shelf.books.forEach { put(shelf, it) }
    }

    /** @param asFolder one entry with the books in it, or an entry for each book */
    fun add(shelf: Shelf, asFolder: Boolean) = Step("Add the folder with the books, " + if (asFolder) "as a folder" else "each folder as its own book") {
        openPodcasts()
        tap("Add podcast")
        tap("Add folder")
        tap("Browse Folder")
        picker.chooseFolder(shelf.name)
        find("Add as a folder", if (isSlow) 120 else 40)
        tap(if (asFolder) "Add as a folder" else "Add each folder as its own book")
        tap("Add")
        val files = shelf.books.sumOf { it.parts.size }
        waitUntil(if (isSlow) 180 else 60) { stateNow()?.let { s -> s.episodes.count { s.feed(it)?.isFolder == true } } == files }
        check(shelf)
    }

    /** Every book of the shelf is there once, with its parts in their order. */
    private fun Run.check(shelf: Shelf) {
        val state = stateNow() ?: throw RigProblem("The app is not running")
        for (book in shelf.books) {
            val feeds = state.feeds.filter { it.isFolder && it.title.substringBefore(" (") == book.title }
            if (feeds.size != 1) { fail("Books", "\"${book.title}\" is in the app ${feeds.size} times"); continue }
            val has = state.episodes.filter { it.feedId == feeds[0].id && it.isDownloaded }.map { it.filePath }.toSet()
            val should = book.parts.map { it.first }.toSet()
            if (has != should) fail("Books", "\"${book.title}\" has ${should.size} parts, and the app shows ${has.size}. Missing: ${should - has}, too many: ${has - should}")
        }
    }

    private fun Run.books(state: AppState): List<Fd> =
        state.feeds.filter { f -> f.isFolder && state.episodes.any { it.feedId == f.id && it.isDownloaded } }.sortedBy { it.title }

    private fun Run.parts(state: AppState, book: Fd): List<Ep> = state.episodes.filter { it.feedId == book.id && it.isDownloaded }
        .sortedWith(compareBy({ it.filePath.orEmpty().substringBeforeLast('/', "") }, { Regex("(\\d+)\\.wav$").find(it.filePath.orEmpty())?.groupValues?.get(1)?.toInt() ?: 0 }))

    /** The screen of [book], through the folders above it. */
    private fun Run.open(state: AppState, book: Fd) {
        openPodcasts()
        val entry = book.folder?.let { id -> state.feeds.firstOrNull { it.id == id } }
        if (entry == null) { tap(book.title); return }
        tap(entry.title)
        find("Folder")
        val path = book.own("pathInFolder")?.asString.orEmpty().split('/')
        path.forEach { tap(rowOf(it)); Thread.sleep(700) }
    }

    /** The row of a folder. The card with "Continue" above the rows has the name of a book too, and only its button does something. */
    private fun Run.rowOf(name: String): Node {
        scrollTo(name)
        for (stroke in 0 until 40) {
            val screen = screenAtRest()
            screen.findAll(name).lastOrNull { n -> isReachable(screen, n) && (listOf(n) + screen.ancestors(n)).let { all -> all.any { it.isClickable } && all.none { it.tag == "mini_player" } } }
                ?.let { return it }
            if (!scrollOn()) break
        }
        throw RigProblem("\"$name\" has no row to tap. The screen says: ${screen().words()}")
    }

    /** Everything that waits is of the book that plays. */
    private fun Run.expectOnly(book: Fd, episode: Long?, from: Long?) {
        var position = device.playing().position
        // While the sound starts, a slow phone may still give the place 0. A part that really started over is not this far after so short a time
        val began = System.currentTimeMillis()
        while (from != null && position < from - 2500 && System.currentTimeMillis() - began < 3000) {
            Thread.sleep(1000)
            val later = device.playing().position
            if (later >= from - 2500 + (System.currentTimeMillis() - began) / 2) position = later
        }
        val now = stateNow() ?: return
        val current = now.current?.let { now.byId[it] }
        note("Playing: $current of \"${book.title}\" at ${position / 1000} s, ${now.waiting.size} parts after it")
        // A part that had only seconds to go may be over by now, and the next one plays
        val asked = episode?.let { now.byId[it] }
        val mayBeOver = from != null && asked != null && asked.duration > 0 && asked.duration - from < 15_000
        if (current?.feedId != book.id) fail("Books", "\"${book.title}\" was asked for, and $current plays")
        else if (mayBeOver && asked!!.playState == "PLAYED") note("$asked had only seconds to go, and is over")
        else if (episode != null && current.id != episode) fail("Books", "\"${book.title}\" was left at $asked, and goes on with $current")
        else if (from != null && position < from - 2500) fail("Books", "$current was left at ${from / 1000} s, and goes on at ${position / 1000} s")
        now.waiting.mapNotNull { now.byId[it] }.firstOrNull { it.feedId != book.id }?.let { fail("Books", "$it is of another book, and waits after \"${book.title}\"") }
        journal.expectPlaying = true
    }

    /** "Play" or "Continue": the book goes on where it was, whatever was played in between. */
    fun play(pick: Int) = Step("Go on with a book") {
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val books = books(state).filter { b -> state.episodes.any { it.feedId == b.id && it.isDownloaded && it.playState != "PLAYED" } }
        if (books.isEmpty()) { note("Every book is finished"); return@Step }
        val book = books[pick % books.size]
        val last = parts(state, book).firstOrNull { it.id == book.lastPlayed }
        note("\"${book.title}\"" + if (last == null) ", not begun" else ", last at $last, ${last.position / 1000} s, ${last.playState}")
        if (state.current == last?.id && device.playing().isPlaying) { note("It is playing already"); journal.expectPlaying = true; return@Step }
        open(state, book)
        journal.changedUpNext = true
        // A book that holds other books has their list there, and is played from its menu; any other from "Play All"
        tap("Menu")
        val isAll = has("Play All")
        if (isAll) tap("Play All") else tap("Play")
        Thread.sleep(3000)
        // "Play All" of a book starts at the first part that is not finished
        val expected = if (isAll) parts(state, book).firstOrNull { it.playState != "PLAYED" } else last?.takeIf { it.playState != "PLAYED" }
        expectOnly(book, expected?.id, expected?.position)
    }

    /** A tap on a part. */
    fun playPart(pick: Int) = Step("Play a part of a book") {
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val books = books(state)
        if (books.isEmpty()) { note("There is no book"); return@Step }
        val book = books[pick % books.size]
        val part = parts(state, book).let { it[pick / 7 % it.size] }
        note("$part of \"${book.title}\"")
        open(state, book)
        journal.changedUpNext = true
        if (part.playState == "PLAYED") journal.positionMoved += part.id
        // The part before it may come to its end while the book is opened or scrolled: then it plays by itself, and its button says "Pause"
        fun isPlayingIt() = stateNow()?.current == part.id && device.playing().isPlaying
        fun already() { note("It is playing already"); journal.expectPlaying = true }
        if (isPlayingIt()) { already(); return@Step }
        try { tap("Play ${part.title}") } catch (e: RigProblem) {
            if (!isPlayingIt()) throw e
            already()
            return@Step
        }
        Thread.sleep(3000)
        expectOnly(book, part.id, if (part.playState == "PLAYED") null else part.position)
        // The parts after it follow in the order of their numbers, 2 before 10
        val now = stateNow() ?: return@Step
        val after = parts(state, book).dropWhile { it.id != part.id }.drop(1).map { it.id }
        if (now.waiting != after) fail("Books", "After $part come ${now.waiting.map { now.byId[it]?.title }}, and the book goes on with ${after.map { state.byId[it]?.title }}")
    }

    /** The last part plays to its end: then it is quiet, whatever other books there are. */
    fun finishBook(pick: Int) = Step("Play the last part of a book to its end") {
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val books = books(state)
        if (books.isEmpty()) { note("There is no book"); return@Step }
        val book = books[pick % books.size]
        val part = parts(state, book).last()
        open(state, book)
        journal.changedUpNext = true
        journal.positionMoved += part.id
        if (state.current != part.id || !device.playing().isPlaying) tap("Play ${part.title}")
        Thread.sleep(3000)
        Steps.finishEpisode().action(this)
        val now = stateNow()
        val next = now?.current?.let { now.byId[it] }
        if (next != null && next.feedId != book.id) fail("Books", "\"${book.title}\" ended, and the app went on with $next")
        journal.expectPlaying = false
    }

    fun newFiles(shelf: Shelf, pick: Int, isBook: Boolean) = Step(if (isBook) "A new book appears in the folder" else "A new part appears in a book") {
        if (isBook) shelf.more(random).let { shelf.books += it; put(shelf, it); note("\"${it.title}\"") }
        else {
            val book = shelf.books.filter { b -> b.parts.none { "/" in it.first } }.let { it[pick % it.size] }
            val number = book.parts.size + 1
            val part = "${book.title} ${if (book.parts.size >= 10) "$number" else "%02d".format(number)}.wav" to 40
            book.parts += part
            put(shelf, book, listOf(part))
            note("\"${part.first}\"")
        }
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val entry = state.feeds.firstOrNull { it.isFolder && it.title == shelf.name }
        openPodcasts()
        if (entry != null) { tap(entry.title); find("Folder"); rescan() }
        else {
            // Books on their own are looked through one by one, and the folder above them at the daily update
            passTime(25 * 3_600_000L)
            device.runDueJobs()
            goHome()
            tap("Menu")
            tap("Update all")
        }
        val files = shelf.books.sumOf { it.parts.size }
        waitUntil(if (isSlow) 90 else 40) { stateNow()?.let { s -> s.episodes.count { s.feed(it)?.isFolder == true && it.isDownloaded } } == files }
        check(shelf)
    }

    /** The memory card is out: the folder is not there. Nothing is lost, and all is as before when it is back. */
    fun folderGone(shelf: Shelf, isGone: Boolean) = Step(if (isGone) "The folder with the books is gone, as with a memory card that is taken out" else "The folder with the books is back") {
        val before = stateNow() ?: throw RigProblem("The app is not running")
        if (device.playing().isPlaying) { goHome(); if (has("Pause")) tap("Pause") }
        journal.expectPlaying = false
        val (from, to) = "$ROOT/${shelf.name}" to "$ROOT/.away"
        device.sh(if (isGone) "mv '$from' '$to'" else "mv '$to' '$from'")
        Thread.sleep(1500)
        val entry = before.feeds.firstOrNull { it.isFolder && it.title == shelf.name } ?: books(before).firstOrNull() ?: before.feeds.first { it.isFolder }
        openPodcasts()
        tap(entry.title)
        Thread.sleep(1500)
        rescan()
        val now = stateNow() ?: throw RigProblem("The app is not running")
        note("The app says: ${now.feeds.first { it.id == entry.id }.own("lastUpdateError")?.asString ?: "nothing"}")
        if (now.feeds.size < before.feeds.size) fail("Books", "${before.feeds.size - now.feeds.size} books are gone from the app")
        if (now.episodes.size < before.episodes.size) fail("Books", "${before.episodes.size - now.episodes.size} parts are gone from the app, with what was played")
        if (isGone && now.feeds.first { it.id == entry.id }.own("lastUpdateError") == null) fail("Books", "The folder is not there, and the app does not say so")
        if (!isGone) check(shelf)
    }

    fun sort(pick: Int, label: String, column: String) = Step("Sort the parts of a book: \"$label\"") {
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val books = books(state).filter { it.own("pathInFolder")?.asString != "" }
        if (books.isEmpty()) { note("There is no book"); return@Step }
        val book = books[pick % books.size]
        note("\"${book.title}\"")
        open(state, book)
        tap("Menu")
        tap("Sort by")
        tap(label)
        Thread.sleep(1000)
        val has = stateNow()?.feeds?.firstOrNull { it.id == book.id }?.own("episodeSortOrder")?.asString ?: "FILE_NAME_ASC"
        if (has != column) fail("Settings", "\"${book.title}\" was sorted by \"$label\", and the app has $has")
    }
}
