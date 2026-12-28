package com.wittrplayer.workflow.personas

import com.wittrplayer.workflow.Net
import com.wittrplayer.workflow.Persona
import com.wittrplayer.workflow.Podcast
import com.wittrplayer.workflow.Step
import com.wittrplayer.workflow.Steps
import com.wittrplayer.workflow.steps.ListSteps
import com.wittrplayer.workflow.steps.PlayerSteps
import java.util.Random

/** Has never had a podcast app. Goes through the welcome, says no to notifications, searches for one podcast, and closes the app all the time. */
object Newcomer : Persona {
    override val name = "newcomer"
    override fun podcasts(random: Random) = 3 + random.nextInt(3)
    override val usesDirectory = true
    override val allowsNotifications = false

    override fun plan(random: Random, podcasts: List<Podcast>, days: Int?): List<Step> = with(Draw(random)) {
        val steps = mutableListOf<Step>()
        val size = pick(100, 100, 130, 150)
        if (size != 100) steps += Steps.textSize(size, isBeforeStart = true)
        steps += PlayerSteps.walkThroughWelcome(asksAndRefuses = chance(60))
        val (one, other) = podcasts.shuffled(random)
        steps += ListSteps.search(one, fromWelcome = true)
        val length = days ?: 4
        val second = 1 + random.nextInt(maxOf(1, length - 1))
        for (day in 0 until length) {
            val today = mutableListOf<Step>()
            if (day > 0) today += Steps.night(List(podcasts.size) { it })   // whichever it is, it has something new
            today += Steps.open()
            if (day == second) today += ListSteps.search(other)
            today += PlayerSteps.play(number())
            if (chance(50)) today += Steps.skip(isForward = true)
            today += PlayerSteps.swipeAway()
            today += Steps.open()
            today += Steps.playFromMyEpisodes(number(), chance(60))
            if (chance(50)) today += Steps.net(Net.MOBILE, "Out of the house: mobile data")
            today += Steps.finishEpisode()
            today += PlayerSteps.swipeAway()
            if (chance(40)) today += Steps.call()
            today += Steps.open()
            today += Steps.headsetButton()
            if (chance(50)) today += Steps.updateByHand()
            if (chance(40)) today += Steps.markPlayed(number())
            if (chance(30)) { today += Steps.kill(); today += Steps.open() }
            today += Steps.net(Net.WIFI, "Home: Wi-Fi")
            today += PlayerSteps.swipeAway()
            if (chance(30)) today += Steps.restart()
            steps += today
        }
        steps += Steps.open()
        steps
    }
}
