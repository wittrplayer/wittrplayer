package com.wittrplayer.workflow

/**
 * Android's own screen for choosing a file or a folder, which is another app: the hook does not see it, so it is read as Android describes
 * it to a screen reader. Everything the rig puts on the device for it is in [FOLDER], on the storage that a user sees.
 */
class Picker(private val run: Run) {
    private class Item(val text: String, val desc: String, val id: String, val app: String, val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val x get() = (left + right) / 2
        val y get() = (top + bottom) / 2
        fun says(label: String) = text.equals(label, ignoreCase = true) || desc.equals(label, ignoreCase = true)
    }

    private val device get() = run.device

    private fun items(): List<Item> {
        for (attempt in 1..6) {
            val dump = device.textsOnScreen()
            val found = NODE.findAll(dump).mapNotNull { match ->
                fun part(name: String) = Regex(" $name=(?:\"([^\"]*)\"|'([^']*)')").find(match.value)?.let { it.groupValues[1] + it.groupValues[2] }.orEmpty()
                val b = NUMBER.findAll(part("bounds")).map { it.value.toInt() }.toList()
                if (b.size != 4 || b[2] <= b[0] || b[3] <= b[1]) null
                else Item(plain(part("text")), plain(part("content-desc")), part("resource-id"), part("package"), b[0], b[1], b[2], b[3])
            }.toList()
            if (found.isNotEmpty()) return found
            Thread.sleep(700)   // Android has no answer while something on screen moves
        }
        return emptyList()
    }

    private fun plain(text: String) = text.replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    private fun words(items: List<Item>) = items.map { it.text.ifEmpty { it.desc } }.filter { it.isNotEmpty() }.distinct().take(30).joinToString(" | ")

    private fun waitFor(what: String, seconds: Int = 20, isIt: (Item) -> Boolean): Item {
        val until = System.currentTimeMillis() + seconds * 1000 * (if (run.isSlow) 3 else 1)
        var items = items()
        while (true) {
            items.lastOrNull(isIt)?.let { return it }
            if (System.currentTimeMillis() > until) throw RigProblem("Android's file screen does not show $what. It says: ${words(items)}")
            Thread.sleep(500)
            items = items()
        }
    }

    private fun tap(item: Item) { device.tap(item.x, item.y); Thread.sleep(if (run.isSlow) 2500 else 1200) }

    private fun isFiles(item: Item) = "documentsui" in item.app

    /** From wherever the screen opens to the folder [FOLDER] of the device's own storage. */
    private fun goToFolder() {
        waitFor("itself", 30, ::isFiles)
        Thread.sleep(800)
        val storage = device.sh("getprop ro.product.model").trim()
        // It opens on the storage of the device, or elsewhere, with its panel out or without
        fun isMenu(item: Item) = item.says("Show roots") || item.id.endsWith("id/roots_list")
        // It may open at the storage of the device, without a menu when there is nothing else to choose
        for (look in 0 until 16) {
            val items = items()
            if (items.any(::isMenu)) break
            if (look >= 8 && listed(items, FOLDER) != null) { enter(FOLDER); return }
            Thread.sleep(500)
        }
        val first = waitFor("its menu") { isMenu(it) }
        if (!first.id.endsWith("id/roots_list") && listed(items(), FOLDER) != null) { enter(FOLDER); return }
        if (device.api < 28 && !first.id.endsWith("id/roots_list")) {
            // Android 8 hides the storage of the device until it is asked to show it
            tap(waitFor("\"More options\"") { it.says("More options") })
            tap(waitFor("\"Show internal storage\"") { it.text.endsWith("internal storage", ignoreCase = true) })
            openPanel()
            if (items().none { it.says(storage) && it.id.endsWith("id/title") }) throw RigProblem("Android's file screen hides the storage of the device")
        } else if (!first.id.endsWith("id/roots_list")) openPanel()
        tap(waitFor("the storage of the device") { it.says(storage) && it.id.endsWith("id/title") })
        enter(FOLDER)
    }

    /** The file or folder [name] in the list. The bar above it can say the same, of the folder that is open. */
    private fun listed(items: List<Item>, name: String): Item? {
        val list = items.filter { it.id.endsWith("id/dir_list") }.maxByOrNull { it.bottom - it.top } ?: return null
        return items.lastOrNull { it.text == name && it.id.endsWith("id/title") && it.y in list.top..list.bottom && it.x in list.left..list.right }
    }

    /** Android's file screen opens where it was last. Forgetting that makes every run go the same way. */
    fun forget() {
        for (app in listOf("com.android.documentsui", "com.google.android.documentsui")) device.sh("pm clear $app >/dev/null 2>&1")
    }

    private fun openPanel() {
        tap(waitFor("its menu") { it.says("Show roots") })
        waitFor("its panel") { it.id.endsWith("id/roots_list") }
    }

    /**
     * The list moves down when Android puts a notice above it, and the tap then lands beside the folder. And the file screen of Android 11
     * takes the taps of `input` for clicks of a mouse, which only select: it opens a folder for a touch that comes from the emulator.
     */
    private fun enter(folder: String) {
        repeat(4) { attempt ->
            val item = scrollTo(folder)
            if (attempt % 2 == 0) tap(item) else { device.touch(item.x, item.y); Thread.sleep(1200) }
            for (look in 0 until 4) {
                if (items().let { items -> items.any(::isFiles) && listed(items, folder) == null }) return
                Thread.sleep(500)
            }
        }
        throw RigProblem("Android's file screen does not open the folder \"$folder\". It says: ${words(items())}")
    }

    private fun scrollTo(name: String): Item {
        for (stroke in 0 until 25) {
            val items = items()
            listed(items, name)?.let {
                val again = listed(items(), name)
                if (again != null && again.y == it.y && it.bottom - it.top > 12) return it
            }
            val list = items.filter { it.id.endsWith("id/dir_list") }.maxByOrNull { it.bottom - it.top } ?: continue
            device.swipe(list.x, list.top + (list.bottom - list.top) * 70 / 100, list.x, list.top + (list.bottom - list.top) * 40 / 100, 500)
            Thread.sleep(600)
        }
        throw RigProblem("Android's file screen does not show \"$name\". It says: ${words(items())}")
    }

    /** Waits until the app is in front again. */
    private fun leave() {
        if (!isGone(28)) throw RigProblem("Android's file screen does not close. It says: ${words(items())}")
        forget()
    }

    private fun isGone(seconds: Int): Boolean {
        val until = System.currentTimeMillis() + seconds * 1000
        while (true) {
            if (items().none(::isFiles)) return true
            if (System.currentTimeMillis() > until) return false
            Thread.sleep(500)
        }
    }

    /** Chooses the file [name] in [FOLDER]. */
    fun open(name: String) {
        goToFolder()
        val item = scrollTo(name)
        tap(item)
        if (!isGone(4)) device.touch(item.x, item.y)
        leave()
    }

    /** Chooses a folder in [FOLDER], and lets the app into it. */
    fun chooseFolder(vararg path: String) {
        goToFolder()
        path.forEach(::enter)
        tap(waitFor("the button to use the folder") { it.id == "android:id/button1" })
        // From Android 10 it asks once more
        val allow = (0 until 6).firstNotNullOfOrNull { items().lastOrNull { it.id == "android:id/button1" && it.says("Allow") } ?: null.also { Thread.sleep(500) } }
        if (allow != null) tap(allow)
        leave()
    }

    /** Saves the file under the name that the app gives it, in [FOLDER], and returns that name. */
    fun save(): String {
        val before = names()
        goToFolder()
        tap(waitFor("\"Save\"") { it.id == "android:id/button1" })
        leave()
        repeat(20) {
            (names() - before).firstOrNull()?.let { return it }
            Thread.sleep(500)
        }
        throw RigProblem("No file was saved in $FOLDER")
    }

    private fun names() = device.sh("ls -1 /sdcard/$FOLDER").lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    companion object {
        /** The number puts it at the top of every list. */
        const val FOLDER = "0rig"
        private val NODE = Regex("<node [^>]*>")
        private val NUMBER = Regex("\\d+")
    }
}
