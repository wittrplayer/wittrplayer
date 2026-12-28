package com.wittrplayer.workflow

import java.io.File
import java.util.Base64
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Starts workflow runs. docs/WORKFLOW_TESTS.md has the options:
 * `./gradlew :workflow:run --args="--runs 1-30 --personas commuter --android 8,11,17"`
 */
fun main(args: Array<String>) {
    val options = HashMap<String, String>()
    var i = 0
    while (i < args.size) {
        if (!args[i].startsWith("--") || i + 1 >= args.size) throw RigProblem("Options come in pairs, such as --runs 1-30. This is not one: ${args[i]}")
        options[args[i].drop(2)] = args[i + 1]
        i += 2
    }
    val root = File(System.getProperty("workflow.root") ?: ".")
    val apk = System.getProperty("workflow.apk") ?: throw RigProblem("Start the rig with ./gradlew :workflow:run")
    val sdk = Sdk(root)
    val out = options["out"]?.let(::File) ?: sdk.out
    out.mkdirs()

    val numbers = (options["runs"] ?: throw RigProblem("Say which runs: --runs 1-30")).split(',').flatMap { part ->
        part.split('-').map { it.trim().toInt() }.let { if (it.size == 2) it[0]..it[1] else listOf(it[0]) }
    }
    val personas = options["personas"]?.split(',')?.map { Personas.named(it.trim()) } ?: Personas.all
    val androids = (options["android"] ?: "8,11,17").split(',').map { it.trim().toInt() }
    androids.forEach { if (it !in Kind.IMAGES) throw RigProblem("The rig has emulators for Android ${Kind.IMAGES.keys.joinToString()}, not for $it") }
    val sizes = (options["sizes"] ?: "phone,small").split(',').map { it.trim() }
    val slow = options["slow"] ?: "some"
    val days = options["days"]?.toInt()
    val serial = options["device"]

    // Which device a run uses follows from its number: the version of Android in turn, then the size in turn
    val specs = personas.flatMap { persona ->
        numbers.map { n ->
            val kind = Kind(androids[(n - 1).mod(androids.size)], sizes[((n - 1) / androids.size).mod(sizes.size)])
            Spec(n, persona, kind, slow == "all" || (slow == "some" && n % 4 == 0), days)
        }
    }

    val awake = keepAwake()
    Runtime.getRuntime().addShutdownHook(Thread { awake?.destroyForcibly() })
    val results = java.util.Collections.synchronizedList(mutableListOf<Result>())
    val summary = out.resolve("summary.txt")
    val extras = Runner.Extras(Directory(sdk.out.resolve("directory")), OldApp(root, sdk.out))
    // Before the emulators start: the build takes the whole PC
    if (personas.any { it.startsWithOldApp }) extras.oldApp.apk()
    fun report(result: Result) {
        results += result
        println("${result.outcome}  ${result.name}  ${result.seconds / 60} min ${result.seconds % 60} s  ${result.what.take(160)}")
        synchronized(results) { summary.writeText(summaryOf(results)) }
    }

    if (serial != null) {
        // A device that is running already, for CI. The run still says which kind it was planned for
        val device = sdk.running(serial)
        val android = mapOf(26 to 8, 27 to 8, 28 to 9, 29 to 10, 30 to 11, 31 to 12, 32 to 12, 33 to 13, 34 to 14, 35 to 15, 36 to 16, 37 to 17)[device.api] ?: device.api
        val kind = Kind(android, if (device.isSmall()) "small" else "phone")
        specs.forEach { report(Runner.execute(Spec(it.number, it.persona, kind, it.isSlow, it.days), device, out, apk, extras)) }
    } else {
        // One emulator at a time for each worker, and all the runs of a kind before the next kind starts
        val groups = ConcurrentLinkedQueue(specs.groupBy { it.kind.name }.values)
        val workers = (0 until minOf(options["parallel"]?.toInt() ?: 3, groups.size)).map { worker ->
            thread(name = "worker-$worker") {
                while (true) {
                    val group = groups.poll() ?: break
                    val kind = group.first().kind
                    try {
                        // What the emulator prints names folders of this PC, so it does not go into the reports
                        val device = sdk.start(kind, 5580 + 2 * worker, File.createTempFile("wf-${kind.name}-", ".txt").apply { deleteOnExit() })
                        try {
                            group.forEach { report(Runner.execute(it, device, out, apk, extras)) }
                        } finally {
                            sdk.stop(device)
                            Thread.sleep(8000)
                        }
                    } catch (e: Exception) {
                        group.filter { spec -> results.none { it.name == spec.name } }.forEach {
                            report(Result(it.name, "RIG", "", "The emulator: ${e.message}", 0, 0, 0, it.replay))
                        }
                    }
                }
            }
        }
        workers.forEach { it.join() }
    }
    awake?.destroyForcibly()
    println()
    println(summaryOf(results))
    println("Reports: ${out.name}/summary.txt and one folder for each run")
    exitProcess(if (results.all { it.outcome == "PASS" }) 0 else 1)
}

private fun summaryOf(results: List<Result>): String = buildString {
    val sorted = results.sortedBy { it.name }
    appendLine("${sorted.count { it.outcome == "PASS" }} passed, ${sorted.count { it.outcome == "FAIL" }} failed, ${sorted.count { it.outcome == "RIG" }} could not be carried out by the rig")
    appendLine()
    for (r in sorted) {
        appendLine("${r.outcome.padEnd(4)}  ${r.name.padEnd(28)}  ${(r.seconds / 60).toString().padStart(3)} min  step ${r.steps} of ${r.of}  ${r.what}")
        if (r.outcome != "PASS") appendLine("      ${r.replay}")
    }
}

/**
 * Keeps the PC awake for as long as the rig lives, and changes no power setting: a helper asks the system to stay awake, and ends
 * when the rig ends, however that happens.
 */
private fun keepAwake(): Process? = runCatching {
    val pid = ProcessHandle.current().pid()
    val os = System.getProperty("os.name")
    val command = when {
        os.startsWith("Windows") -> {
            // ES_CONTINUOUS | ES_SYSTEM_REQUIRED, held by the helper until this process is gone
            val script = "\$t = Add-Type -PassThru -Name Awake -Namespace Wf -MemberDefinition " +
                "'[DllImport(\"kernel32.dll\")] public static extern uint SetThreadExecutionState(uint flags);'; " +
                "[void]\$t::SetThreadExecutionState([uint32]2147483649); Wait-Process -Id $pid -ErrorAction SilentlyContinue"
            listOf("powershell", "-NoProfile", "-NonInteractive", "-EncodedCommand", Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE)))
        }
        os.startsWith("Mac") -> listOf("caffeinate", "-i", "-w", "$pid")
        else -> listOf("systemd-inhibit", "--what=sleep:idle", "--why=WittrPlayer workflow tests", "tail", "--pid=$pid", "-f", "/dev/null")
    }
    ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
}.getOrNull()
