package com.wittrplayer.workflow.steps

import com.wittrplayer.workflow.AppState
import com.wittrplayer.workflow.Ep
import com.wittrplayer.workflow.Fd
import com.wittrplayer.workflow.Node
import com.wittrplayer.workflow.RigProblem
import com.wittrplayer.workflow.Run
import com.wittrplayer.workflow.Rules
import com.wittrplayer.workflow.Screen
import com.wittrplayer.workflow.Step
import com.wittrplayer.workflow.Steps.answerMobileData
import com.wittrplayer.workflow.Steps.openPodcasts
import com.wittrplayer.workflow.Steps.openSettings
import com.wittrplayer.workflow.steps.PlayerSteps.openPlayer

/** Work on lists: selecting several episodes, filters, sorting, playlists, categories, the Downloads screen, the order of My Episodes. */
object ListWork {

    private fun Run.state(): AppState = stateNow() ?: throw RigProblem("The app is not running")

    private fun Run.podcast(state: AppState, pick: Int): Fd? =
        state.feeds.filter { f -> !f.isFolder && state.episodes.count { it.feedId == f.id } >= 2 }.takeIf { it.isNotEmpty() }?.let { it[pick % it.size] }

    private fun Run.open(feed: Fd) {
        openPodcasts()
        tap(feed.title)
        find("Episodes (*")
    }

    /** Something on [screen]'s side panel: "Downloads" or "Playlists". */
    private fun Run.openFromPanel(item: String) {
        goHome()
        for (attempt in 1..3) { tap("Up next,*"); if (has(item, 6)) break }
        tap(item)
        Thread.sleep(800)
    }

    /** The first [count] episodes that show, or all of them, and [action] for them. */
    fun select(pick: Int, count: Int?, action: String) = Step("Select ${count ?: "all"} episodes of a podcast: \"$action\"") {
        val state = state()
        val feed = podcast(state, pick) ?: run { note("There is no podcast with episodes"); return@Step }
        open(feed)
        val titles = state.episodes.filter { it.feedId == feed.id }
        fun shown() = screen().let { s -> titles.filter { e -> s.findAll(e.title).any { n -> isReachable(s, n) && s.ancestors(n).none { it.tag == "mini_player" } } } }
        val first = shown().firstOrNull() ?: titles.filter { !it.isArchived }.maxByOrNull { it.pubDate }?.also { scrollTo(it.title, inList = true) }
            ?: run { note("There is no episode"); return@Step }
        // "Select" in the menu of an episode ticks that one
        tap(menuOf(first.title))
        tap("Select")
        Thread.sleep(600)
        val chosen: List<Ep>
        if (count == null) {
            tap("Select all")
            chosen = titles
        } else {
            // On a small screen the others are further down
            val others = mutableListOf<Ep>()
            for (stroke in 0 until 8) {
                shown().filter { e -> e.id != first.id && others.none { it.id == e.id } }.take(count - 1 - others.size).forEach { e ->
                    tap(scrollTo(e.title, inList = true)); Thread.sleep(400); others += e
                }
                if (others.size >= count - 1 || !scrollOn()) break
            }
            chosen = listOf(first) + others
        }
        note("\"${feed.title}\": ${screen().top.firstOrNull { it.text?.endsWith(" selected") == true }?.text}")
        val ids = chosen.map { it.id }.toSet()
        when (action) {
            "Delete download" -> journal.deleted += ids
            "Mark played" -> { journal.leftMyEpisodes += ids; journal.positionMoved += ids }
            "Mark unplayed" -> journal.positionMoved += ids
            "Remove from My Episodes" -> journal.leftMyEpisodes += ids
            "Add to My Episodes" -> journal.changedMyEpisodes = true
            "Add to Up next" -> journal.changedUpNext = true
        }
        journal.changedUpNext = true
        tap("Actions for the selected episodes")
        tap(action)
        Thread.sleep(700)
        if (action == "Delete download") when {
            has("Nothing to delete", 2) -> { note("The selected episodes are protected"); tap("OK") }
            has("Delete", 2) && screen().hasDialog -> tap("Delete")
        }
        Thread.sleep(2000)
        if (count == null) return@Step
        val now = state()
        for (was in chosen) {
            val episode = now.byId[was.id] ?: continue
            val isDone = when (action) {
                "Mark played" -> episode.playState == "PLAYED"
                "Mark unplayed" -> episode.playState == "NEW" || now.current == episode.id
                "Delete download" -> !episode.isDownloaded || was.isProtected || now.current == episode.id
                "Add to My Episodes" -> episode.isInMyEpisodes || (was.playState != "PLAYED" && episode.playState == "PLAYED")   // it ended just now, and what is finished leaves
                "Remove from My Episodes" -> !episode.isInMyEpisodes
                "Add to Up next" -> episode.id in now.waiting || episode.id == now.current
                "Download" -> episode.download != "NOT_DOWNLOADED" || !canDownload()
                else -> true
            }
            if (!isDone) fail("Selection", "\"$action\" was chosen for ${chosen.size} episodes, and $was is now $episode")
        }
    }

    /** What a podcast shows, compared with what it should. */
    fun filter(pick: Int, label: String) = Step("Filter the episodes of a podcast: \"$label\"") {
        val state = state()
        val feed = podcast(state, pick) ?: run { note("There is no podcast with episodes"); return@Step }
        open(feed)
        tap("Menu")
        tap(label)
        Thread.sleep(1500)
        val now = state()
        val stored = now.feeds.first { it.id == feed.id }.own("episodeFilter")?.asString
        val expected = when (label) { "Unplayed only" -> "UNPLAYED"; "Downloaded only" -> "DOWNLOADED"; else -> null }
        if (stored != expected) fail("Settings", "\"${feed.title}\" was filtered by \"$label\", and the app has $stored")
        val out = now.episodes.filter { it.feedId == feed.id && if (expected == "UNPLAYED") it.playState == "PLAYED" && it.own("replayPending")?.asString != "1" else expected == "DOWNLOADED" && !it.isDownloaded && it.download != "DOWNLOADING" }
        val player = screen().tagged("mini_player")
        screen().let { s -> out.firstOrNull { e -> s.findAll(e.title).any { n -> player == null || s.ancestors(n).none { it.tag == "mini_player" } } } }
            ?.let { fail("Lists", "\"${feed.title}\" shows \"$label\", and $it is in its list") }
        note("\"${feed.title}\" says: ${screen().top.firstOrNull { it.text?.startsWith(label) == true }?.text ?: "nothing"}")
    }

    fun sort(pick: Int, label: String, column: String) = Step("Sort the episodes of a podcast: \"$label\"") {
        val state = state()
        val feed = podcast(state, pick) ?: run { note("There is no podcast with episodes"); return@Step }
        open(feed)
        tap("Menu")
        tap("Sort by")
        tap(label)
        Thread.sleep(1500)
        val stored = state().feeds.first { it.id == feed.id }.own("episodeSortOrder")?.asString ?: "PUB_DATE_DESC"
        if (stored != column) fail("Settings", "\"${feed.title}\" was sorted by \"$label\", and the app has $stored")
        // The titles on screen, from top to bottom, are in that order
        val all = state.episodes.filter { it.feedId == feed.id }
        val screen = screen()
        val shown = screen.top.filter { n -> n.height > 12 && screen.ancestors(n).none { it.tag == "mini_player" } }.sortedBy { it.top }.mapNotNull { n -> all.firstOrNull { it.title == n.text } }.distinct()
        val right = when (column) { "PUB_DATE_ASC" -> shown.sortedBy { it.pubDate }; "TITLE_ASC" -> shown.sortedBy { it.title.lowercase() }; else -> shown.sortedByDescending { it.pubDate } }
        if (column != "TITLE_ASC" && shown != right) fail("Lists", "\"${feed.title}\" is sorted by \"$label\", and shows ${shown.map { it.title }}")
        note("\"${feed.title}\": ${shown.size} on screen")
    }

    /** A playlist with one block, "the newest [count] of all podcasts", and what it then holds. */
    fun playlist(name: String, count: Int) = Step("Build the playlist \"$name\": the newest $count episodes") {
        openFromPanel("Playlists")
        find("Smart Playlists")
        tap("New Playlist")
        find("Playlist name")
        type(name)
        tap("Create")
        find("Editor")
        tap("Editor")
        tap("Add Block")
        scrollTo("Number of episodes")
        typeOver("5", "$count")
        tap("Save")
        Thread.sleep(1500)
        val state = state()
        val list = state.table("smart_playlists").firstOrNull { it.get("name").asString == name }
        if (list == null) { fail("Lists", "The playlist \"$name\" was made, and is not there"); return@Step }
        if ("\"count\":$count" !in list.get("rulesJson").asString.replace(" ", "")) fail("Settings", "The playlist \"$name\" was given $count episodes, and the app has ${list.get("rulesJson").asString.take(120)}")
        tap("Episodes (*")
        Thread.sleep(800)
        val says = screen().top.firstOrNull { it.text?.startsWith("Episodes (") == true }?.text
        val expected = minOf(count, state.episodes.size)
        if (says != "Episodes ($expected)") fail("Lists", "The playlist \"$name\" should have $expected episodes, and says $says")
    }

    fun playPlaylist(name: String) = Step("Play the playlist \"$name\"") {
        openFromPanel("Playlists")
        find("Smart Playlists")
        tap(name)
        find("Episodes (*")
        // The mini player has a button of that name too, which has no text
        waitUntil(5) { screen().top.any { it.text == "Play" } }
        val button = screen().top.firstOrNull { it.text == "Play" } ?: throw RigProblem("The playlist has no \"Play\". The screen says: ${screen().words()}")
        journal.changedUpNext = true
        tap(button)
        Thread.sleep(3000)
        val state = state()
        // On mobile data a first episode that is not on the phone asks
        if (has("Mobile data")) (state.byId[state.current] ?: state.episodes.firstOrNull())?.let { answerMobileData(it, true) }
        note("Playing: ${state.current?.let { state.byId[it] }}, ${state.waiting.size} after it")
        if (state.current == null) fail("Playing", "The playlist \"$name\" was played, and nothing is in the player")
    }

    private fun Run.sortMyEpisodes(order: String) {
        tap("Menu")
        tap("Sort by*")
        tap(order)
        Thread.sleep(if (isSlow) 2500 else 1200)
        val expected = mapOf("Newest first" to "NEWEST_FIRST", "Oldest first" to "OLDEST_FIRST", "By podcast" to "BY_PODCAST", "My order" to "MY_ORDER").getValue(order)
        val state = state()
        if (state.sort != expected) fail("Settings", "My Episodes was sorted by \"$order\", and the app has ${state.sort}")
        Rules.orderOnScreen(this, state)
    }

    /** "Move to top" of an episode's menu, or a handle that is dragged. In "My order", the only one that can be changed by hand. */
    fun reorderMyEpisodes(pick: Int, how: String) = Step("Reorder My Episodes: \"$how\"") {
        goHome()
        if (state().myEpisodes.size < 3) { note("My Episodes has fewer than three episodes"); return@Step }
        journal.changedMyEpisodes = true
        // First one of the sorted views, where the list cannot be moved by hand, and then "My order", which begins with what that shows
        sortMyEpisodes(listOf("Newest first", "Oldest first", "By podcast")[pick % 3])
        val shown = state().shown
        tap("Menu")
        if (!has("Sort by*", 3)) fail("Lists", "The menu of My Episodes has no \"Sort by\"")
        if (has("Reorder")) fail("Lists", "\"Reorder\" is in the menu of a sorted view")
        device.back()
        Thread.sleep(700)
        sortMyEpisodes("My order")
        val state = state()
        val stayed = shown.filter { it in state.myEpisodes }
        if (state.myEpisodes.filter { it in stayed } != stayed) fail("Lists", "\"My order\" did not begin with the order that was on the screen")
        if (how == "Drag") {
            tap("Menu")
            tap("Reorder")
            Thread.sleep(1000)
            val screen = screen()
            val handles = screen.findAll("Drag to reorder").filter { isReachable(screen, it) }.sortedBy { it.top }
            if (handles.size < 2) { note("Fewer than two handles are in reach"); if (has("Done")) tap("Done"); return@Step }
            device.swipe(handles[1].x, handles[1].y, handles[0].x, handles[0].top - handles[0].height, 1800)
            Thread.sleep(1200)
            if (has("Done")) tap("Done") else tap("Done reordering")
            note(if (state().myEpisodes != state.myEpisodes) "The order changed" else "The order did not change")
            return@Step
        }
        val at = 1 + pick % (state.myEpisodes.size - 2)
        val episode = state.byId[state.myEpisodes[at]] ?: return@Step
        note("$episode, number ${at + 1} of ${state.myEpisodes.size}")
        tap(menuOf(episode.title))
        tap(how)
        Thread.sleep(1500)
        val now = state().myEpisodes
        val expected = when (how) { "Move to top" -> 0; "Move up" -> at - 1; else -> at + 1 }
        if (now.toSet() == state.myEpisodes.toSet() && now.indexOf(episode.id) != expected) fail("Lists", "\"$how\" of $episode, number ${at + 1}, made it number ${now.indexOf(episode.id) + 1}")
    }

    /** "Clean up downloads now" on the Settings screen: from then on every podcast keeps to the limits. */
    fun cleanUpNow() = Step("Settings: \"Clean up downloads now\"") {
        openSettings()
        rest()
        val before = state().episodes.count { it.isDownloaded }
        tap("Clean up downloads now")
        if (!waitUntil(if (isSlow) 30 else 12) { screen().hasDialog || has("Nothing to*") }) note("No question came. The screen says: ${screen().words()}")
        if (screen().hasDialog && has("Delete")) tap("Delete") else if (has("OK")) tap("OK")
        Thread.sleep(if (isSlow) 8000 else 4000)
        journal.cleanedUp = true
        note("$before downloads before, ${state().episodes.count { it.isDownloaded }} after")
    }

    /** The name of a podcast in the list "On this phone". Above it, a download that failed also has the name of its podcast, on a card that cannot be tapped. */
    private fun nameIn(screen: Screen, title: String): Node? =
        screen.top.firstOrNull { n -> n.text == title && screen.row(n).isClickable && screen.ancestors(n).none { it.tag == "mini_player" } }

    /** What the Downloads screen says against what is on the phone. */
    fun downloadsScreen() = Step("Look at the Downloads screen") {
        openFromPanel("Downloads")
        rest()
        Thread.sleep(1000)
        val state = state()
        val here = state.episodes.filter { it.isDownloaded && state.feed(it)?.isFolder == false }
        if (here.isEmpty()) { if (!has("No downloads") && state.episodes.none { it.download != "NOT_DOWNLOADED" }) fail("Downloads", "Nothing is downloaded, and the screen says: ${screen().words()}"); return@Step }
        val says = screen().top.firstOrNull { it.text?.startsWith("Downloads use") == true }?.text
        val feeds = here.groupBy { it.feedId }
        val line = Regex("(\\d+) episodes? · (.+)")
        val seen = HashSet<Long>()
        // The podcasts that show, each with its number of episodes, over a few screens
        for (page in 0 until 8) {
            val screen = screen()
            for ((id, episodes) in feeds) {
                if (id in seen) continue
                val title = state.feeds.first { it.id == id }.title
                val name = nameIn(screen, title) ?: continue
                val amount = screen.descendants(screen.row(name)).mapNotNull { it.text }.firstNotNullOfOrNull { line.matchEntire(it) } ?: continue
                seen += id
                // Downloads may still be coming in, so the app and the screen are asked again before it counts
                fun isRight(): Boolean {
                    val now = state().episodes.count { it.feedId == id && it.isDownloaded }
                    val looks = screen()
                    val row = nameIn(looks, title) ?: return true
                    return looks.descendants(looks.row(row)).mapNotNull { it.text }.firstNotNullOfOrNull { line.matchEntire(it) }?.groupValues?.get(1)?.toInt() == now
                }
                if (amount.groupValues[1].toInt() != episodes.size && !waitUntil(6, ::isRight)) {
                    fail("Downloads", "\"$title\" had ${episodes.size} downloads, and the screen goes on saying something else: ${amount.value}")
                }
            }
            if (seen.size >= minOf(6, feeds.size) || !scrollOn()) break
        }
        note("${here.size} downloads of ${feeds.size} podcasts, ${seen.size} of them looked at. The screen says: $says")
    }

    fun deletePlayedDownloads() = Step("The Downloads screen: \"Delete played downloads\"") {
        if (state().episodes.none { it.isDownloaded }) { note("Nothing is downloaded, so there is nothing to delete"); return@Step }
        openFromPanel("Downloads")
        val played = state().episodes.filter { it.isDownloaded && it.playState == "PLAYED" && !it.isProtected }
        tap("Menu")
        if (!has("Delete played downloads", 3)) { note("The menu has no \"Delete played downloads\""); device.back(); return@Step }
        tap("Delete played downloads")
        journal.deleted += played.map { it.id }
        Thread.sleep(800)
        if (has("Nothing to delete")) tap("OK") else tap("Delete")
        Thread.sleep(2500)
        val now = state()
        val left = played.filter { now.byId[it.id]?.isDownloaded == true && it.id != now.current && it.id !in now.waiting }
        note("${played.size} were played, ${left.size} are left")
        if (left.size == played.size && played.any { it.id != now.current && it.id !in now.waiting }) fail("Downloads", "\"Delete played downloads\" left all ${left.size}, such as ${left.first()}")
    }

    private fun Run.openCategories() {
        openPodcasts()
        tap("Manage podcasts")
        find("Add")
        tap("Menu")
        tap("Manage categories")
        find("Manage Categories")
    }

    /** @param into the name of another category: then the two are merged */
    fun renameCategory(pick: Int, name: String?) = Step(if (name == null) "Rename a category to the name of another: they are merged" else "Rename a category to \"$name\"") {
        val state = state()
        val all = state.table("categories").map { it.get("id").asLong to it.get("name").asString }
        if (all.size < 2) { note("There are fewer than two categories"); return@Step }
        val (id, was) = all[pick % all.size]
        val target = name ?: all[(pick + 1) % all.size].second
        val inIt = state.feeds.filter { it.category == id }.map { it.id }
        note("\"$was\" (${inIt.size} podcasts) becomes \"$target\"")
        openCategories()
        tap("Options for $was")
        tap("Rename")
        find("Rename Category")
        typeOver(was, target)
        val button = screen().findAll("Rename").maxBy { it.top }
        tap(button)
        Thread.sleep(800)
        if (has("Merge")) tap("Merge")
        Thread.sleep(1500)
        val now = state()
        val ids = now.table("categories").filter { it.get("name").asString == target }.map { it.get("id").asLong }
        if (ids.size != 1) fail("Lists", "The category \"$was\" was renamed to \"$target\", and there are ${ids.size} of that name")
        val lost = now.feeds.filter { it.id in inIt && it.category !in ids }
        if (lost.isNotEmpty()) fail("Lists", "\"$was\" became \"$target\", and ${lost.size} of its podcasts are no longer in it, such as \"${lost.first().title}\"")
    }

    fun sortCategories() = Step("Sort the categories from A to Z") {
        openCategories()
        tap("Menu")
        tap("Sort categories A to Z")
        if (has("Sort", 3)) tap("Sort")
        Thread.sleep(1200)
        val names = state().table("categories").sortedBy { it.get("sortOrder").asInt }.map { it.get("name").asString }
        if (names != names.sortedBy { it.lowercase() }) fail("Lists", "The categories were sorted from A to Z, and are in this order: $names")
    }

    /** The speed button of the full player, which takes the next speed. */
    fun nextSpeed() = Step("The next speed, in the full player") {
        if (!openPlayer()) { note("Nothing is in the player"); return@Step }
        val was = screen().top.firstOrNull { it.desc?.startsWith("Playback speed ") == true } ?: run { note("The player shows no speed"); return@Step }
        tap(was.desc!!)
        Thread.sleep(1200)
        val now = screen().top.firstOrNull { it.desc?.startsWith("Playback speed ") == true }
        note("${was.desc} became ${now?.desc}")
        if (now?.desc == was.desc) fail("Settings", "The speed button was tapped, and it still says ${was.desc}")
        // The app stores it where the speed of now comes from: with the podcast when it has its own, else as the general speed
        Thread.sleep(800)
        val state = state()
        val feed = state.current?.let { state.byId[it] }?.let { state.feed(it) } ?: return@Step
        val own = world.own[feed.title]
        if (own?.containsKey("playbackSpeed") == true) own["playbackSpeed"] = feed.own("playbackSpeed")?.asString ?: "none"
        else state.setting("global_playback_speed")?.let { world.general["global_playback_speed"] = it }
        val stored = own?.get("playbackSpeed") ?: world.general["global_playback_speed"]
        val shown = now?.desc?.removePrefix("Playback speed ")?.removeSuffix("×")?.toFloatOrNull()
        if (shown != null && stored?.toFloatOrNull() != shown) fail("Settings", "The player was set to $shown, and the app stored $stored")
    }
}
