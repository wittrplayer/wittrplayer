package com.wittrplayer.workflow.personas

import com.wittrplayer.workflow.AudioMode
import com.wittrplayer.workflow.FeedMode
import com.wittrplayer.workflow.Net
import com.wittrplayer.workflow.Persona
import com.wittrplayer.workflow.Podcast
import com.wittrplayer.workflow.Step
import com.wittrplayer.workflow.Steps
import com.wittrplayer.workflow.steps.PlayerSteps
import java.util.Random

/** Downloads nothing. Streams, mostly on the road, over a connection that comes and goes. */
object Streamer : Persona {
    override val name = "streamer"
    override fun podcasts(random: Random) = 3 + random.nextInt(4)

    override fun plan(random: Random, podcasts: List<Podcast>, days: Int?): List<Step> = with(Draw(random)) {
        val steps = mutableListOf<Step>()
        steps += Steps.welcome()
        steps += looks()
        steps += Steps.choose("What to download", "Don't download, I stream", "global_download_strategy", "STREAM_NEWEST")
        // Half of them let the app stream on mobile data without a question; the others get the question each time
        val isWifiOnly = chance(50)
        steps += Steps.switch("Stream on Wi-Fi only", isWifiOnly, "stream_on_wifi_only")
        if (chance(50)) steps += Steps.switch("Update on Wi-Fi only", chance(50), "update_on_wifi_only")
        val forward = pick(15, 30, 45)
        if (forward != 30) steps += Steps.stepper("Skip forward", forward, "skip_forward_seconds", 30)
        if (chance(30)) steps += Steps.switch("Play the next episode automatically", false, "continuous_playback")
        podcasts.forEach { steps += Steps.subscribe(it) }

        val length = days ?: 4
        val killDay = random.nextInt(length)
        // Each kind of trouble at least once in a run, then at random
        val kinds = listOf(0, 1, 2, 3).shuffled(random)
        for (day in 0 until length) {
            val today = mutableListOf(Steps.night(List(1 + random.nextInt(3)) { number() }), Steps.open())
            if (chance(50)) today += Steps.updateByHand()
            today += PlayerSteps.play(number())
            today += Steps.skip(isForward = true)
            today += Steps.net(Net.MOBILE, "Leave home: from Wi-Fi to mobile data")
            today += PlayerSteps.thinConnection(true)
            today += Steps.headset(true, "The headset connects")
            today += PlayerSteps.play(number(), saysYes = !chance(25))
            fun breaks(kind: Int) = when (kind) {
                0 -> PlayerSteps.streamBreaks(AudioMode.OK, isNetwork = true)
                1 -> PlayerSteps.streamBreaks(AudioMode.BREAKS, isNetwork = false)
                2 -> PlayerSteps.streamBreaks(AudioMode.FAILS, isNetwork = false)
                else -> PlayerSteps.streamBreaks(AudioMode.GONE, isNetwork = false)
            }
            today += PlayerSteps.play(number())
            today += breaks(kinds[day % 4])
            today += Steps.finishEpisode()
            if (chance(60)) { today += PlayerSteps.play(number()); today += breaks(random.nextInt(4)) }
            if (day == killDay) { today += Steps.kill(); today += Steps.open(); today += PlayerSteps.play(number()) }
            if (chance(50)) today += Steps.call()
            today += Steps.headsetButton()
            today += Steps.headsetButton()
            today += Steps.net(Net.OFF, "A tunnel: no connection at all")
            today += PlayerSteps.play(number())
            today += Steps.net(Net.MOBILE, "Out of the tunnel, on mobile data")
            today += Steps.pause()
            today += Steps.headset(false, "The headset disconnects")
            today += Steps.net(Net.WIFI, "Home again: Wi-Fi")
            today += PlayerSteps.thinConnection(false)
            if (chance(40)) today += Steps.feedTrouble(number(), pick(FeedMode.FAILS, FeedMode.SLOW))
            if (chance(40)) trouble(today, 1, isAtHome = false)
            if (chance(40)) { today += Steps.restart(); today += Steps.open() }
            today += Steps.feedTrouble(0, FeedMode.OK)
            steps += today
        }
        steps
    }
}
