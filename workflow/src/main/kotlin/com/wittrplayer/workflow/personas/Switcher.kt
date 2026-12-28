package com.wittrplayer.workflow.personas

import com.wittrplayer.workflow.Net
import com.wittrplayer.workflow.Persona
import com.wittrplayer.workflow.Podcast
import com.wittrplayer.workflow.Step
import com.wittrplayer.workflow.Steps
import com.wittrplayer.workflow.steps.Entry
import com.wittrplayer.workflow.steps.KeepSteps
import com.wittrplayer.workflow.steps.Kind
import com.wittrplayer.workflow.steps.Layout
import com.wittrplayer.workflow.steps.ListSteps
import com.wittrplayer.workflow.steps.ListWork
import com.wittrplayer.workflow.steps.PlayerSteps
import com.wittrplayer.workflow.steps.PodcastList
import java.util.Random

/**
 * Comes from other podcast apps, with their lists. Some of the podcasts are gone from their address, some have moved. Uses an older
 * version of this app at first and updates it, makes a full backup and restores it.
 */
object Switcher : Persona {
    override val name = "switcher"
    override fun podcasts(random: Random) = 9 + random.nextInt(6)
    override val usesDirectory = true
    override val startsWithOldApp = true

    override fun plan(random: Random, podcasts: List<Podcast>, days: Int?): List<Step> = with(Draw(random)) {
        val steps = mutableListOf<Step>()
        val categories = listOf("News", "Science", "Comedy", "History").shuffled(random)
        // Known now, so that the first import meets them: podcasts that moved, and ones that are gone
        val kinds = podcasts.map { if (chance(15)) Kind.MOVED else Kind.FINE }.toMutableList()
        fun entry(i: Int) = Entry(podcasts[i], categories[i % 4].takeIf { i % 5 != 0 }, kinds[i])
        podcasts.forEachIndexed { i, p -> if (kinds[i] == Kind.MOVED) p.hasMoved = true }
        // Three lists that overlap: what the phone before had, what the tablet had, and an old one
        val cut = podcasts.size * 2 / 3
        // One in the first list and one in the last, and not those that this user subscribes to by hand first
        kinds[1 + random.nextInt(cut - 1)] = Kind.LOST
        kinds[cut + 2 + random.nextInt(podcasts.size - cut - 2)] = Kind.LOST
        val layouts = Layout.entries.shuffled(random)
        val first = PodcastList(layouts[0], (0 until cut).map(::entry))
        val second = PodcastList(layouts[1], (cut / 2 until podcasts.size).map(::entry) + Entry(podcasts[0], null, Kind.NO_ADDRESS))
        val third = PodcastList(layouts[2], (0 until podcasts.size step 2).map(::entry) + Entry(podcasts[2], null, Kind.TWICE).takeIf { kinds[2] == Kind.FINE }.let { listOfNotNull(it) })

        // ── The older version ──
        steps += Steps.welcome()
        val count = pick(1, 3)
        if (count != 1) steps += Steps.choose("How many new episodes to download", "$count episodes", "global_download_count", "$count")
        val speed = pick("1.0", "1.2")
        if (speed != "1.0") steps += Steps.choose("Playback speed", "$speed×", "global_playback_speed", speed)
        steps += Steps.choose("Theme", "Dark", "theme", "dark")
        repeat(2) { steps += Steps.subscribe(podcasts[cut + it]) }
        steps += PlayerSteps.play(number())
        steps += Steps.skip(isForward = true)
        steps += Steps.night(List(3) { number() })
        steps += PlayerSteps.play(number())
        steps += Steps.finishEpisode()
        steps += Steps.protect(number())
        steps += Steps.addToUpNext(number())
        steps += KeepSteps.update()

        // ── The version of today ──
        steps += ListSteps.import(first)
        steps += ListSteps.importAgain(first)
        steps += ListSteps.findPodcast(number())
        val backup = KeepSteps.Backup()
        val length = days ?: 3
        for (day in 0 until length) {
            val today = mutableListOf(Steps.night(List(1 + random.nextInt(3)) { number() }), Steps.open())
            if (day == 0) { today += ListSteps.import(second); today += ListSteps.importAgain(second) }
            if (day == 1) { today += ListSteps.import(third); today += ListSteps.importAgain(third) }
            today += PlayerSteps.play(number())
            today += Steps.skip(isForward = true)
            if (chance(50)) today += Steps.finishEpisode()
            if (chance(60)) today += ListSteps.findPodcast(number())
            if (chance(40)) today += ListWork.playlist("${pick("For the car", "Sunday")} ${day + 1}", 2 + random.nextInt(6))
            if (chance(40)) today += Steps.feedMoves(number())
            if (chance(50)) today += Steps.protect(number())
            if (day == 0 || day == length - 1) {
                today += KeepSteps.backUp(backup)
                today += KeepSteps.unsubscribe(number())
                today += Steps.markPlayed(number())
                today += Steps.choose("Playback speed", "1.75×", "global_playback_speed", "1.75")
                today += ListWork.select(number(), 2, "Mark played")
                today += KeepSteps.restore(backup)
            }
            if (chance(40)) { today += Steps.restart(); today += Steps.open() }
            today += PlayerSteps.play(number())
            today += Steps.pause()
            steps += today
        }
        steps += Steps.night(List(3) { number() })
        steps += Steps.open()
        steps += Steps.net(Net.WIFI, "At home on Wi-Fi")
        steps
    }
}
