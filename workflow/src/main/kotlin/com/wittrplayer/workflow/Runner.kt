package com.wittrplayer.workflow

import com.google.gson.GsonBuilder
import java.io.File
import java.time.Instant

/** How a run ended. "RIG" is a run that the rig could not carry out: no verdict on the app. */
class Result(val name: String, val outcome: String, val rule: String, val what: String, val seconds: Long, val steps: Int, val of: Int, val replay: String)

/** What one run needs to know before it has a device. */
class Spec(val number: Int, val persona: Persona, val kind: Kind, val isSlow: Boolean, val days: Int?) {
    val name get() = "${persona.name}-$number-a${kind.android}-${kind.size}"
    val replay get() = "./gradlew :workflow:run --args=\"--runs $number --personas ${persona.name} --android ${kind.android} --sizes ${kind.size}" +
        " --slow ${if (isSlow) "all" else "none"}${days?.let { " --days $it" }.orEmpty()}\""
}

object Runner {

    /** What some personas need and others do not. */
    class Extras(val directory: Directory, val oldApp: OldApp)

    fun execute(spec: Spec, device: Device, out: File, apk: String, extras: Extras): Result {
        val dir = out.resolve(spec.name).apply { deleteRecursively(); mkdirs() }
        val started = System.currentTimeMillis()
        val run = Run(spec.number, spec.persona, spec.name, spec.isSlow, device, dir, apk, spec.days, extras.directory.takeIf { spec.persona.usesDirectory })
        val plan = spec.persona.plan(run.random, run.server.podcasts, spec.days)
        dir.resolve("plan.txt").writeText(buildString {
            appendLine("Run ${spec.number} of the ${spec.persona.name}, on ${spec.kind}${if (spec.isSlow) ", slow" else ""}")
            appendLine("Replay: ${spec.replay}")
            appendLine()
            appendLine("Podcasts:")
            run.server.podcasts.forEach { appendLine("  ${it.title} (${it.episodes.size} episodes so far)") }
            appendLine()
            appendLine("Steps (the settings chosen are the steps that start with \"Settings\"):")
            plan.forEachIndexed { i, step -> appendLine("  ${i + 1}. ${step.words}") }
        })
        var done = 0
        var problem: String? = null
        var checked = 0
        var isGone = false
        try {
            prepare(run, if (spec.persona.startsWithOldApp) extras.oldApp.apk().path else apk)
            for (step in plan) {
                run.journal = Journal().apply { netBefore = run.world.net; wasStorageFull = run.world.isStorageFull }
                val from = System.currentTimeMillis()
                run.stepLine("${done + 1}. ${step.words}")
                step.action(run)
                val after = if (step.leavesAppGone) run.stateNow() else run.rest()
                run.crashes().forEach { run.fail("Alive", it) }
                // After the app was killed or the phone restarted, the app stays away until a step opens it
                if (after == null && !step.leavesAppGone && !isGone) {
                    if (device.isFrozen()) run.note("Android has frozen the app, which has nothing to do in the background")
                    else run.fail("Alive", if (device.pid() == null) "The app is not running any more" else "The app does not answer")
                }
                if (run.world.isOldApp) {
                    checked = run.server.requests.size
                    run.before = null
                } else if (after != null) {
                    val served = run.server.requests.toList()
                    Rules.check(run, run.before.takeUnless { run.journal.isNewLibrary }, after, served.drop(checked))
                    checked = served.size
                    run.before = after
                }
                if (!run.world.isOldApp) { Rules.playing(run, after); Quiet.check(run, after, done) }
                if (run.world.isStorageFull && after != null) run.note("Free storage: ${after.free / 1_048_576} MB")
                run.note("${(System.currentTimeMillis() - from) / 1000} s")
                isGone = after == null
                if (run.broken.isNotEmpty()) break
                done++
            }
            // A download that is still on its way gets the time the app gives itself, and then has to be done
            while (run.broken.isEmpty() && run.world.waitingSince.isNotEmpty() && run.canDownload()) {
                Thread.sleep(10_000)
                val state = run.stateNow() ?: break
                Rules.check(run, null, state, emptyList())
            }
        } catch (e: Stop) {
            // The step reported the broken rule itself
        } catch (e: RigProblem) {
            problem = e.message
        } catch (e: Exception) {
            problem = "The rig itself failed: $e at ${e.stackTrace.firstOrNull { it.className.startsWith("com.wittrplayer") }}"
        }
        val found = run.broken + run.flaws
        val failed = found.isNotEmpty() || problem != null
        if (failed) runCatching { evidence(run, problem, plan.getOrNull(done)?.words, spec) }
        runCatching { cleanUp(run) }
        if (!failed) dir.resolve("logcat.txt").delete()
        val first = found.firstOrNull()
        return Result(
            spec.name, if (problem != null) "RIG" else if (first != null) "FAIL" else "PASS", first?.rule.orEmpty(),
            problem ?: found.joinToString("; ") { "${it.rule}: ${it.what}" },
            (System.currentTimeMillis() - started) / 1000, done, plan.size, spec.replay
        )
    }

    /** A clean start: no app, no leftovers of an earlier run, the phone upright on Wi-Fi with the time of now. */
    private fun prepare(run: Run, apk: String) {
        val device = run.device
        device.stopLogcat()
        runCatching { device.callEnds() }
        device.awaitStorage()
        device.sh("pm uninstall ${Device.PACKAGE}; rm -rf /data/media/0/Android/data/${Device.PACKAGE}; rm -rf /sdcard/Download/WittrPlayer /sdcard/${Picker.FOLDER}; mkdir -p /sdcard/${Picker.FOLDER}")
        // Android goes on listing the backups of the last run after that, and refuses new ones of the same name
        device.sh("content delete --uri content://media/external/file --where _data\\ LIKE\\ \\'%/Download/WittrPlayer/%\\'")
        device.freeStorage()
        device.slow(false)
        // The speech engine of the Android 8 image crashes when it is asked to speak, and Android 8 says so in a dialog whatever the
        // setting below. Without it the app finds no speech, as on the image of Android 11
        if (device.api < 28) device.sh("pm disable-user --user 0 com.svox.pico; am force-stop com.svox.pico")
        // Without Android's own dialogs: "Pixel Launcher isn't responding" of a just started emulator lies over the app and takes the
        // taps. A freeze of the app is still seen, in Android's log.
        device.sh(
            "settings put global hide_error_dialogs 1; settings put global captive_portal_mode 0; svc power stayon true; cmd uimode night no; settings put system font_scale 1.0;" +
                " settings put system accelerometer_rotation 0; settings put system user_rotation 0; input keyevent 82"
        )
        device.readSize()
        device.setClock(System.currentTimeMillis())
        device.net(Net.WIFI)
        val installed = device.adb("install", "-r", "-g", apk, seconds = 300)
        if ("Success" !in installed) throw RigProblem("The app could not be installed: ${installed.lines().lastOrNull()}")
        run.world.isOldApp = run.persona.startsWithOldApp
        if (!run.persona.allowsNotifications && device.api >= 33) {
            device.sh("pm revoke ${Device.PACKAGE} android.permission.POST_NOTIFICATIONS; pm clear-permission-flags ${Device.PACKAGE} android.permission.POST_NOTIFICATIONS user-set user-fixed")
        }
        run.picker.forget()
        run.reachDirectory()
        device.startLogcat(run.dir.resolve("logcat.txt"), isFresh = true)
        if (run.isSlow) {
            device.slow(true)
            run.server.latency = 1200
            run.server.bytesPerSecond = 60_000
        }
    }

    private fun cleanUp(run: Run) {
        run.server.stop()
        run.device.stopLogcat()
        run.device.slow(false)
        run.device.freeStorage()
        run.device.sh("rm -rf /sdcard/${Picker.FOLDER}")
        runCatching { run.device.callEnds() }
    }

    private fun evidence(run: Run, problem: String?, step: String?, spec: Spec) {
        val dir = run.dir
        dir.resolve("failure.txt").writeText(buildString {
            appendLine(if (problem != null) "The rig could not carry out this run. This says nothing about the app." else "A rule was broken.")
            if (problem != null || run.broken.isNotEmpty()) appendLine("The run stopped at the step: ${step ?: "after the last step"}")
            if (problem != null) appendLine("Problem: $problem")
            run.broken.forEach { appendLine("Rule \"${it.rule}\": ${it.what}") }
            run.flaws.forEachIndexed { i, it -> appendLine("Rule \"${it.rule}\": ${it.what} (looks-${i + 1}.png; the run went on, steps.txt says where it was)") }
            appendLine("Replay: ${spec.replay}")
        })
        run.device.screenshot(dir.resolve("screen.png"))
        run.device.hook("state")?.let { dir.resolve("state.json").writeText(GsonBuilder().setPrettyPrinting().create().toJson(it)) }
        val start = run.server.requests.firstOrNull()?.at ?: 0
        dir.resolve("server.txt").writeText(run.server.requests.toList().joinToString("\n") {
            "${Instant.ofEpochMilli(it.at)} +${(it.at - start) / 1000}s ${it.net} ${it.method} ${it.path} ${it.range.orEmpty()} -> ${it.status}"
        })
    }
}
