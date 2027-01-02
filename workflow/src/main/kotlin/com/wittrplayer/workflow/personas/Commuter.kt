package com.wittrplayer.workflow.personas

import com.wittrplayer.workflow.FeedMode
import com.wittrplayer.workflow.Net
import com.wittrplayer.workflow.Persona
import com.wittrplayer.workflow.Podcast
import com.wittrplayer.workflow.Step
import com.wittrplayer.workflow.Steps
import java.util.Random

/**
 * Follows a handful of podcasts, lets the app download the newest of each on Wi-Fi at home, and listens on the way to work on mobile
 * data with a headset. Tidies up in the evening.
 */
object Commuter : Persona {
    override val name = "commuter"

    override fun podcasts(random: Random) = 6 + random.nextInt(5)

    override fun plan(random: Random, podcasts: List<Podcast>, days: Int?): List<Step> {
        fun <T> pick(vararg options: T): T = options[random.nextInt(options.size)]
        fun chance(percent: Int) = random.nextInt(100) < percent
        fun number() = random.nextInt(1000)
        val steps = mutableListOf<Step>()

        // ── Setting up: the settings first, so that the first downloads follow them ──
        steps += Steps.welcome()
        val textSize = pick(100, 100, 115, 130, 150)
        if (textSize != 100) steps += Steps.textSize(textSize)

        val count = pick(1, 3)
        if (count != 1) steps += Steps.choose("How many new episodes to download", "$count episodes", "global_download_count", "$count")
        val keep = pick(3, 5, 10)
        if (keep != 5) steps += Steps.choose("Downloads to keep per podcast", "$keep episodes", "global_max_keep", "$keep")
        val age = pick(0, 0, 30, 7)
        if (age != 0) steps += Steps.choose("Delete episodes older than", if (age == 7) "1 week" else "1 month", "global_delete_older_than_days", "$age")
        if (chance(80)) steps += Steps.switch("Auto-delete played episodes", true, "auto_delete_played")
        // Wi-Fi only is how this user downloads; it is the app's own default, and the run says so on the screen all the same
        steps += Steps.switch("Download on Wi-Fi only", true, "download_on_wifi_only")
        if (chance(50)) steps += Steps.switch("Stream on Wi-Fi only", true, "stream_on_wifi_only")
        if (chance(40)) steps += Steps.switch("Update on Wi-Fi only", true, "update_on_wifi_only")
        val back = pick(5, 10, 10, 15, 30)
        if (back != 10) steps += Steps.stepper("Skip back", back, "skip_back_seconds", 10)
        val forward = pick(15, 30, 30, 45, 60)
        if (forward != 30) steps += Steps.stepper("Skip forward", forward, "skip_forward_seconds", 30)
        val speed = pick("1.0", "1.1", "1.2", "1.3")
        if (speed != "1.0") steps += Steps.choose("Playback speed", "$speed×", "global_playback_speed", speed)
        val next = pick("NEWER", "NEWER", "OLDER", "AS_SHOWN")
        if (next != "NEWER") steps += Steps.choose("After an episode, play", if (next == "OLDER") "The next older one" else "The next in the list", "next_episode_in_feed", next)
        if (chance(15)) steps += Steps.switch("Play the next episode automatically", false, "continuous_playback")
        if (chance(15)) steps += Steps.switch("Pause when headphones are disconnected", false, "pause_on_headphone_unplug")
        val theme = pick("light", "dark")
        steps += Steps.choose("Theme", theme.replaceFirstChar { it.uppercase() }, "theme", theme)
        val colour = pick("Purple", "Teal", "Amber", "Blue")
        if (colour != "Purple") steps += Steps.choose("Colour", colour, "colour", colour.uppercase())
        if (chance(50)) steps += Steps.choose("Mini player", "Small", "mini_player_size", "SMALL")
        if (chance(50)) steps += Steps.switch("Floating mini player", true, "floating_mini_player")
        if (chance(50)) steps += Steps.choose("Artwork in My Episodes", "Episode", "my_episodes_artwork", "EPISODE")

        podcasts.forEach { steps += Steps.subscribe(it) }

        // One or two podcasts with settings of their own
        repeat(1 + random.nextInt(2)) {
            val podcast = podcasts[random.nextInt(podcasts.size)]
            when (random.nextInt(4)) {
                0 -> pick(1, 3).let { steps += Steps.chooseFor(podcast, "How many new episodes to download", if (it == 1) "1 episode" else "3 episodes", "downloadCount", "$it") }
                1 -> pick(3, 10).let { steps += Steps.chooseFor(podcast, "Downloads to keep per podcast", "$it episodes", "maxEpisodesToKeep", "$it") }
                2 -> pick("1.1", "1.3").let { steps += Steps.chooseFor(podcast, "Playback speed", "$it×", "playbackSpeed", it) }
                else -> pick(true, false).let { steps += Steps.chooseFor(podcast, "Auto-delete played episodes", if (it) "On" else "Off", "autoDeletePlayed", if (it) "1" else "0") }
            }
        }

        // ── The days ─────────────────────────────────────────────────────────
        val count_ = days ?: 5
        // At least once each: killed while playing, a restart, and the internet dropping during downloads
        val killDay = random.nextInt(count_)
        val restartDay = random.nextInt(count_)
        val dropNight = random.nextInt(count_)
        val weekDay = if (chance(50)) random.nextInt(count_) else -1
        val moveDay = if (chance(40)) random.nextInt(count_) else -1
        val fullDay = if (chance(40)) random.nextInt(count_) else -1

        val week = mutableListOf<MutableList<Step>>()
        for (day in 0 until count_) {
            val today = mutableListOf<Step>()
            val fresh = List(1 + random.nextInt(4)) { number() }

            // Overnight, at home on Wi-Fi
            if (day == dropNight) {
                today += Steps.nightWithoutInternet(fresh)
                today += Steps.net(Net.WIFI, "The internet returns")
                today += Steps.night(emptyList(), hours = 1)
            } else today += Steps.night(fresh)
            if (day == weekDay) today += Steps.week()
            // A server that had trouble since yesterday is well again in the morning
            if (day > 0 && chance(70)) today += Steps.feedTrouble(0, FeedMode.OK)
            today += Steps.open()
            if (chance(25)) today += Steps.updateByHand()
            if (chance(35)) today += Steps.scrollToEnd()

            // On the way to work
            today += Steps.net(Net.MOBILE, "Leave home: from Wi-Fi to mobile data")
            today += Steps.headset(true, "The headset connects")
            today += Steps.playFromMyEpisodes(number(), chance(70))
            today += Steps.headsetButton()
            today += Steps.headsetButton()
            today += Steps.skip(isForward = true)
            if (chance(50)) today += Steps.skip(isForward = false)
            if (chance(60)) today += Steps.call()
            if (day == killDay) {
                today += Steps.kill()
                today += Steps.open()
                today += Steps.playFromMyEpisodes(number(), chance(70))
            }
            today += Steps.finishEpisode()
            if (chance(40)) {
                today += Steps.playNotDownloaded(number(), chance(70))
                if (chance(50)) today += Steps.finishEpisode()
            }

            // At work
            today += Steps.headset(false, "At work: the headset disconnects")
            today += Steps.pause()
            if (day == restartDay) {
                today += Steps.restart()
                today += Steps.open()
            }

            // In the evening, at home
            today += Steps.net(Net.WIFI, "Home again: Wi-Fi")
            if (day == fullDay) today += Steps.storage(isFull = true)
            if (day == fullDay + 1 && fullDay >= 0) today += Steps.storage(isFull = false)
            if (day == moveDay) today += Steps.feedMoves(number())
            if (chance(60)) today += Steps.markPlayed(number())
            if (chance(50)) today += Steps.deleteDownload(number())
            if (chance(30)) today += Steps.protect(number())
            repeat(1 + random.nextInt(2)) { today += Steps.addToUpNext(number()) }
            today += Steps.reorderUpNext()
            if (chance(30)) today += Steps.scrollToEnd()

            // Trouble, anywhere in the day but never before the night
            repeat(1 + random.nextInt(3)) {
                val at = 1 + random.nextInt(today.size - 1)
                when (random.nextInt(7)) {
                    0 -> {
                        today.add(at, Steps.net(Net.OFF, "The internet drops"))
                        today.add(minOf(today.size, at + 2 + random.nextInt(3)), Steps.net(Net.WIFI, "The internet returns, on Wi-Fi"))
                    }
                    1 -> {
                        today.add(at, Steps.rotate(true))
                        today.add(minOf(today.size, at + 2 + random.nextInt(4)), Steps.rotate(false))
                    }
                    2 -> today.add(at, Steps.textSize(pick(100, 115, 130, 150)))
                    3 -> today.add(at, Steps.call())
                    4 -> {
                        today.add(at, Steps.headset(false, "The headset disconnects"))
                        today.add(minOf(today.size, at + 1 + random.nextInt(3)), Steps.headset(true, "The headset connects again"))
                    }
                    5 -> today.add(today.size, Steps.feedTrouble(number(), pick(FeedMode.FAILS, FeedMode.HANGS, FeedMode.SLOW)))
                    else -> today.add(at, Steps.headsetButton())
                }
            }
            week += today
        }
        // Added after the first trial, and drawn last, so that the runs of before keep their numbers: every draw above is as it was.
        // On one day the headset goes just as the next episode starts, and in about a third of the runs the storage fills up
        // completely once, in the evening
        val gapDay = random.nextInt(count_)
        val completelyFullDay = if (chance(35)) random.nextInt(count_) else -1
        week.forEachIndexed { day, today ->
            if (day == gapDay) today.indexOfFirst { it.words == "At work: the headset disconnects" }.takeIf { it >= 0 }
                ?.let { today.add(it, Steps.headsetGoesAsNextStarts()) }
            if (day == completelyFullDay) today.indexOfFirst { it.words == "Home again: Wi-Fi" }.takeIf { it >= 0 }
                ?.let { today.add(it + 1, Steps.storageCompletelyFull()) }
            steps += today
        }
        if (fullDay == count_ - 1) steps += Steps.storage(isFull = false)
        return steps
    }
}
