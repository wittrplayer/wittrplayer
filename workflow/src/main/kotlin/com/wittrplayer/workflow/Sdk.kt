package com.wittrplayer.workflow

import java.io.File
import java.util.Properties

/** A kind of emulator that the rig makes: a version of Android in a size. */
class Kind(val android: Int, val size: String) {
    val name get() = "wf-a$android-$size"
    val image get() = IMAGES.getValue(android)
    val isSmall get() = size == "small"
    override fun toString() = "Android $android, $size"

    companion object {
        /** The images of docs/TEST_EMULATORS.md. None has the Play Store: the rig sets the clock and kills the app as the system would. */
        val IMAGES = mapOf(
            8 to "system-images;android-26;default;x86_64",
            11 to "system-images;android-30;default;x86_64",
            17 to "system-images;android-37.0;google_apis_ps16k;x86_64"
        )
        val SIZES = listOf("phone", "small")
    }
}

/** The settings of this PC, from `local.properties` or the environment, and the Android tools. */
class Sdk(root: File) {
    private val local = Properties().apply { root.resolve("local.properties").takeIf { it.isFile }?.inputStream()?.use(::load) }
    private fun setting(name: String, vararg environment: String): String? =
        local.getProperty(name)?.takeIf { it.isNotBlank() } ?: environment.firstNotNullOfOrNull { System.getenv(it)?.takeIf(String::isNotBlank) }

    val dir = File(setting("sdk.dir", "ANDROID_HOME", "ANDROID_SDK_ROOT") ?: throw RigProblem("Set sdk.dir in local.properties, or ANDROID_HOME"))
    val out = File(setting("workflow.out", "WITTR_WORKFLOW_OUT") ?: root.resolve("build/workflow").path)
    private val avdHome: String? = setting("workflow.avdHome", "ANDROID_AVD_HOME")
    private val isWindows = System.getProperty("os.name").startsWith("Windows")
    private fun tool(path: String, windows: String) = dir.resolve(path + if (isWindows) windows else "").path

    val adb = tool("platform-tools/adb", ".exe")
    private val emulator = tool("emulator/emulator", ".exe")
    private val avdmanager = tool("cmdline-tools/latest/bin/avdmanager", ".bat")
    private val sdkmanager = tool("cmdline-tools/latest/bin/sdkmanager", ".bat")
    private val env get() = avdHome?.let { mapOf("ANDROID_AVD_HOME" to it) }.orEmpty()

    /** Makes the emulator if it is missing, with the standard tools, so that it is the same on every PC. */
    fun make(kind: Kind) {
        if (kind.name in exec(listOf(emulator, "-list-avds"), env = env).lines().map { it.trim() }) return
        if (!dir.resolve(kind.image.replace(';', '/')).isDirectory) {
            println("Installing ${kind.image}")
            runCatching { exec(listOf(sdkmanager, "--install", kind.image), 1800, input = "y\n") }
            if (!dir.resolve(kind.image.replace(';', '/')).isDirectory) {
                throw RigProblem("The system image is missing. Run: sdkmanager --licenses, then sdkmanager \"${kind.image}\"")
            }
        }
        println("Making the emulator ${kind.name}")
        // The small one starts from a phone without a camera hole: the hole of a Pixel 6 on a screen of 320 pixels makes a status bar
        // that takes a sixth of the screen, which no real phone has
        val profile = if (kind.isSmall) "Nexus 4" else "pixel_6"
        exec(listOf(avdmanager, "create", "avd", "-n", kind.name, "-k", kind.image, "-d", profile, "--force"), 300, env, input = "no\n")
        val home = avdHome?.let(::File) ?: File(System.getProperty("user.home"), ".android/avd")
        val config = home.resolve("${kind.name}.avd/config.ini")
        if (!config.isFile) throw RigProblem("The emulator ${kind.name} was not made")
        val (width, height, density) = if (kind.isSmall) Triple(320, 640, 160) else Triple(1080, 2400, 420)
        val own = linkedMapOf(
            "hw.lcd.width" to "$width", "hw.lcd.height" to "$height", "hw.lcd.density" to "$density", "skin.name" to "${width}x$height",
            "skin.path" to "${width}x$height", "showDeviceFrame" to "no", "hw.ramSize" to "2G", "vm.heapSize" to "228M",
            "disk.dataPartition.size" to "2G", "hw.cpu.ncore" to "4", "hw.keyboard" to "yes"
        )
        val kept = config.readLines().filter { line -> own.keys.none { line.startsWith("$it=") || line.startsWith("$it =") } }
        config.writeText((kept + own.map { "${it.key}=${it.value}" }).joinToString("\n") + "\n")
    }

    /**
     * Starts the emulator with empty storage and waits until Android is up. `-dns-server` names an address where nothing answers: the
     * device finds no host on the internet, and only the fake server, which it reaches by number.
     */
    fun start(kind: Kind, port: Int, log: File): Device {
        make(kind)
        val command = listOf(
            emulator, "-avd", kind.name, "-port", "$port", "-wipe-data", "-no-snapshot", "-no-boot-anim", "-no-audio", "-no-window",
            "-dns-server", "127.0.0.1"
        )
        ProcessBuilder(command).apply { environment().putAll(env) }.redirectErrorStream(true).redirectOutput(log).start()
        val device = Device("emulator-$port", this)
        try {
            Thread.sleep(5000)
            device.connect()
            device.waitForBoot()
            device.connect()
        } catch (e: Exception) {
            stop(device)
            throw e
        }
        return device
    }

    fun stop(device: Device) { runCatching { device.emu("kill") } }

    fun running(serial: String): Device = Device(serial, this).also { it.connect() }
}
