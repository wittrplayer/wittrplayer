package com.wittrplayer.workflow

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/** Something the rig could not do. Not a fault of the app: a run that ends like this says "rig", not "failed". */
class RigProblem(message: String) : Exception(message)

/** The connection of the device. */
enum class Net { WIFI, MOBILE, OFF }

/** Runs a program of the PC and returns what it printed. */
fun exec(args: List<String>, seconds: Long = 60, env: Map<String, String> = emptyMap(), input: String? = null, into: File? = null): String {
    val builder = ProcessBuilder(args).redirectErrorStream(into == null)
    builder.environment().putAll(env)
    if (into != null) builder.redirectOutput(into)
    val process = builder.start()
    val output = StringBuilder()
    val reader = if (into == null) Thread { runCatching { process.inputStream.bufferedReader().forEachLine { output.appendLine(it) } } }.apply { isDaemon = true; start() } else null
    process.outputStream.use { if (input != null) it.write(input.toByteArray()) }
    if (!process.waitFor(seconds, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        throw RigProblem("No answer after $seconds seconds: ${args.takeLast(2).joinToString(" ").take(120)}")
    }
    reader?.join(5000)
    return output.toString().trim()
}

/** What the media session of the app tells Android. */
class Playing(val isPlaying: Boolean, val position: Long, val speed: Float, val exists: Boolean)

/**
 * One device, an emulator. Everything here is done from outside the app, as a user or as Android would do it; only [hook] asks the
 * app itself, and that only reads.
 */
class Device(val serial: String, private val sdk: Sdk) {
    private var hookPort = 0
    private var logcat: Process? = null
    /** How long a command may take, in seconds. On a slow device Android can be busy for minutes after a start, and a command waits for it. */
    private var patience = 60L
    var api = 0; private set
    var width = 0; private set
    var height = 0; private set

    fun adb(vararg args: String, seconds: Long = patience): String = exec(listOf(sdk.adb, "-s", serial) + args, seconds)
    fun sh(command: String, seconds: Long = patience): String = adb("shell", command, seconds = seconds)
    /** A command of the emulator itself, such as a phone call. */
    fun emu(vararg args: String): String = adb("emu", *args)

    /** After a start or a restart of the device: root, the size of the screen, and the way to the hook. */
    fun connect() {
        adb("wait-for-device", seconds = 180)
        adb("root")
        Thread.sleep(1500)
        adb("wait-for-device", seconds = 60)
        api = sh("getprop ro.build.version.sdk").trim().toIntOrNull() ?: throw RigProblem("The device does not answer")
        readSize()
        hookPort = adb("forward", "tcp:0", "tcp:$HOOK_PORT").trim().lines().last().toIntOrNull() ?: throw RigProblem("No way to the hook")
    }

    fun readSize() {
        // "Physical size: 1080x2400", and "Override size" when it was changed. Turned on its side, the two swap
        // While Android is still starting there is no answer yet; the size is read again once it is up
        val size = Regex("(\\d+)x(\\d+)").findAll(sh("wm size")).lastOrNull() ?: return
        val (a, b) = size.groupValues[1].toInt() to size.groupValues[2].toInt()
        val isTurned = sh("settings get system user_rotation").trim() in listOf("1", "3")
        width = if (isTurned) maxOf(a, b) else minOf(a, b)
        height = if (isTurned) minOf(a, b) else maxOf(a, b)
    }

    /** Narrower than 360 dp, as a small phone is. */
    fun isSmall(): Boolean {
        val density = Regex("(\\d+)").findAll(sh("wm density")).lastOrNull()?.value?.toIntOrNull() ?: 420
        return minOf(width, height) * 160 / density < 360
    }

    fun waitForBoot() {
        repeat(150) {
            if (runCatching { sh("getprop sys.boot_completed").trim() }.getOrNull() == "1") return
            Thread.sleep(2000)
        }
        throw RigProblem("The device did not finish starting")
    }

    // ── The hook ─────────────────────────────────────────────────────────────

    /** Null when the app is not running. */
    fun hook(command: String): JsonObject? = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", hookPort), 3000)
            socket.soTimeout = 30_000
            socket.getOutputStream().write("$command\n".toByteArray())
            val text = socket.getInputStream().readBytes().toString(Charsets.UTF_8)
            if (text.isBlank()) null else JsonParser.parseString(text).asJsonObject
        }
    }.getOrNull()

    fun pid(): String? = sh("pidof $PACKAGE").trim().takeIf { it.isNotEmpty() }

    /**
     * Newer versions of Android freeze an app that is in the background with nothing to do. It answers nobody until it is opened or has
     * work again, and nothing is wrong with it.
     */
    fun isFrozen(): Boolean = sh("dumpsys activity processes").split("*APP*")
        .any { app -> ":$PACKAGE/" in app.lineSequence().first() && "isFrozen=true" in app }

    // ── What a user does ─────────────────────────────────────────────────────

    fun launch() { sh("monkey -p $PACKAGE -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1") }
    /** How often the user did something on the phone or its headset. Rotation, network, calls and time do not count. */
    var touches = 0
        private set

    fun tap(x: Int, y: Int) { touches++; sh("input tap $x $y") }
    /** A finger as the hardware of the phone reports it. Only while the phone is upright. */
    fun touch(x: Int, y: Int) { touches++; emu("event", "mouse", "$x", "$y", "0", "1"); emu("event", "mouse", "$x", "$y", "0", "0") }
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, millis: Int = 300) { touches++; sh("input swipe $x1 $y1 $x2 $y2 $millis") }
    fun back() { sh("input keyevent 4") }
    fun home() { sh("input keyevent 3") }
    fun type(text: String) { sh("input text '${text.replace(" ", "%s")}'") }

    /** Empties the field that has the cursor, of [length] letters. */
    fun clearField(length: Int) {
        if (length > 0) sh("input keyevent 123; input keyevent ${List(length) { "67" }.joinToString(" ")}")
    }

    /** Puts the keyboard away when it is up, as a user does before reaching for what it covers. */
    fun hideKeyboard() {
        if (isKeyboardUp()) { back(); Thread.sleep(800) }
    }

    fun isKeyboardUp(): Boolean = "mInputShown=true" in sh("dumpsys input_method | grep -m1 mInputShown")

    /**
     * The button of a headset, as a key that Android hands to the media session. Not `cmd media_session dispatch`: that sends the key
     * as a caller without a package name, which no headset is, and the media library of the app stops on it.
     */
    fun headsetButton() { touches++; sh("input keyevent 79") }

    // ── What happens to a phone ──────────────────────────────────────────────

    fun net(net: Net) {
        sh("svc wifi ${if (net == Net.WIFI) "enable" else "disable"}; svc data ${if (net == Net.MOBILE) "enable" else "disable"}")
        // Until Android has the connection, or has lost it
        repeat(45) {
            Thread.sleep(700)
            val active = sh("dumpsys connectivity 2>/dev/null | grep -m1 -i 'Active default network'").lowercase()
            val isNone = "none" in active || active.isBlank()
            if (net == Net.OFF && isNone) return
            if (net != Net.OFF && !isNone && it >= 3 && isOnline(net)) return
            // The Wi-Fi of a newer emulator does not join its network again by itself until it was told to once
            if (net == Net.WIFI && it % 10 == 9 && api >= 30) sh("cmd wifi connect-network AndroidWifi open >/dev/null 2>&1")
            // The mobile data of an emulator now and then stays down after Wi-Fi went: asking once more brings it up
            if (net == Net.MOBILE && it % 12 == 11) sh("svc data disable; sleep 1; svc data enable")
        }
        if (net != Net.OFF) throw RigProblem("The device did not get its connection: $net")
    }

    private fun isOnline(net: Net): Boolean {
        val wifi = "inet " in sh("ip -4 addr show wlan0 2>/dev/null")
        return if (net == Net.WIFI) wifi else !wifi
    }

    /** The clock of the device. Android no longer takes the time from the network after this. */
    fun setClock(millis: Long) {
        sh("settings put global auto_time 0")
        val text = DateTimeFormatter.ofPattern("MMddHHmmyyyy.ss").format(Instant.ofEpochMilli(millis).atOffset(ZoneOffset.UTC))
        // Every program on the phone hears of it, one after the other, and Android waits for the busiest
        sh("date -u $text; am broadcast -a android.intent.action.TIME_SET >/dev/null", seconds = 240)
    }

    fun clock(): Long = sh("date +%s").trim().toLongOrNull()?.times(1000) ?: throw RigProblem("The device does not tell the time")

    /**
     * Tells Android that the waiting jobs of the app are due: the podcast update and anything else that waits for its time. Their
     * other conditions stay, so a job that waits for Wi-Fi keeps waiting.
     */
    fun runDueJobs() {
        val ids = Regex("JOB #u\\d+a\\d+/(\\d+): \\S+ ${Regex.escape(PACKAGE)}/").findAll(sh("dumpsys jobscheduler")).map { it.groupValues[1] }.toSet()
        for (id in ids) sh("cmd jobscheduler run $PACKAGE $id")
    }

    /** As Android kills an app when memory is short. Not "Force stop", which also cancels what the app planned. */
    fun kill() { pid()?.let { sh("kill -9 $it") } }

    fun restart(clock: () -> Long) {
        stopLogcat()
        adb("reboot")
        Thread.sleep(3000)
        connect()
        // An emulator starts with the time of the PC
        setClock(clock())
        waitForBoot()
        setClock(clock())
        sh("input keyevent 82")
        Thread.sleep(4000)
    }

    fun callComes() { emu("gsm", "call", CALLER) }
    fun callTaken() { emu("gsm", "accept", CALLER) }
    fun callEnds() { emu("gsm", "cancel", CALLER) }

    /** The signals Android sends when a wired headset goes in or comes out. Coming out also says "the sound is about to get loud". */
    fun headset(isConnected: Boolean) {
        if (!isConnected) sh("am broadcast -a android.media.AUDIO_BECOMING_NOISY >/dev/null")
        sh("am broadcast -a android.intent.action.HEADSET_PLUG --ei state ${if (isConnected) 1 else 0} --es name wf --ei microphone 1 >/dev/null")
    }

    fun rotate(isOnItsSide: Boolean) {
        sh("settings put system accelerometer_rotation 0; settings put system user_rotation ${if (isOnItsSide) 1 else 0}")
        Thread.sleep(2000)
        readSize()
    }

    fun textSize(scale: Double) { sh("settings put system font_scale $scale"); Thread.sleep(2000) }

    /** Fills the storage until less is free than the app wants for a download. */
    fun fillStorage(megabytes: Long, part: Int) {
        if (megabytes > 0) sh("fallocate -l ${megabytes}M $FILL$part 2>/dev/null || dd if=/dev/zero of=$FILL$part bs=1048576 count=$megabytes 2>/dev/null", seconds = 300)
    }

    /** What Android says is free on the data partition, in megabytes. Apps see a little less. */
    fun freeMegabytes(): Long = (sh("df -k /data | tail -1").trim().split(Regex("\\s+")).getOrNull(3)?.toLongOrNull() ?: 0) / 1024

    fun freeStorage() { sh("rm -f ${FILL}1 ${FILL}2") }

    /**
     * Fills the storage to the last byte, in a third file. As root where the image has it: on Android 8 the shell may not use the
     * last part of the storage, which an app can.
     */
    fun fillCompletely() {
        val fill = "dd if=/dev/zero of=${FILL}3 bs=1048576 2>/dev/null; dd if=/dev/zero of=${FILL}4 bs=4096 2>/dev/null; true"
        sh("su 0 sh -c '$fill' 2>/dev/null || sh -c '$fill'", seconds = 600)
    }

    fun freeCompletely() { sh("su 0 rm -f ${FILL}3 ${FILL}4 2>/dev/null; rm -f ${FILL}3 ${FILL}4 2>/dev/null; true") }

    /** Ends the app as Android does with one that the user closed and that it needs the memory of. Nothing of it runs afterwards. */
    fun stopApp() { sh("am force-stop $PACKAGE") }

    /** Taps what says one of [labels] in a window of Android itself. False when there is none. */
    fun tapText(vararg labels: String): Boolean {
        repeat(12) {
            val dump = textsOnScreen()
            for (label in labels) {
                val node = Regex("<node [^>]*text=\"${Regex.escape(label)}\"[^>]*>").find(dump)?.value ?: continue
                val b = Regex("bounds=\"\\[(\\d+),(\\d+)]\\[(\\d+),(\\d+)]").find(node)?.groupValues?.drop(1)?.map { it.toInt() } ?: continue
                tap((b[0] + b[2]) / 2, (b[1] + b[3]) / 2)
                Thread.sleep(1500)
                return true
            }
            Thread.sleep(800)
        }
        return false
    }

    /** The user swipes the app out of the list of recent apps. */
    fun swipeAway() {
        home()
        Thread.sleep(800)
        val lines = sh("dumpsys activity recents").lines()
        val at = lines.indexOfFirst { "Recent #" in it && ":$PACKAGE" in it || "Recent #" in it && "=$PACKAGE" in it }
        val task = if (at < 0) null else lines.drop(at).take(40).firstNotNullOfOrNull { Regex("(?:rootTaskId|[sS]tackId)=(\\d+)").find(it)?.groupValues?.get(1) }
        if (task == null) throw RigProblem("The app is not in the list of recent apps")
        sh("am stack remove $task")
        Thread.sleep(1500)
    }

    /** The texts on screen as Android itself reports them, for when the app's own hook is not to be asked. */
    fun textsOnScreen(): String = adb("exec-out", "uiautomator", "dump", "/dev/tty", seconds = 40)   // not through a file: the storage may be full

    /** The headset goes, [times] over a second or more: each signal takes the phone a moment to send. */
    fun noisy(times: Int) {
        sh("for i in ${(1..times).joinToString(" ")}; do am broadcast -a android.media.AUDIO_BECOMING_NOISY >/dev/null; done", seconds = 60)
        sh("am broadcast -a android.intent.action.HEADSET_PLUG --ei state 0 --es name wf --ei microphone 1 >/dev/null")
    }

    /**
     * Just after a start Android still checks its storage. An app that is removed then leaves its folder behind, and the one that is
     * installed next is another user to Android: it cannot write there, and every download fails.
     */
    fun awaitStorage() {
        repeat(120) { if ("emulated;0 mounted" in sh("sm list-volumes") || "emulated mounted" in sh("sm list-volumes")) return; Thread.sleep(1000) }
        throw RigProblem("The storage of the device was not ready after two minutes")
    }

    /**
     * After a restart Android itself needs the processor for a minute. With the load of a slow run on top of that, its own home screen,
     * phone app and status bar get "not responding", and so does any app that opens: that says nothing about the app.
     */
    fun awaitQuiet() {
        fun ticks() = sh("head -1 /proc/stat").trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        var quiet = 0
        val until = System.currentTimeMillis() + 120_000
        while (quiet < 2 && System.currentTimeMillis() < until) {
            val before = ticks()
            Thread.sleep(4000)
            val spent = ticks().zip(before) { now, then -> now - then }
            // The fourth number is the time that the processor had nothing to do, the fifth that it waited for the storage
            if (spent.size > 4 && spent[3] + spent[4] > spent.take(8).sum() * 6 / 10) quiet++ else quiet = 0
        }
    }

    /** Keeps the processor busy, and makes the connection a slow mobile one. */
    fun slow(isSlow: Boolean) {
        patience = if (isSlow) 300 else 60
        sh("pkill -f wfbusy; true")
        if (isSlow) {
            sh("echo 'for i in 1 2 3 4 5 6 7 8; do (while :; do :; done) & done; wait' > /data/local/tmp/wfbusy.sh")
            sh("nohup sh /data/local/tmp/wfbusy.sh >/dev/null 2>&1 &")
        }
        runCatching { emu("network", "speed", if (isSlow) "edge" else "full"); emu("network", "delay", if (isSlow) "edge" else "none") }
    }

    // ── What Android knows about the app ─────────────────────────────────────

    fun playing(): Playing {
        val text = sh("dumpsys media_session")
        // One block for each session, each with "package=" near its top
        val blocks = text.split(Regex("(?m)^(?=\\s+\\S.*\\(userId=\\d+\\)\\s*$)"))
        var found = Playing(false, 0, 1f, false)
        for (block in blocks) {
            if (!Regex("package=${Regex.escape(PACKAGE)}\\s").containsMatchIn(block)) continue
            val state = Regex("PlaybackState \\{state=(?:[A-Z_]+\\()?(\\d+)").find(block)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val position = Regex("position=(\\d+)").find(block)?.groupValues?.get(1)?.toLongOrNull() ?: 0
            val speed = Regex("speed=([0-9.]+)").find(block)?.groupValues?.get(1)?.toFloatOrNull() ?: 1f
            if (!found.exists || state == 3) found = Playing(state == 3, position, speed, true)
        }
        return found
    }

    /** The processor time that the app has used so far. Null when it is not running. */
    fun processorMillis(): Long? {
        val fields = sh("cat /proc/${pid() ?: return null}/stat").substringAfterLast(')').trim().split(' ')
        return ((fields.getOrNull(11)?.toLongOrNull() ?: return null) + (fields.getOrNull(12)?.toLongOrNull() ?: return null)) * 10
    }

    /** What Android keeps for itself at the edge of the screen: its buttons, or with gestures the strip with the thin line. */
    class Navigation(val left: Int, val top: Int, val right: Int, val bottom: Int, val hasButtons: Boolean)

    /** Left, top, right and bottom of Android's own buttons on the screen. Null where there are none, only a thin line to swipe. */
    fun navigationButtons(): List<Int>? = navigation()?.takeIf { it.hasButtons }?.let { listOf(it.left, it.top, it.right, it.bottom) }

    /** Android 8 and 11 call the window "NavigationBar", later versions "Taskbar". */
    fun navigation(): Navigation? {
        val window = sh("dumpsys window windows").split(Regex("(?m)^\\s+Window #\\d+ ")).firstOrNull { w -> w.lineSequence().first().let { "NavigationBar" in it || " Taskbar}" in it } } ?: return null
        val frame = Regex("[fF]rame=\\[(-?\\d+),(-?\\d+)]\\[(-?\\d+),(-?\\d+)]").find(window) ?: return null
        val sides = frame.groupValues.drop(1).map { it.toInt() }
        val density = Regex("(\\d+)\\s*$").find(sh("wm density").trim())?.groupValues?.get(1)?.toIntOrNull() ?: return null
        val thickness = minOf(sides[2] - sides[0], sides[3] - sides[1])
        if (thickness <= 0) return null
        return Navigation(sides[0], sides[1], sides[2], sides[3], hasButtons = thickness >= 40 * density / 160)
    }

    /** How many players of the app are making sound at this moment. */
    fun soundingPlayers(): Int {
        val uid = Regex("userId=(\\d+)").find(sh("dumpsys package $PACKAGE | grep -m1 userId="))?.groupValues?.get(1) ?: return 0
        return sh("dumpsys audio").lines().count { "u/pid:$uid/" in it && "state:started" in it }
    }

    fun screenshot(file: File) { runCatching { exec(listOf(sdk.adb, "-s", serial, "exec-out", "screencap", "-p"), 30, into = file) } }

    fun startLogcat(file: File, isFresh: Boolean) {
        if (isFresh) { sh("logcat -b all -c"); file.delete() }
        // From now on only: what an earlier run left in the log of the device is not this run's
        logcat = ProcessBuilder(sdk.adb, "-s", serial, "logcat", "-v", "threadtime", "-T", "1")
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(file)).start()
    }

    fun stopLogcat() { logcat?.destroyForcibly(); logcat = null }

    companion object {
        const val PACKAGE = "com.wittrplayer.app.workflow"
        const val HOOK_PORT = 47836
        private const val CALLER = "5550100"
        private const val FILL = "/data/local/tmp/wf-fill"
    }
}
