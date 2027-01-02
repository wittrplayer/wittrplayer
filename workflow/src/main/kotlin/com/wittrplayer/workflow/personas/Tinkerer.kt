package com.wittrplayer.workflow.personas

import com.wittrplayer.workflow.Persona
import com.wittrplayer.workflow.Podcast
import com.wittrplayer.workflow.Step
import com.wittrplayer.workflow.Steps
import com.wittrplayer.workflow.steps.ListWork
import com.wittrplayer.workflow.steps.PlayerSteps
import java.util.Random

/** Always at the settings. Gives podcasts settings of their own that go against the general ones, and has a list for everything. */
object Tinkerer : Persona {
    override val name = "tinkerer"
    override fun podcasts(random: Random) = 4 + random.nextInt(4)

    override fun plan(random: Random, podcasts: List<Podcast>, days: Int?): List<Step> = with(Draw(random)) {
        fun setting(): Step = when (random.nextInt(12)) {
            0 -> pick(1, 3, 5).let { Steps.choose("How many new episodes to download", if (it == 1) "1 episode" else "$it episodes", "global_download_count", "$it") }
            1 -> pick(3, 5, 10).let { Steps.choose("Downloads to keep per podcast", "$it episodes", "global_max_keep", "$it") }
            2 -> pick(7 to "1 week", 30 to "1 month", 99999 to "Never").let { Steps.choose("Delete episodes older than", it.second, "global_delete_older_than_days", "${it.first}") }
            3 -> Steps.switch("Auto-delete played episodes", chance(50), "auto_delete_played")
            4 -> pick("1.0", "1.2", "1.5").let { Steps.choose("Playback speed", it.removeSuffix(".0") + "×", "global_playback_speed", it) }
            5 -> pick("NEWER" to "The next newer one, then the rest", "OLDER" to "The next older one", "AS_SHOWN" to "The next in the list").let { (k, l) -> if (k == "NEWER") Steps.choose("Theme", "Light", "theme", "light") else Steps.choose("After an episode, play", l, "next_episode_in_feed", k) }
            6 -> pick("Purple", "Teal", "Amber", "Blue").let { Steps.choose("Colour", it, "colour", it.uppercase()) }
            7 -> pick("Small", "Large").let { Steps.choose("Mini player", it, "mini_player_size", it.uppercase()) }
            8 -> Steps.switch("Floating mini player", chance(50), "floating_mini_player")
            9 -> pick("light", "dark").let { t -> Steps.choose("Theme", t.replaceFirstChar { it.uppercase() }, "theme", t) }
            10 -> pick("Podcast", "Episode").let { Steps.choose("Artwork in My Episodes", it, "my_episodes_artwork", it.uppercase()) }
            else -> Steps.textSize(pick(100, 115, 130, 150))
        }
        fun own(): Step {
            val podcast = podcasts[random.nextInt(podcasts.size)]
            return when (random.nextInt(5)) {
                0 -> pick(1, 3, 5).let { Steps.chooseFor(podcast, "How many new episodes to download", if (it == 1) "1 episode" else "$it episodes", "downloadCount", "$it") }
                1 -> pick(3, 5, 10).let { Steps.chooseFor(podcast, "Downloads to keep per podcast", "$it episodes", "maxEpisodesToKeep", "$it") }
                2 -> pick("1.1", "1.3", "2.0").let { Steps.chooseFor(podcast, "Playback speed", it.removeSuffix(".0") + "×", "playbackSpeed", it) }
                3 -> pick(true, false).let { Steps.chooseFor(podcast, "Auto-delete played episodes", if (it) "On" else "Off", "autoDeletePlayed", if (it) "1" else "0") }
                else -> pick("Don't download, I stream" to "STREAM_NEWEST", "From the oldest, in order" to "DOWNLOAD_IN_ORDER").let { Steps.chooseFor(podcast, "What to download", it.first, "downloadStrategy", it.second) }
            }
        }
        val steps = mutableListOf<Step>()
        steps += Steps.welcome()
        steps += looks()
        podcasts.forEach { steps += Steps.subscribe(it) }
        repeat(2) { steps += own() }
        steps += ListWork.playlist("The newest", 3 + random.nextInt(6))

        val length = days ?: 4
        val orders = listOf("Oldest first" to "PUB_DATE_ASC", "Title A to Z" to "TITLE_ASC", "Newest first" to "PUB_DATE_DESC")
        for (day in 0 until length) {
            val today = mutableListOf(Steps.night(List(1 + random.nextInt(3)) { number() }), Steps.open())
            repeat(3) { today += setting() }
            repeat(1 + random.nextInt(2)) { today += own() }
            today += PlayerSteps.play(number())
            if (chance(50)) today += ListWork.nextSpeed()
            today += Steps.protect(number())
            today += ListWork.select(number(), pick(2, 3, null), pick("Download", "Delete download", "Mark played", "Mark unplayed", "Add to My Episodes", "Remove from My Episodes", "Add to Up next"))
            today += ListWork.filter(number(), pick("Unplayed only", "Downloaded only", "Show all"))
            if (chance(60)) today += orders[random.nextInt(3)].let { ListWork.sort(number(), it.first, it.second) }
            today += ListWork.reorderMyEpisodes(number(), pick("Move to top", "Move up", "Move down", "Drag"))
            if (chance(50)) today += ListWork.playPlaylist("The newest")
            if (chance(50)) today += Steps.finishEpisode()
            if (chance(40)) today += ListWork.cleanUpNow()
            if (chance(30)) today += Steps.reorderUpNext()
            today += setting()
            trouble(today, 2)
            if (day == length / 2) { today += Steps.restart(); today += Steps.open() }
            steps += today
        }
        steps
    }
}
