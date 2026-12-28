package com.wittrplayer.workflow.personas

import com.wittrplayer.workflow.Persona
import com.wittrplayer.workflow.Podcast
import com.wittrplayer.workflow.Step
import com.wittrplayer.workflow.Steps
import com.wittrplayer.workflow.steps.BookSteps
import com.wittrplayer.workflow.steps.PlayerSteps
import com.wittrplayer.workflow.steps.Shelf
import java.util.Random

/** No podcasts, only audiobooks in folders on the phone: in parts, in folders of their writer, on CDs. Goes from one book to another and back. */
object Listener : Persona {
    override val name = "listener"
    override fun podcasts(random: Random) = 0

    override fun plan(random: Random, podcasts: List<Podcast>, days: Int?): List<Step> = with(Draw(random)) {
        val steps = mutableListOf<Step>()
        val shelf = Shelf(random, 3 + random.nextInt(3))
        steps += Steps.welcome()
        steps += looks()
        val speed = pick("1.0", "1.1", "1.3")
        if (speed != "1.0") steps += Steps.choose("Playback speed", "$speed×", "global_playback_speed", speed)
        // The parts of a book follow each other whatever this says
        if (chance(40)) steps += pick("The next older one" to "OLDER", "The next in the list" to "AS_SHOWN").let { Steps.choose("After an episode, play", it.first, "next_episode_in_feed", it.second) }
        steps += BookSteps.putBooks(shelf)
        steps += BookSteps.add(shelf, asFolder = chance(60))

        val length = days ?: 4
        val goneDay = random.nextInt(length)
        val killDay = random.nextInt(length)
        val endDay = random.nextInt(length)
        for (day in 0 until length) {
            val today = mutableListOf(Steps.night(emptyList()), Steps.open())
            today += BookSteps.play(number())
            today += Steps.skip(isForward = true)
            if (chance(50)) today += Steps.headsetButton()
            today += BookSteps.playPart(number())
            today += Steps.finishEpisode()
            if (day == killDay) { today += Steps.kill(); today += Steps.open() }
            today += BookSteps.play(number())
            today += Steps.skip(isForward = chance(70))
            today += Steps.pause()
            if (chance(50)) today += BookSteps.newFiles(shelf, number(), isBook = chance(50))
            if (chance(50)) today += pick("Newest first" to "PUB_DATE_DESC", "Title A to Z" to "TITLE_ASC").let { BookSteps.sort(number(), it.first, it.second) }
            today += BookSteps.sort(number(), "File name", "FILE_NAME_ASC")
            if (day == goneDay) {
                today += BookSteps.folderGone(shelf, isGone = true)
                if (chance(50)) { today += Steps.night(emptyList(), hours = 20); today += Steps.open() }
                today += BookSteps.folderGone(shelf, isGone = false)
            }
            if (day == endDay) today += BookSteps.finishBook(number())
            today += BookSteps.play(number())
            if (chance(50)) today += PlayerSteps.sleepTimer(pick(1, 1, null))
            if (chance(50)) { today += Steps.restart(); today += Steps.open(); today += BookSteps.play(number()) }
            steps += today
        }
        steps
    }
}
