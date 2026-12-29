package com.wittrplayer.workflow.steps

import com.wittrplayer.workflow.AudioMode
import com.wittrplayer.workflow.Ep
import com.wittrplayer.workflow.Net
import com.wittrplayer.workflow.RigProblem
import com.wittrplayer.workflow.Run
import com.wittrplayer.workflow.Step
import com.wittrplayer.workflow.Steps.answerMobileData
import com.wittrplayer.workflow.Steps.expectAfterPlay
import com.wittrplayer.workflow.Steps.openPodcasts
import com.wittrplayer.workflow.Tone

/** Listening, beyond what [com.wittrplayer.workflow.Steps] has: the full player, the sleep timer, and streams that go wrong. */
object PlayerSteps {

    /**
     * The whole welcome up to its last page. The network is off until then, for the podcast that the app starts with; see [Steps.welcome].
     *
     * @param asksAndRefuses "Allow notifications", and then no in Android's own question (from Android 13)
     */
    fun walkThroughWelcome(asksAndRefuses: Boolean) = Step("Start the app for the first time and go through the welcome, without notifications") {
        device.net(Net.OFF)
        world.net = Net.OFF
        openApp()
        tap("Get started")
        tap("Next")
        // Before Android 13 there is nothing to ask, and the welcome has no such page
        if (device.api < 33) { lastPage(); return@Step }
        find("Notifications")
        if (asksAndRefuses) {
            tap("Allow notifications")
            Thread.sleep(2500)
            if (!device.tapText("Don’t allow", "Don't allow")) throw RigProblem("Android does not ask about notifications")
            note("Android asked, and the user said no")
        } else tap("Not now")
        lastPage()
        // The way from the welcome to the search is taken without a connection, and the connection comes back on the search screen
    }

    /** A page opens at its top, with its heading in sight, wherever the page before it was scrolled to. */
    private fun Run.lastPage() {
        find("Search for podcasts")
        if (!has("Add your podcasts", 2)) flaw("Screen", "the last page of the welcome", "The last page of the welcome opens scrolled down, with its heading out of sight")
    }

    private fun Run.current(): Ep? = stateNow()?.let { s -> s.current?.let { s.byId[it] } }

    /** The full player, from the mini player. False when nothing is in the player. */
    internal fun Run.openPlayer(): Boolean {
        goHome()
        val mini = screen().tagged("mini_player") ?: return false
        val title = screen().let { s -> s.descendants(mini).firstOrNull { it.text == current()?.title } } ?: mini
        tap(title)
        if (!waitUntil(8) { screen().tagged("player_sheet") != null }) return false
        // It slides up, and a tap in that time lands on what is there by then
        fun place() = screen().let { s -> s.top.filter { it.desc != null }.map { "${it.desc} ${it.top}" }.toSet() }
        var was = place()
        repeat(12) {
            Thread.sleep(400)
            val now = place()
            if (now == was) return true
            was = now
        }
        return true
    }

    /** Between one episode and the next nothing plays for a moment, which is not the end of it. */
    private fun Run.hasStopped(): Boolean = (0 until 5).all { look -> if (look > 0) Thread.sleep(900); !device.playing().isPlaying }

    /**
     * The sleep timer pauses the episode. [minutes] is 1 to 3, typed in, or null for "End of episode". The run waits for it, as the user
     * lies in bed.
     */
    fun sleepTimer(minutes: Int?) = Step("In bed: the sleep timer, " + if (minutes == null) "at the end of the episode" else "$minutes minutes") {
        if (current() == null) { note("Nothing is in the player"); return@Step }
        if (!device.playing().isPlaying) { goHome(); pressPlay(); Thread.sleep(2000) }
        if (!device.playing().isPlaying) { note("It does not play"); return@Step }
        if (!openPlayer()) { note("The mini player is gone"); return@Step }
        val episode = current() ?: return@Step
        note(episode.toString())
        // The next episode may begin just now, and a longer name moves the buttons down under the finger
        tap(atRest { find("Set sleep timer") })
        if (!has("Other, in minutes", if (isSlow) 15 else 5)) tap(atRest { find("Set sleep timer") })
        find("Other, in minutes")
        val began = System.currentTimeMillis()
        if (minutes == null) {
            // The keyboard comes with the panel, and pushes its buttons up under the finger
            waitUntil(3) { device.isKeyboardUp() }
            tap(atRest { find("End of episode") })
        } else { type("$minutes"); tap("Set") }
        Thread.sleep(1000)
        if (minutes == null) {
            // The one that plays now: the one before may have ended while the menu was open
            val episode = current() ?: return@Step
            // The rest of the episode, shortened by skipping
            journal.positionMoved += episode.id
            val seconds = (world.general["skip_forward_seconds"] ?: "30").toInt()
            for (press in 0 until 14) {
                if (current()?.id != episode.id || episode.duration - device.playing().position <= seconds * 1000 + 6000) break
                tap("Skip forward $seconds seconds")
            }
            if (!waitUntil(100) { hasStopped() }) fail("Sleep timer", "The sleep timer was set to the end of $episode, and the app went on playing")
            val next = current()
            if (next != null && next.id != episode.id && next.position > 3000) fail("Sleep timer", "The sleep timer was set to the end of $episode, and $next played on")
        } else {
            val stopped = waitUntil(minutes * 60 + 25) { hasStopped() }
            val after = (System.currentTimeMillis() - began) / 1000
            if (!stopped) fail("Sleep timer", "The sleep timer was set to $minutes minutes, and after $after seconds the app still plays")
            else if (after < minutes * 60 - 15) note("It stopped after $after seconds, before the timer: ${current()}")
            else note("It stopped after $after seconds")
        }
        // In the second between two episodes the silence was already there, and the next one started all the same
        val touch = device.touches
        for (look in 0 until 15) {
            if (broken.isNotEmpty()) break
            if (device.playing().isPlaying) { fail("Sleep timer", "The sleep timer had stopped playback, and $look seconds later the app plays: ${current()}"); break }
            Thread.sleep(1000)
        }
        if (broken.isEmpty()) world.asleepAtTouch = touch
        journal.changedUpNext = true   // what was next may be in the player now, paused
        journal.expectPlaying = false
    }

    /** From the list of a podcast, any episode the user is not done with, downloaded or not. */
    fun play(pick: Int, saysYes: Boolean = true, oldestFirst: Boolean = false) = Step(if (oldestFirst) "Play the oldest episode that was not heard" else "Play an episode from the list of a podcast") {
        startEpisode(pick, saysYes, oldestFirst)
    }

    private fun Run.startEpisode(pick: Int, saysYes: Boolean, oldestFirst: Boolean, again: Int = 2) {
        // Between two episodes nothing plays for a moment, and what is in the player is about to change
        if (stateNow()?.current != null) waitUntil(3) { device.playing().isPlaying }
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val feeds = state.feeds.filter { f -> !f.isFolder && state.episodes.any { it.feedId == f.id } }
        if (feeds.isEmpty()) { note("There is no podcast with episodes"); return }
        val feed = feeds[pick % feeds.size]
        val all = state.episodes.filter { it.feedId == feed.id && it.playState != "PLAYED" && !it.isArchived }.sortedBy { it.pubDate }
        val episode = if (oldestFirst) all.firstOrNull { it.isDownloaded } ?: all.firstOrNull() else all.takeLast(6).let { if (it.isEmpty()) null else it[pick / 3 % it.size] }
        if (episode == null) { note("\"${feed.title}\" has nothing that was not heard"); return }
        note(episode.toString())
        openPodcasts()
        tap(feed.title)
        find("Episodes (*")
        journal.changedUpNext = true
        if (state.current == episode.id && device.playing().isPlaying) { note("It is playing already"); journal.expectPlaying = true; return }
        // A list that shows only what is downloaded does not have it
        if (!episode.isDownloaded && feed.own("episodeFilter")?.takeIf { !it.isJsonNull }?.asString == "DOWNLOADED") tap("Show all")
        val button = "Play ${episode.title}"
        val at = try { scrollTo(button) } catch (e: RigProblem) {
            // What was playing when the search began may have come to its end since, and a list of unplayed episodes leaves it out
            val now = stateNow()
            if (again == 0 || now == null || (now.byId[episode.id]?.playState != "PLAYED" && now.current != episode.id)) throw e
            note("$episode was played while the user looked for it")
            return startEpisode(pick, saysYes, oldestFirst, again - 1)
        }
        // It may have come to its end while the user looked for it, and the list still shows it. Played again, it would start over
        if (stateNow()?.byId?.get(episode.id)?.playState == "PLAYED") {
            note("$episode came to its end while the user looked for it")
            if (again > 0) return startEpisode(pick, saysYes, oldestFirst, again - 1)
            journal.positionMoved += episode.id
        }
        tap(at)
        Thread.sleep(700)
        // When the episode before it ends at that moment, the app may ask about the one after it, and the tap closes that question
        val came = waitUntil(4) { has("Mobile data") || stateNow()?.current == episode.id }
        when (afterTapOnPlay(came, stateNow()?.byId?.get(episode.id)?.playState)) {
            AfterTap.STARTED -> Unit
            // It stood at its last moment, as after "Skip forward" while paused. The app then goes on with the next one, and that is right
            AfterTap.ENDED -> {
                note("$episode stood at its end, and was over at once")
                if (again > 0) return startEpisode(pick, saysYes, oldestFirst, again - 1)
                journal.expectPlaying = null
                return
            }
            AfterTap.NOTHING -> { note("Nothing came of the tap, and the user taps again"); tap(button) }
        }
        expectAfterPlay(episode, answerMobileData(episode, saysYes))
        if (world.net == Net.OFF || server.audio != AudioMode.OK) journal.expectPlaying = null
    }

    /**
     * On the road the connection brings the audio hardly faster than it is played. The player then has a few seconds in store, and not
     * the whole episode, so that a break in the stream is one.
     */
    fun thinConnection(isThin: Boolean) = Step(if (isThin) "The mobile connection is thin: audio comes hardly faster than it plays" else "The connection is fast again") {
        server.bytesPerSecond = if (isThin) Tone.RATE * 5 / 4 else if (isSlow) 60_000 else 0
    }

    /** The connection or the server lets the stream down, and comes back. The place must not be lost, and the user can go on. */
    fun streamBreaks(how: AudioMode, isNetwork: Boolean) = Step(
        if (isNetwork) "The connection drops while an episode streams, and comes back"
        else when (how) {
            AudioMode.BREAKS -> "The server cuts the stream off again and again, and is well later"
            AudioMode.FAILS -> "The server of the audio has a problem, and is well later"
            else -> "The audio is not on the server, and is back later"
        }
    ) {
        goHome()
        val episode = current()
        val was = device.playing()
        if (episode == null || !was.isPlaying || episode.isDownloaded) { note("Nothing streams"); return@Step }
        note("$episode, at ${was.position / 1000} s")
        val net = world.net
        if (isNetwork) { device.net(Net.OFF); world.net = Net.OFF } else server.audio = how
        // Far ahead, past what the player has in store. Short episodes are loaded to their end, and then the trouble passes unseen
        journal.positionMoved += episode.id
        if (screen().has("Fast forward") && episode.duration - was.position > 50_000) tap("Fast forward")
        Thread.sleep(12_000)
        val during = current()
        note("During the trouble: ${if (device.playing().isPlaying) "playing" else "not playing"}, $during. ${screen().top.firstOrNull { it.text?.contains("not be played") == true }?.text.orEmpty()}")
        if (during?.id == episode.id && during.playState == "PLAYED" && device.playing().position < episode.duration - 30_000) {
            fail("Playing", "The stream of $episode broke off, and the app marks it as played")
        }
        if (isNetwork) { device.net(net); world.net = net; Thread.sleep(3000) } else server.audio = AudioMode.OK
        journal.changedUpNext = true
        // The user presses play when it did not go on by itself
        if (!waitUntil(12) { device.playing().isPlaying }) {
            goHome()
            if (has("Play", 2)) pressPlay()
            answerMobileData(episode, true)
            if (!waitUntil(20) { device.playing().isPlaying } && current()?.id == episode.id && current()?.playState != "PLAYED") {
                fail("Playing", "The connection is back, the user pressed play, and $episode does not play")
            } else note("The user pressed play, and it goes on")
        } else note("It went on by itself")
        journal.expectPlaying = null
    }

    /** The user swipes the app away. What played stops or not, that is Android's; nothing may be lost. */
    fun swipeAway() = Step("The app is closed: swiped out of the recent apps", leavesAppGone = true) {
        goHome()
        note(if (device.playing().isPlaying) "It was playing" else "It was not playing")
        device.swipeAway()
        Thread.sleep(2500)
        note(if (device.pid() == null) "The app is gone" else "The app still runs, ${if (device.playing().isPlaying) "and plays" else "and does not play"}")
    }
}

internal enum class AfterTap { STARTED, ENDED, NOTHING }

/** What a tap on "Play" led to. [came]: the episode is in the player, or the app asks about mobile data. [playState]: of the episode, after the tap. */
internal fun afterTapOnPlay(came: Boolean, playState: String?): AfterTap = when {
    playState == "PLAYED" -> AfterTap.ENDED
    came -> AfterTap.STARTED
    else -> AfterTap.NOTHING
}
