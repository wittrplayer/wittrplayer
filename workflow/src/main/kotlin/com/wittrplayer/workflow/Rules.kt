package com.wittrplayer.workflow

import kotlin.math.abs

/**
 * The rules that must hold after every step (docs/WORKFLOW_TESTS.md has them in words). Each gets the state before the step, the
 * state after it, and what the rig knows: the settings chosen on screen, what the user did in the step, what the server served.
 */
object Rules {
    private const val NEVER = 99_999

    fun check(run: Run, before: AppState?, after: AppState, served: List<Request>) {
        if (before != null) {
            protectedStay(run, before, after)
            positions(run, before, after)
            limits(run, before, after)
            lists(run, before, after)
            newInMyEpisodes(run, before, after)
            impossible(run, before, after)
            books(run, before, after)
        }
        files(run, after)
        stuck(run, after)
        mobileData(run, before, after, served)
        settings(run, after)
        orderOnScreen(run, after)
        screen(run, after)
    }

    // 1 ── A protected episode is never deleted automatically ─────────────────

    private fun protectedStay(run: Run, before: AppState, after: AppState) {
        for (was in before.episodes.filter { it.isProtected && it.isDownloaded }) {
            if (was.id in run.journal.deleted || was.feedId in run.journal.removed) continue
            val now = after.byId[was.id]
            if (now == null) run.fail("Protected", "$was was protected and is gone from the app")
            else if (!now.isDownloaded || (after.feed(now)?.isFolder != true && after.fileSize(now) == null)) run.fail("Protected", "$was was protected, and its download was deleted (now ${now.download})")
        }
    }

    // 2 ── A saved position never jumps back or restarts by itself ────────────

    private fun positions(run: Run, before: AppState, after: AppState) {
        for (now in after.episodes) {
            val was = before.byId[now.id] ?: continue
            if (now.id in run.journal.positionMoved || now.id in run.journal.leftMyEpisodes) continue
            // Finished in this step: the app may put it back at its start. And one that was finished starts again when it is played
            if (now.playState == "PLAYED" || was.playState == "PLAYED") continue
            if (now.position < was.position - 2000) {
                run.fail("Position", "$now was at ${was.position / 1000} s and is now at ${now.position / 1000} s (${was.playState} to ${now.playState})")
            }
            if (was.playState == "IN_PROGRESS" && now.playState == "NEW") run.fail("Position", "$now was begun and now counts as new")
        }
    }

    // 3 ── Downloads stay within the limits ──────────────────────────────────

    private fun limits(run: Run, before: AppState, after: AppState) {
        for (feed in after.feeds.filter { !it.isFolder }) {
            val episodes = after.episodes.filter { it.feedId == feed.id }
            val strategy = run.effective(feed, "downloadStrategy", "global_download_strategy", "DOWNLOAD_NEWEST")
            // What the app downloaded by itself in this step
            val fetched = episodes.filter { now -> now.isDownloaded && !now.isManual && before.byId[now.id]?.let { !it.isDownloaded && it.download != "DOWNLOADING" } == true }
            val count = run.effective(feed, "downloadCount", "global_download_count", "1").toInt()
            val keep = run.effective(feed, "maxEpisodesToKeep", "global_max_keep", "5").toInt()
            val days = run.effective(feed, "maxTrackAgeDays", "global_delete_older_than_days", "$NEVER").toInt()
            fun newest(n: Int, of: List<Ep>) = of.sortedWith(compareByDescending<Ep> { it.pubDate }.thenBy { it.id }).take(n).map { it.id }.toSet()

            // "How many new episodes to download": what the app downloaded by itself in this step is among the newest
            val window = newest(if (keep == 0) count else minOf(count, keep), episodes.filter { !it.isArchived && it.download != "DELETED" })
            if (strategy == "DOWNLOAD_NEWEST") fetched.filter { it.id !in window }.forEach {
                run.fail("Limits", "\"${feed.title}\" downloads $count new, and the app downloaded $it, which is not among the newest $count")
            }
            if (strategy == "MANUAL" || strategy == "STREAM_NEWEST") fetched.forEach {
                run.fail("Limits", "\"${feed.title}\" is set to download nothing by itself, and the app downloaded $it")
            }
            if (strategy == "DOWNLOAD_IN_ORDER") {
                // From the oldest, in order: nothing older that was not played is passed over. No more than the number wait, unplayed
                for (now in fetched) episodes.firstOrNull { it.pubDate < now.pubDate && it.download == "NOT_DOWNLOADED" && !it.isArchived && it.playState in listOf("NEW", "IN_PROGRESS") }?.let {
                    run.fail("Limits", "\"${feed.title}\" downloads from the oldest, and the app downloaded $now while $it, which is older, was passed over")
                }
                val ready = episodes.count { it.isDownloaded && !it.isManual && it.playState in listOf("NEW", "IN_PROGRESS") }
                if (fetched.isNotEmpty() && ready > count) run.fail("Limits", "\"${feed.title}\" keeps $count unplayed episodes ready, and there are $ready")
                continue   // this choice has no clean-up
            }
            if (strategy == "MANUAL") continue

            // The other two limits apply when the app cleans up, which is after an update that worked
            val wasFeed = before.feeds.firstOrNull { it.id == feed.id } ?: continue
            if ((feed.lastUpdated == wasFeed.lastUpdated && !run.journal.cleanedUp) || feed.problem != null || feed.hasFailed || !feed.autoUpdate) continue
            fun isSpared(e: Ep) = e.isProtected || e.id == after.current || e.id in after.waiting || (e.isManual && e.playState != "PLAYED") ||
                e.replayPending || e.pubDate == 0L
            val downloaded = episodes.filter { it.isDownloaded && !isSpared(it) }
            if (keep > 0 && strategy == "DOWNLOAD_NEWEST") {
                val kept = newest(keep, episodes.filter { (!it.isArchived || it.isDownloaded) && it.download != "DELETED" })
                downloaded.filter { it.id !in kept }.forEach {
                    run.fail("Limits", "\"${feed.title}\" keeps $keep downloads, and $it is still there although it is not among the newest $keep")
                }
            }
            if (days < NEVER) downloaded.filter { after.now - it.pubDate > (days + 1) * FakeServer.DAY }.forEach {
                run.fail("Limits", "\"${feed.title}\" deletes after $days days, and $it of ${(after.now - it.pubDate) / FakeServer.DAY} days ago is still there")
            }
        }
    }

    // 4 ── What shows as downloaded is complete, and no file is left behind ───

    private fun files(run: Run, after: AppState) {
        // The database and the files are read one after the other, and a download can end in between. What is wrong stays wrong
        var wrong = fileProblems(run, after)
        for (look in 0 until 3) {
            if (wrong.isEmpty()) return
            Thread.sleep(3000)
            wrong = wrong intersect fileProblems(run, run.stateNow() ?: return)
        }
        wrong.forEach { run.fail("Files", it) }
    }

    private fun fileProblems(run: Run, after: AppState): Set<String> {
        val problems = LinkedHashSet<String>()
        val claimed = HashSet<String>()
        for (episode in after.episodes) {
            if (after.feed(episode)?.isFolder == true) continue   // the user's own files stay where they are
            val path = episode.file?.replace('\\', '/')?.let { p -> p.indexOf("/podcasts/").takeIf { it >= 0 }?.let { p.substring(it) } }
            val file = path?.let { p -> after.files.keys.firstOrNull { it.endsWith(p) } }
            if (file != null) claimed += file
            if (episode.isDownloaded) {
                val size = file?.let { after.files[it] }
                val full = run.served(episode)?.bytes
                if (size == null) problems.add("$episode shows as downloaded and has no file")
                else if (full != null && size != full) problems.add("$episode shows as downloaded with $size of $full bytes on the phone")
            } else if (file != null && episode.download != "DOWNLOADING") {
                problems.add("$episode is ${episode.download}, and its file is still on the phone")
            }
        }
        after.files.keys.filter { "/podcasts/" in it && it !in claimed }.forEach {
            problems.add("The file ${it.substringAfter("/podcasts/")} belongs to no episode")
        }
        // A part of a download that nobody is waiting for
        for (file in after.files.keys.filter { "/unfinished/" in it && it.endsWith(".part") }) {
            val id = file.substringAfterLast('/').removeSuffix(".part").toLongOrNull() ?: continue
            val state = after.byId[id]?.download
            if (state != "DOWNLOADING" && state != "FAILED") problems.add("A part of a download is left behind for an episode that is ${state ?: "gone"}")
        }
        return problems
    }

    // 5 ── My Episodes and Up next lose and double nothing by themselves ──────

    private fun lists(run: Run, before: AppState, after: AppState) {
        val journal = run.journal
        for (id in before.myEpisodes - after.myEpisodes.toSet()) {
            val now = after.byId[id]
            val was = before.byId[id]
            val isExplained = id in journal.leftMyEpisodes || id in journal.deleted || now == null || now.playState == "PLAYED" ||
                // An automatic download leaves when the app deletes its file
                (was?.isDownloaded == true && !now.isDownloaded)
            if (!isExplained) run.fail("Lists", "$now left My Episodes although nobody removed it (${now?.playState}, ${now?.download})")
        }
        val stayed = before.myEpisodes.filter { it in after.myEpisodes }
        if (!journal.changedMyEpisodes && stayed != after.myEpisodes.filter { it in stayed }) run.fail("Lists", "My Episodes changed its order by itself")
        val flagged = after.episodes.filter { it.isInMyEpisodes }.map { it.id }.toSet()
        if (flagged != after.myEpisodes.toSet()) {
            run.fail("Lists", "My Episodes disagrees with itself: ${(flagged - after.myEpisodes.toSet()).size} marked but not listed, ${(after.myEpisodes.toSet() - flagged).size} listed but not marked")
        }

        if (after.waiting.size != after.waiting.toSet().size) run.fail("Lists", "Up next has the same episode twice: ${after.waiting}")
        if (!journal.changedUpNext) {
            // Playing on takes episodes from the front; nothing else may change
            val isRest = after.waiting == before.waiting.takeLast(after.waiting.size)
            // A manual download can be put next while My Episodes plays; the rig starts none in such a step
            if (!isRest) run.fail("Lists", "Up next changed by itself: it was ${names(before, before.waiting)} and is ${names(after, after.waiting)}")
        }
    }

    // 15 ── What the app downloads shows in My Episodes, in its place ─────────

    /**
     * With "Episodes the app downloads for me" on, every automatic download is in My Episodes. The one exception is written down in the
     * specification (§7.5): only podcasts that download "The newest episodes" add theirs. One that is followed "From the oldest, in order" does not.
     */
    private fun newInMyEpisodes(run: Run, before: AppState, after: AppState) {
        val came = after.episodes.filter { now ->
            val was = before.byId[now.id]
            val feed = after.feed(now)
            now.isDownloaded && !now.isManual && was?.isDownloaded != true && feed?.isFolder == false && now.playState != "PLAYED" &&
                now.id !in run.journal.leftMyEpisodes && now.id !in run.journal.deleted &&
                run.effective(feed, "autoAddToMyEpisodes", "add_automatic_downloads_to_my_episodes", "true") in listOf("true", "1") &&
                run.effective(feed, "downloadStrategy", "global_download_strategy", "DOWNLOAD_NEWEST") == "DOWNLOAD_NEWEST"
        }
        came.filter { it.id !in after.myEpisodes }.forEach { run.fail("Lists", "The app downloaded $it by itself, and it is not in My Episodes") }
        // In "My order" the place is stored. The other orders are seen on the screen, see orderOnScreen
        if (after.sort != "MY_ORDER" || before.sort != "MY_ORDER" || run.journal.changedMyEpisodes) return
        val new = came.map { it.id }.filter { it !in before.myEpisodes }.toSet()
        val onTop = after.setting("manual_downloads_on_top") != "false"
        val stayed = before.myEpisodes.filter { it in after.myEpisodes }.toSet()
        MyEpisodes.wrongEnd(after.myEpisodes, stayed, new, onTop)?.let {
            run.fail("Lists", "${after.byId[it]} came into My Episodes by itself and should be at the ${if (onTop) "top" else "bottom"}, and is number ${after.myEpisodes.indexOf(it) + 1} of ${after.myEpisodes.size}")
        }
    }

    /** When My Episodes is on the screen, its cards are in the order that "Sort by" says. */
    internal fun orderOnScreen(run: Run, first: AppState) {
        var state = first
        // The list and the database are read one after the other, and an episode can come in between. What is wrong stays wrong
        for (look in 0 until 3) {
            val (above, below) = MyEpisodes.outOfPlace(cards(state), state.shown) ?: return
            if (look == 2) return run.fail("Lists", "My Episodes is sorted by ${state.sort}, and shows ${state.byId[above]} above ${state.byId[below]}")
            Thread.sleep(2500)
            state = run.stateNow() ?: return
        }
    }

    /** The episodes that the screen My Episodes shows, from top to bottom. Empty when something else is on the screen. */
    private fun cards(state: AppState): List<Long> {
        val screen = state.screen
        if (screen.isFrozen || screen.hasDialog || screen.has("Close panel") || screen.has("Back") || screen.has("Done") || !screen.has("My Episodes")) return emptyList()
        if (screen.tagged("player_sheet") != null) return emptyList()
        val player = screen.tagged("mini_player")
        // Two episodes with the same title cannot be told apart. The files of a book by podcast have the order of the book
        val mine = state.shown.mapNotNull(state.byId::get).filter { state.sort != "BY_PODCAST" || it.filePath == null }.groupBy { it.title }.filterValues { it.size == 1 }
        return screen.top.filter { node -> node.text in mine && (player == null || screen.ancestors(node).none { it === player }) }
            .sortedBy { it.top }.map { mine.getValue(it.text!!).single().id }.distinct()
    }

    private fun names(state: AppState, ids: List<Long>) = ids.map { state.byId[it]?.title?.take(24) ?: "episode $it" }.toString()

    // 6 ── No download stays stuck for good ──────────────────────────────────

    private fun stuck(run: Run, after: AppState) {
        val waiting = after.episodes.filter { it.download == "DOWNLOADING" }.map { it.id }.toSet()
        run.world.waitingSince.keys.retainAll(waiting)
        if (!run.canDownload()) { run.world.waitingSince.clear(); return }
        val done = after.episodes.count { it.isDownloaded }
        if (done > run.world.downloads) run.world.waitingSince.clear()
        run.world.downloads = done
        for (id in waiting) {
            val since = run.world.waitingSince.getOrPut(id) { System.currentTimeMillis() }
            // The app tries again after 30 seconds, 1, 2 and 4 minutes, and then gives up
            if (System.currentTimeMillis() - since > 12 * 60_000) run.fail("Alive", "${after.byId[id]} has been downloading for 12 minutes with Wi-Fi and room on the phone")
        }
    }

    // 7 ── No mobile data when the settings say Wi-Fi only ───────────────────

    private fun mobileData(run: Run, before: AppState?, after: AppState, served: List<Request>) {
        val mayStream = HashSet<Long>()
        listOfNotNull(before, after).forEach { state -> state.current?.let(mayStream::add); mayStream += state.waiting }
        val asksToStream = run.world.general["stream_on_wifi_only"] == "true"
        for (request in served.filter { it.net == Net.MOBILE }) {
            val episode = run.server.episode(request.path)
            if (episode != null) {
                val own = after.episodes.firstOrNull { it.guid == episode.guid } ?: continue
                val feed = after.feeds.firstOrNull { it.id == own.feedId }
                val isWifiOnly = run.effective(feed, "downloadOnlyOnWifi", "download_on_wifi_only", "true") in listOf("true", "1")
                val isStream = own.id in mayStream && (!asksToStream || own.id in run.world.streamConfirmed)
                if (isWifiOnly && !isStream && !own.mobileAllowed) run.fail("Mobile data", "The app fetched the audio of $own over mobile data")
            } else if (request.path.endsWith("/feed.xml") && run.world.general["update_on_wifi_only"] == "true" && !run.journal.refreshedByHand &&
                // An update the user asked for may still be trying a server that does not answer, a few minutes later
                request.at - run.world.updatedByHandAt !in 0..180_000
            ) {
                run.fail("Mobile data", "The app updated a podcast over mobile data by itself, with \"Update on Wi-Fi only\" on")
            }
        }
    }

    // 9 ── The setting on screen is the setting the app has ──────────────────

    private fun same(a: String?, b: String): Boolean {
        if (a == null) return false
        val (x, y) = a.toDoubleOrNull() to b.toDoubleOrNull()
        return if (x != null && y != null) abs(x - y) < 0.01 else a.equals(b, ignoreCase = true)
    }

    private fun settings(run: Run, first: AppState) {
        // The app stores a setting a moment after the tap. Only one that is still not there after a few seconds counts
        var after = first
        if (run.world.general.any { !same(after.setting(it.key), it.value) }) {
            Thread.sleep(4000)
            after = run.stateNow() ?: first
        }
        for ((key, value) in run.world.general) {
            val has = after.setting(key)
            if (!same(has, value)) run.fail("Settings", "The setting $key was chosen as $value on screen, and the app has ${has ?: "nothing"}")
        }
        for ((title, own) in run.world.own) {
            val feed = after.feeds.firstOrNull { it.title == title } ?: continue
            for ((column, value) in own) {
                val has = feed.own(column)?.asString
                if (!same(has, value)) run.fail("Settings", "\"$title\" got its own $column of $value on screen, and the app has ${has ?: "nothing"}")
            }
        }
    }

    // 11 ── Nothing is downloaded when downloads are refused or impossible ────

    private fun impossible(run: Run, before: AppState, after: AppState) {
        val journal = run.journal
        for (now in after.episodes) {
            val was = before.byId[now.id] ?: continue
            if (!now.isDownloaded || was.isDownloaded || after.feed(now)?.isFolder != false) continue
            val isWifiOnly = run.effective(after.feed(now), "downloadOnlyOnWifi", "download_on_wifi_only", "true") in listOf("true", "1")
            val why = when {
                journal.netBefore == Net.OFF && run.world.net == Net.OFF -> "without a connection"
                journal.wasStorageFull && run.world.isStorageFull -> "with the storage of the phone nearly full"
                journal.netBefore == Net.MOBILE && run.world.net == Net.MOBILE && isWifiOnly && !now.mobileAllowed -> "on mobile data, with \"Download on Wi-Fi only\" on"
                else -> null
            }
            if (why != null) run.fail("Impossible", "$now became downloaded $why")
            val path = run.served(now)?.path
            if (path != null && run.server.requests.toList().none { it.path == path && it.status in 200..206 }) {
                run.fail("Impossible", "$now shows as downloaded, and the server never sent it")
            }
        }
    }

    // 12 ── A book keeps to itself ───────────────────────────────────────────

    private fun books(run: Run, before: AppState, after: AppState) {
        for (book in after.feeds.filter { it.isFolder }) {
            val was = before.feeds.firstOrNull { it.id == book.id } ?: continue
            // Where the user was in a book changes only when a part of that book plays
            val isPlayed = listOf(before, after).any { state -> state.current?.let { state.byId[it]?.feedId } == book.id }
            if (!isPlayed && !run.journal.changedUpNext && was.lastPlayed != book.lastPlayed) {
                run.fail("Books", "\"${book.title}\" was not played, and its place went from ${before.byId[was.lastPlayed]} to ${after.byId[book.lastPlayed]}")
            }
        }
        if (run.journal.changedUpNext) return
        val was = before.current?.let { before.byId[it] } ?: return
        val now = after.current?.let { after.byId[it] } ?: return
        if (was.feedId != now.feedId && (before.feed(was)?.isFolder == true || after.feed(now)?.isFolder == true)) {
            run.fail("Books", "After $was of \"${before.feed(was)?.title}\" the app went on by itself with $now of \"${after.feed(now)?.title}\"")
        }
    }

    // 10 ── No broken word, and nothing behind the mini player ───────────────

    private fun screen(run: Run, after: AppState) {
        val screen = after.screen
        if (screen.isFrozen) { run.fail("Alive", "The app did not answer for 8 seconds"); return }
        val player = screen.tagged("mini_player")
        for (node in screen.all.filter { it.broken != null }) {
            val isInPlayer = player != null && screen.ancestors(node).any { it === player }
            val place = if (isInPlayer) "in the mini player" else "elsewhere"
            run.flaw("Screen", if (isInPlayer) place else node.broken!!, "A word is broken over two lines${if (isInPlayer) " $place" else ""}: ${node.broken}")
        }
        behindTheButtons(run, screen)
        if (player == null) return
        // Under the full player, a panel, a menu or a dialog the mini player is covered itself
        if (screen.tagged("player_sheet") != null || screen.hasDialog || screen.all.any { it.desc == "Close panel" }) return
        val around = screen.ancestors(player).toSet()
        for (node in screen.windows[player.window].filter { it.isShown && (it.label != null || it.isClickable) }) {
            if (node === player || node in around || screen.ancestors(node).any { it === player } || !node.overlaps(player)) continue
            val list = screen.ancestors(node).firstOrNull { it.scroll != null }
            // In a list, something may lie behind the player as long as the list can still be moved up
            if (list == null || list.scroll!!.first >= list.scroll.second) {
                run.flaw("Screen", "behind ${node.label ?: node.role}", "$node is behind the mini player" + if (list != null) ", with the list at its end" else "")
            }
        }
    }

    /**
     * Nothing to read or tap may end up behind the buttons of Android, unless the list can still be moved up. With gestures there are no
     * buttons, only a strip with a thin line: a text may reach into it, and a button that has its middle there is hard to tap.
     */
    private fun behindTheButtons(run: Run, screen: Screen) {
        val android = run.device.navigation() ?: return
        val (left, top, right, bottom) = listOf(android.left, android.top, android.right, android.bottom)
        for (node in screen.top.filter { it.isShown && it.label != null && it.tag == null }) {
            if (minOf(node.right, right) - maxOf(node.left, left) <= 6 || minOf(node.bottom, bottom) - maxOf(node.top, top) <= 6) continue
            // What reaches far above them can be tapped there, as the area beside a panel that closes it
            if (node.y < top && node.x in left..right) continue
            if (!android.hasButtons && !(node.isClickable && node.x in left..right && node.y in top..bottom)) continue
            val list = screen.ancestors(node).firstOrNull { it.scroll != null }
            if (list != null && list.scroll!!.first < list.scroll.second) continue
            run.flaw("Screen", "under the buttons ${node.label}", "$node is behind ${if (android.hasButtons) "the buttons of Android" else "the strip for Android's gestures"}" + if (list != null) ", with the list at its end" else "")
        }
    }

    // 8 ── Playing: asked of Android, not of the app ─────────────────────────

    fun playing(run: Run, after: AppState?) {
        var playing = run.device.playing()
        val expected = run.journal.expectPlaying
        // Between one episode and the next nothing plays for a moment. Silence that lasts is the fault
        if (expected == true) for (look in 0 until 5) { if (playing.isPlaying) break; Thread.sleep(1000); playing = run.device.playing() }
        if (playing.isPlaying) run.world.playedAs = run.device.pid()
        if (run.world.isInCall && playing.isPlaying) run.fail("Playing", "The app plays during a phone call")
        else if (expected == true && !playing.isPlaying && after?.current?.let { after.byId[it]?.playState } == "PLAYED" && after.waiting.isEmpty()) {
            // A short episode may end while a step still goes on, and nothing waited after it
            run.note("The episode has ended, and it was the last of its list")
            run.journal.expectPlaying = null
        } else if (expected != null && playing.isPlaying != expected) {
            run.fail("Playing", if (expected) "The app should be playing and is not" else "The app should not be playing and is")
        }
        // 14 ── The sleep timer always stops playback: nothing starts by itself until the user does something
        run.world.asleepAtTouch?.let { touch ->
            if (run.device.touches != touch) run.world.asleepAtTouch = null
            else if (playing.isPlaying) run.fail("Sleep timer", "The sleep timer had stopped playback, nobody touched the phone, and the app plays again")
        }
        if (run.device.soundingPlayers() > 1) run.fail("Playing", "Two players of the app make sound at once")
        // The speed is the podcast's own, or else the general one
        val current = after?.current?.let { after.byId[it] }
        if (playing.isPlaying && current != null) {
            val feed = after.feeds.firstOrNull { it.id == current.feedId }
            val speed = run.effective(feed, "playbackSpeed", "global_playback_speed", "1.0").toFloat()
            if (abs(playing.speed - speed) > 0.01f) run.fail("Settings", "$current plays at ${playing.speed}, and the speed chosen for it is $speed")
        }
    }
}
