package com.wittrplayer.workflow

import kotlin.math.abs

/**
 * The steps a persona builds its days from. Each is one thing a user does, or one piece of trouble. A step is planned before the run
 * starts, so it cannot know what the app will hold by then: where it needs an episode it carries a number drawn for the plan ("pick"),
 * and takes the episode at that place of the list it finds, counted round. With the same app state that is the same episode.
 *
 * A step that changes what the rules may expect says so in the journal of the run.
 */
object Steps {

    // ── Setting up ───────────────────────────────────────────────────────────

    /**
     * The welcome, with the network off. After the welcome the app subscribes to a starter podcast, a real one, when there is no
     * podcast yet; without a connection that fails quietly, and the run then adds its own made-up podcasts.
     */
    fun welcome() = Step("Start the app for the first time and skip the welcome") {
        device.net(Net.OFF)
        world.net = Net.OFF
        openApp()
        tap("Skip")
        // While Android itself is still starting, a window of its own may lie over the app for a moment, and it drops the tap
        if (!waitUntil(5) { !screen().has("Skip") }) tap("Skip")
        find("My Episodes")
        Thread.sleep(1500)
        if (has("Earlier backups")) tap("Not now")
        device.net(Net.WIFI)
        world.net = Net.WIFI
        val feeds = stateNow()?.feeds.orEmpty()
        if (feeds.isNotEmpty()) throw RigProblem("The app subscribed to a podcast by itself: ${feeds.size}")
    }

    /** The list of podcasts, from My Episodes. */
    internal fun Run.openPodcasts() {
        goHome()
        for (attempt in 1..3) {
            tap("Podcasts")
            if (has("Add podcast", 5)) return
        }
        throw RigProblem("The list of podcasts does not open. The screen says: ${screen().words()}")
    }

    fun subscribe(podcast: Podcast) = Step("Subscribe to \"${podcast.title}\"") {
        openPodcasts()
        tap("Add podcast")
        tap("Add podcast by address")
        find("Fetch Preview")
        val address = server.base + podcast.path
        // The emulator sometimes loses a letter while typing. A user would see that and type it again
        for (attempt in 1..3) {
            type(address)
            if (screen().top.any { it.isEditable && it.text == address }) break
            val field = screen().top.lastOrNull { it.isEditable } ?: break
            tap(field)
            device.clearField(field.text?.length ?: 0)
        }
        tap("Fetch Preview")
        // Right after the connection came back, Android may not let the app out yet. A user would press the button again
        for (attempt in 1..3) {
            if (waitUntil(if (isSlow) 60 else 30) { screen().let { it.has("Subscribe") || it.top.any { n -> n.text?.startsWith("This podcast could not be loaded") == true } } } && has("Subscribe")) break
            note("The app says: ${screen().top.firstOrNull { it.text?.startsWith("This podcast could not be loaded") == true }?.text}")
            Thread.sleep(5000)
            tap("Fetch Preview")
        }
        // The preview is there. Its button has to be on screen, or within reach by scrolling
        val shows = screen()
        if (!shows.has("Subscribe") && shows.has(podcast.title) && shows.top.none { it.scroll != null && it.scroll.second > 0 }) {
            fail("Screen", "The preview of a podcast is on screen, and its \"Subscribe\" button is below the screen and cannot be scrolled to")
            throw Stop()
        }
        tap("Subscribe", if (isSlow) 60 else 30)
        // "Add to a category?" comes first, when it comes
        val wait = if (isSlow) 90 else 40
        waitUntil(wait) { screen().let { it.has("Skip") || it.has("Episodes (*") } }
        if (has("Skip")) { tap("Skip"); if (has("Skip", 2)) tap("Skip") }
        find("Episodes (*", wait)
    }

    internal fun Run.openSettings() {
        val screen = screen()
        if (!screen.hasDialog && screen.has("Back") && screen.has("Settings") && screen.top.any { it.text == "Playback" || it.text == "Interface" || it.text == "Downloads" }) return
        goHome()
        // A slowed device now and then loses the tap, or opens the panel late
        for (attempt in 1..3) {
            tap("Up next,*")
            if (has("Settings", 6)) break
        }
        tap("Settings")
        find("Playback")
    }

    /** What the row of [title] shows under its title. */
    private fun Run.shownIn(title: String): List<String> {
        val screen = screen()
        val name = screen.find(title) ?: return emptyList()
        val row = screen.row(name)
        return (screen.descendants(row) + row).mapNotNull { it.text }.filter { it != title }
    }

    internal fun Run.checkShown(title: String, label: String) {
        Thread.sleep(600)
        val shown = shownIn(title)
        if (shown.none { it == label || it.startsWith(label) }) fail("Settings", "\"$title\" was set to \"$label\", and its row shows $shown")
    }

    /** A setting with a list of choices, chosen on the Settings screen. [key] and [value] are what the app should then store. */
    fun choose(title: String, label: String, key: String, value: String) = Step("Settings: \"$title\" becomes \"$label\"") {
        openSettings()
        scrollTo(title)
        val stoodSo = shownIn(title).any { it == label }
        tap(title)
        tap(label)
        // A tap while the list of choices is still opening is lost: the list then stays open, and gets the tap again
        if (!waitUntil(3) { !screen().hasDialog }) tap(label)
        world.general[key] = value
        // The app stores nothing for the choice that is its default already
        if (stoodSo && stateNow()?.setting(key) == null) world.general.remove(key)
        checkShown(title, label)
    }

    fun switch(title: String, isOn: Boolean, key: String) = Step("Settings: \"$title\" ${if (isOn) "on" else "off"}") {
        openSettings()
        fun shown(): Boolean? {
            val screen = screen()
            val name = screen.find(title) ?: return null
            return screen.descendants(screen.row(name)).firstNotNullOfOrNull { it.toggle }?.let { it == "On" }
        }
        scrollTo(title)
        // A switch that stands right already is left alone, and the app then has nothing stored for it: its default applies
        if (shown() != isOn) { tap(title); world.general[key] = isOn.toString() }
        Thread.sleep(600)
        if (shown() != isOn) fail("Settings", "\"$title\" was switched ${if (isOn) "on" else "off"}, and its switch shows the opposite")
    }

    /** "Skip back" and "Skip forward": a minus and a plus, in steps of five seconds. */
    fun stepper(title: String, seconds: Int, key: String, default: Int) = Step("Settings: \"$title\" becomes $seconds seconds") {
        openSettings()
        scrollTo(title)
        val presses = (seconds - default) / 5
        repeat(abs(presses)) { tap(if (presses > 0) "$title, more" else "$title, less") }
        world.general[key] = seconds.toString()
        checkShown(title, "${seconds}s")
    }

    /** A setting of one podcast, chosen on its own Settings tab. */
    fun chooseFor(podcast: Podcast, title: String, label: String, column: String, value: String) =
        Step("\"${podcast.title}\" gets its own \"$title\": \"$label\"") {
            openPodcasts()
            tap(podcast.title)
            find("Episodes (*")
            tap("Settings")
            tap(title)
            tap(label)
            world.own.getOrPut(podcast.title) { HashMap() }[column] = value
            checkShown(title, label)
        }

    // ── The phone and the world around it ────────────────────────────────────

    fun net(net: Net, words: String) = Step(words) {
        // While the connection changes, a request can be on either. It counts as Wi-Fi if Wi-Fi is one of the two, so that the rule
        // about mobile data never blames the app for what went over Wi-Fi
        val was = world.net
        if (net == Net.WIFI) world.net = Net.WIFI
        device.net(net)
        if (was == Net.WIFI && net != Net.WIFI) Thread.sleep(1500)
        world.net = net
        Thread.sleep(1500)
    }

    /** @param isBeforeStart the app was never opened yet, and so does not run afterwards */
    fun textSize(percent: Int, isBeforeStart: Boolean = false) = Step("The text size of the phone becomes $percent%", leavesAppGone = isBeforeStart) { device.textSize(percent / 100.0) }

    fun rotate(isOnItsSide: Boolean) = Step(if (isOnItsSide) "The phone is turned on its side" else "The phone is turned upright again") {
        device.rotate(isOnItsSide)
    }

    fun headset(isConnected: Boolean, words: String) = Step(words) {
        val was = device.playing().isPlaying
        device.headset(isConnected)
        Thread.sleep(2000)
        val pauses = world.general["pause_on_headphone_unplug"] != "false"
        if (!isConnected) journal.expectPlaying = if (was) (if (pauses) false else null) else false
        note(if (was) "It was playing, and is ${if (device.playing().isPlaying) "still playing" else "paused"} now" else "Nothing was playing")
    }

    fun call() = Step("A phone call comes in, is taken, and ends") {
        // Asked three times: between one episode and the next there is a moment in which nothing plays
        val episode = stateNow()?.current
        val was = (0 until 3).any { device.playing().isPlaying.also { isPlaying -> if (!isPlaying) Thread.sleep(1000) } }
        device.callComes()
        world.isInCall = true
        // Android takes the sound away when the ringing starts, which is a moment after the call arrives
        Thread.sleep(3000)
        if (!waitUntil(15) { !device.playing().isPlaying }) fail("Playing", "The app goes on playing while the phone rings")
        device.callTaken()
        Thread.sleep(4000)
        if (device.playing().isPlaying) fail("Playing", "The app plays during a phone call")
        device.callEnds()
        Thread.sleep(5000)
        world.isInCall = false
        // The app gets the sound back and goes on by itself. When one episode ended and the next began around the call, the rig
        // cannot say what was playing when it came
        journal.expectPlaying = if (was || stateNow()?.current != episode) null else false
        note(if (was) "It was playing; after the call it is ${if (device.playing().isPlaying) "playing again" else "not playing"}" else "Nothing was playing")
        openApp()
    }

    fun kill() = Step("The app is killed while it plays", leavesAppGone = true) {
        note(if (device.playing().isPlaying) "It was playing" else "It was not playing at that moment")
        device.kill()
        Thread.sleep(2500)
    }

    fun restart() = Step("The phone restarts", leavesAppGone = true) {
        device.restart(::now)
        device.startLogcat(dir.resolve("logcat.txt"), isFresh = false)
        if (isSlow) { device.awaitQuiet(); device.slow(true) }
        reachDirectory()
        world.isInCall = false
    }

    fun open() = Step("Open the app") {
        goHome()
    }

    /** New episodes come out, a night goes by with the phone as it is, and Android runs what the app planned for that time. */
    fun night(podcasts: List<Int>, hours: Int = 23) = Step("A night passes, and new episodes come out") {
        passTime(hours * 3_600_000L)
        for (pick in podcasts) {
            val podcast = server.podcasts[pick % server.podcasts.size]
            val episode = server.publish(podcast, now() - (1 + random.nextInt(4)) * 3_600_000L, random)
            note("New in \"${podcast.title}\": \"${episode.title}\"")
        }
        val asked = server.requests.size
        device.runDueJobs()
        Thread.sleep(if (isSlow) 9000 else 5000)
        note("The app asked the server ${server.requests.size - asked} times so far")
    }

    fun week() = Step("A week passes") {
        passTime(7 * FakeServer.DAY)
        device.runDueJobs()
        Thread.sleep(5000)
    }

    /** The internet goes while the app is downloading what the night brought. */
    fun nightWithoutInternet(podcasts: List<Int>) = Step("A night passes, new episodes come out, and the internet drops while the app downloads them") {
        passTime(23 * 3_600_000L)
        for (pick in podcasts) server.publish(server.podcasts[pick % server.podcasts.size], now() - 2 * 3_600_000L, random)
        val slowly = server.bytesPerSecond
        server.bytesPerSecond = 40_000
        device.runDueJobs()
        // Until the first audio is on its way, or it is clear that none will come
        val from = server.requests.size
        waitUntil(20) { server.requests.drop(from).any { it.path.endsWith(".wav") } }
        Thread.sleep(1500)
        device.net(Net.OFF)
        world.net = Net.OFF
        server.bytesPerSecond = slowly
        note("Audio requests before the internet went: ${server.requests.drop(from).count { it.path.endsWith(".wav") }}")
    }

    fun feedTrouble(pick: Int, mode: FeedMode) = Step(
        when (mode) {
            FeedMode.FAILS -> "The server of a podcast starts to fail"
            FeedMode.HANGS -> "The server of a podcast stops answering"
            FeedMode.SLOW -> "The server of a podcast becomes slow"
            FeedMode.OK -> "The servers of all podcasts work again"
        }
    ) {
        if (mode == FeedMode.OK) server.podcasts.forEach { it.mode = FeedMode.OK }
        else server.podcasts[pick % server.podcasts.size].let { it.mode = mode; note("\"${it.title}\"") }
    }

    fun feedMoves(pick: Int) = Step("A podcast moves to a new address") {
        server.podcasts[pick % server.podcasts.size].let { it.hasMoved = true; note("\"${it.title}\"") }
    }

    fun storage(isFull: Boolean) = Step(if (isFull) "The storage of the phone is nearly full" else "There is room on the phone again") {
        if (!isFull) { device.freeStorage(); world.isStorageFull = false; return@Step }
        // In two parts: most of it by what Android says is free, and the rest by what the app itself sees, which is less. About
        // 30 MB stay free: under what the app wants for a download, and enough for the phone to work
        goHome()
        device.fillStorage(device.freeMegabytes() - 250, 1)
        val seen = (stateNow() ?: throw RigProblem("The app is not running")).free / 1_048_576
        device.fillStorage(seen - 30, 2)
        world.isStorageFull = true
        note("Free storage: ${(stateNow()?.free ?: 0) / 1_048_576} MB")
    }

    /**
     * The storage fills to the last byte while the app is closed. Opened, the app has to say so instead of crashing. Then space is
     * freed, the user leaves and opens it again, and everything is as it was: the rules after this step compare with before it.
     */
    fun storageCompletelyFull() = Step("The storage of the phone fills up completely; the app is opened, space is freed, and it is opened again") {
        goHome()
        device.home()
        device.stopApp()
        journal.expectPlaying = false
        device.fillCompletely()
        note("Free storage: ${device.freeMegabytes()} MB")
        device.launch()
        val isSaid = waitUntil(30) { "storage is full" in device.textsOnScreen() }
        if (!isSaid) fail("Alive", "With the storage of the phone full, the app does not start and say so. ${if (device.pid() == null) "It is not running" else "It shows something else"}")
        else note("The app says: Your phone's storage is full")
        device.freeCompletely()
        device.home()
        Thread.sleep(2500)
        openApp()
    }

    /**
     * The headset is pulled out in the moment between two episodes. "Pause when headphones are disconnected" holds there too: the
     * next episode must not start on the speaker. The signals are sent over a second or two around the end of the episode, so some
     * runs hit the moment itself and others the last second of the episode; nothing may play afterwards in either.
     */
    fun headsetGoesAsNextStarts() = Step("The headset disconnects at the moment the next episode starts") {
        goHome()
        val state = stateNow()
        val episode = state?.current?.let { state.byId[it] }
        if (episode == null || !screen().has("Fast forward")) { note("Nothing is in the player"); return@Step }
        if (world.general["pause_on_headphone_unplug"] == "false") { note("The setting to pause is off"); return@Step }
        if (!episode.isDownloaded && world.net != Net.WIFI) { note("The episode would stream"); return@Step }
        note(episode.toString())
        journal.positionMoved += episode.id
        if (screen().has("Play")) pressPlay()
        val seconds = (world.general["skip_forward_seconds"] ?: "30").toInt()
        for (press in 0 until 14) {
            if (stateNow()?.current != episode.id || episode.duration - device.playing().position <= seconds * 1000 + 6000) break
            tap("Fast forward")
        }
        // Android reports the place every few seconds. Right after a report it is known, and so is the time to the end
        val last = device.playing()
        var known = last
        val isKnown = waitUntil(8) { device.playing().also { known = it }.position != last.position }
        if (!known.isPlaying || !isKnown) { note("It does not play"); return@Step }
        val left = ((episode.duration - known.position) / known.speed).toLong()
        Thread.sleep((left - 1200).coerceIn(0, 60_000))
        device.noisy(8)
        Thread.sleep(3000)
        journal.expectPlaying = false
        val now = stateNow()
        note("Then: ${now?.current?.let { now.byId[it] }}, ${if (device.playing().isPlaying) "playing" else "not playing"}")
    }

    // ── Listening ────────────────────────────────────────────────────────────

    /** "Mobile data": the app asks before it streams. The user says yes or no. */
    internal fun Run.answerMobileData(episode: Ep, saysYes: Boolean): Boolean {
        if (!has("Mobile data", 2)) return true
        // The question names its episode. It is not the one that was tapped when the episode before it ended at that moment
        val question = screen().top.firstNotNullOfOrNull { n -> n.text?.takeIf { "is not downloaded" in it } }.orEmpty()
        val asked = stateNow()?.episodes?.filter { "\"${it.title}\"" in question }.orEmpty().let { all -> all.firstOrNull { it.id == episode.id } ?: all.firstOrNull() } ?: episode
        if (saysYes) { tap("Stream"); world.streamConfirmed += asked.id } else tap("Cancel")
        note("The app asked about mobile data${if (asked.id == episode.id) "" else " for $asked"}; the user said ${if (saysYes) "stream" else "cancel"}")
        return saysYes
    }

    internal fun Run.expectAfterPlay(episode: Ep, wasAllowed: Boolean) {
        Thread.sleep(2500)
        journal.expectPlaying = when {
            !wasAllowed -> null
            episode.isDownloaded || world.net == Net.WIFI -> true
            // A stream over mobile data, which the user allowed or the settings allow
            world.net == Net.MOBILE -> true
            else -> null
        }
    }

    fun playFromMyEpisodes(pick: Int, saysYes: Boolean) = Step("Play an episode from My Episodes") {
        goHome()
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val episode = state.myEpisodes.takeIf { it.isNotEmpty() }?.let { state.byId[it[pick % it.size]] }
        if (episode == null) { note("My Episodes is empty"); return@Step }
        note(episode.toString())
        journal.changedUpNext = true
        if (episode.playState == "PLAYED") journal.positionMoved += episode.id
        if (state.current == episode.id && device.playing().isPlaying) { note("It is playing already"); journal.expectPlaying = true; return@Step }
        tap("Play ${episode.title}")
        expectAfterPlay(episode, answerMobileData(episode, saysYes))
    }

    /** From the list of a podcast: the one way to an episode that is not downloaded, which then streams. */
    fun playNotDownloaded(pick: Int, saysYes: Boolean) = Step("Play an episode that is not downloaded, from the list of a podcast") {
        goHome()
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val feed = state.feeds[pick % state.feeds.size]
        val episode = state.episodes.filter { it.feedId == feed.id && it.download == "NOT_DOWNLOADED" && !it.isArchived && it.playState != "PLAYED" }
            .maxByOrNull { it.pubDate }
        if (episode == null) { note("\"${feed.title}\" has nothing that is not downloaded"); return@Step }
        note(episode.toString())
        openPodcasts()
        tap(feed.title)
        find("Episodes (*")
        journal.changedUpNext = true
        tap("Play ${episode.title}")
        expectAfterPlay(episode, answerMobileData(episode, saysYes))
        if (world.net == Net.OFF) journal.expectPlaying = null
    }

    fun headsetButton() = Step("Press the button of the headset") {
        val was = device.playing()
        val state = stateNow()
        val episode = state?.current?.let { state.byId[it] }
        device.headsetButton()
        // A slow device takes a few seconds to start; the answer is what it comes to, not what it is after a fixed time
        waitUntil(8) { device.playing().isPlaying != was.isPlaying }
        Thread.sleep(1000)
        if (!was.exists || episode == null) { note("Nothing is in the player"); return@Step }
        val isNearEnd = episode.duration - was.position < 12_000
        val needsNet = !episode.isDownloaded && world.net != Net.WIFI
        // An episode that is finished, with nothing after it, is no longer in the player for the user: the mini player is gone
        val isOver = !was.isPlaying && episode.playState == "PLAYED"
        // Before the app has played anything since it started, Android does not send it the button
        val isUnheard = !was.isPlaying && world.playedAs != device.pid()
        journal.expectPlaying = if (isNearEnd || needsNet || world.isInCall || isOver || isUnheard) null else !was.isPlaying
        note(if (was.isPlaying) "It was playing" else "It was paused")
    }

    /** The buttons of the mini player. The distance is the one chosen in Settings. */
    fun skip(isForward: Boolean) = Step(if (isForward) "Skip forward" else "Skip back") {
        goHome()
        val label = if (isForward) "Fast forward" else "Rewind"
        val state = stateNow()
        val episode = state?.current?.let { state.byId[it] }
        if (episode == null || !screen().has(label)) { note("Nothing is in the player"); return@Step }
        journal.positionMoved += episode.id
        val was = device.playing()
        tap(label)
        Thread.sleep(1500)
        var now = device.playing()
        // Android sometimes does not deliver a tap, when a window closes in that moment. A button that does nothing fails twice
        if (!was.isPlaying && now.position == was.position) {
            note("The place did not move: the button is tapped once more")
            tap(label)
            Thread.sleep(1500)
            now = device.playing()
        }
        val seconds = (world.general[if (isForward) "skip_forward_seconds" else "skip_back_seconds"] ?: if (isForward) "30" else "10").toInt()
        // Only when it stands still is the place known to the second
        if (!was.isPlaying && !now.isPlaying && stateNow()?.current == episode.id) {
            val expected = if (isForward) was.position + seconds * 1000 else maxOf(0, was.position - seconds * 1000)
            if (expected < episode.duration - 3000 && abs(now.position - expected) > 1500) {
                fail("Settings", "$label is set to $seconds seconds, and the place went from ${was.position / 1000} s to ${now.position / 1000} s")
            }
        }
    }

    fun pause() = Step("Pause from the mini player") {
        goHome()
        if (screen().has("Pause")) { tap("Pause"); journal.expectPlaying = false } else note("Nothing is playing")
    }

    fun finishEpisode() = Step("Skip to the end of the episode and let it finish") {
        goHome()
        val state = stateNow()
        val episode = state?.current?.let { state.byId[it] }
        if (episode == null || !screen().has("Fast forward")) { note("Nothing is in the player"); return@Step }
        note(episode.toString())
        journal.positionMoved += episode.id
        val needsNet = !episode.isDownloaded && world.net != Net.WIFI
        if (screen().has("Play") && !needsNet) pressPlay()
        val seconds = (world.general["skip_forward_seconds"] ?: "30").toInt()
        for (press in 0 until 14) {
            if (stateNow()?.current != episode.id || episode.duration - device.playing().position <= seconds * 1000 + 4000) break
            tap("Fast forward")
        }
        // The rest plays out
        waitUntil(100) { stateNow().let { it?.current != episode.id || it.byId[episode.id]?.playState == "PLAYED" } }
        // The app marks an episode as played a few seconds before its end. It has finished when another one is in the player, or
        // nothing plays any more, or the place is back near the start
        waitUntil(20) { stateNow()?.current != episode.id || device.playing().let { !it.isPlaying || it.position < episode.duration - 15_000 } }
        Thread.sleep(2500)
        val next = stateNow()?.let { s -> s.current?.let { s.byId[it] } }
        note("Then: ${if (next == null || next.id == episode.id) "nothing follows" else "$next"}, ${if (device.playing().isPlaying) "playing" else "not playing"}")
    }

    // ── Tidying up ───────────────────────────────────────────────────────────

    private fun Run.fromMyEpisodes(pick: Int, state: AppState, suits: (Ep) -> Boolean = { true }): Ep? =
        state.myEpisodes.mapNotNull { state.byId[it] }.filter(suits).takeIf { it.isNotEmpty() }?.let { it[pick % it.size] }

    internal fun menuStep(words: String, item: String, pick: Int, suits: (Ep) -> Boolean = { true }, then: Run.(Ep) -> Unit) = Step(words) {
        goHome()
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val episode = fromMyEpisodes(pick, state, suits)
        if (episode == null) { note("My Episodes has no such episode"); return@Step }
        note(episode.toString())
        tap(menuOf(episode.title))
        Thread.sleep(700)
        if (!has(item, 3)) { note("Its menu has no \"$item\""); device.back(); return@Step }
        // An episode that ends at this moment leaves the list, and its menu goes with its card
        if (screen().find(item) == null) { note("The menu closed: $episode is now ${stateNow()?.byId?.get(episode.id)}"); return@Step }
        tap(item)
        then(episode)
    }

    fun markPlayed(pick: Int) = menuStep("Mark an episode of My Episodes as played", "Mark as played", pick) {
        journal.leftMyEpisodes += it.id
        journal.positionMoved += it.id
    }

    fun deleteDownload(pick: Int) = menuStep("Delete the download of an episode in My Episodes", "Delete download", pick, { it.isDownloaded }) {
        find("Delete download?")
        tap("Delete")
        journal.deleted += it.id
    }

    fun protect(pick: Int) = menuStep("Protect an episode of My Episodes from deletion", "Protect from deletion", pick, { !it.isProtected }) {}

    fun addToUpNext(pick: Int) = Step("Add an episode of My Episodes to Up next") {
        goHome()
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val episode = fromMyEpisodes(pick, state) { it.id != state.current && it.id !in state.waiting }
        if (episode == null) { note("My Episodes has nothing that is not in Up next already"); return@Step }
        note(episode.toString())
        val button = buttonOf(episode.title, "Add to Up next")
        if (button == null) { note("Its card has no \"Add to Up next\""); return@Step }
        journal.changedUpNext = true
        tap(button)
    }

    fun reorderUpNext() = Step("Move the last episode of Up next to the top") {
        goHome()
        tap("Up next,*")
        Thread.sleep(1200)
        val handles = screen().findAll("Drag to reorder").sortedBy { it.top }
        if (handles.size < 2) { note("Up next has fewer than two episodes waiting"); device.back(); return@Step }
        journal.changedUpNext = true
        val was = stateNow()?.waiting
        device.swipe(handles.last().x, handles.last().y, handles.first().x, handles.first().top - handles.first().height / 2, 1800)
        Thread.sleep(1200)
        note(if (stateNow()?.waiting != was) "The order changed" else "The order did not change")
        device.back()
    }

    fun updateByHand() = Step("Ask for new episodes by hand: \"Update all\"") {
        goHome()
        tap("Menu")
        tap("Update all")
        journal.refreshedByHand = true
        world.updatedByHandAt = now()
        val asked = server.requests.size
        Thread.sleep(4000)
        note("The app asked the server ${server.requests.size - asked} times so far")
    }

    /** So that the end of the list is looked at too: whether its last card comes clear of the mini player. */
    fun scrollToEnd() = Step("Scroll My Episodes to its end") {
        goHome()
        repeat(20) {
            val list = screen().top.filter { it.scroll != null }.maxByOrNull { it.width * it.height } ?: return@Step
            if (list.scroll!!.first >= list.scroll.second) return@Step
            device.swipe(list.x, list.top + list.height * 60 / 100, list.x, list.top + list.height * 20 / 100, 300)
            Thread.sleep(500)
        }
    }
}
