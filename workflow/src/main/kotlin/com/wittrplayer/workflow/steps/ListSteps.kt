package com.wittrplayer.workflow.steps

import com.wittrplayer.workflow.AppState
import com.wittrplayer.workflow.FakeServer
import com.wittrplayer.workflow.Library
import com.wittrplayer.workflow.Net
import com.wittrplayer.workflow.Podcast
import com.wittrplayer.workflow.RigProblem
import com.wittrplayer.workflow.Run
import com.wittrplayer.workflow.Step
import com.wittrplayer.workflow.Steps.openPodcasts
import com.wittrplayer.workflow.Steps.openSettings
import com.wittrplayer.workflow.Stop
import com.wittrplayer.workflow.Picker

/** The layouts in which other podcast apps write their list. The names are those of the samples in app/src/test/resources/opml. */
enum class Layout(val words: String) { BEYONDPOD("as BeyondPod writes it"), POCKET_CASTS("as Pocket Casts writes it"), ANTENNAPOD("as AntennaPod writes it") }

/** What there is to say about one line of a podcast list. */
enum class Kind {
    /** A podcast that works. */
    FINE,
    /** Its first address answers with a new one. */
    MOVED,
    /** Nothing is at its address any more. */
    LOST,
    /** The same podcast as another line, with the address in capitals. */
    TWICE,
    /** The line has no address. */
    NO_ADDRESS
}

class Entry(val podcast: Podcast, val category: String?, val kind: Kind) {
    val name get() = if (kind == Kind.NO_ADDRESS) "${podcast.title} (old)" else podcast.title
    fun address(server: FakeServer): String? = when (kind) {
        Kind.NO_ADDRESS -> null
        Kind.LOST -> server.base + podcast.lostPath
        Kind.TWICE -> (server.base + podcast.firstPath).replace("http://", "HTTP://")
        else -> server.base + podcast.firstPath
    }
}

/** A podcast list in a file. */
class PodcastList(val layout: Layout, val entries: List<Entry>) {
    val file = "podcasts-${layout.name.lowercase()}.opml"

    /** Only BeyondPod writes categories; the other two write one long list. */
    fun categoryOf(entry: Entry): String? = entry.category.takeIf { layout == Layout.BEYONDPOD }

    fun text(server: FakeServer): String = buildString {
        fun line(indent: String, e: Entry) {
            val address = e.address(server)?.let { " xmlUrl=\"$it\"" }.orEmpty()
            appendLine(
                when (layout) {
                    Layout.BEYONDPOD -> "$indent<outline text=\"${e.name}\" type=\"rss\"$address />"
                    Layout.POCKET_CASTS -> "$indent<outline type=\"rss\" text=\"${e.name}\"$address />"
                    Layout.ANTENNAPOD -> "$indent<outline text=\"${e.name}\" title=\"${e.name}\" type=\"rss\"$address htmlUrl=\"http://example.com/${e.podcast.k}\" />"
                }
            )
        }
        when (layout) {
            Layout.BEYONDPOD -> {
                appendLine("<?xml version='1.0' encoding='utf-8' standalone='no' ?>\n<opml version=\"1.1\">\n  <head><title>BeyondPod Feeds</title></head>\n  <body>")
                for ((category, group) in entries.groupBy { it.category }) {
                    if (category == null) group.forEach { line("    ", it) }
                    else {
                        appendLine("    <outline text=\"$category\">")
                        group.forEach { line("      ", it) }
                        appendLine("    </outline>")
                    }
                }
                appendLine("  </body>\n</opml>")
            }
            Layout.POCKET_CASTS -> {
                appendLine("<?xml version=\"1.0\" encoding=\"utf-8\" standalone=\"yes\"?>\n<opml version=\"1.0\">\n  <head>\n    <title>Pocket Casts Feeds</title>\n  </head>\n  <body>\n    <outline text=\"feeds\">")
                entries.forEach { line("      ", it) }
                appendLine("    </outline>\n  </body>\n</opml>")
            }
            Layout.ANTENNAPOD -> {
                appendLine("<?xml version='1.0' encoding='UTF-8' standalone='no' ?>\n<opml version=\"2.0\">\n  <head>\n    <title>AntennaPod Subscriptions</title>\n  </head>\n  <body>")
                entries.forEach { line("    ", it) }
                appendLine("  </body>\n</opml>")
            }
        }
    }
}

/** Podcast lists from other apps, and the search. */
object ListSteps {

    internal fun Run.openBackup() {
        openSettings()
        tap("Backups and restore")
        find("Backup & Restore")
    }

    private fun Run.put(list: PodcastList) {
        val file = dir.resolve(list.file).apply { writeText(list.text(server)) }
        device.adb("push", file.path, "/sdcard/${Picker.FOLDER}/${list.file}")
    }

    /** Waits until every podcast of the import has loaded or has said why not. Returns the state then. */
    private fun Run.waitForImport(entries: Int): AppState {
        var state: AppState? = null
        val isDone = waitUntil(60 + entries * (if (isSlow) 8 else 2)) {
            Thread.sleep(1000)
            state = stateNow()
            val items = state?.table("import_items").orEmpty()
            val ids = items.mapNotNull { it.get("feedId")?.asLong }.toSet()
            items.size >= entries && state!!.feeds.filter { it.id in ids }.all { it.lastUpdated > 0 || it.problem != null || it.hasFailed || it.own("lastUpdateError") != null }
        }
        if (!isDone) fail("Import", "The podcasts of an import have not all loaded after ${60 + entries * (if (isSlow) 8 else 2)} seconds: " +
            "${state?.feeds?.count { it.lastUpdated == 0L && it.problem == null }} still say nothing")
        return state ?: throw RigProblem("The app is not running")
    }

    /**
     * Loads [list] and checks that every line of it is accounted for: as a podcast, as the same as another one, or as a line without an
     * address. What the app says about it on screen has to agree.
     */
    fun import(list: PodcastList, inWelcome: Boolean = false) = Step(
        "Load a list of ${list.entries.size} podcasts, ${list.layout.words}" + if (inWelcome) ", in the welcome" else ""
    ) {
        put(list)
        journal.refreshedByHand = true
        world.updatedByHandAt = now()
        if (inWelcome) tap("Load a podcast list") else { openBackup(); tap("Import") }
        picker.open(list.file)
        val state = waitForImport(list.entries.size)
        val items = state.table("import_items").map { Triple(it.get("title")?.asString.orEmpty(), it.get("outcome")?.asString.orEmpty(), it.get("feedId")?.asLong ?: 0) }
        note("Outcomes: ${items.groupingBy { it.second }.eachCount()}")
        if (items.size != list.entries.size) fail("Import", "The file has ${list.entries.size} podcasts, and the app accounts for ${items.size}")
        val categories = state.table("categories").associate { it.get("id").asLong to it.get("name").asString }
        for (entry in list.entries) {
            val item = items.firstOrNull { it.first == entry.name && (it.second == "MERGED") == (entry.kind == Kind.TWICE) } ?: items.firstOrNull { it.first == entry.name }
            if (item == null) { fail("Import", "\"${entry.name}\" is in the file, and the app does not mention it"); continue }
            val feed = state.feeds.firstOrNull { it.id == item.third }
            when {
                entry.kind == Kind.NO_ADDRESS -> if (item.second != "NO_ADDRESS") fail("Import", "\"${entry.name}\" has no address in the file, and the app calls it ${item.second}")
                feed == null -> fail("Import", "\"${entry.name}\" was in the file as ${entry.kind}, and is no podcast in the app (${item.second})")
                item.second == "NEW" && list.categoryOf(entry) != null && categories[feed.category] != list.categoryOf(entry) ->
                    fail("Import", "\"${entry.name}\" is in the category \"${list.categoryOf(entry)}\" of the file, and in \"${categories[feed.category]}\" in the app")
                entry.kind == Kind.MOVED && !feed.url.endsWith(entry.podcast.path) && item.second == "NEW" ->
                    fail("Import", "\"${entry.name}\" moved to a new address, and the app still has the old one")
                entry.kind == Kind.LOST && item.second == "NEW" && feed.problem == null -> fail("Import", "Nothing is at the address of \"${entry.name}\", and the app does not say so")
            }
        }
        // Each podcast once
        val lines = list.entries.filter { it.kind != Kind.NO_ADDRESS }.map { it.podcast.k }.toSet()
        val doubled = state.feeds.groupBy { it.title }.filter { it.value.size > 1 }.keys
        if (doubled.isNotEmpty()) fail("Import", "Twice in the list of podcasts: $doubled")
        val missing = lines.count { k -> server.podcasts.first { it.k == k }.let { p -> state.feeds.none { it.url.endsWith("/p${p.k}/feed.xml") } } }
        if (missing > 0) fail("Import", "$missing podcasts of the file are not in the list of podcasts")
        if (inWelcome) {
            tap("Show my podcasts", if (isSlow) 60 else 30)
            Thread.sleep(1500)
        } else if (has("Your import is complete", 20)) note("The app says: ${screen().top.firstOrNull { it.text?.contains(" ready") == true }?.text}")
    }

    /** The same file once more: nothing may change. */
    fun importAgain(list: PodcastList) = Step("Load the same list once more") {
        openSettings()
        rest()
        val before = Library(stateNow() ?: throw RigProblem("The app is not running"))
        put(list)
        openBackup()
        tap("Import")
        picker.open(list.file)
        journal.refreshedByHand = true
        world.updatedByHandAt = now()
        // The outcomes are written anew
        waitUntil(40) { stateNow()?.table("import_items").orEmpty().let { items -> items.isNotEmpty() && items.all { it.get("outcome").asString in listOf("KNOWN", "PLACED", "NO_ADDRESS", "MERGED") } } }
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val outcomes = state.table("import_items").groupingBy { it.get("outcome").asString }.eachCount()
        note("Outcomes: $outcomes")
        if ("NEW" in outcomes) fail("Import", "The second import of the same file added ${outcomes["NEW"]} podcasts")
        val differences = before.differences(Library(state))
        if (differences.isNotEmpty()) fail("Import", "The second import of the same file changed ${differences.size} things: ${differences.take(5).joinToString("; ")}")
    }

    /** "Find this podcast": from a podcast that is gone to the address it has now. */
    fun findPodcast(pick: Int) = Step("Find a podcast that is gone from its address: \"Find this podcast\"") {
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val lost = state.feeds.filter { !it.isFolder && "/lost/" in it.url && it.problem != null }
        val feed = lost.takeIf { it.isNotEmpty() }?.let { it[pick % it.size] }
        if (feed == null) { note("No podcast is gone"); return@Step }
        val podcast = server.podcasts.first { feed.url.endsWith("/p${it.k}/feed.xml") }
        note("\"${feed.title}\"")
        journal.refreshedByHand = true
        world.updatedByHandAt = now()
        openPodcasts()
        tap(feed.title)
        find("Episodes (*")
        tap("Find this podcast")
        find("Possible matches", if (isSlow) 60 else 25)
        tap(podcast.title)
        find("Use this podcast?")
        tap("Use it")
        val isFound = waitUntil(if (isSlow) 90 else 40) { stateNow()?.feeds?.firstOrNull { it.id == feed.id }?.let { it.url.endsWith(podcast.path) && it.lastUpdated > 0 && it.problem == null } == true }
        val now = stateNow()?.feeds?.firstOrNull { it.id == feed.id }
        if (!isFound) fail("Import", "\"${feed.title}\" was found in the directory and chosen, and it still does not load (${now?.problem}, ${now?.url?.substringAfter("//")?.substringAfter('/')})")
    }

    /** The search in Apple's directory, which on the devices of the rig is the fake server. */
    fun search(podcast: Podcast, fromWelcome: Boolean = false) = Step("Search for \"${podcast.title}\"" + (if (fromWelcome) " from the welcome" else "") + " and subscribe") {
        if (fromWelcome) tap("Search for podcasts") else { openPodcasts(); tap("Add podcast"); tap("Search podcasts") }
        find("Search Podcasts")
        if (fromWelcome) {
            Thread.sleep(2500)
            device.net(Net.WIFI)
            world.net = Net.WIFI
            Thread.sleep(3000)
            if (stateNow()?.feeds?.isNotEmpty() == true) throw RigProblem("The app subscribed to a podcast by itself")
        }
        journal.refreshedByHand = true
        val word = podcast.title.split(' ').maxBy { it.length }
        type(word)
        tap("Search")
        if (!waitUntil(if (isSlow) 60 else 25) { screen().let { it.has(podcast.title) || it.top.any { n -> n.text?.startsWith("No podcasts found") == true || n.text?.startsWith("Search failed") == true } } } || !has(podcast.title)) {
            fail("Import", "The directory has \"${podcast.title}\", and the search for \"$word\" does not show it. The screen says: ${screen().words()}")
            throw Stop()
        }
        val name = scrollTo(podcast.title)
        val screen = screen()
        val button = screen.findAll("Subscribe").minByOrNull { kotlin.math.abs(it.y - name.y) } ?: throw RigProblem("No \"Subscribe\" beside the result")
        tap(button)
        val wait = if (isSlow) 90 else 40
        waitUntil(wait) { screen().has("Skip") || screen().has("Subscribed") }
        if (has("Skip", 3)) { tap("Skip"); if (has("Skip", 2)) tap("Skip") }
        if (!waitUntil(wait) { stateNow()?.feeds?.any { it.title == podcast.title && it.lastUpdated > 0 } == true }) {
            fail("Import", "\"${podcast.title}\" was found and subscribed to, and has not loaded")
        }
    }
}
