package com.wittrplayer.workflow.personas

import com.wittrplayer.workflow.Persona
import com.wittrplayer.workflow.Podcast
import com.wittrplayer.workflow.Step
import com.wittrplayer.workflow.Steps
import com.wittrplayer.workflow.steps.ListWork
import com.wittrplayer.workflow.steps.PlayerSteps
import java.util.Random

/**
 * One podcast with a long back catalogue, heard from its first episode on. The app downloads from the oldest, in order; the speed is up,
 * the tune at the start and the thanks at the end are skipped, and every night the sleep timer stops it.
 */
object Binger : Persona {
    override val name = "binger"
    override fun podcasts(random: Random) = 1
    override val catalogue = 40..60

    override fun plan(random: Random, podcasts: List<Podcast>, days: Int?): List<Step> = with(Draw(random)) {
        val steps = mutableListOf<Step>()
        val podcast = podcasts.first()
        steps += Steps.welcome()
        steps += looks()
        steps += Steps.choose("What to download", "From the oldest, in order", "global_download_strategy", "DOWNLOAD_IN_ORDER")
        val count = pick(3, 5)
        steps += Steps.choose("How many new episodes to download", "$count episodes", "global_download_count", "$count")
        val speed = pick("1.2", "1.3", "1.5", "1.5")
        steps += Steps.choose("Playback speed", "$speed×", "global_playback_speed", speed)
        val intro = pick(5, 10, 15)
        steps += Steps.choose("Skip the start of every episode", "$intro seconds", "global_skip_intro_seconds", "$intro")
        val outro = pick(5, 10, 15)
        steps += Steps.choose("Skip the end of every episode", "$outro seconds", "global_skip_outro_seconds", "$outro")
        steps += Steps.choose("After an episode, play", "The next in the list", "next_episode_in_feed", "AS_SHOWN")
        if (chance(60)) steps += Steps.switch("Auto-delete played episodes", true, "auto_delete_played")
        steps += Steps.subscribe(podcast)
        // The list from the oldest on, so that "the next in the list" is the next of the story
        steps += ListWork.sort(0, "Oldest first", "PUB_DATE_ASC")

        val length = days ?: 4
        val restartDay = random.nextInt(length)
        val timerToEnd = random.nextInt(length)
        for (day in 0 until length) {
            val today = mutableListOf(Steps.night(if (chance(50)) listOf(0) else emptyList()), Steps.open())
            today += PlayerSteps.play(0, oldestFirst = true)
            repeat(1 + random.nextInt(2)) { today += Steps.finishEpisode() }
            today += Steps.skip(isForward = true)
            if (chance(50)) today += Steps.pause()
            if (day == restartDay) { today += Steps.restart(); today += Steps.open() }
            today += PlayerSteps.play(0, oldestFirst = true)
            today += Steps.finishEpisode()
            if (chance(40)) today += ListWork.select(0, 1 + random.nextInt(3), pick("Mark played", "Delete download", "Add to Up next"))
            if (chance(40)) today += ListWork.filter(0, pick("Unplayed only", "Downloaded only", "Show all"))
            trouble(today, 1 + random.nextInt(2))
            today += Steps.textSize(100)
            today += PlayerSteps.play(0, oldestFirst = true)
            today += PlayerSteps.sleepTimer(if (day == timerToEnd) null else 1 + random.nextInt(2))
            steps += today
        }
        steps
    }
}
