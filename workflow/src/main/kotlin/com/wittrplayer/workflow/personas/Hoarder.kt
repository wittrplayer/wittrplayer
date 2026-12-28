package com.wittrplayer.workflow.personas

import com.wittrplayer.workflow.FeedMode
import com.wittrplayer.workflow.Net
import com.wittrplayer.workflow.Persona
import com.wittrplayer.workflow.Podcast
import com.wittrplayer.workflow.Step
import com.wittrplayer.workflow.Steps
import com.wittrplayer.workflow.steps.Entry
import com.wittrplayer.workflow.steps.Kind
import com.wittrplayer.workflow.steps.Layout
import com.wittrplayer.workflow.steps.ListSteps
import com.wittrplayer.workflow.steps.ListWork
import com.wittrplayer.workflow.steps.PlayerSteps
import com.wittrplayer.workflow.steps.PodcastList
import java.util.Random

/**
 * About 150 podcasts from a file, in many categories. Keeps far more than there will ever be time for, on a phone that is nearly full, and
 * rarely plays anything.
 */
object Hoarder : Persona {
    override val name = "hoarder"
    override fun podcasts(random: Random) = 140 + random.nextInt(21)
    override val catalogue = 3..9
    private val CATEGORIES = listOf("News", "Science", "History", "Comedy", "Music", "Technology", "Food & Drink", "Sport", "Books", "Travel")

    override fun plan(random: Random, podcasts: List<Podcast>, days: Int?): List<Step> = with(Draw(random)) {
        val steps = mutableListOf<Step>()
        val categories = 6 + random.nextInt(4)
        val list = PodcastList(Layout.BEYONDPOD, podcasts.map { Entry(it, CATEGORIES[random.nextInt(categories)], Kind.FINE) })
        steps += Steps.welcome()
        steps += looks()
        val count = pick(1, 3)
        if (count != 1) steps += Steps.choose("How many new episodes to download", "$count episodes", "global_download_count", "$count")
        val keep = pick(10, 20, 50)
        steps += Steps.choose("Downloads to keep per podcast", "$keep episodes", "global_max_keep", "$keep")
        val age = pick(7, 30, 90)
        steps += Steps.choose("Delete episodes older than", mapOf(7 to "1 week", 30 to "1 month", 90 to "3 months").getValue(age), "global_delete_older_than_days", "$age")
        steps += ListSteps.import(list)

        val length = days ?: 3
        val fullDay = random.nextInt(length)
        for (day in 0 until length) {
            val today = mutableListOf(Steps.night(List(5 + random.nextInt(8)) { number() }), Steps.open())
            if (day > 0 && chance(70)) today += Steps.feedTrouble(0, FeedMode.OK)
            today += ListWork.downloadsScreen()
            if (chance(50)) today += Steps.updateByHand()
            if (day == fullDay) {
                today += Steps.storage(isFull = true)
                today += Steps.night(List(5) { number() }, hours = 20)
                today += Steps.open()
                today += ListWork.downloadsScreen()
            }
            today += PlayerSteps.play(number())
            if (chance(60)) today += Steps.finishEpisode() else today += Steps.pause()
            if (chance(60)) today += ListWork.deletePlayedDownloads()
            today += ListWork.select(number(), pick(2, 3, null), pick("Download", "Delete download", "Mark played", "Add to My Episodes"))
            if (day == fullDay) today += Steps.storage(isFull = false)
            today += when (random.nextInt(4)) {
                0 -> ListWork.sortCategories()
                1 -> ListWork.renameCategory(number(), null)
                else -> ListWork.renameCategory(number(), pick("Later", "For the train", "Keep"))
            }
            if (chance(30)) today += Steps.scrollToEnd()
            if (chance(50)) today += Steps.feedTrouble(number(), pick(FeedMode.FAILS, FeedMode.HANGS, FeedMode.SLOW))
            if (chance(50)) trouble(today.subList(2, today.size), 1, isAtHome = false)
            // On the last day the limit goes down first, so that there is something to delete
            if (day == length - 1) today += Steps.choose("Downloads to keep per podcast", "1 episode", "global_max_keep", "1")
            if (day == length - 1 || chance(40)) today += ListWork.cleanUpNow()
            steps += today
        }
        if (chance(50)) { steps += Steps.restart(); steps += Steps.open() }
        steps += Steps.week()
        steps += Steps.open()
        steps += ListWork.downloadsScreen()
        // After the week most of what is here is too old
        if (age != 7) steps += Steps.choose("Delete episodes older than", "1 week", "global_delete_older_than_days", "7")
        steps += ListWork.cleanUpNow()
        steps += ListWork.downloadsScreen()
        steps += Steps.net(Net.WIFI, "At home on Wi-Fi")
        steps
    }
}
