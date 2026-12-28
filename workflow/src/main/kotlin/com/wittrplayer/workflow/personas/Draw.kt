package com.wittrplayer.workflow.personas

import com.wittrplayer.workflow.Steps
import com.wittrplayer.workflow.Step
import java.util.Random

/** The draws of a plan. All come from the random numbers of the run. */
class Draw(val random: Random) {
    fun <T> pick(vararg options: T): T = options[random.nextInt(options.size)]
    fun chance(percent: Int) = random.nextInt(100) < percent
    fun number() = random.nextInt(1000)

    /** Looks that every user chooses for themselves, without a bearing on what the app does. */
    fun looks(): List<Step> = buildList {
        val size = pick(100, 100, 115, 130, 150)
        if (size != 100) add(Steps.textSize(size))
        val theme = pick("light", "dark")
        add(Steps.choose("Theme", theme.replaceFirstChar { it.uppercase() }, "theme", theme))
        if (chance(40)) add(Steps.choose("Mini player", "Small", "mini_player_size", "SMALL"))
        if (chance(30)) add(Steps.switch("Floating mini player", true, "floating_mini_player"))
    }

    /** The trouble that can come over anyone, put somewhere in [today], never before its first step. */
    fun trouble(today: MutableList<Step>, times: Int, isAtHome: Boolean = true) = repeat(times) {
        val at = 1 + random.nextInt(today.size - 1)
        when (random.nextInt(5)) {
            0 -> {
                today.add(at, Steps.rotate(true))
                today.add(minOf(today.size, at + 2 + random.nextInt(4)), Steps.rotate(false))
            }
            1 -> today.add(at, Steps.textSize(pick(100, 115, 130, 150)))
            2 -> today.add(at, Steps.call())
            3 -> { today.add(at, Steps.kill()); today.add(at + 1, Steps.open()) }
            else -> if (isAtHome) {
                today.add(at, Steps.net(com.wittrplayer.workflow.Net.OFF, "The internet drops"))
                today.add(minOf(today.size, at + 2 + random.nextInt(2)), Steps.net(com.wittrplayer.workflow.Net.WIFI, "The internet returns, on Wi-Fi"))
            } else today.add(at, Steps.headsetButton())
        }
    }
}
