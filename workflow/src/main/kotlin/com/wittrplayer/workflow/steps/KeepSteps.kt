package com.wittrplayer.workflow.steps

import com.wittrplayer.workflow.Library
import com.wittrplayer.workflow.RigProblem
import com.wittrplayer.workflow.Run
import com.wittrplayer.workflow.Step
import com.wittrplayer.workflow.Steps.openPodcasts
import com.wittrplayer.workflow.steps.ListSteps.openBackup

/** Keeping what the user has: a backup and its restore, and an update of the app. */
object KeepSteps {
    /** What a backup held, from the step that made it to the step that restores it. */
    class Backup { var file: String? = null; var library: Library? = null }

    private fun Run.pauseAll() {
        if (device.playing().isPlaying) { goHome(); if (screen().has("Pause")) tap("Pause"); Thread.sleep(1500) }
        rest()
    }

    fun backUp(backup: Backup) = Step("Save a full backup to a file") {
        pauseAll()
        journal.expectPlaying = false
        openBackup()
        backup.library = Library(stateNow() ?: throw RigProblem("The app is not running"))
        tap("Save")
        backup.file = picker.save()
        if (!has("Backup saved", if (isSlow) 40 else 15)) note("The message \"Backup saved\" was not seen")
        waitUntil(30) { !screen().has("Backup saved") }
        note("${backup.library!!.podcasts} podcasts, ${backup.library!!.episodes} episodes, ${device.sh("stat -c %s /sdcard/${com.wittrplayer.workflow.Picker.FOLDER}/${backup.file}").trim()} bytes")
    }

    /** What makes a restore worth something: the library is no longer what it was. */
    fun unsubscribe(pick: Int) = Step("Unsubscribe from a podcast") {
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val feed = state.feeds.filter { !it.isFolder }.takeIf { it.size > 1 }?.let { it[pick % it.size] }
        if (feed == null) { note("There is only one podcast"); return@Step }
        note("\"${feed.title}\"")
        journal.removed += feed.id
        journal.changedUpNext = true
        openPodcasts()
        tap("Options for ${feed.title}")
        tap("Remove")
        Thread.sleep(800)
        if (has("Remove anyway")) tap("Remove anyway") else tap("Unsubscribe")
        if (!waitUntil(15) { stateNow()?.feeds?.none { it.id == feed.id } == true }) fail("Lists", "\"${feed.title}\" was unsubscribed from, and is still there")
        world.own.remove(feed.title)
    }

    fun restore(backup: Backup) = Step("Restore the full backup from its file") {
        val file = backup.file ?: throw RigProblem("There is no backup to restore")
        val library = backup.library!!
        pauseAll()
        openBackup()
        tap("Restore from a file...")
        picker.open(file)
        find("Replace everything with this backup?", if (isSlow) 60 else 25)
        journal.isNewLibrary = true
        journal.expectPlaying = false
        // The settings are again those of the backup. What the user chose since then is gone, as the app says beforehand
        tap("Replace")
        if (!has("Backup restored", if (isSlow) 90 else 40)) note("The message \"Backup restored\" was not seen. The screen says: ${screen().words()}")
        waitUntil(20) { stateNow() != null }
        Thread.sleep(1500)
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val differences = library.differences(Library(state))
        note("${state.feeds.size} podcasts, ${state.episodes.size} episodes; ${differences.size} differences")
        if (differences.isNotEmpty()) fail("Backup", "After a backup and its restore ${differences.size} things are different: ${differences.take(6).joinToString("; ")}")
        world.general.keys.retainAll { state.setting(it) != null }
        for (key in world.general.keys.toList()) world.general[key] = state.setting(key)!!
        world.own.clear()
    }

    /** The version of today is installed over the older one, as Google Play or the user does it. The app is not running then. */
    fun update() = Step("The app is updated to the version of today, with everything in place") {
        pauseAll()
        journal.isNewLibrary = true
        journal.expectPlaying = false
        val before = Library(stateNow() ?: throw RigProblem("The older version is not running"), withFiles = true)
        device.home()
        Thread.sleep(1500)
        val installed = device.adb("install", "-r", "-g", apk, seconds = if (isSlow) 900 else 300)
        if ("Success" !in installed) throw RigProblem("The app could not be updated: ${installed.lines().lastOrNull()}")
        world.isOldApp = false
        openApp()
        find("My Episodes", if (isSlow) 60 else 30)
        if (has("No backup from before the update")) { fail("Update", "The app says that it could not make a backup before the update"); tap("Close") }
        Thread.sleep(3000)
        val state = stateNow() ?: throw RigProblem("The app is not running")
        val lost = before.differences(Library(state, withFiles = true), onlyLost = true)
        note("${state.feeds.size} podcasts, ${state.episodes.size} episodes; ${lost.size} differences")
        if (lost.isNotEmpty()) fail("Update", "After the update ${lost.size} things are gone or different: ${lost.take(6).joinToString("; ")}")
    }
}
