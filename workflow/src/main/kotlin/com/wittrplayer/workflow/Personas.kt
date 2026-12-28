package com.wittrplayer.workflow

import com.wittrplayer.workflow.personas.Binger
import com.wittrplayer.workflow.personas.Commuter
import com.wittrplayer.workflow.personas.Hoarder
import com.wittrplayer.workflow.personas.Listener
import com.wittrplayer.workflow.personas.Newcomer
import com.wittrplayer.workflow.personas.Streamer
import com.wittrplayer.workflow.personas.Switcher
import com.wittrplayer.workflow.personas.Tinkerer
import java.util.Random

/**
 * A kind of user. Every choice comes from the random numbers that are handed in, and from nothing else, or a run cannot be replayed.
 * docs/WORKFLOW_TESTS.md says how to add one.
 */
interface Persona {
    val name: String
    /** How many podcasts the server of the run has: those this user follows, or finds. */
    fun podcasts(random: Random): Int
    /** How many episodes a podcast has when the run starts. */
    val catalogue: IntRange get() = 6..15
    /** This user searches for podcasts: the device gets a podcast directory, see [Directory]. */
    val usesDirectory: Boolean get() = false
    /** This user starts with an older version of the app, see [OldApp], and updates it in the run. */
    val startsWithOldApp: Boolean get() = false
    /** False for a user who does not let the app show notifications (from Android 13, which asks). */
    val allowsNotifications: Boolean get() = true
    /** The whole run, step by step: setting up, then [days] days, with the trouble mixed in. */
    fun plan(random: Random, podcasts: List<Podcast>, days: Int?): List<Step>
}

object Personas {
    val all: List<Persona> = listOf(Commuter, Binger, Hoarder, Streamer, Listener, Switcher, Tinkerer, Newcomer)
    fun named(name: String): Persona = all.firstOrNull { it.name == name } ?: throw RigProblem("There is no persona \"$name\". There are: ${all.joinToString { it.name }}")
}
