package com.wittrplayer.workflow

import com.wittrplayer.workflow.personas.Commuter
import java.util.Random

/**
 * A kind of user. Every choice comes from the random numbers that are handed in, and from nothing else, or a run cannot be replayed.
 * docs/WORKFLOW_TESTS.md says how to add one.
 */
interface Persona {
    val name: String
    /** How many podcasts this user follows. */
    fun podcasts(random: Random): Int
    /** The whole run, step by step: setting up, then [days] days, with the trouble mixed in. */
    fun plan(random: Random, podcasts: List<Podcast>, days: Int?): List<Step>
}

object Personas {
    val all: List<Persona> = listOf(Commuter)
    fun named(name: String): Persona = all.firstOrNull { it.name == name } ?: throw RigProblem("There is no persona \"$name\". There are: ${all.joinToString { it.name }}")
}
